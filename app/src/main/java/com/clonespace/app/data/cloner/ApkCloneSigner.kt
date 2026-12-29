package com.clonespace.app.data.cloner

import com.android.apksig.ApkSigner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * Generates a fresh per-clone RSA-2048 signing identity + RFC 5280 self-signed X.509 v3 certificate
 * and signs repackaged APKs using Google's official `apksig` library (APK Signature Scheme v1 + v2 + v3).
 *
 * Each clone receives its own unique signing key, ensuring clean installation on Android 7-16
 * and distinct hardware-derived Widevine MediaDrm IDs per clone.
 */
object ApkCloneSigner {

    data class CloneSigningMaterial(
        val privateKey: PrivateKey,
        val certificate: X509Certificate
    )

    private val secureRandom = SecureRandom()

    // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption)
    private val OID_SHA256_WITH_RSA = byteArrayOf(
        0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B
    )

    // OID 2.5.4.3 (commonName / CN)
    private val OID_COMMON_NAME = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    // DER NULL
    private val DER_NULL = byteArrayOf(0x05, 0x00)

    fun generateSigningMaterial(commonName: String = "CloneSpace"): CloneSigningMaterial {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, secureRandom)
        val keyPair: KeyPair = kpg.generateKeyPair()
        val cert = buildSelfSignedX509Certificate(keyPair, commonName)
        return CloneSigningMaterial(
            privateKey = keyPair.private,
            certificate = cert
        )
    }

    fun signApk(
        inputApk: File,
        outputApk: File,
        signingMaterial: CloneSigningMaterial
    ) {
        @Suppress("DEPRECATION")
        val signerConfig = ApkSigner.SignerConfig.Builder(
            "CLONESPACE",
            signingMaterial.privateKey,
            listOf(signingMaterial.certificate)
        ).build()

        val signer = ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(inputApk)
            .setOutputApk(outputApk)
            .setMinSdkVersion(21)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setV4SigningEnabled(false)
            .build()

        signer.sign()
    }

    private fun buildSelfSignedX509Certificate(
        keyPair: KeyPair,
        commonName: String
    ): X509Certificate {
        val algId = derSequence(OID_SHA256_WITH_RSA, DER_NULL)
        val version = derExplicitTag(0, derInteger(BigInteger.valueOf(2))) // X.509 v3
        val serialBytes = ByteArray(8).also { secureRandom.nextBytes(it) }
        val serial = derInteger(BigInteger(1, serialBytes).add(BigInteger.ONE))

        val cnValue = derUtf8String(commonName.take(64).ifBlank { "CloneSpace" })
        val name = derSequence(derSet(derSequence(OID_COMMON_NAME, cnValue)))

        // Valid 2024-01-01 to 2055-01-01
        val notBefore = derUtcTime("240101000000Z")
        val notAfter = derGeneralizedTime("20550101000000Z")
        val validity = derSequence(notBefore, notAfter)

        val spki = keyPair.public.encoded

        val tbsCert = derSequence(
            version,
            serial,
            algId,
            name,
            validity,
            name,
            spki
        )

        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(keyPair.private)
        sig.update(tbsCert)
        val sigBytes = sig.sign()

        val certDer = derSequence(
            tbsCert,
            algId,
            derBitString(sigBytes)
        )

        val cf = CertificateFactory.getInstance("X.509")
        return cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
    }

    private fun derEncodeLength(out: ByteArrayOutputStream, length: Int) {
        when {
            length < 0x80 -> out.write(length)
            length < 0x100 -> {
                out.write(0x81)
                out.write(length)
            }
            length < 0x10000 -> {
                out.write(0x82)
                out.write((length shr 8) and 0xFF)
                out.write(length and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((length shr 16) and 0xFF)
                out.write((length shr 8) and 0xFF)
                out.write(length and 0xFF)
            }
        }
    }

    private fun derWrap(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        derEncodeLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun derSequence(vararg elements: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (el in elements) body.write(el)
        return derWrap(0x30, body.toByteArray())
    }

    private fun derSet(vararg elements: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (el in elements) body.write(el)
        return derWrap(0x31, body.toByteArray())
    }

    private fun derExplicitTag(tagNum: Int, inner: ByteArray): ByteArray {
        return derWrap(0xA0 or tagNum, inner)
    }

    private fun derInteger(value: BigInteger): ByteArray {
        return derWrap(0x02, value.toByteArray())
    }

    private fun derBitString(bytes: ByteArray): ByteArray {
        val content = ByteArray(bytes.size + 1)
        content[0] = 0 // 0 unused bits
        System.arraycopy(bytes, 0, content, 1, bytes.size)
        return derWrap(0x03, content)
    }

    private fun derUtf8String(text: String): ByteArray {
        return derWrap(0x0C, text.toByteArray(StandardCharsets.UTF_8))
    }

    private fun derUtcTime(utc: String): ByteArray {
        return derWrap(0x17, utc.toByteArray(StandardCharsets.US_ASCII))
    }

    private fun derGeneralizedTime(gen: String): ByteArray {
        return derWrap(0x18, gen.toByteArray(StandardCharsets.US_ASCII))
    }
}
