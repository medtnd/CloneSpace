package com.clonespace.app.data.cloner

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Spec-compliant Android Binary XML (AXML) rewriter for repackaging an APK with a new package name
 * so multiple independent copies of the same app can coexist inside the same Android user (e.g., Samsung Dual Messenger UID 95).
 *
 * Key guarantees:
 * - Appends new strings at the END of the string pool (clearing SORTED_FLAG) so all existing string indices,
 *   RES_XML_RESOURCE_MAP entries, and style spans remain 100% intact.
 * - Expands relative component names (`.MainActivity` -> `oldPkg.MainActivity`) so DEX classes still load.
 * - Rewrites `<manifest package>`, `<provider android:authorities>`, custom `<permission>` / `<uses-permission>`,
 *   and optionally `<application android:label>` (converting @string references to direct TYPE_STRING).
 */
object BinaryXmlManifestRewriter {

    private const val RES_STRING_POOL_TYPE = 0x0001
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180

    private const val SORTED_FLAG = 0x00000001
    private const val UTF8_FLAG = 0x00000100

    private const val TYPE_STRING = 0x03

    private const val ATTR_LABEL_RES_ID = 0x01010001
    private const val ATTR_NAME_RES_ID = 0x01010003
    private const val ATTR_PERMISSION_RES_ID = 0x01010006
    private const val ATTR_READ_PERMISSION_RES_ID = 0x01010007
    private const val ATTR_WRITE_PERMISSION_RES_ID = 0x01010008
    private const val ATTR_AUTHORITIES_RES_ID = 0x01010018
    private const val ATTR_TARGET_ACTIVITY_RES_ID = 0x01010202
    private const val ATTR_BACKUP_AGENT_RES_ID = 0x0101027F
    private const val ATTR_APP_COMPONENT_FACTORY_RES_ID = 0x0101057A

    private val COMPONENT_ELEMENTS = setOf(
        "application",
        "activity",
        "activity-alias",
        "service",
        "receiver",
        "provider",
        "instrumentation"
    )

    private val STANDARD_PERMISSION_PREFIXES = listOf(
        "android.permission.",
        "com.android.",
        "com.google.android.",
        "com.samsung.android.",
        "com.sec.android."
    )

