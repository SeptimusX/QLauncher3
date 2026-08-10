package com.septimusx.qlauncher3.utils

import android.util.Log
import java.io.File
import java.util.regex.Pattern

/**
 * 书籍阅读进度读取工具
 *
 * 从KOReader或AlReader的配置文件读取阅读进度
 */
class BookProgressReader {

    companion object {
        private const val TAG = "BookProgressReader"

        // KOReader进度占位符
        private const val KOREADER_PROGRESS_PLACEHOLDER = 0

        // KOReader: metadata.pdf.lua 路径模式
        // ${filename}.sdr/metadata.pdf.lua
        private const val KOREADER_METADATA_DIR_SUFFIX = ".sdr"
        private const val KOREADER_METADATA_FILE = "metadata.pdf.lua"
    }

    /**
     * 阅读进度数据
     */
    data class ReadingProgress(
        val percentFinished: Int,  // 阅读进度百分比 (0-100)
        val lastReadTime: Long = 0L,  // 最后阅读时间 (毫秒时间戳)，没有阅读记录时为0
        val currentPage: Int = 0,  // 当前页码
        val totalPages: Int = 0  // 总页数
    )

    /**
     * 读取书籍阅读进度
     *
     * @param bookFile 书籍文件
     * @return 阅读进度数据，无法读取时返回默认值
     */
    fun readProgress(bookFile: File): ReadingProgress {
        val format = bookFile.extension.lowercase()

        return when (format) {
            "pdf" -> readPdfProgress(bookFile)
            "epub" -> readEpubProgress(bookFile)
            "mobi", "azw3" -> readEpubProgress(bookFile)  // 使用相同的进度读取逻辑
            else -> ReadingProgress(0, 0L)
        }
    }

    /**
     * 读取PDF进度 - 从KOReader配置文件
     *
     * KOReader存储位置:
     * /storage/emulated/0/Books/${filename}.sdr/metadata.pdf.lua
     */
    private fun readPdfProgress(pdfFile: File): ReadingProgress {
        // 构建KOReader元数据文件路径
        val parentDir = pdfFile.parentFile
        val pdfDirName = pdfFile.nameWithoutExtension
        val metadataDir = File(parentDir, "${pdfDirName}${KOREADER_METADATA_DIR_SUFFIX}")
        val metadataFile = File(metadataDir, KOREADER_METADATA_FILE)

        if (!metadataFile.exists()) {
            Log.d(TAG, "KOReader metadata not found for ${pdfFile.name}: ${metadataFile.path}")
            return ReadingProgress(0, 0L)
        }

        return try {
            val content = metadataFile.readText()
            val progress = parseKoreaderMetadata(content, 0L)
            Log.d(TAG, "Read progress for ${pdfFile.name}: ${progress.percentFinished}%, lastTime: ${progress.lastReadTime}")
            progress
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read KOReader metadata for ${pdfFile.name}", e)
            ReadingProgress(0, 0L)
        }
    }

