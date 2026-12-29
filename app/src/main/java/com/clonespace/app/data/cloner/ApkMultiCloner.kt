package com.clonespace.app.data.cloner

import android.content.Context
import com.clonespace.app.data.repository.AppRepositoryImpl
import com.clonespace.app.data.shizuku.ShellCommander
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Repackages an installed app (single APK or Play Store Split APKs / App Bundle) with a unique
 * package suffix (`.cs2`, `.cs3`, ...) and distinct APK signature, then installs it exclusively
 * into the target Android user (e.g., Samsung Dual Messenger UID 95) via Shizuku `pm install-create`.
 */
object ApkMultiCloner {

    private val CLONE_SUFFIX_REGEX = Regex("""^(.*)\.cs(\d+)$""")

    fun parseCloneBaseAndIndex(packageName: String): Pair<String, Int>? {
        val match = CLONE_SUFFIX_REGEX.matchEntire(packageName) ?: return null
        val base = match.groupValues[1]
        val idx = match.groupValues[2].toIntOrNull() ?: return null
        return base to idx
    }

    fun isRepackagedClonePackage(packageName: String): Boolean {
        return CLONE_SUFFIX_REGEX.matches(packageName)
    }

    fun resolveNextCloneIndex(
        sourcePackageName: String,
        existingPackages: Set<String>
    ): Int {
        var idx = 2
        while (existingPackages.contains("$sourcePackageName.cs$idx")) {
            idx++
        }
        return idx
    }

    /**
     * Repackages a single APK (base or split), rewriting its binary `AndroidManifest.xml`,
     * stripping old `META-INF/` signature files, aligning `STORED` entries (16KB for `.so`,
     * 4 bytes for `resources.arsc` and other `STORED` files), and signing it with APK v1/v2/v3.
     */
    fun repackageAndSignApk(
        sourceApk: File,
        signedOutputApk: File,
        oldPackageName: String,
        newPackageName: String,
        cloneIndex: Int,
        newAppLabel: String?,
        signingMaterial: ApkCloneSigner.CloneSigningMaterial
    ) {
        val unsignedAlignedApk = File(signedOutputApk.parentFile, "${signedOutputApk.name}.unsigned.apk")
        try {
            repackageAndAlignUnsigned(
                sourceApk = sourceApk,
                outputApk = unsignedAlignedApk,
                oldPackageName = oldPackageName,
                newPackageName = newPackageName,
                cloneIndex = cloneIndex,
                newAppLabel = newAppLabel
            )
            ApkCloneSigner.signApk(
                inputApk = unsignedAlignedApk,
                outputApk = signedOutputApk,
                signingMaterial = signingMaterial
            )
        } finally {
            unsignedAlignedApk.delete()
        }
    }

    internal fun repackageAndAlignUnsigned(
        sourceApk: File,
        outputApk: File,
        oldPackageName: String,
        newPackageName: String,
        cloneIndex: Int,
        newAppLabel: String?
    ) {
        outputApk.parentFile?.mkdirs()
        ZipFile(sourceApk).use { zipIn ->
            FileOutputStream(outputApk).use { fos ->
                val countingOut = CountingOutputStream(BufferedOutputStream(fos, 65536))
                ZipOutputStream(countingOut).use { zos ->
                    val entries = zipIn.entries()
                    while (entries.hasMoreElements()) {
                        val inEntry = entries.nextElement()
                        val name = inEntry.name
                        if (isSignatureEntry(name)) continue

                        val rawBytes = if (name == "AndroidManifest.xml") {
                            val origManifest = zipIn.getInputStream(inEntry).use { it.readBytes() }
                            BinaryXmlManifestRewriter.rewrite(
                                manifestBytes = origManifest,
                                oldPackageName = oldPackageName,
                                newPackageName = newPackageName,
                                cloneIndex = cloneIndex,
                                newAppLabel = newAppLabel
                            )
                        } else {
                            null
                        }

                        val mustBeStored = name == "resources.arsc" ||
                            (inEntry.method == ZipEntry.STORED && name != "AndroidManifest.xml")

                        val outEntry = ZipEntry(name)
                        if (inEntry.time > 0) {
                            outEntry.time = inEntry.time
                        }

                        if (mustBeStored) {
                            val data = rawBytes ?: zipIn.getInputStream(inEntry).use { it.readBytes() }
                            val crc = CRC32().apply { update(data) }.value
                            outEntry.method = ZipEntry.STORED
                            outEntry.size = data.size.toLong()
                            outEntry.compressedSize = data.size.toLong()
                            outEntry.crc = crc

                            // Flush counting stream so bytesWritten reflects the exact start of this local file header
                            zos.flush()
                            val align = if (name.endsWith(".so", ignoreCase = true)) 16384 else 4
                            val nameByteLen = name.toByteArray(StandardCharsets.UTF_8).size
                            val dataOffsetWithoutExtra = countingOut.bytesWritten + 30L + nameByteLen
                            val rem = (dataOffsetWithoutExtra % align).toInt()
                            val pad = if (rem == 0) 0 else (align - rem)
                            if (pad > 0) {
                                outEntry.extra = ByteArray(pad)
                            }

                            zos.putNextEntry(outEntry)
                            zos.write(data)
                            zos.closeEntry()
                        } else {
                            outEntry.method = ZipEntry.DEFLATED
                            zos.putNextEntry(outEntry)
                            if (rawBytes != null) {
                                zos.write(rawBytes)
                            } else {
                                zipIn.getInputStream(inEntry).use { input ->
                                    input.copyTo(zos, bufferSize = 32768)
                                }
                            }
                            zos.closeEntry()
                        }
                    }
                }
            }
        }
    }

