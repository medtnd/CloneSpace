package com.clonespace.app

import com.android.apksig.ApkVerifier
import com.clonespace.app.data.cloner.ApkCloneSigner
import com.clonespace.app.data.cloner.ApkMultiCloner
import com.clonespace.app.data.cloner.BinaryXmlManifestRewriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkMultiClonerTest {

    @Test
    fun `resolveNextCloneIndex and parseCloneBaseAndIndex work as expected`() {
        val existing = setOf(
            "com.triumph.rips",
            "com.triumph.rips.cs2",
            "com.triumph.rips.cs3"
        )
        assertEquals(4, ApkMultiCloner.resolveNextCloneIndex("com.triumph.rips", existing))
        assertEquals("com.triumph.rips" to 2, ApkMultiCloner.parseCloneBaseAndIndex("com.triumph.rips.cs2"))
        assertNull(ApkMultiCloner.parseCloneBaseAndIndex("com.triumph.rips"))
        assertTrue(ApkMultiCloner.isRepackagedClonePackage("com.triumph.rips.cs2"))
        assertFalse(ApkMultiCloner.isRepackagedClonePackage("com.triumph.rips"))
    }

    @Test
    fun `binary xml manifest rewriter rewrites utf8 and utf16 manifests cleanly`() {
        for (useUtf8 in listOf(true, false)) {
            val origManifest = buildSyntheticBinaryManifest(useUtf8 = useUtf8)
            val rewritten = BinaryXmlManifestRewriter.rewrite(
                manifestBytes = origManifest,
                oldPackageName = "com.triumph.rips",
                newPackageName = "com.triumph.rips.cs2",
                cloneIndex = 2,
                newAppLabel = "Rips by Triumph #2"
            )

            val rootSize = ByteBuffer.wrap(rewritten).order(ByteOrder.LITTLE_ENDIAN).getInt(4)
            assertEquals("Root chunk size must equal byte length (utf8=$useUtf8)", rewritten.size, rootSize)

            val extractedStrings = extractAllStrings(rewritten)
            assertTrue("New package name missing (utf8=$useUtf8)", extractedStrings.contains("com.triumph.rips.cs2"))
            assertTrue("Expanded activity name missing (utf8=$useUtf8)", extractedStrings.contains("com.triumph.rips.MainActivity"))
            assertTrue("New app label missing (utf8=$useUtf8)", extractedStrings.contains("Rips by Triumph #2"))
            assertTrue(
                "Rewritten provider authorities missing (utf8=$useUtf8)",
                extractedStrings.contains("com.triumph.rips.cs2.androidx-startup;com.shared.fb.cs2")
            )
            assertTrue(
                "Renamed custom permission missing (utf8=$useUtf8)",
                extractedStrings.contains("com.triumph.rips.cs2.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
            )
            assertTrue(
                "Standard Android permission must be preserved (utf8=$useUtf8)",
                extractedStrings.contains("android.permission.ACCESS_FINE_LOCATION")
            )
        }
    }

    @Test
    fun `repackageAndSignApk produces a valid v1 v2 v3 signed apk with proper zip alignment`() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "clonespace_test_${System.currentTimeMillis()}")
        tempDir.mkdirs()
        try {
            val srcApk = File(tempDir, "source.apk")
            val signedApk = File(tempDir, "signed_clone.apk")

            // Create synthetic source APK with manifest, resources.arsc, native .so, and old signature
            val manifestBytes = buildSyntheticBinaryManifest(useUtf8 = true)
            val arscBytes = ByteArray(128) { (it % 251).toByte() }
            val soBytes = ByteArray(2048) { (it % 199).toByte() }

            ZipOutputStream(FileOutputStream(srcApk)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(manifestBytes)
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("META-INF/CERT.RSA"))
                zos.write("OLD_SIGNATURE".toByteArray())
                zos.closeEntry()

                val arscEntry = ZipEntry("resources.arsc").apply {
                    method = ZipEntry.STORED
                    size = arscBytes.size.toLong()
                    compressedSize = arscBytes.size.toLong()
                    crc = CRC32().apply { update(arscBytes) }.value
                }
                zos.putNextEntry(arscEntry)
                zos.write(arscBytes)
                zos.closeEntry()

                val soEntry = ZipEntry("lib/arm64-v8a/libnative.so").apply {
                    method = ZipEntry.STORED
                    size = soBytes.size.toLong()
                    compressedSize = soBytes.size.toLong()
                    crc = CRC32().apply { update(soBytes) }.value
                }
                zos.putNextEntry(soEntry)
                zos.write(soBytes)
                zos.closeEntry()
            }

            val signingMaterial = ApkCloneSigner.generateSigningMaterial("CloneSpace-Test-2")
            ApkMultiCloner.repackageAndSignApk(
                sourceApk = srcApk,
                signedOutputApk = signedApk,
                oldPackageName = "com.triumph.rips",
                newPackageName = "com.triumph.rips.cs2",
                cloneIndex = 2,
                newAppLabel = "Rips by Triumph #2",
                signingMaterial = signingMaterial
            )

            assertTrue(signedApk.exists() && signedApk.length() > 0)

            // Verify using Google's official ApkVerifier (v1, v2, v3 across API 21..36)
            val verification = ApkVerifier.Builder(signedApk)
                .setMinCheckedPlatformVersion(21)
                .setMaxCheckedPlatformVersion(36)
                .build()
                .verify()

            assertTrue("APK signature verification errors: ${verification.errors}", verification.isVerified)
            assertTrue("V1 scheme must verify", verification.isVerifiedUsingV1Scheme)
            assertTrue("V2 scheme must verify", verification.isVerifiedUsingV2Scheme)
            assertTrue("V3 scheme must verify", verification.isVerifiedUsingV3Scheme)

            // Verify old signature was stripped and rewritten manifest is inside
            ZipFile(signedApk).use { zf ->
                assertNull("Old CERT.RSA should be removed", zf.getEntry("META-INF/CERT.RSA"))
                val newManifest = zf.getInputStream(zf.getEntry("AndroidManifest.xml")).use { it.readBytes() }
                val strings = extractAllStrings(newManifest)
                assertTrue(strings.contains("com.triumph.rips.cs2"))
                assertTrue(strings.contains("Rips by Triumph #2"))
                assertEquals(ZipEntry.STORED, zf.getEntry("resources.arsc").method)
                assertEquals(ZipEntry.STORED, zf.getEntry("lib/arm64-v8a/libnative.so").method)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun buildSyntheticBinaryManifest(useUtf8: Boolean): ByteArray {
        // String indices 0..5 match resourceMap IDs for android:* attributes
        val strings = listOf(
            "label", // 0 -> 0x01010001
            "name", // 1 -> 0x01010003
            "authorities", // 2 -> 0x01010018
            "package", // 3
            "manifest", // 4
            "application", // 5
            "activity", // 6
            "provider", // 7
            "permission", // 8
            "uses-permission", // 9
            "com.triumph.rips", // 10
            ".MainActivity", // 11
            "com.triumph.rips.androidx-startup;com.shared.fb", // 12
            "com.triumph.rips.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", // 13
            "android.permission.ACCESS_FINE_LOCATION" // 14
        )
        val resMap = intArrayOf(0x01010001, 0x01010003, 0x01010018)

        val spChunk = buildTestStringPool(strings, useUtf8)
        val rmChunk = buildResMapChunk(resMap)

        val chunks = ByteArrayOutputStream()
        chunks.write(spChunk)
        chunks.write(rmChunk)

        // <manifest package="com.triumph.rips">
        chunks.write(buildStartElem(4, listOf(Triple(3, 10, 0x03))))
        // <permission android:name="com.triumph.rips.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"/>
        chunks.write(buildStartElem(8, listOf(Triple(1, 13, 0x03))))
        // <uses-permission android:name="com.triumph.rips.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"/>
        chunks.write(buildStartElem(9, listOf(Triple(1, 13, 0x03))))
        // <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION"/>
        chunks.write(buildStartElem(9, listOf(Triple(1, 14, 0x03))))
        // <application android:label="@string/0x7f010001"> (TYPE_REFERENCE = 0x01)
        chunks.write(buildStartElem(5, listOf(Triple(0, 0x7f010001, 0x01))))
        // <activity android:name=".MainActivity"/>
        chunks.write(buildStartElem(6, listOf(Triple(1, 11, 0x03))))
        // <provider android:authorities="com.triumph.rips.androidx-startup;com.shared.fb"/>
        chunks.write(buildStartElem(7, listOf(Triple(2, 12, 0x03))))

        val body = chunks.toByteArray()
        val total = 8 + body.size
        val out = ByteArray(total)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(0x0003) // RES_XML_TYPE
        bb.putShort(8)
        bb.putInt(total)
        bb.put(body)
        return out
    }

    private fun buildTestStringPool(strings: List<String>, useUtf8: Boolean): ByteArray {
        val offsets = IntArray(strings.size)
        val strOut = ByteArrayOutputStream()
        for (i in strings.indices) {
            offsets[i] = strOut.size()
            val s = strings[i]
            if (useUtf8) {
                val bytes = s.toByteArray(StandardCharsets.UTF_8)
                strOut.write(s.length)
                strOut.write(bytes.size)
                strOut.write(bytes)
                strOut.write(0)
            } else {
                val bytes = s.toByteArray(StandardCharsets.UTF_16LE)
                strOut.write(s.length and 0xFF)
                strOut.write((s.length shr 8) and 0xFF)
                strOut.write(bytes)
                strOut.write(0)
                strOut.write(0)
            }
        }
        while (strOut.size() % 4 != 0) strOut.write(0)
        val data = strOut.toByteArray()
        val stringsStart = 28 + strings.size * 4
        val total = stringsStart + data.size
        val out = ByteArray(total)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(0x0001)
        bb.putShort(28)
        bb.putInt(total)
        bb.putInt(strings.size)
        bb.putInt(0)
        bb.putInt(if (useUtf8) 0x00000101 else 0x00000001) // UTF8_FLAG + SORTED_FLAG
        bb.putInt(stringsStart)
        bb.putInt(0)
        offsets.forEach { bb.putInt(it) }
        bb.put(data)
        return out
    }

    private fun buildResMapChunk(ids: IntArray): ByteArray {
        val total = 8 + ids.size * 4
        val out = ByteArray(total)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(0x0180)
        bb.putShort(8)
        bb.putInt(total)
        ids.forEach { bb.putInt(it) }
        return out
    }

    private fun buildStartElem(elemNameIdx: Int, attrs: List<Triple<Int, Int, Int>>): ByteArray {
        val size = 16 + 20 + attrs.size * 20
        val out = ByteArray(size)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(0x0102) // RES_XML_START_ELEMENT_TYPE
        bb.putShort(16)
        bb.putInt(size)
        bb.putInt(1) // lineNumber
        bb.putInt(-1) // comment
        bb.putInt(-1) // ns
        bb.putInt(elemNameIdx)
        bb.putShort(20) // attrStart
        bb.putShort(20) // attrSize
        bb.putShort(attrs.size.toShort())
        bb.putShort(0) // idIndex
        bb.putShort(0) // classIndex
        bb.putShort(0) // styleIndex
        for ((nameIdx, dataVal, dataType) in attrs) {
            bb.putInt(-1) // ns
            bb.putInt(nameIdx)
            bb.putInt(if (dataType == 0x03) dataVal else -1) // rawValue
            bb.putShort(8) // typedValue.size
            bb.put(0) // res0
            bb.put(dataType.toByte())
            bb.putInt(dataVal)
        }
        return out
    }

    private fun extractAllStrings(axml: ByteArray): List<String> {
        val bb = ByteBuffer.wrap(axml).order(ByteOrder.LITTLE_ENDIAN)
        val spOffset = 8
        val headerSize = bb.getShort(spOffset + 2).toInt() and 0xFFFF
        val count = bb.getInt(spOffset + 8)
        val flags = bb.getInt(spOffset + 16)
        val stringsStart = bb.getInt(spOffset + 20)
        val isUtf8 = (flags and 0x100) != 0
        val result = ArrayList<String>(count)
        for (i in 0 until count) {
            var pos = spOffset + stringsStart + bb.getInt(spOffset + headerSize + i * 4)
            if (isUtf8) {
                if ((axml[pos++].toInt() and 0x80) != 0) pos++
                var len = axml[pos++].toInt() and 0xFF
                if ((len and 0x80) != 0) len = ((len and 0x7F) shl 8) or (axml[pos++].toInt() and 0xFF)
                result.add(String(axml, pos, len, StandardCharsets.UTF_8))
            } else {
                var len = bb.getShort(pos).toInt() and 0xFFFF
                pos += 2
                if ((len and 0x8000) != 0) {
                    len = ((len and 0x7FFF) shl 16) or (bb.getShort(pos).toInt() and 0xFFFF)
                    pos += 2
                }
                result.add(String(axml, pos, len * 2, StandardCharsets.UTF_16LE))
            }
        }
        return result
    }
}
