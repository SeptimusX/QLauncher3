package com.septimusx.qlauncher3.utils

import android.util.Log
import java.nio.charset.Charset
import java.io.File
import java.io.RandomAccessFile

/**
 * MOBI metadata extractor
 * Supports KF7 (old MOBI) and KF8 (AZW3) formats
 *
 * Reference: https://wiki.mobileread.com/wiki/MOBI
 * EXTH record types: https://wiki.mobileread.com/wiki/MOBI#EXTH_Header
 */
class MobiMetadataExtractor {

    data class MobiMetadata(
        val title: String = "",
        val author: String = "",
        val description: String = ""
    )

    /**
     * Main entry point - extract metadata from a MOBI/AZW3 file
     */
    fun extractMetadata(file: File): MobiMetadata? {
        if (!file.exists() || !file.canRead()) {
            Log.w(TAG, "File not found or not readable: ${file.absolutePath}")
            return null
        }

        return try {
            RandomAccessFile(file, "r").use { raf ->
                extractMetadata(raf, file.nameWithoutExtension)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract MOBI metadata: ${file.name}", e)
            null
        }
    }

    /**
     * Extract metadata from the RandomAccessFile
     */
    private fun extractMetadata(raf: RandomAccessFile, fallbackTitle: String): MobiMetadata? {
        val fileSize = raf.length()
        if (fileSize < MOBI_MIN_HEADER_SIZE) {
            Log.w(TAG, "File too small: $fileSize bytes")
            return MobiMetadata(title = fallbackTitle)
        }

        Log.d(TAG, "Extracting MOBI metadata, file size: $fileSize")

        // Find MOBI header location (PDB or direct MOBI)
        val mobiInfo = findMobiHeader(raf, fileSize)
            ?: return MobiMetadata(title = fallbackTitle)

        Log.d(TAG, "MOBI header at offset: ${mobiInfo.offset}, PDB format: ${mobiInfo.isPdb}, PDB name: ${mobiInfo.pdbName}")

        // Read MOBI header and EXTH data
        val headerBytes = readBytes(raf, mobiInfo.offset, MOBI_HEADER_READ_SIZE)
        if (headerBytes.size < MOBI_MIN_HEADER_SIZE) {
            Log.w(TAG, "Insufficient header data")
            return MobiMetadata(title = fallbackTitle)
        }

        // Verify MOBI magic
        if (String(headerBytes, 0, 4, Charsets.ISO_8859_1) != "MOBI") {
            Log.w(TAG, "Invalid MOBI magic: ${String(headerBytes, 0, 4, Charsets.ISO_8859_1)}")
            return MobiMetadata(title = fallbackTitle)
        }

        // Parse MOBI header
        val mobiHeader = parseMobiHeader(headerBytes)
        Log.d(TAG, "MOBI header: $mobiHeader")

        // Extract metadata from EXTH records
        var title = ""
        var author = ""
        var description = ""

        val exthData = readExthData(headerBytes, mobiHeader.headerLength)
        if (exthData.isNotEmpty()) {
            val (t, a, d) = extractFromExth(exthData, mobiHeader.textEncoding)
            title = t
            author = a
            description = d
            Log.d(TAG, "EXTH extracted: title='$title', author='$author'")
        }

        // Fallback: try full name record
        if (title.isEmpty() && mobiHeader.fullNameLength > 0 && mobiHeader.fullNameOffset > 0) {
            val fullNamePos = mobiInfo.offset + mobiHeader.fullNameOffset
            val fullNameBytes = readBytes(raf, fullNamePos, minOf(mobiHeader.fullNameLength, 4096))
            val htmlTitle = extractTitleFromHtml(fullNameBytes, mobiHeader.textEncoding)
            if (htmlTitle.isNotEmpty()) {
                title = htmlTitle
                Log.d(TAG, "Title from full name: $title")
            }
        }

        // Fallback: try reading title from after EXTH in Record 0
        // Some MOBI files store title directly after EXTH records, even when fullNameLength is 0
        if (title.isEmpty() && mobiInfo.isPdb && exthData.isNotEmpty()) {
            val exthTitle = extractTitleAfterExth(raf, mobiInfo.offset, mobiHeader.headerLength, mobiHeader.textEncoding)
            if (exthTitle.isNotEmpty()) {
                title = exthTitle
                Log.d(TAG, "Title from after EXTH: $title")
            }
        }

        // Final fallback: use PDB name or filename
        if (title.isEmpty()) {
            title = mobiInfo.pdbName.replace("_", " ").ifEmpty { fallbackTitle }
            Log.d(TAG, "Using fallback title: $title")
        }

        // Try to extract author from PDB name if not found
        // PDB name format: "Author - Title" or "Author_Title" or similar
        if (author.isEmpty() && mobiInfo.pdbName.isNotEmpty()) {
            val cleanName = mobiInfo.pdbName.replace("_", " ").trim()
            val potentialAuthor: String?

            // Try common separators: dash, colon, Chinese colon, underscore, dot
            potentialAuthor = listOf(" - ", " -", "- ", "-", "：", ":", " ", "_", ".")
                .mapNotNull { sep ->
                    cleanName.split(sep).firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
                }
                .firstOrNull { it.length in 2..50 && it.contains(" ") }
                ?: cleanName.split(" ").take(3).joinToString(" ").trim().takeIf { it.contains(" ") }

            if (potentialAuthor != null && potentialAuthor.length in 2..100) {
                author = potentialAuthor
                Log.d(TAG, "Author from PDB name: $author")
            }
        }

        Log.d(TAG, "Final metadata - title: '$title', author: '$author', description: '$description'")
        return MobiMetadata(title, author, description)
    }

    /**
     * Find MOBI header position in the file
     * Returns MobiHeaderInfo with offset, isPdb flag, and PDB name
     */
    private fun findMobiHeader(raf: RandomAccessFile, fileSize: Long): MobiHeaderInfo? {
        val headerData = readBytes(raf, 0, minOf(PDB_HEADER_SIZE, fileSize.toInt()))

        // Check for PDB format (common for MOBI files)
        if (headerData.size > 78) {
            val pdbType = String(headerData, 60, 8, Charsets.ISO_8859_1)
            if (pdbType.contains("MOBI") || pdbType.contains("BOOK")) {
                val pdbName = String(headerData, 0, 32, Charsets.ISO_8859_1)
                    .trimEnd { it == '\u0000' }
                val recordOffset = readUInt32BE(headerData, 78)
                // MOBI header is at record 0 offset + 16
                val mobiOffset = recordOffset + 16L
                Log.d(TAG, "PDB format detected: type=$pdbType, name=$pdbName, recordOffset=$recordOffset, mobiOffset=$mobiOffset")
                return MobiHeaderInfo(mobiOffset, isPdb = true, pdbName)
            }
        }

        // Check for direct MOBI/AZW3 (MOBI magic at start)
        val mobiIndex = findBytes(headerData, MOBI_SIGNATURE)
        if (mobiIndex >= 0) {
            Log.d(TAG, "Direct MOBI found at offset: $mobiIndex")
            return MobiHeaderInfo(mobiIndex.toLong(), isPdb = false, "")
        }

        return null
    }

    /**
     * Parse MOBI header structure
     * Offset 0x00-0x03: "MOBI" magic
     * Offset 0x04-0x07: Header length
     * Offset 0x0C-0x0F: Text encoding
     * Offset 0x54-0x57: Full name length
     * Offset 0x58-0x5B: Full name offset
     * Offset 0x74-0x75: EXTH flags
     * Offset 0x80-0x83: EXTH flags (redundant)
     * Offset 0x84-0x87: EXTH size
     */
    private fun parseMobiHeader(data: ByteArray): MobiHeader {
        val headerLength = readUInt32BE(data, 4)
        val textEncoding = readUInt32BE(data, 12)

        val fullNameLength = if (headerLength >= 0x5C) readUInt32BE(data, 0x54) else 0
        val fullNameOffset = if (headerLength >= 0x60) readUInt32BE(data, 0x58) else 0

        val exthFlags = if (headerLength >= 0x78) readUInt32BE(data, 0x74) else 0
        val exthSize = if (headerLength >= 0x84) readUInt32BE(data, 0x80) else 0

        return MobiHeader(
            headerLength = headerLength,
            textEncoding = textEncoding,
            fullNameLength = fullNameLength,
            fullNameOffset = fullNameOffset,
            exthFlags = exthFlags,
            exthSize = exthSize
        )
    }

    /**
     * Read EXTH record area from MOBI data
     * EXTH header follows immediately after MOBI header
     */
    private fun readExthData(mobiData: ByteArray, mobiHeaderLength: Int): ByteArray {
        val exthStart = mobiHeaderLength
        if (exthStart >= mobiData.size || exthStart + 12 > mobiData.size) {
            return byteArrayOf()
        }

        // Verify EXTH magic
        if (String(mobiData, exthStart, 4, Charsets.ISO_8859_1) != "EXTH") {
            Log.w(TAG, "EXTH magic mismatch")
            return byteArrayOf()
        }

        val exthLength = readUInt32BE(mobiData, exthStart + 4)
        if (exthLength < 12 || exthLength > MAX_EXTH_SIZE) {
            Log.w(TAG, "Invalid EXTH length: $exthLength")
            return byteArrayOf()
        }

        // EXTH header is 12 bytes: magic(4) + headerLength(4) + recordCount(4)
        // Return the records area starting after the header
        val recordsLength = minOf(exthLength - 12, mobiData.size - exthStart - 12)
        return mobiData.copyOfRange(exthStart + 12, exthStart + 12 + recordsLength)
    }

    /**
     * Extract metadata from EXTH records
     * EXTH record format: type(4 BE) + length(4 BE) + data(N)
     */
    private fun extractFromExth(data: ByteArray, textEncoding: Int): Triple<String, String, String> {
        var title = ""
        var author = ""
        var description = ""

        var offset = 0
        while (offset + 8 <= data.size) {
            val recordType = readUInt32BE(data, offset)
            val recordLength = readUInt32BE(data, offset + 4)

            if (recordLength < 8 || recordLength > MAX_RECORD_SIZE || offset + recordLength > data.size) {
                Log.w(TAG, "Invalid EXTH record at offset $offset: type=$recordType, length=$recordLength")
                break
            }

            val recordData = data.copyOfRange(offset + 8, offset + recordLength)

            // Handle packed records (type 22 has structured fields, type 26 is metadata container)
            // Types 100-199 are regular EXTH record types that contain values directly
            val isPackedRecord = recordType in 20..27  // Only these specific types are packed
            if (isPackedRecord) {
                Log.d(TAG, "Processing packed EXTH record type=$recordType, data size=${recordData.size}")
                val (pTitle, pAuthor, pDesc) = parsePackedRecord(recordData, textEncoding)
                if (pTitle.isNotEmpty()) title = pTitle
                if (pAuthor.isNotEmpty()) author = pAuthor
                if (pDesc.isNotEmpty()) description = pDesc
            } else {
                // Regular EXTH record - value is the record data directly
                val value = decodeString(recordData, textEncoding)
                when (recordType) {
                    // Author (109)
                    109 -> {
                        if (value.isNotEmpty()) {
                            val cleanValue = value.trim()
                            // Only skip very obvious copyright strings
                            val lower = cleanValue.lowercase()
                            if (lower.startsWith("copyright ") && cleanValue.length < 50) {
                                Log.d(TAG, "EXTH[109] Skipping copyright-only value")
                            } else {
                                author = cleanValue
                                Log.d(TAG, "EXTH[109] SET AUTHOR: '$author'")
                            }
                        }
                    }
                    // Type 100 - can be author (actual author) or ISBN-10/ISBN-13
                    100 -> {
                        if (value.isNotEmpty()) {
                            val cleanValue = value.trim()
                            // ISBN-10: 10 or 13 digits (last may be X), may have hyphens, may start with 978 or 979
                            // Skip only if it's clearly just an ISBN without spaces or names
                            val normalized = cleanValue.replace("-", "").replace(" ", "")
                            val isIsbn = Regex("^\\d{10}$|^\\d{13}$|^978\\d{10}$|^979\\d{10}$").matches(normalized) ||
                                          Regex("^\\d{9}[Xx]$").matches(normalized)
                            // Use as author if: not pure ISBN, has letters or spaces (not all digits), or contains non-ISBN patterns
                            if (!isIsbn || cleanValue.contains(" ") || !normalized.all { it.isDigit() || it.equals('X', ignoreCase = true) }) {
                                author = cleanValue
                                Log.d(TAG, "EXTH[100] SET AUTHOR: '$author'")
                            }
                        }
                    }
                    // Contributor (106) - SKIP - used for publication dates in these files
                    106 -> {
                        Log.d(TAG, "EXTH[106] Skipping (date): '$value'")
                    }
                    // Title - type 503 is primary title
                    503 -> {
                        if (value.isNotEmpty() && title.isEmpty()) {
                            title = value.trim()
                            Log.d(TAG, "EXTH[503] SET TITLE: '$title'")
                        }
                    }
                    // Subject/Description
                    108, 103 -> {
                        if (value.isNotEmpty() && description.isEmpty()) {
                            description = value.trim()
                        }
                    }
                }
                Log.d(TAG, "EXTH[$recordType] = '$value'")
            }

            offset += recordLength
        }

        return Triple(title, author, description)
    }

    /**
     * Parse packed EXTH record (types 22, 26, etc.)
     * These records contain multiple fields with metadata.
     *
     * Format analysis from test.mobi:
     * - Type 12 (date): type(4) + value(null-terminated) - no length field
     * - Type 100 (creator): type(4) + length(4) + value(N) - has length field
     * - Type 101 (publisher): type(4) + length(4) + value(N) - has length field
     *
     * Detection: Look ahead 4 bytes after type. If it's:
     * - A reasonable length (8-256) and position + length <= data size: use format2
     * - Otherwise: use format1 (null-terminated)
     */
    private fun parsePackedRecord(data: ByteArray, textEncoding: Int): Triple<String, String, String> {
        var title = ""
        var author = ""
        var description = ""

        Log.d(TAG, "Parsing packed record (${data.size} bytes):")
        logHexDump(data, minOf(data.size, 100))

        var offset = 0
        var fieldNum = 0

        while (offset + 4 <= data.size && fieldNum < 30) {
            // Align to 4-byte boundary
            val padding = (4 - (offset % 4)) % 4
            if (padding > 0) {
                offset += padding
            }
            if (offset + 4 > data.size) break

            val fieldType = readUInt32BE(data, offset)

            // Determine format and extract value
            val result = extractPackedField(data, offset, textEncoding)
            if (result == null) {
                Log.w(TAG, "Failed to extract packed field at offset $offset, type=$fieldType")
                break
            }
            val (value, nextOffset) = result

            // Handle based on field type
            when (fieldType) {
                TYPE_AUTHOR_PACKED -> {
                    // Type 17 (0x11) is the author field in packed metadata
                    if (value.isNotEmpty()) {
                        author = value.trim()
                        Log.d(TAG, "  -> AUTHOR PACKED (0x11): '$author' *** SET AUTHOR ***")
                    }
                }
                TYPE_AUTHOR -> {
                    // Type 109 (0x6D) is the author field in regular EXTH
                    if (value.isNotEmpty()) {
                        author = value.trim()
                        Log.d(TAG, "  -> AUTHOR EXTH (0x6D): '$author' *** SET AUTHOR ***")
                    }
                }
                TYPE_SUBJECT -> {
                    if (value.isNotEmpty()) {
                        description = value.trim()
                        Log.d(TAG, "  -> SUBJECT (0x69): '$description'")
                    }
                }
                TYPE_CREATOR -> {
                    if (value.isNotEmpty()) {
                        if (author.isEmpty()) {
                            author = value.trim()
                            Log.d(TAG, "  -> CREATOR (0x64): '$value' *** SET AUTHOR ***")
                        } else if (description.isEmpty()) {
                            description = value.trim()
                            Log.d(TAG, "  -> CREATOR (0x64): '$value' (as description)")
                        }
                    }
                }
                TYPE_TITLE -> {
                    if (value.isNotEmpty() && title.isEmpty()) {
                        title = value.trim()
                        Log.d(TAG, "  -> TITLE (0x72): '$title' ***")
                    }
                }
                TYPE_PUBLISHER -> {
                    if (value.isNotEmpty()) {
                        title = "$value - $title"
                        Log.d(TAG, "  -> PUBLISHER (0x65): '$value'")
                    }
                }
                TYPE_LANGUAGE -> {
                    Log.d(TAG, "  -> LANGUAGE (0x02): '$value'")
                }
                TYPE_PUBLISHED_DATE -> {
                    // Type 18 (0x12) - published date in packed records
                    Log.d(TAG, "  -> DATE PUBLISHED (0x12): '$value'")
                }
                TYPE_REVIEW_DATE -> {
                    // Type 23 (0x17) - review date in packed records
                    Log.d(TAG, "  -> DATE REVIEW (0x17): '$value'")
                }
                else -> {
                    val preview = value.substring(0, minOf(100, value.length))
                    Log.d(TAG, "  -> TYPE 0x${fieldType.toString(16)} ($fieldType): '$preview'")
                }
            }

            offset = nextOffset
            fieldNum++
        }

        Log.d(TAG, "Packed record complete: title='$title', author='$author'")
        return Triple(title, author, description)
    }

    /**
     * Extract a single field from packed record data
     * Returns Pair(value, nextOffset) or null if extraction fails
     */
    private fun extractPackedField(data: ByteArray, offset: Int, textEncoding: Int): Pair<String, Int>? {
        // Look ahead 4 bytes to check if it's a length field
        if (offset + 8 <= data.size) {
            val possibleLength = readUInt32BE(data, offset + 4)

            // Format 2: type(4) + length(4) + value(N)
            // Length must be reasonable and point to valid position
            if (possibleLength >= 8 && possibleLength <= MAX_PACKED_FIELD_SIZE && offset + possibleLength <= data.size) {
                val valueData = data.copyOfRange(offset + 8, offset + possibleLength)
                // Remove null terminator if present
                val nullPos = valueData.indexOf(0.toByte())
                val trimmedData = if (nullPos >= 0) valueData.copyOfRange(0, nullPos) else valueData
                val value = decodeString(trimmedData, textEncoding)

                // Align next offset to 4-byte boundary
                var nextOffset = offset + possibleLength
                nextOffset += (4 - (nextOffset % 4)) % 4

                return Pair(value, nextOffset)
            }
        }

        // Format 1: type(4) + value(null-terminated)
        val valueStart = offset + 4
        var valueEnd = valueStart
        while (valueEnd < data.size && data[valueEnd] != 0.toByte()) {
            valueEnd++
        }

        if (valueEnd >= data.size) {
            return null // No null terminator found
        }

        val valueData = data.copyOfRange(valueStart, valueEnd)
        val value = decodeString(valueData, textEncoding)

        // Align next offset to 4-byte boundary
        var nextOffset = valueEnd + 1 // +1 for null terminator
        nextOffset += (4 - (nextOffset % 4)) % 4

        return Pair(value, nextOffset)
    }

    /**
     * Extract title from HTML content
     */
    private fun extractTitleFromHtml(data: ByteArray, encoding: Int): String {
        val html = decodeString(data, encoding)
        val titleRegex = Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE)
        return titleRegex.find(html)?.groupValues?.get(1)?.trim() ?: ""
    }