    /**
     * Creates [count] independent repackaged clones of [sourcePackageName] and installs each one
     * exclusively into [targetUserId] (e.g., Samsung Dual Messenger UID 95), automatically granting
     * Location, Notification, and system support permissions when [isDualMessenger] is true.
     */
    suspend fun createMultipleClones(
        context: Context,
        targetUserId: Int,
        sourcePackageName: String,
        sourceAppLabel: String,
        count: Int,
        isDualMessenger: Boolean,
        onProgress: (current: Int, total: Int, status: String) -> Unit
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            require(targetUserId != 0) { "Sécurité : Le multi-clonage cible uniquement un espace secondaire ou Double messagerie." }
            require(count in 1..10) { "Le nombre de copies doit être compris entre 1 et 10." }

            val appInfo = context.packageManager.getApplicationInfo(sourcePackageName, 0)
            val baseApk = File(appInfo.sourceDir)
            require(baseApk.exists() && baseApk.canRead()) {
                "APK source introuvable ou illisible pour $sourcePackageName."
            }
            val splitApks = appInfo.splitSourceDirs
                ?.map { File(it) }
                ?.filter { it.exists() && it.canRead() }
                .orEmpty()
            val allSourceApks = listOf(baseApk) + splitApks

            // Query existing packages on both target user and User 0 so suffixes never collide
            val existingOut = ShellCommander.execute(
                "pm list packages --user $targetUserId 2>/dev/null ; pm list packages --user 0 2>/dev/null"
            ).getOrNull().orEmpty()
            val existingPackages = existingOut.lineSequence()
                .map { it.trim().removePrefix("package:").trim() }
                .filter { it.isNotEmpty() }
                .toMutableSet()

            // Stage in externalCacheDir so Shizuku shell (UID 2000) can read the signed APKs cleanly
            val stagingRoot = File(
                context.externalCacheDir ?: context.cacheDir,
                "clonespace_multiclone_${System.currentTimeMillis()}"
            )
            stagingRoot.mkdirs()

            val createdPackages = mutableListOf<String>()
            val tmpShellDir = "/data/local/tmp/cs_mc_${System.currentTimeMillis()}"

            try {
                // Ensure target user is started (and Dual Messenger support services provisioned once)
                val prepCmd = StringBuilder("am start-user -w $targetUserId >/dev/null 2>&1 || true ; mkdir -p $tmpShellDir")
                if (isDualMessenger) {
                    prepCmd.append(" ; ").append(AppRepositoryImpl.buildDualMessengerProvisioningScript(targetUserId))
                }
                ShellCommander.execute(prepCmd.toString())

                for (step in 1..count) {
                    val cloneIndex = resolveNextCloneIndex(sourcePackageName, existingPackages)
                    val newPkg = "$sourcePackageName.cs$cloneIndex"
                    val newLabel = "$sourceAppLabel #$cloneIndex"

                    onProgress(step, count, "Recompilation & signature de $newLabel ($newPkg)...")

                    val signingMaterial = ApkCloneSigner.generateSigningMaterial("CloneSpace-$cloneIndex")
                    val cloneStageDir = File(stagingRoot, "clone_$cloneIndex").apply { mkdirs() }
                    val signedApks = ArrayList<File>(allSourceApks.size)

                    for ((apkIdx, srcApk) in allSourceApks.withIndex()) {
                        val isBase = apkIdx == 0
                        val outName = if (isBase) "base.apk" else "split_$apkIdx.apk"
                        val signedFile = File(cloneStageDir, outName)
                        repackageAndSignApk(
                            sourceApk = srcApk,
                            signedOutputApk = signedFile,
                            oldPackageName = sourcePackageName,
                            newPackageName = newPkg,
                            cloneIndex = cloneIndex,
                            newAppLabel = if (isBase) newLabel else null,
                            signingMaterial = signingMaterial
                        )
                        signedFile.setReadable(true, false)
                        signedApks.add(signedFile)
                    }

                    onProgress(step, count, "Installation de $newLabel dans UID $targetUserId...")

                    // Install via `pm install-create --user $targetUserId` (supports both single APK and Split APKs)
                    val totalSize = signedApks.sumOf { it.length() }
                    val installScript = StringBuilder()
                    installScript.append("SESSION_OUT=\$(pm install-create --user $targetUserId -r -S $totalSize 2>&1) ; ")
                    installScript.append("SID=\$(echo \"\$SESSION_OUT\" | sed -n 's/.*\\[\\([0-9][0-9]*\\)\\].*/\\1/p') ; ")
                    installScript.append("if [ -z \"\$SID\" ]; then echo \"CREATE_FAIL:\$SESSION_OUT\" >&2 ; exit 1 ; fi ; ")

                    for ((idx, apkFile) in signedApks.withIndex()) {
                        val safeSrcPath = apkFile.absolutePath.replace("\"", "\\\"")
                        val tmpCopy = "$tmpShellDir/c${cloneIndex}_$idx.apk"
                        val size = apkFile.length()
                        installScript.append(
                            "cp \"$safeSrcPath\" \"$tmpCopy\" && " +
                                "pm install-write -S $size \"\$SID\" \"apk_$idx.apk\" \"$tmpCopy\" >/dev/null || " +
                                "(pm install-abandon \"\$SID\" >/dev/null 2>&1 ; rm -f \"$tmpCopy\" ; exit 1) ; " +
                                "rm -f \"$tmpCopy\" ; "
                        )
                    }
                    installScript.append("pm install-commit \"\$SID\"")

                    val installResult = ShellCommander.execute(installScript.toString())
                    if (installResult.isFailure) {
                        val err = installResult.exceptionOrNull()?.message ?: "Erreur d'installation APK"
                        throw IllegalStateException("Échec installation de $newLabel : $err")
                    }

                    // Clean up this clone's staging files immediately to keep storage light
                    cloneStageDir.deleteRecursively()
                    existingPackages.add(newPkg)
                    createdPackages.add(newPkg)

                    // Automatically grant Location, Notifications & AppOps for the newly installed clone
                    onProgress(step, count, "Activation des autorisations pour $newLabel...")
                    val perms = resolveSourceRuntimePermissions(context, sourcePackageName)
                    val grantScript = AppRepositoryImpl.buildPermissionGrantScript(targetUserId, newPkg, perms)
                    ShellCommander.execute(grantScript)
                }
            } finally {
                stagingRoot.deleteRecursively()
                ShellCommander.execute("rm -rf $tmpShellDir >/dev/null 2>&1 || true")
            }

            createdPackages
        }
    }

    private fun resolveSourceRuntimePermissions(context: Context, sourcePackageName: String): List<String> {
        val requested = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager
                .getPackageInfo(sourcePackageName, android.content.pm.PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                ?.toSet()
        }.getOrNull().orEmpty()
        val matched = AppRepositoryImpl.GRANTABLE_RUNTIME_PERMISSIONS.filter { it in requested }
        return if (matched.isNotEmpty()) matched else listOf(
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.POST_NOTIFICATIONS"
        )
    }

    private fun isSignatureEntry(entryName: String): Boolean {
        if (!entryName.startsWith("META-INF/")) return false
        val upper = entryName.uppercase()
        return upper == "META-INF/MANIFEST.MF" ||
            upper.endsWith(".SF") ||
            upper.endsWith(".RSA") ||
            upper.endsWith(".DSA") ||
            upper.endsWith(".EC") ||
            upper.endsWith(".MF")
    }

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len
        }
    }
}
