package com.clonespace.app.data.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.clonespace.app.data.model.UserProfile
import com.clonespace.app.data.shizuku.ShellCommander
import com.clonespace.app.data.shizuku.ShizukuManager
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PersonalVpnState(
    val isPersonalVpnActive: Boolean = false,
    val vpnInterfaceName: String = "tun0",
    val activeVpnPackage: String? = null,
    val isBridgeEnabled: Boolean = false,
    val relayPort: Int = 10809,
    val coveredProfileIds: Set<Int> = emptySet(),
    val routingModeLabel: String = "Inactif",
    val activeConnections: Int = 0,
    val relayedBytes: Long = 0L,
    val statusDetail: String = "Prêt à partager le VPN de l'espace personnel (User 0) vers les autres profils."
)

object PersonalVpnBridgeManager {

    const val DEFAULT_RELAY_PORT = 10809

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null

    private val activeConnectionsCount = AtomicInteger(0)
    private val totalRelayedBytes = AtomicLong(0L)

    private val _state = MutableStateFlow(PersonalVpnState())
    val state: StateFlow<PersonalVpnState> = _state.asStateFlow()

    /**
     * Inspects User 0's network state to detect if a VPN is active on the Personal Space,
     * its interface (tun0 / wg0), and the active VPN package if available.
     */
    suspend fun refreshVpnStatus(context: Context): PersonalVpnState {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        var vpnActive = false
        var ifaceName = "tun0"

        if (cm != null) {
            for (network in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(network)
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    vpnActive = true
                    val linkProps = cm.getLinkProperties(network)
                    if (!linkProps?.interfaceName.isNullOrBlank()) {
                        ifaceName = linkProps?.interfaceName ?: "tun0"
                    }
                    break
                }
            }
        }

        if (!vpnActive) {
            // Fallback check on network interfaces (tun0, wg0, ppp0)
            vpnActive = try {
                val ifaces = Collections.list(NetworkInterface.getNetworkInterfaces())
                val match = ifaces.firstOrNull { iface ->
                    iface.isUp && (
                        iface.name.startsWith("tun") ||
                            iface.name.startsWith("wg") ||
                            iface.name.startsWith("ppp")
                        )
                }
                if (match != null) {
                    ifaceName = match.name
                    true
                } else {
                    false
                }
            } catch (_: Throwable) {
                false
            }
        }

        var detectedVpnPkg: String? = _state.value.activeVpnPackage
        if (ShizukuManager.isAuthorized()) {
            val dumpRes = ShellCommander.execute(
                "dumpsys vpn_management 2>/dev/null || dumpsys connectivity | grep -i -E 'VPN|tun' | head -n 15"
            )
            val dumpOut = dumpRes.getOrNull().orEmpty()
            val pkgRegex = Regex("""(?:package|user=0.*app|ownerPackage)[:=]\s*([a-zA-Z0-9_.]+)""")
            val foundPkg = pkgRegex.find(dumpOut)?.groupValues?.get(1)
            if (!foundPkg.isNullOrBlank() && foundPkg != "null") {
                detectedVpnPkg = foundPkg
            }
        }