    /**
     * 读取EPUB进度 - 从AlReader配置文件
     *
     * AlReader可能的位置:
     * /AlReader/Sync/
     * /Android/data/com.alreader/files/
     */
    private fun readEpubProgress(epubFile: File): ReadingProgress {
        val bookName = epubFile.nameWithoutExtension

        // 尝试查找AlReader的bookmarks.txt
        val possiblePaths = listOf(
            // 外部存储路径
            File(android.os.Environment.getExternalStorageDirectory(), "AlReader/Sync"),
            File(android.os.Environment.getExternalStorageDirectory(), ".AlReader"),
            // 应用数据路径
            File(android.os.Environment.getExternalStorageDirectory(), "Android/data/com.alreader/files"),
            File(android.os.Environment.getExternalStorageDirectory(), "Android/data/com.alreader.azw3/files"),
            File(android.os.Environment.getExternalStorageDirectory(), "Android/data/com.alreader.lite/files")
        )

        for (baseDir in possiblePaths) {
            if (!baseDir.exists()) continue

            val bookmarksFile = File(baseDir, "bookmarks.txt")
            if (!bookmarksFile.exists()) continue

            try {
                val content = bookmarksFile.readText()
                val progress = parseAlReaderBookmarks(content, bookName, 0L)
                if (progress.percentFinished > 0) {
                    return progress
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read AlReader bookmarks from ${bookmarksFile.path}", e)
            }
        }

        return ReadingProgress(0, 0L)
    }

    /**
     * 解析KOReader的metadata.pdf.lua文件
     *
     * 示例内容:
     * doc_pages = 250
     * percent_finished = 0.45
     * last_time = 1703123456
     */
    private fun parseKoreaderMetadata(content: String, defaultTime: Long): ReadingProgress {
        var pageCount = 0
        var percentFinished = 0.0
        var lastTime = defaultTime
        var currentPage = 0

        content.lines().forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed.startsWith("doc_pages") -> {
                    pageCount = extractNumber(trimmed)?.toIntOrNull() ?: 0
                }
                trimmed.startsWith("percent_finished") -> {
                    val value = extractNumber(trimmed)?.toDoubleOrNull() ?: 0.0
                    percentFinished = value
                }
                trimmed.startsWith("last_time") -> {
                    val value = extractNumber(trimmed)?.toLongOrNull() ?: defaultTime
                    lastTime = value * 1000  // 转换为毫秒
                }
                trimmed.startsWith("page") || trimmed.contains("cur_page") -> {
                    currentPage = extractNumber(trimmed)?.toIntOrNull() ?: 0
                }
            }
        }

        return ReadingProgress(
            percentFinished = (percentFinished * 100).toInt().coerceIn(0, 100),
            lastReadTime = lastTime,
            currentPage = currentPage,
            totalPages = pageCount
        )
    }

    /**
     * 解析AlReader的bookmarks.txt文件
     *
     * 格式示例（简化）:
     * [BookName]
     * pos=12345
     * progress=45.5
     */
    private fun parseAlReaderBookmarks(content: String, bookName: String, defaultTime: Long): ReadingProgress {
        var currentBook = ""
        var progress = 0.0
        var lastTime = defaultTime
        var currentPage = 0
        var totalPages = 0

        content.lines().forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed.startsWith("[") && trimmed.endsWith("]") -> {
                    currentBook = trimmed.substring(1, trimmed.length - 1)
                    result.reset()
                }
                trimmed.startsWith("pos=") -> {
                    currentPage = extractNumber(trimmed)?.toIntOrNull() ?: 0
                }
                trimmed.startsWith("progress=") -> {
                    progress = extractNumber(trimmed)?.toDoubleOrNull() ?: 0.0
                }
                trimmed.startsWith("total=") -> {
                    totalPages = extractNumber(trimmed)?.toIntOrNull() ?: 0
                }
                trimmed.startsWith("time=") || trimmed.startsWith("lasttime=") -> {
                    lastTime = extractNumber(trimmed)?.toLongOrNull() ?: defaultTime
                    if (lastTime < 10000000000) {
                        lastTime *= 1000  // 可能是秒，转换为毫秒
                    }
                }
            }
        }

        return ReadingProgress(
            percentFinished = progress.toInt().coerceIn(0, 100),
            lastReadTime = lastTime,
            currentPage = currentPage,
            totalPages = totalPages
        )
    }

    /**
     * 从字符串中提取数字
     */
    private fun extractNumber(str: String): String? {
        val pattern = Pattern.compile("[-+]?[0-9]*\\.?[0-9]+")
        val matcher = pattern.matcher(str)
        return if (matcher.find()) {
            matcher.group()
        } else {
            null
        }
    }

    /**
     * 辅助对象用于跟踪当前书籍
     */
    data class ParseResult(
        var progress: Double = 0.0,
        var lastTime: Long = 0L,
        var currentPage: Int = 0,
        var totalPages: Int = 0
    ) {
        fun reset() {
            progress = 0.0
            lastTime = 0L
            currentPage = 0
            totalPages = 0
        }
    }

    private var result = ParseResult()
}