    fun rewrite(
        manifestBytes: ByteArray,
        oldPackageName: String,
        newPackageName: String,
        cloneIndex: Int,
        newAppLabel: String? = null
    ): ByteArray {
        require(manifestBytes.size >= 8) { "Invalid binary AndroidManifest.xml (too small)" }
        val buf = ByteBuffer.wrap(manifestBytes).order(ByteOrder.LITTLE_ENDIAN)

        val rootType = buf.getShort(0).toInt() and 0xFFFF
        val rootHeaderSize = buf.getShort(2).toInt() and 0xFFFF
        require(rootType == RES_XML_TYPE) { "Expected RES_XML_TYPE (0x0003), got 0x${rootType.toString(16)}" }

        // Locate StringPool chunk and optional ResourceMap chunk
        var stringPoolOffset = -1
        var stringPoolSize = 0
        var resourceMapIds = IntArray(0)

        var pos = rootHeaderSize
        while (pos + 8 <= manifestBytes.size) {
            val chunkType = buf.getShort(pos).toInt() and 0xFFFF
            val chunkSize = buf.getInt(pos + 4)
            if (chunkSize < 8 || pos + chunkSize > manifestBytes.size) break
            when (chunkType) {
                RES_STRING_POOL_TYPE -> {
                    if (stringPoolOffset == -1) {
                        stringPoolOffset = pos
                        stringPoolSize = chunkSize
                    }
                }
                RES_XML_RESOURCE_MAP_TYPE -> {
                    val headerSize = buf.getShort(pos + 2).toInt() and 0xFFFF
                    val count = (chunkSize - headerSize) / 4
                    resourceMapIds = IntArray(count) { idx ->
                        buf.getInt(pos + headerSize + idx * 4)
                    }
                }
            }
            pos += chunkSize
        }
        require(stringPoolOffset != -1) { "StringPool chunk not found in AndroidManifest.xml" }

        // Parse StringPool
        val spHeaderSize = buf.getShort(stringPoolOffset + 2).toInt() and 0xFFFF
        val spStringCount = buf.getInt(stringPoolOffset + 8)
        val spStyleCount = buf.getInt(stringPoolOffset + 12)
        val spFlags = buf.getInt(stringPoolOffset + 16)
        val spStringsStart = buf.getInt(stringPoolOffset + 20)
        val spStylesStart = buf.getInt(stringPoolOffset + 24)
        val isUtf8 = (spFlags and UTF8_FLAG) != 0

        val strings = ArrayList<String>(spStringCount + 32)
        for (i in 0 until spStringCount) {
            val relOff = buf.getInt(stringPoolOffset + spHeaderSize + i * 4)
            val absOff = stringPoolOffset + spStringsStart + relOff
            strings.add(if (isUtf8) readUtf8String(manifestBytes, absOff) else readUtf16String(manifestBytes, absOff))
        }

        val styleOffsets = IntArray(spStyleCount) { i ->
            buf.getInt(stringPoolOffset + spHeaderSize + spStringCount * 4 + i * 4)
        }
        val styleDataBytes = if (spStyleCount > 0 && spStylesStart > 0 && spStylesStart < stringPoolSize) {
            manifestBytes.copyOfRange(stringPoolOffset + spStylesStart, stringPoolOffset + stringPoolSize)
        } else {
            ByteArray(0)
        }

        // Track appended strings so identical rewritten strings share one new pool index
        val appendedIndexMap = HashMap<String, Int>()
        fun getOrAppendString(value: String): Int {
            appendedIndexMap[value]?.let { return it }
            val newIndex = strings.size
            strings.add(value)
            appendedIndexMap[value] = newIndex
            return newIndex
        }

        // Make a mutable copy of the remainder of the XML after the StringPool chunk
        val afterStringPoolStart = stringPoolOffset + stringPoolSize
        val tailBytes = manifestBytes.copyOfRange(afterStringPoolStart, manifestBytes.size)
        val tailBuf = ByteBuffer.wrap(tailBytes).order(ByteOrder.LITTLE_ENDIAN)

        fun resIdOf(nameIdx: Int): Int {
            return if (nameIdx in resourceMapIds.indices) resourceMapIds[nameIdx] else 0
        }

        fun stringOf(idx: Int): String? {
            return if (idx in strings.indices) strings[idx] else null
        }

        fun readAttrStringValue(attrOffset: Int): String? {
            val rawIdx = tailBuf.getInt(attrOffset + 8)
            val dataType = tailBytes[attrOffset + 15].toInt() and 0xFF
            val data = tailBuf.getInt(attrOffset + 16)
            return when {
                rawIdx >= 0 -> stringOf(rawIdx)
                dataType == TYPE_STRING && data >= 0 -> stringOf(data)
                else -> null
            }
        }

        fun writeAttrStringValue(attrOffset: Int, newValue: String) {
            val newIdx = getOrAppendString(newValue)
            tailBuf.putInt(attrOffset + 8, newIdx) // rawValue
            tailBuf.putShort(attrOffset + 12, 8) // typedValue.size
            tailBytes[attrOffset + 14] = 0 // typedValue.res0
            tailBytes[attrOffset + 15] = TYPE_STRING.toByte() // typedValue.dataType
            tailBuf.putInt(attrOffset + 16, newIdx) // typedValue.data
        }

        // PASS 1: Collect custom <permission> definitions to rename consistently across the manifest
        val renamedPermissions = HashMap<String, String>()
        var scanPos = 0
        while (scanPos + 8 <= tailBytes.size) {
            val cType = tailBuf.getShort(scanPos).toInt() and 0xFFFF
            val cHeaderSize = tailBuf.getShort(scanPos + 2).toInt() and 0xFFFF
            val cSize = tailBuf.getInt(scanPos + 4)
            if (cSize < 8 || scanPos + cSize > tailBytes.size) break
            if (cType == RES_XML_START_ELEMENT_TYPE && scanPos + cHeaderSize + 20 <= tailBytes.size) {
                val extStart = scanPos + cHeaderSize
                val elemName = stringOf(tailBuf.getInt(extStart + 4))
                if (elemName == "permission") {
                    val attrStart = tailBuf.getShort(extStart + 8).toInt() and 0xFFFF
                    val attrSize = tailBuf.getShort(extStart + 10).toInt() and 0xFFFF
                    val attrCount = tailBuf.getShort(extStart + 12).toInt() and 0xFFFF
                    for (i in 0 until attrCount) {
                        val aOff = extStart + attrStart + i * attrSize
                        val aNameIdx = tailBuf.getInt(aOff + 4)
                        val aName = stringOf(aNameIdx)
                        val aResId = resIdOf(aNameIdx)
                        if (aResId == ATTR_NAME_RES_ID || aName == "name") {
                            val permName = readAttrStringValue(aOff)
                            if (!permName.isNullOrBlank()) {
                                val renamed = rewritePermissionName(permName, oldPackageName, newPackageName, cloneIndex, isDefinition = true)
                                if (renamed != permName) {
                                    renamedPermissions[permName] = renamed
                                }
                            }
                        }
                    }
                }
            }
            scanPos += cSize
        }

        // PASS 2: Rewrite manifest package, component names, label, authorities, and custom permissions
        var walkPos = 0
        while (walkPos + 8 <= tailBytes.size) {
            val cType = tailBuf.getShort(walkPos).toInt() and 0xFFFF
            val cHeaderSize = tailBuf.getShort(walkPos + 2).toInt() and 0xFFFF
            val cSize = tailBuf.getInt(walkPos + 4)
            if (cSize < 8 || walkPos + cSize > tailBytes.size) break

            if (cType == RES_XML_START_ELEMENT_TYPE && walkPos + cHeaderSize + 20 <= tailBytes.size) {
                val extStart = walkPos + cHeaderSize
                val elemName = stringOf(tailBuf.getInt(extStart + 4))
                val attrStart = tailBuf.getShort(extStart + 8).toInt() and 0xFFFF
                val attrSize = tailBuf.getShort(extStart + 10).toInt() and 0xFFFF
                val attrCount = tailBuf.getShort(extStart + 12).toInt() and 0xFFFF

                for (i in 0 until attrCount) {
                    val aOff = extStart + attrStart + i * attrSize
                    val aNameIdx = tailBuf.getInt(aOff + 4)
                    val aName = stringOf(aNameIdx)
                    val aResId = resIdOf(aNameIdx)

                    when {
                        // 1. <manifest package="...">
                        elemName == "manifest" && aName == "package" -> {
                            val cur = readAttrStringValue(aOff)
                            if (cur == oldPackageName || !cur.isNullOrBlank()) {
                                writeAttrStringValue(aOff, newPackageName)
                            }
                        }

                        // 2. <application android:label="...">
                        elemName == "application" && !newAppLabel.isNullOrBlank() &&
                            (aResId == ATTR_LABEL_RES_ID || aName == "label") -> {
                            writeAttrStringValue(aOff, newAppLabel)
                        }

                        // 3. Relative component class names on application / activity / service / receiver / provider
                        elemName in COMPONENT_ELEMENTS && (
                            aResId == ATTR_NAME_RES_ID || aName == "name" ||
                                aResId == ATTR_TARGET_ACTIVITY_RES_ID || aName == "targetActivity" ||
                                aResId == ATTR_APP_COMPONENT_FACTORY_RES_ID || aName == "appComponentFactory" ||
                                aResId == ATTR_BACKUP_AGENT_RES_ID || aName == "backupAgent"
                            ) -> {
                            val cur = readAttrStringValue(aOff)
                            if (!cur.isNullOrBlank()) {
                                val expanded = expandRelativeClassName(cur, oldPackageName)
                                if (expanded != cur) {
                                    writeAttrStringValue(aOff, expanded)
                                }
                            }
                        }

                        // 4. <provider android:authorities="...">
                        elemName == "provider" && (aResId == ATTR_AUTHORITIES_RES_ID || aName == "authorities") -> {
                            val cur = readAttrStringValue(aOff)
                            if (!cur.isNullOrBlank()) {
                                val rewritten = rewriteAuthorities(cur, oldPackageName, newPackageName, cloneIndex)
                                if (rewritten != cur) {
                                    writeAttrStringValue(aOff, rewritten)
                                }
                            }
                        }

                        // 5. <permission android:name="...">
                        elemName == "permission" && (aResId == ATTR_NAME_RES_ID || aName == "name") -> {
                            val cur = readAttrStringValue(aOff)
                            if (!cur.isNullOrBlank()) {
                                val rewritten = renamedPermissions[cur]
                                    ?: rewritePermissionName(cur, oldPackageName, newPackageName, cloneIndex, isDefinition = true)
                                if (rewritten != cur) {
                                    writeAttrStringValue(aOff, rewritten)
                                }
                            }
                        }

                        // 6. <uses-permission android:name="..."> or component permission attributes
                        (elemName == "uses-permission" && (aResId == ATTR_NAME_RES_ID || aName == "name")) ||
                            aResId == ATTR_PERMISSION_RES_ID || aName == "permission" ||
                            aResId == ATTR_READ_PERMISSION_RES_ID || aName == "readPermission" ||
                            aResId == ATTR_WRITE_PERMISSION_RES_ID || aName == "writePermission" -> {
                            val cur = readAttrStringValue(aOff)
                            if (!cur.isNullOrBlank()) {
                                val rewritten = renamedPermissions[cur]
                                    ?: rewritePermissionName(cur, oldPackageName, newPackageName, cloneIndex, isDefinition = false)
                                if (rewritten != cur) {
                                    writeAttrStringValue(aOff, rewritten)
                                }
                            }
                        }
                    }
                }
            }
            walkPos += cSize
        }

        // Rebuild StringPool chunk with appended strings (clearing SORTED_FLAG so Android does linear lookup)
        val newStringPoolBytes = buildStringPoolChunk(
            strings = strings,
            isUtf8 = isUtf8,
            originalFlags = spFlags and SORTED_FLAG.inv(),
            styleOffsets = styleOffsets,
            styleDataBytes = styleDataBytes
        )

        val prefixBytes = manifestBytes.copyOfRange(0, stringPoolOffset)
        val totalSize = prefixBytes.size + newStringPoolBytes.size + tailBytes.size
        val out = ByteArray(totalSize)
        System.arraycopy(prefixBytes, 0, out, 0, prefixBytes.size)
        System.arraycopy(newStringPoolBytes, 0, out, prefixBytes.size, newStringPoolBytes.size)
        System.arraycopy(tailBytes, 0, out, prefixBytes.size + newStringPoolBytes.size, tailBytes.size)

        // Update root RES_XML_TYPE total size header
        ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).putInt(4, totalSize)
        return out
    }

    internal fun expandRelativeClassName(className: String, oldPackageName: String): String {
        return when {
            className.startsWith(".") -> "$oldPackageName$className"
            !className.contains(".") -> "$oldPackageName.$className"
            else -> className
        }
    }

    internal fun rewriteAuthorities(
        authorities: String,
        oldPackageName: String,
        newPackageName: String,
        cloneIndex: Int
    ): String {
        return authorities.split(";").joinToString(";") { raw ->
            val trimmed = raw.trim()
            when {
                trimmed.isEmpty() -> trimmed
                trimmed.contains(oldPackageName) -> trimmed.replace(oldPackageName, newPackageName)
                else -> "$trimmed.cs$cloneIndex"
            }
        }
    }

    internal fun rewritePermissionName(
        permission: String,
        oldPackageName: String,
        newPackageName: String,
        cloneIndex: Int,
        isDefinition: Boolean
    ): String {
        if (permission.startsWith("$oldPackageName.")) {
            return "$newPackageName.${permission.removePrefix("$oldPackageName.")}"
        }
        if (permission == oldPackageName) {
            return newPackageName
        }
        if (isDefinition && STANDARD_PERMISSION_PREFIXES.none { permission.startsWith(it) }) {
            return "$permission.cs$cloneIndex"
        }
        return permission
    }

    private fun readUtf8String(data: ByteArray, offset: Int): String {
        var pos = offset
        // Skip UTF-16 length varint (1 or 2 bytes)
        val u16First = data[pos++].toInt() and 0xFF
        if ((u16First and 0x80) != 0) pos++
        // Read UTF-8 byte length varint (1 or 2 bytes)
        var byteLen = data[pos++].toInt() and 0xFF
        if ((byteLen and 0x80) != 0) {
            byteLen = ((byteLen and 0x7F) shl 8) or (data[pos++].toInt() and 0xFF)
        }
        return String(data, pos, byteLen, StandardCharsets.UTF_8)
    }

    private fun readUtf16String(data: ByteArray, offset: Int): String {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var pos = offset
        var charLen = buf.getShort(pos).toInt() and 0xFFFF
        pos += 2
        if ((charLen and 0x8000) != 0) {
            val low = buf.getShort(pos).toInt() and 0xFFFF
            pos += 2
            charLen = ((charLen and 0x7FFF) shl 16) or low
        }
        return String(data, pos, charLen * 2, StandardCharsets.UTF_16LE)
    }

    private fun buildStringPoolChunk(
        strings: List<String>,
        isUtf8: Boolean,
        originalFlags: Int,
        styleOffsets: IntArray,
        styleDataBytes: ByteArray
    ): ByteArray {
        val stringCount = strings.size
        val styleCount = styleOffsets.size
        val headerSize = 28

        val offsets = IntArray(stringCount)
        val strOut = ByteArrayOutputStream()

        for (i in 0 until stringCount) {
            offsets[i] = strOut.size()
            val s = strings[i]
            if (isUtf8) {
                val utf16Len = s.length
                val utf8Bytes = s.toByteArray(StandardCharsets.UTF_8)
                writeUtf8Length(strOut, utf16Len)
                writeUtf8Length(strOut, utf8Bytes.size)
                strOut.write(utf8Bytes)
                strOut.write(0)
            } else {
                val utf16Bytes = s.toByteArray(StandardCharsets.UTF_16LE)
                val utf16Len = s.length
                writeUtf16Length(strOut, utf16Len)
                strOut.write(utf16Bytes)
                strOut.write(0)
                strOut.write(0)
            }
        }

        // Pad string data to 4-byte boundary
        while (strOut.size() % 4 != 0) {
            strOut.write(0)
        }
        val stringData = strOut.toByteArray()

        val stringsStart = headerSize + (stringCount + styleCount) * 4
        val stylesStart = if (styleCount > 0 && styleDataBytes.isNotEmpty()) {
            stringsStart + stringData.size
        } else {
            0
        }
        val unpaddedTotal = stringsStart + stringData.size + if (stylesStart > 0) styleDataBytes.size else 0
        val paddedTotal = (unpaddedTotal + 3) and 3.inv()

        val chunk = ByteArray(paddedTotal)
        val bb = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(RES_STRING_POOL_TYPE.toShort())
        bb.putShort(headerSize.toShort())
        bb.putInt(paddedTotal)
        bb.putInt(stringCount)
        bb.putInt(styleCount)
        bb.putInt(originalFlags)
        bb.putInt(stringsStart)
        bb.putInt(stylesStart)

        for (off in offsets) {
            bb.putInt(off)
        }
        for (soff in styleOffsets) {
            bb.putInt(soff)
        }
        bb.put(stringData)
        if (stylesStart > 0) {
            bb.put(styleDataBytes)
        }

        return chunk
    }

    private fun writeUtf8Length(out: ByteArrayOutputStream, length: Int) {
        if (length >= 0x80) {
            out.write(((length shr 8) and 0x7F) or 0x80)
            out.write(length and 0xFF)
        } else {
            out.write(length and 0x7F)
        }
    }

    private fun writeUtf16Length(out: ByteArrayOutputStream, length: Int) {
        if (length >= 0x8000) {
            val high = ((length shr 16) and 0x7FFF) or 0x8000
            val low = length and 0xFFFF
            out.write(high and 0xFF)
            out.write((high shr 8) and 0xFF)
            out.write(low and 0xFF)
            out.write((low shr 8) and 0xFF)
        } else {
            out.write(length and 0xFF)
            out.write((length shr 8) and 0xFF)
        }
    }
}