        val updated = _state.value.copy(
            isPersonalVpnActive = vpnActive,
            vpnInterfaceName = ifaceName,
            activeVpnPackage = detectedVpnPkg,
            activeConnections = activeConnectionsCount.get(),
            relayedBytes = totalRelayedBytes.get()
        )
        _state.value = updated
        return updated
    }

    /**
     * Enables the Cross-Profile VPN Bridge so that secondary profiles (Space Pro, Work Profile, etc.)
     * route their traffic through User 0's active VPN tunnel:
     * 1. Starts a local HTTP CONNECT / SOCKS5 relay in User 0 on 127.0.0.1:10809 bound directly to User 0's VPN network.
     * 2. Injects cross-user proxy settings (`http_proxy 127.0.0.1:10809`) into target profiles via Shizuku.
     * 3. Also attempts direct kernel UID-range routing (`ip rule add from all uidrange ... lookup <tun>`) if Root UID 0 is active.
     */
    suspend fun enableVpnBridgeForProfiles(
        context: Context,
        profiles: List<UserProfile>
    ): Result<PersonalVpnState> {
        val secondaryProfiles = profiles.filter { !it.isOwner }
        val targetIds = secondaryProfiles.map { it.id }.toSet().ifEmpty { setOf(10) }

        // 1. Start the local loopback relay in User 0 (Personal Space)
        val relayStarted = startLocalVpnRelayServer(context, DEFAULT_RELAY_PORT)
        if (!relayStarted) {
            return Result.failure(IllegalStateException("Impossible de démarrer le serveur relais VPN local sur 127.0.0.1:$DEFAULT_RELAY_PORT"))
        }

        val vpnStatus = refreshVpnStatus(context)
        val iface = vpnStatus.vpnInterfaceName.ifBlank { "tun0" }

        // 2. Configure Shizuku routing & proxy rules for all secondary profiles
        if (ShizukuManager.isAuthorized()) {
            val commands = mutableListOf<String>()
            // Apply global & per-profile proxy pointing to User 0's VPN relay on shared loopback 127.0.0.1:10809
            commands.add("settings put global http_proxy 127.0.0.1:$DEFAULT_RELAY_PORT")

            for (uid in targetIds) {
                commands.add("settings put --user $uid global http_proxy 127.0.0.1:$DEFAULT_RELAY_PORT")
                commands.add("settings put --user $uid secure http_proxy 127.0.0.1:$DEFAULT_RELAY_PORT")
                commands.add("settings put --user $uid system http_proxy 127.0.0.1:$DEFAULT_RELAY_PORT")
                // If Shizuku is running with Root (UID 0), also inject kernel uidrange rule directly into the VPN table
                val uidStart = uid * 100000
                val uidEnd = uidStart + 99999
                commands.add("ip rule add from all uidrange $uidStart-$uidEnd lookup $iface pref 11500 2>/dev/null || true")
            }

            ShellCommander.execute(commands.joinToString(" ; "))
        }

        val modeLabel = if (vpnStatus.isPersonalVpnActive) {
            "Relais Tunnel User 0 ($iface → 127.0.0.1:$DEFAULT_RELAY_PORT)"
        } else {
            "Pont Actif (En attente d'activation du VPN sur User 0)"
        }

        val newState = _state.value.copy(
            isBridgeEnabled = true,
            coveredProfileIds = targetIds,
            routingModeLabel = modeLabel,
            statusDetail = "Le trafic des profils ${targetIds.joinToString { "U$it" }} passe désormais par le VPN de l'espace personnel (127.0.0.1:$DEFAULT_RELAY_PORT)."
        )
        _state.value = newState
        return Result.success(newState)
    }

    /**
     * Disables the Cross-Profile VPN Bridge and cleans up all proxy / uidrange rules.
     */
    suspend fun disableVpnBridge(
        context: Context,
        profiles: List<UserProfile>
    ): Result<PersonalVpnState> {
        stopLocalVpnRelayServer()

        val targetIds = (profiles.filter { !it.isOwner }.map { it.id } + _state.value.coveredProfileIds).toSet()
        val iface = _state.value.vpnInterfaceName.ifBlank { "tun0" }

        if (ShizukuManager.isAuthorized()) {
            val cleanupCmds = mutableListOf(
                "settings put global http_proxy :0",
                "settings delete global http_proxy",
                "settings delete global global_http_proxy_host",
                "settings delete global global_http_proxy_port"
            )
            for (uid in targetIds) {
                val uidStart = uid * 100000
                val uidEnd = uidStart + 99999
                cleanupCmds.add("settings put --user $uid global http_proxy :0")
                cleanupCmds.add("settings delete --user $uid global http_proxy")
                cleanupCmds.add("settings delete --user $uid secure http_proxy")
                cleanupCmds.add("settings delete --user $uid system http_proxy")
                cleanupCmds.add("ip rule del from all uidrange $uidStart-$uidEnd lookup $iface pref 11500 2>/dev/null || true")
            }
            ShellCommander.execute(cleanupCmds.joinToString(" ; "))
        }

        val currentVpn = refreshVpnStatus(context)
        val newState = currentVpn.copy(
            isBridgeEnabled = false,
            coveredProfileIds = emptySet(),
            routingModeLabel = "Inactif",
            activeConnections = 0,
            statusDetail = "Pont VPN inter-profils désactivé. Routage réseau standard restauré."
        )
        _state.value = newState
        return Result.success(newState)
    }

    /**
     * Clones the active VPN app from User 0 into all secondary profiles and enables Always-On VPN
     * for apps that require a native tun interface inside the secondary profile.
     */
    suspend fun syncVpnAppToProfiles(
        vpnPackage: String,
        profiles: List<UserProfile>
    ): Result<Int> {
        val pkg = vpnPackage.trim()
        if (pkg.isEmpty()) {
            return Result.failure(IllegalArgumentException("Aucun package VPN spécifié."))
        }
        val secondary = profiles.filter { !it.isOwner }
        if (secondary.isEmpty()) {
            return Result.failure(IllegalStateException("Aucun profil secondaire détecté."))
        }

        var count = 0
        for (profile in secondary) {
            val cmd = "pm install-existing --user ${profile.id} $pkg && " +
                "(cmd connectivity set-vpn-always-on ${profile.id} $pkg true 2>/dev/null || " +
                "settings put --user ${profile.id} secure always_on_vpn_app $pkg)"
            val res = ShellCommander.execute(cmd)
            if (res.isSuccess) {
                count++
            }
        }
        _state.value = _state.value.copy(
            activeVpnPackage = pkg,
            statusDetail = "Application VPN ($pkg) synchronisée et activée en Always-On sur $count profil(s)."
        )
        return Result.success(count)
    }

    private fun startLocalVpnRelayServer(context: Context, port: Int): Boolean {
        if (serverSocket != null && serverSocket?.isClosed == false) {
            return true
        }
        return try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 128)
            serverSocket = ss

            serverJob = scope.launch {
                while (isActive && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    launch {
                        handleRelayClient(context, client)
                    }
                }
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun stopLocalVpnRelayServer() {
        try {
            serverJob?.cancel()
            serverJob = null
            serverSocket?.close()
            serverSocket = null
            activeConnectionsCount.set(0)
        } catch (_: Throwable) {
            // Ignore
        }
    }

    private fun findActiveVpnNetwork(context: Context): Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network)
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                return network
            }
        }
        return null
    }

    private fun openVpnBoundSocket(context: Context, host: String, port: Int): Socket {
        val vpnNetwork = findActiveVpnNetwork(context)
        val socket = vpnNetwork?.socketFactory?.createSocket() ?: Socket()
        socket.connect(InetSocketAddress(host, port), 10000)
        return socket
    }

    /**
     * Handles both HTTP CONNECT / HTTP proxy requests and SOCKS5 requests from secondary profiles,
     * forwarding all bytes through User 0's active VPN network interface.
     */
    private suspend fun handleRelayClient(context: Context, clientSocket: Socket) {
        activeConnectionsCount.incrementAndGet()
        _state.value = _state.value.copy(activeConnections = activeConnectionsCount.get())

        var upstreamSocket: Socket? = null
        try {
            clientSocket.soTimeout = 30000
            val input = clientSocket.getInputStream()
            val output = clientSocket.getOutputStream()

            val firstByte = input.read()
            if (firstByte == -1) return

            if (firstByte == 0x05) {
                // SOCKS5 protocol
                val nMethods = input.read()
                if (nMethods > 0) {
                    val methods = ByteArray(nMethods)
                    input.read(methods)
                }
                // No auth required
                output.write(byteArrayOf(0x05, 0x00))
                output.flush()

                val ver = input.read()
                val cmd = input.read()
                input.read() // rsv
                val atyp = input.read()
                if (ver != 0x05 || cmd != 0x01) return

                val targetHost = when (atyp) {
                    0x01 -> {
                        val ip = ByteArray(4)
                        input.read(ip)
                        InetAddress.getByAddress(ip).hostAddress ?: return
                    }
                    0x03 -> {
                        val len = input.read()
                        val domainBytes = ByteArray(len)
                        input.read(domainBytes)
                        String(domainBytes)
                    }
                    0x04 -> {
                        val ip6 = ByteArray(16)
                        input.read(ip6)
                        InetAddress.getByAddress(ip6).hostAddress ?: return
                    }
                    else -> return
                }
                val portHi = input.read()
                val portLo = input.read()
                val targetPort = (portHi shl 8) or portLo

                upstreamSocket = openVpnBoundSocket(context, targetHost, targetPort)
                output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                output.flush()

                pipeBiDirectional(input, output, upstreamSocket.getInputStream(), upstreamSocket.getOutputStream())
            } else {
                // HTTP CONNECT or standard HTTP proxy request
                val headerBuilder = StringBuilder()
                headerBuilder.append(firstByte.toChar())
                var prev3 = 0
                var prev2 = 0
                var prev1 = firstByte
                while (headerBuilder.length < 8192) {
                    val b = input.read()
                    if (b == -1) break
                    headerBuilder.append(b.toChar())
                    if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                        break
                    }
                    prev3 = prev2
                    prev2 = prev1
                    prev1 = b
                }

                val headerStr = headerBuilder.toString()
                val firstLine = headerStr.lineSequence().firstOrNull()?.trim().orEmpty()
                if (firstLine.isEmpty()) return

                val parts = firstLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val targetUri = parts[1]

                if (method == "CONNECT") {
                    val hostPort = targetUri.split(":")
                    val host = hostPort[0]
                    val port = hostPort.getOrNull(1)?.toIntOrNull() ?: 443

                    upstreamSocket = openVpnBoundSocket(context, host, port)
                    output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                    output.flush()

                    pipeBiDirectional(input, output, upstreamSocket.getInputStream(), upstreamSocket.getOutputStream())
                } else {
                    // Plain HTTP request (GET, POST, etc.)
                    val hostLine = headerStr.lineSequence()
                        .firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                        ?.substringAfter(":")
                        ?.trim()
                        .orEmpty()
                    if (hostLine.isEmpty()) return

                    val hostParts = hostLine.split(":")
                    val host = hostParts[0]
                    val port = hostParts.getOrNull(1)?.toIntOrNull() ?: 80

                    upstreamSocket = openVpnBoundSocket(context, host, port)
                    val upOut = upstreamSocket.getOutputStream()
                    val headerBytes = headerStr.toByteArray()
                    upOut.write(headerBytes)
                    upOut.flush()
                    totalRelayedBytes.addAndGet(headerBytes.size.toLong())

                    pipeBiDirectional(input, output, upstreamSocket.getInputStream(), upOut)
                }
            }
        } catch (_: Throwable) {
            // Connection closed or failed
        } finally {
            try {
                upstreamSocket?.close()
            } catch (_: Throwable) {}
            try {
                clientSocket.close()
            } catch (_: Throwable) {}
            val current = activeConnectionsCount.decrementAndGet().coerceAtLeast(0)
            _state.value = _state.value.copy(
                activeConnections = current,
                relayedBytes = totalRelayedBytes.get()
            )
        }
    }

    private suspend fun pipeBiDirectional(
        clientIn: InputStream,
        clientOut: OutputStream,
        upstreamIn: InputStream,
        upstreamOut: OutputStream
    ) = kotlinx.coroutines.coroutineScope {
        val job1 = launch(Dispatchers.IO) {
            copyStream(clientIn, upstreamOut)
        }
        val job2 = launch(Dispatchers.IO) {
            copyStream(upstreamIn, clientOut)
        }
        job1.join()
        job2.cancel()
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        try {
            val buffer = ByteArray(16384)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                output.write(buffer, 0, read)
                output.flush()
                totalRelayedBytes.addAndGet(read.toLong())
            }
        } catch (_: Throwable) {
            // Normal stream EOF/reset
        }
    }
}
