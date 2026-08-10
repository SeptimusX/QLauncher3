package com.septimusx.qlauncher3.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * MOBI cover extractor using KindleUnpack's approach
 *
 * Based on KindleUnpack's cover extraction logic:
 * - EXTH type 201 (CoverOffset) is a resource array index (relative to resources starting point)
 * - The formula: cover_record_index = firstresource + CoverOffset
 * - Where firstresource = first_resc_offset(0x6C) + start
 * - And start = text_records_count + 1
 *
 * Reference: https://github.com/kevinhendricks/KindleUnpack
 */
class MobiCoverExtractor {

    fun extractCover(file: File): Bitmap? {
        if (!file.exists() || !file.canRead()) {
            Log.w(TAG, "File not found or unreadable: ${file.absolutePath}")
            return null
        }
        return try {
            RandomAccessFile(file, "r").use { raf ->
                extractCover(raf, raf.length())
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract MOBI cover: ${file.name}", e)
            null
        }
    }

    private fun extractCover(raf: RandomAccessFile, fileSize: Long): Bitmap? {
        return try {
            if (fileSize < MOBI_MIN_HEADER_SIZE) {
                Log.w(TAG, "File too small: $fileSize bytes")
                return null
            }

            // Step 1: Find MOBI header location
            val mobiInfo = findMobiHeader(raf, fileSize)
                ?: run {
                    Log.w(TAG, "Could not find valid MOBI header")
                    return null
                }

            Log.d(TAG, "MOBI header at offset: ${mobiInfo.offset}, PDB format: ${mobiInfo.isPdb}")

            // Step 2: Read MOBI header (need at least 0x6C to get first_resc_offset and 0x72 for text_records)
            val headerBytes = readBytes(raf, mobiInfo.offset, minOf(MAX_HEADER_READ_SIZE, (fileSize - mobiInfo.offset).toInt()))
            if (headerBytes.size < 0x80) {
                Log.w(TAG, "Insufficient header data: ${headerBytes.size} < 0x80")
                return null
            }

            // Step 3: Verify MOBI magic
            if (String(headerBytes, 0, 4, Charsets.ISO_8859_1) != "MOBI") {
                Log.w(TAG, "MOBI magic mismatch")
                return null
            }

            // Step 4: Get text_records_count (needed to calculate 'start')
            val textRecordsCount = readUInt16BE(headerBytes, 0x08)
            val start = textRecordsCount + 1

            // Step 5: Get first_resc_offset at offset 0x6C
            val firstRescOffset = readUInt32BE(headerBytes, 0x6C)
            val firstResource = if (firstRescOffset.toLong() != 0xFFFFFFFFL) {
                firstRescOffset + start
            } else {
                // Default fallback if not specified
                start + 1
            }

            // Step 6: Get PDB record count
            val pdbRecordCount = if (mobiInfo.isPdb) {
                val pdbHeader = readBytes(raf, 0, minOf(80, fileSize.toInt()))
                readUInt16BE(pdbHeader, 76)
            } else {
                // For non-PDB files, estimate from structure
                // Use the section table length if available
                (headerBytes.size / 8).coerceAtMost(1000)
            }

            Log.d(TAG, "Header info: textRecords=$textRecordsCount, start=$start, " +
                    "firstRescOffset=$firstRescOffset(0x${firstRescOffset.toString(16)}), " +
                    "firstResource=$firstResource, pdbRecordCount=$pdbRecordCount")

            // Step 7: Try to extract cover from EXTH type 201 (CoverOffset)
            // Only use EXTH-specified covers as reliable
            val coverFromExth = tryExtractCoverFromExth(
                raf,
                headerBytes,
                mobiInfo.offset,
                firstResource,
                start,
                mobiInfo.isPdb,
                pdbRecordCount
            )

            if (coverFromExth != null) {
                Log.d(TAG, "Successfully extracted cover from EXTH type 201")
                return coverFromExth
            }

            // Step 8: Fallback - search for the first image in the file
            // This finds embedded covers when EXTH CoverOffset is not specified
            Log.d(TAG, "No EXTH CoverOffset found, trying fallback image search")
            val coverFromSearch = searchFirstImage(raf, mobiInfo.offset, fileSize)

            if (coverFromSearch != null) {
                Log.d(TAG, "Successfully extracted cover from fallback search")
                return coverFromSearch
            }

            Log.w(TAG, "No cover found in file")
            null
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting cover", e)
            null
        }
    }

    /**
     * Try to extract cover from EXTH type 201 (CoverOffset)
     *
     * According to KindleUnpack:
     * - EXTH type 201 contains a resource array index (CoverOffset)
     * - CoverOffset is an index into the images array, NOT a PDB record index
     * - The images array starts at first_image_section found by scanning
     * - Cover section = first_image_section + CoverOffset
     *
     * The images array (rscnames in KindleUnpack) only contains actual images,
     * skipping non-image sections like FLIS, FCIS, FDST, FONT, etc.
     */
    private fun tryExtractCoverFromExth(
        raf: RandomAccessFile,
        headerBytes: ByteArray,
        mobiStart: Long,
        firstResource: Int,
        start: Int,
        isPdb: Boolean,
        pdbRecordCount: Int
    ): Bitmap? {
        // Read MOBI header length
        val headerLength = readUInt32BE(headerBytes, 4)

        // Instead of checking exth_flags, directly check if EXTH magic exists at the expected position
        // Some files have exth_flags=0 but still contain valid EXTH records
        val exthOffset = mobiStart + headerLength
        val exthHeaderBytes = readBytes(raf, exthOffset, 12)

        // Check if EXTH magic exists
        if (String(exthHeaderBytes, 0, 4, Charsets.ISO_8859_1) != "EXTH") {
            Log.d(TAG, "No EXTH magic found at offset $exthOffset")
            return null
        }

        // Read EXTH size from the header we just read
        val exthSize = readUInt32BE(exthHeaderBytes, 4)

        if (exthSize < 12 || exthSize > MAX_EXTH_SIZE) {
            Log.d(TAG, "Invalid EXTH size: $exthSize")
            return null
        }

        // Read full EXTH data
        val exthDataSize = minOf(exthSize, MAX_EXTH_SIZE)
        val exthDataBytes = readBytes(raf, exthOffset, exthDataSize)

        if (exthDataBytes.size < 12) {
            Log.d(TAG, "Insufficient EXTH data: ${exthDataBytes.size} < 12")
            return null
        }

        // EXTH header: magic(4) + header_length(4) + record_count(4)
        val actualExthLength = readUInt32BE(exthDataBytes, 4)
        val recordCount = readUInt32BE(exthDataBytes, 8)

        Log.d(TAG, "EXTH found: size=$actualExthLength, records=$recordCount")

        // Parse EXTH records
        var pos = 12 // Start of record data
        while (pos + 8 <= exthDataBytes.size) {
            val recordType = readUInt32BE(exthDataBytes, pos)
            val recordLength = readUInt32BE(exthDataBytes, pos + 4)

            if (recordLength < 8 || pos + recordLength > exthDataBytes.size) {
                break
            }

            // Check for CoverOffset (type 201) or ThumbOffset (type 202)
            if (recordType == 201 || recordType == 202) {
                val recordData = exthDataBytes.copyOfRange(pos + 8, pos + recordLength)

                if (recordData.size >= 4) {
                    val coverOffset = readUInt32BE(recordData, 0)

                    // KindleUnpack: skip if value is 0xffffffff (invalid)
                    if (coverOffset.toLong() == 0xFFFFFFFFL) {
                        Log.d(TAG, "EXTH type $recordType has invalid offset 0xffffffff, skipping")
                    } else {
                        Log.d(TAG, "EXTH type $recordType: coverOffset=$coverOffset (0x${coverOffset.toString(16)})")

                        // CoverOffset is an index into the images array, NOT a section offset
                        // We need to find the first image section, then addCoverOffset
                        if (isPdb) {
                            val coverRecordIndex = findCoverImageIndex(
                                raf, 0, pdbRecordCount, firstResource, coverOffset
                            )
                            if (coverRecordIndex != null) {
                                Log.d(TAG, "Calculated cover record index: firstImageSection + $coverOffset = $coverRecordIndex")
                                val bitmap = loadPdbRecordByIndex(raf, 0, pdbRecordCount, coverRecordIndex)
                                if (bitmap != null) {
                                    Log.d(TAG, "Successfully decoded cover from record index $coverRecordIndex")
                                    return bitmap
                                }
                            } else {
                                Log.w(TAG, "Failed to find cover image index")
                            }
                        } else {
                            // For non-PDB, scan through sections to find the image
                            val (coverSection, coverOffset) = findCoverInMobiSections(
                                raf, mobiStart, firstResource, coverOffset
                            )
                            if (coverSection != null) {
                                val bitmap = loadMobiSectionByIndex(raf, mobiStart, headerBytes, coverSection)
                                if (bitmap != null) {
                                    Log.d(TAG, "Successfully decoded cover from section $coverSection")
                                    return bitmap
                                }
                            }
                        }
                    }
                }
            }

            pos += recordLength
        }

        Log.d(TAG, "No valid CoverOffset found in EXTH")
        return null
    }

    /**
     * Load PDB record by index
     * PDB format: records are indexed 0..N in the PDB header
     */
    private fun loadPdbRecordByIndex(
        raf: RandomAccessFile,
        fileStart: Long,
        recordCount: Int,
        index: Int
    ): Bitmap? {
        if (recordCount <= 0 || index >= recordCount) {
            Log.w(TAG, "PDB: index $index out of range (count=$recordCount)")
            return null
        }

        try {
            // Read PDB header record table (starts at offset 78)
            val recordsStart = 78 + fileStart
            val allRecordsData = readBytes(raf, recordsStart, recordCount * 8)
            if (index * 8 + 8 > allRecordsData.size) return null

            // Record entry: offset(4 BE) + unique_id(4 BE)
            val recordOffset = readUInt32BE(allRecordsData, index * 8)
            val recordUniqueId = readUInt32BE(allRecordsData, index * 8 + 4)

            Log.d(TAG, "PDB record[$index]: offset=$recordOffset, uniqueId=$recordUniqueId")

            if (recordOffset > 0 && recordOffset < raf.length()) {
                // Calculate next record offset for size
                val nextRecordOffset: Long = if (index + 1 < recordCount) {
                    readUInt32BE(allRecordsData, (index + 1) * 8).toLong()
                } else raf.length()

                val recordSize = nextRecordOffset - recordOffset.toLong()
                val readSize = recordSize.coerceAtMost(MAX_IMAGE_READ_SIZE.toLong()).toInt()
                val imageData = readBytes(raf, recordOffset.toLong(), readSize)

                Log.d(TAG, "Read PDB record at $recordOffset, size=$recordSize")

                return tryDecodeImage(imageData)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load PDB record $index: ${e.message}")
        }

        return null
    }

    /**
     * Load MOBI section by index
     * For non-PDB MOBI files, use different approach
     */
    private fun loadMobiSectionByIndex(
        raf: RandomAccessFile,
        mobiStart: Long,
        headerBytes: ByteArray,
        index: Int
    ): Bitmap? {
        try {
            // For non-PDB, try to use section information
            // MOBI has a section table starting after header
            val sectionTableOffset = mobiStart + readUInt32BE(headerBytes, 4) // header_length
            val maxSections = 1000

            // Read section info
            if (index < maxSections) {
                val sectionEntryOffset = sectionTableOffset + index * 8
                val sectionData = readBytes(raf, sectionEntryOffset, 8)

                if (sectionData.size >= 8) {
                    val secOffset = readUInt32BE(sectionData, 0)
                    val secFlags = readUInt32BE(sectionData, 4)

                    if (secOffset > 0 && secOffset.toLong() < raf.length()) {
                        // Read until next section or max size
                        val nextSectionOffset = if (index + 1 < maxSections) {
                            val nextData = readBytes(raf, sectionEntryOffset + 8, 8)
                            if (nextData.size >= 8) readUInt32BE(nextData, 0).toLong() else raf.length()
                        } else raf.length()

                        val size = (nextSectionOffset - secOffset.toLong()).coerceAtMost(MAX_IMAGE_READ_SIZE.toLong()).toInt()
                        val imageData = readBytes(raf, secOffset.toLong(), size)

                        Log.d(TAG, "Read MOBI section at $secOffset, size=$size, flags=$secFlags")

                        return tryDecodeImage(imageData)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load MOBI section $index: ${e.message}")
        }

        return null
    }

    /**
     * Find the cover image PDB record index by scanning from startResource
     *
     * CoverOffset is an index into the images array (not section number).
     * We need to count images starting from firstResource and offset by CoverOffset.
     *
     * Returns the actual PDB record index of the cover image, or null if not found.
     */
    private fun findCoverImageIndex(
        raf: RandomAccessFile,
        fileStart: Long,
        recordCount: Int,
        startResource: Int,
        coverOffset: Int
    ): Int? {
        val allRecordsData = readBytes(raf, 78 + fileStart, recordCount * 8)

        var imageIndex = 0
        for (i in startResource until recordCount) {
            if (i * 8 + 8 > allRecordsData.size) break

            val recordOffset = readUInt32BE(allRecordsData, i * 8)

            if (recordOffset <= 0 || recordOffset.toLong() >= raf.length()) continue

            // Check if this section is an image
            val sig = readBytes(raf, recordOffset.toLong(), 3)
            val isImage = (sig.size >= 3 &&
                    sig[0] == 0xFF.toByte() && sig[1] == 0xD8.toByte() && sig[2] == 0xFF.toByte()) ||
                    (sig.size >= 4 && sig[0] == 0x89.toByte() && sig[1] == 0x50.toByte() &&
                            sig[2] == 0x4E.toByte() && sig[3] == 0x47.toByte())

            if (isImage) {
                if (imageIndex == coverOffset) {
                    // Skip non-image sections (FLIS, FCIS, FDST, FONT, CRES, CONT, SRCS, CMET, PAGE)
                    // by checking the section signature
                    val sig4 = readBytes(raf, recordOffset.toLong(), 4)
                    val sigStr = String(sig4, 0, sig4.size, Charsets.ISO_8859_1)
                    if (sigStr in listOf("FLIS", "FCIS", "FDST", "FONT", "CRES", "CONT", "SRCS", "CMET", "PAGE")) {
                        // This is a non-image section with valid signature, skip it
                        val nextOffset = if (i + 1 < recordCount) {
                            readUInt32BE(allRecordsData, (i + 1) * 8).toLong()
                        } else raf.length()
                        val size = nextOffset - recordOffset.toLong()
                        Log.d(TAG, "Skipping non-image section $i ($sigStr, size=$size)")
                        continue
                    }
                    return i
                }
                imageIndex++
            }
        }

        Log.w(TAG, "Cover index $coverOffset not found in $imageIndex images scanned")
        return null
    }

    /**
     * Find the cover section in non-PDB MOBI files
     *
     * Returns (sectionIndex, sectionOffset) or (null, null) if not found.
     */
    private fun findCoverInMobiSections(
        raf: RandomAccessFile,
        mobiStart: Long,
        startResource: Int,
        coverOffset: Int
    ): Pair<Int?, Long?> {
        // For non-PDB, scan for images and count
        var imageIndex = 0
        val maxSections = 1000
        var currentOffset = mobiStart + 8192 // Skip past header area

        while (currentOffset < raf.length() && imageIndex < coverOffset + 1) {
            val chunk = readBytes(raf, currentOffset, minOf(8192, (raf.length() - currentOffset).toInt()))

            // Search for JPEG signature
            var foundAt = findBytes(chunk, JPEG_SIGNATURE, 0)
            while (foundAt >= 0) {
                val imageOffset = currentOffset + foundAt
                if (imageIndex == coverOffset) {
                    // Found our target image
                    // Estimate section based on offset
                    val sectionIndex = (imageOffset - mobiStart).toInt()
                    return Pair(sectionIndex, imageOffset)
                }
                imageIndex++
                foundAt = findBytes(chunk, JPEG_SIGNATURE, foundAt + 1)
            }

            // Search for PNG signature
            foundAt = findBytes(chunk, PNG_SIGNATURE, 0)
            while (foundAt >= 0) {
                val imageOffset = currentOffset + foundAt
                if (imageIndex == coverOffset) {
                    val sectionIndex = (imageOffset - mobiStart).toInt()
                    return Pair(sectionIndex, imageOffset)
                }
                imageIndex++
                foundAt = findBytes(chunk, PNG_SIGNATURE, foundAt + 1)
            }

            currentOffset += chunk.size
        }

        return Pair(null, null)
    }

    /**
     * Find MOBI header position in the file
     */
    private fun findMobiHeader(raf: RandomAccessFile, fileSize: Long): MobiHeaderInfo? {
        val headerData = readBytes(raf, 0, minOf(PDB_HEADER_SIZE, fileSize.toInt()))

        // Check for PDB format
        if (headerData.size > 78) {
            val pdbType = String(headerData, 60, 8, Charsets.ISO_8859_1)
            if (pdbType.contains("MOBI") || pdbType.contains("BOOK")) {
                val recordOffset = readUInt32BE(headerData, 78)
                // MOBI header is at record 0 offset + 16 (PDB record has additional header)
                val mobiOffset = (recordOffset + 16).toLong()
                Log.d(TAG, "PDB format detected: type=$pdbType, recordOffset=$recordOffset, mobiOffset=$mobiOffset")
                return MobiHeaderInfo(mobiOffset, isPdb = true)
            }
        }

        // Check for direct MOBI/AZW3
        val mobiIndex = findBytes(headerData, MOBI_SIGNATURE)
        if (mobiIndex >= 0) {
            Log.d(TAG, "Direct MOBI found at offset: $mobiIndex")
            return MobiHeaderInfo(mobiIndex.toLong(), isPdb = false)
        }

        return null
    }

    /**
     * Search for images in file and select the best cover
     * Fallback strategy when EXTH cover is not available
     */
    private fun searchFirstImage(raf: RandomAccessFile, start: Long, end: Long): Bitmap? {
        val readChunkSize = 256 * 1024
        val buffer = ByteArray(readChunkSize)
        var currentPos = start

        var bestBitmap: Bitmap? = null
        var bestScore = 0.0
        var imageCount = 0

        while (currentPos < end) {
            raf.seek(currentPos)
            val toRead = readChunkSize.coerceAtMost((end - currentPos).toInt())
            val bytesRead = raf.read(buffer, 0, toRead)
            if (bytesRead <= 0) break

            val searchLimit = if (bytesRead == toRead && currentPos + bytesRead < end) bytesRead - 2 else bytesRead

            // Search for JPEGs
            var jpegPos = findBytes(buffer, JPEG_SIGNATURE, 0)
            while (jpegPos >= 0 && jpegPos < searchLimit) {
                val jpegStartInFile = currentPos + jpegPos
                val jpegData = readJpegAtOffset(raf, jpegStartInFile, end)
                raf.seek(currentPos + toRead)

                if (jpegData != null) {
                    val bitmap = tryDecodeImage(jpegData)
                    if (bitmap != null) {
                        val w = bitmap.width
                        val h = bitmap.height
                        val ratio = w.toFloat() / h
                        val pixelCount = w.toLong() * h.toLong()
                        imageCount++

                        val score = calculateCoverScore(bitmap, jpegStartInFile, imageCount, pixelCount)

                        if (score > bestScore) {
                            if (bestBitmap != null) {
                                bestBitmap.recycle()
                            }
                            bestBitmap = bitmap
                            bestScore = score
                            Log.d(TAG, "[JPEG #$imageCount] ${w}x${h}, ratio=${String.format("%.3f", ratio)}, score=${score.toInt()} (NEW BEST)")
                        } else {
                            Log.d(TAG, "[JPEG #$imageCount] ${w}x${h}, ratio=${String.format("%.3f", ratio)}, score=${score.toInt()} (skipped)")
                            bitmap.recycle()
                        }
                    }
                }
                jpegPos = findBytes(buffer, JPEG_SIGNATURE, jpegPos + 1)
            }

            // Search for PNGs
            var pngPos = findBytes(buffer, PNG_SIGNATURE, 0)
            while (pngPos >= 0 && pngPos + 8 < bytesRead) {
                val pngStartInFile = currentPos + pngPos
                val pngData = readPngAtOffset(raf, pngStartInFile, end)
                raf.seek(currentPos + toRead)

                if (pngData != null) {
                    val bitmap = tryDecodeImage(pngData)
                    if (bitmap != null) {
                        val pixelCount = bitmap.width.toLong() * bitmap.height.toLong()
                        imageCount++

                        val score = calculateCoverScore(bitmap, pngStartInFile, imageCount, pixelCount)

                        if (score > bestScore) {
                            if (bestBitmap != null) {
                                bestBitmap.recycle()
                            }
                            bestBitmap = bitmap
                            bestScore = score
                            Log.d(TAG, "[PNG #$imageCount] ${bitmap.width}x${bitmap.height}, score=$score (NEW BEST)")
                        } else {
                            Log.d(TAG, "[PNG #$imageCount] ${bitmap.width}x${bitmap.height}, score=$score (skipped)")
                            bitmap.recycle()
                        }
                    }
                }
                pngPos = findBytes(buffer, PNG_SIGNATURE, pngPos + 1)
            }

            currentPos += bytesRead.toLong()
        }

        if (bestBitmap != null) {
            Log.d(TAG, "Selected best cover: ${bestBitmap.width}x${bestBitmap.height}, score=$bestScore")
        } else {
            Log.w(TAG, "No suitable cover image found")
        }

        return bestBitmap
    }

    /**
     * Calculate a score for how likely an image is to be a book cover
     * Based on KindleUnpack's heuristics and MOBI format standards
     */
    private fun calculateCoverScore(bitmap: Bitmap, _offset: Long, _order: Int, pixelCount: Long): Double {
        val w = bitmap.width
        val h = bitmap.height
        val ratio = if (h > 0) w.toFloat() / h else 0f

        // Hard filters
        if (w >= h) return 0.0
        if (ratio < 0.4f || ratio > 0.9f) return 0.0
        if (pixelCount < 200000) return 0.0

        // Target ratio is 0.667 (2:3) - standard book cover
        val targetRatio = 0.667f
        val ratioDiff = kotlin.math.abs(ratio - targetRatio)

        // Exponential falloff for ratio deviations
        val ratioScore = kotlin.math.exp(-500.0 * ratioDiff * ratioDiff)

        return pixelCount * ratioScore
    }

    /**
     * Read complete JPEG at given offset
     */
    private fun readJpegAtOffset(raf: RandomAccessFile, offset: Long, maxPos: Long): ByteArray? {
        if (offset + 4 > maxPos) return null

        val reader = ByteArrayOutputStream()
        raf.seek(offset)
        val chunkSize = 16 * 1024
        val chunk = ByteArray(chunkSize)
        var totalRead = 0
        var foundEnd = false

        while (totalRead < 2 * 1024 * 1024) {
            val toRead = chunkSize.coerceAtMost((maxPos - offset - totalRead).toInt())
            if (toRead <= 0) break

            val bytesRead = raf.read(chunk, 0, toRead)
            if (bytesRead <= 0) break

            if (totalRead == 0) {
                if (chunk[0] != 0xFF.toByte() || chunk[1] != 0xD8.toByte() || chunk[2] != 0xFF.toByte()) {
                    return null
                }
            }

            for (i in 1 until bytesRead) {
                if ((chunk[i-1].toInt() and 0xFF) == 0xFF && (chunk[i].toInt() and 0xFF) == 0xD9) {
                    reader.write(chunk, 0, i + 1)
                    foundEnd = true
                    break
                }
            }

            if (foundEnd) break
            reader.write(chunk, 0, bytesRead)
            totalRead += bytesRead
        }

        return if (foundEnd) reader.toByteArray() else null
    }

    /**
     * Read complete PNG at given offset
     */
    private fun readPngAtOffset(raf: RandomAccessFile, offset: Long, maxPos: Long): ByteArray? {
        if (offset + 8 > maxPos) return null

        val sig = ByteArray(8)
        raf.seek(offset)
        raf.read(sig)
        if (sig[0] != 0x89.toByte() || sig[1] != 0x50.toByte() ||
            sig[2] != 0x4E.toByte() || sig[3] != 0x47.toByte()) return null

        val reader = ByteArrayOutputStream()
        raf.seek(offset)
        val chunkSize = 8 * 1024
        val chunk = ByteArray(chunkSize)
        var totalRead = 0

        while (totalRead < 2 * 1024 * 1024) {
            val toRead = chunkSize.coerceAtMost((maxPos - offset - totalRead).toInt())
            if (toRead <= 0) break

            val bytesRead = raf.read(chunk, 0, toRead)
            if (bytesRead <= 0) break

            reader.write(chunk, 0, bytesRead)
            totalRead += bytesRead

            val data = reader.toByteArray()
            if (data.size >= 12) {
                val iendCheck = data.size - 12
                if ((data[iendCheck].toInt() and 0xFF) == 0x49 &&
                    (data[iendCheck+1].toInt() and 0xFF) == 0x45 &&
                    (data[iendCheck+2].toInt() and 0xFF) == 0x4E &&
                    (data[iendCheck+3].toInt() and 0xFF) == 0x44) {
                    reader.write(chunk, bytesRead, kotlin.math.min(8, toRead - bytesRead))
                    break
                }
            }
        }

        return reader.toByteArray()
    }

    /**
     * Try to decode image
     */
    private fun tryDecodeImage(data: ByteArray): Bitmap? {
        if (data.isEmpty()) return null

        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
        })
        if (bitmap != null) return bitmap

        // Try zlib decompression
        if (data.size >= 2 && (data[0].toInt() and 0xFF) == 0x78) {
            val secondByte = data[1].toInt() and 0xFF
            if (secondByte == 0x9C || secondByte == 0xDA || secondByte in 0x01..0x7F) {
                try {
                    val decompressed = decompressZlib(data)
                    return BitmapFactory.decodeByteArray(decompressed, 0, decompressed.size, BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.RGB_565
                    })
                } catch (e: Exception) {
                    Log.w(TAG, "Zlib decompression failed: ${e.message}")
                }
            }
        }
        return null
    }

    private fun decompressZlib(data: ByteArray): ByteArray {
        val inflater = java.util.zip.Inflater()
        inflater.setInput(data)
        val buffer = ByteArrayOutputStream()
        val output = ByteArray(8192)

        while (!inflater.finished()) {
            val count = inflater.inflate(output)
            if (count > 0) buffer.write(output, 0, count)
        }
        inflater.end()
        return buffer.toByteArray()
    }

    private fun readBytes(raf: RandomAccessFile, offset: Long, length: Int): ByteArray {
        val buffer = ByteArray(length)
        raf.seek(offset)
        raf.read(buffer)
        return buffer
    }

    private fun readUInt32BE(data: ByteArray, offset: Int): Int {
        if (offset + 4 > data.size) return 0
        return ((data[offset].toInt() and 0xFF) shl 24) or
               ((data[offset + 1].toInt() and 0xFF) shl 16) or
               ((data[offset + 2].toInt() and 0xFF) shl 8) or
               (data[offset + 3].toInt() and 0xFF)
    }

    private fun readUInt16BE(data: ByteArray, offset: Int): Int {
        if (offset + 2 > data.size) return 0
        return ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
    }

    private fun findBytes(data: ByteArray, pattern: ByteArray): Int {
        return findBytes(data, pattern, 0)
    }

    private fun findBytes(data: ByteArray, pattern: ByteArray, startFrom: Int): Int {
        outer@ for (i in startFrom..data.size - pattern.size) {
            for (j in pattern.indices) {
                if (data[i + j] != pattern[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private data class MobiHeaderInfo(
        val offset: Long,
        val isPdb: Boolean
    )

    private companion object {
        const val TAG = "MobiCoverExtractor"

        // Size constants
        const val MOBI_MIN_HEADER_SIZE = 232
        const val MAX_HEADER_READ_SIZE = 2048
        const val PDB_HEADER_SIZE = 1024
        const val MAX_EXTH_SIZE = 4 * 1024 * 1024
        const val MAX_IMAGE_READ_SIZE = 4 * 1024 * 1024

        // Signatures
        val MOBI_SIGNATURE = byteArrayOf('M'.code.toByte(), 'O'.code.toByte(), 'B'.code.toByte(), 'I'.code.toByte())
        val JPEG_SIGNATURE = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte())
    }
}