    /**
     * Extract title from after EXTH records in Record 0
     * Some MOBI files with fullNameLength=0 still store the title
     * directly after the EXTH records, followed by null bytes
     */
    private fun extractTitleAfterExth(
        raf: RandomAccessFile,
        mobiStart: Long,
        headerLength: Int,
        textEncoding: Int
    ): String {
        // EXTH starts after MOBI header
        val exthStart = mobiStart + headerLength
        if (exthStart + 8 >= raf.length()) return ""

        // Read EXTH header to get its length
        val exthHeader = readBytes(raf, exthStart, 12)
        if (String(exthHeader, 0, 4, Charsets.ISO_8859_1) != "EXTH") return ""

        val exthLength = readUInt32BE(exthHeader, 4)
        if (exthLength < 12 || exthLength > 65536) return ""

        // Read data after EXTH
        val afterExthStart = exthStart + exthLength
        if (afterExthStart >= raf.length()) return ""

        // Read up to 512 bytes after EXTH
        val buffer = readBytes(raf, afterExthStart, minOf(512, (raf.length() - afterExthStart).toInt()))

        // Look for a printable string terminated by null bytes
        // Skip padding bytes (0x0C, 0x0F) first
        var start = 0
        while (start < buffer.size - 5) {
            val b = buffer[start].toInt() and 0xFF
            if (b == 0x0C || b == 0x0F || b == 0) {
                start++
            } else {
                break
            }
        }

        // Find the end of the string (multiple nulls or padding)
        var end = start
        while (end < buffer.size && (buffer[end].toInt() and 0xFF) != 0) {
            end++
        }

        if (end <= start + 5) return "" // Too short

        val titleBytes = buffer.copyOfRange(start, end)
        val title = decodeString(titleBytes, textEncoding)

        // Validate: must have some printable characters
        val printableCount = title.count { it.isLetterOrDigit() || it == ' ' || it == '\'' ||
                it == ':' || it == ';' || it == '・' || it == '：' || it == '，' || it == '、' }
        if (printableCount >= 4) {
            Log.d(TAG, "Extracted title after EXTH: start=$start, length=${end-start}")
            return title.trim()
        }

        return ""
    }

    /**
     * Decode string with proper charset based on encoding value
     */
    private fun decodeString(data: ByteArray, encoding: Int): String {
        val trimmedData = data.takeWhile { it != 0.toByte() }.toByteArray()
        if (trimmedData.isEmpty()) return ""

        val charset = when (encoding) {
            2, 1252 -> Charset.forName("windows-1252")
            3, 65001 -> Charsets.UTF_8
            1200 -> Charset.forName("UTF-16LE")
            1201 -> Charset.forName("UTF-16BE")
            else -> Charsets.UTF_8
        }

        return try {
            String(trimmedData, charset).trim()
        } catch (e: Exception) {
            // Fallback encoding try
            for (fallback in listOf(Charsets.UTF_8, Charsets.ISO_8859_1, Charset.forName("windows-1252"))) {
                try {
                    return String(trimmedData, fallback).trim()
                } catch (ignored: Exception) {}
            }
            ""
        }
    }

    /**
     * Read bytes from RandomAccessFile at offset
     */
    private fun readBytes(raf: RandomAccessFile, offset: Long, length: Int): ByteArray {
        val buffer = ByteArray(length)
        raf.seek(offset)
        raf.read(buffer)
        return buffer
    }

    /**
     * Read 32-bit unsigned integer in big-endian format
     */
    private fun readUInt32BE(data: ByteArray, offset: Int): Int {
        if (offset + 4 > data.size) return 0
        return ((data[offset].toInt() and 0xFF) shl 24) or
               ((data[offset + 1].toInt() and 0xFF) shl 16) or
               ((data[offset + 2].toInt() and 0xFF) shl 8) or
               (data[offset + 3].toInt() and 0xFF)
    }

    /**
     * Find byte pattern in data
     */
    private fun findBytes(data: ByteArray, pattern: ByteArray): Int {
        outer@ for (i in 0..data.size - pattern.size) {
            for (j in pattern.indices) {
                if (data[i + j] != pattern[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /**
     * Log hex dump of data for debugging
     */
    private fun logHexDump(data: ByteArray, maxBytes: Int) {
        val bytesToLog = minOf(data.size, maxBytes)
        for (i in 0 until bytesToLog step 16) {
            val hex = (i until minOf(i + 16, bytesToLog)).joinToString(" ") { j ->
                "%02X".format(data[j].toInt() and 0xFF)
            }
            val ascii = (i until minOf(i + 16, bytesToLog)).joinToString("") { j ->
                val b = data[j].toInt() and 0xFF
                if (b in 32..126) b.toChar().toString() else "."
            }
            val offsetHex = "%04X".format(i)
            Log.d(TAG, "  $offsetHex: $hex  $ascii")
        }
    }

    // Internal data classes
    private data class MobiHeader(
        val headerLength: Int,
        val textEncoding: Int,
        val fullNameLength: Int,
        val fullNameOffset: Int,
        val exthFlags: Int,
        val exthSize: Int
    ) {
        val hasExth: Boolean
            get() = (exthFlags and 0x80) != 0

        override fun toString() =
            "MobiHeader(hLen=$headerLength, enc=$textEncoding, fullNameLen=$fullNameLength, fullNameOff=$fullNameOffset, exthSize=$exthSize, hasExth=$hasExth)"
    }

    private data class MobiHeaderInfo(
        val offset: Long,
        val isPdb: Boolean,
        val pdbName: String
    )

    private companion object {
        const val TAG = "MobiMetadataExtractor"

        // Size constants
        const val MOBI_MIN_HEADER_SIZE = 232
        const val MOBI_HEADER_READ_SIZE = 1024
        const val PDB_HEADER_SIZE = 1024
        const val MAX_EXTH_SIZE = 1024 * 1024
        const val MAX_RECORD_SIZE = 100000
        const val MAX_PACKED_FIELD_SIZE = 512

        // Signature
        val MOBI_SIGNATURE = byteArrayOf('M'.code.toByte(), 'O'.code.toByte(), 'B'.code.toByte(), 'I'.code.toByte())

        // EXTH record types (regular)
        const val EXTH_TYPE_ISBN = 100
        const val EXTH_TYPE_PUBLISHER = 101
        const val EXTH_TYPE_IMPRINT = 102
        const val EXTH_TYPE_DESCRIPTION = 103
        const val EXTH_TYPE_PUBLISHED = 104
        const val EXTH_TYPE_REVIEW = 105
        const val EXTH_TYPE_CONTRIBUTOR = 106
        const val EXTH_TYPE_RIGHTS = 107
        const val EXTH_TYPE_SUBJECT = 108
        const val EXTH_TYPE_AUTHOR = 109
        const val EXTH_TYPE_PUBLISHED_DATE = 110
        const val EXTH_TYPE_EBOOK_ISBN = 111
        const val EXTH_TYPE_LAST_UPDATED = 112
        const val EXTH_TYPE_TITLE_ALT = 113
        const val EXTH_TYPE_ASIN = 114
        const val EXTH_TYPE_LANGUAGE = 115
        const val EXTH_TYPE_SAMPLE_RIGHTS = 116
        const val EXTH_TYPE_TERRITORY = 117
        const val EXTH_TYPE_PRICE = 118
        const val EXTH_TYPE_SOURCE = 121
        const val EXTH_TYPE_RESOURCE = 122
        const val EXTH_TYPE_PRIMARY_TITLE = 503
        const val EXTH_TYPE_LANGUAGE_ALT = 506

        // Packed record field types - These are DIFFERENT from regular EXTH types!
        // Based on analysis of actual MOBI files packed metadata (type 22/26)
        const val TYPE_AUTHOR_PACKED = 0x11    // 17 - Author in packed metadata
        const val TYPE_AUTHOR = 0x6D           // 109 - Author in regular EXTH
        const val TYPE_TITLE = 0x72            // 114 - Title in both
        const val TYPE_SUBJECT = 0x69          // 105 - Subject (review in regular EXTH)
        const val TYPE_SUBJECT_ALT = 0x6C      // 108 - Subject alt
        const val TYPE_CREATOR = 0x64          // 100 - Creator
        const val TYPE_PUBLISHER = 0x65        // 101 - Publisher
        const val TYPE_LANGUAGE = 0x02         // 2 - Language
        const val TYPE_PUBLISHED_DATE = 0x12   // 18 - Published date (packed)
        const val TYPE_REVIEW_DATE = 0x17      // 23 - Review date (packed)
    }
}
