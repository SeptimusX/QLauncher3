package com.septimusx.qlauncher3.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.annotation.DrawableRes
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * EPUB元数据提取工具 - 手动解析EPUB文件
 *
 * 不依赖第三方EPUB库，直接解析ZIP结构
 */
class EpubMetadataExtractor {

    companion object {
        private const val TAG = "EpubMetadataExtractor"

        /**
         * EPUB元数据数据类
         */
        data class EpubMetadata(
            val title: String,
            val author: String,
            val coverImage: ByteArray? = null
        )
    }

    /**
     * 从EPUB文件提取元数据
     *
     * @param file EPUB文件
     * @return 元数据对象，提取失败返回null
     */
    fun extractMetadata(file: File): EpubMetadata? {
        return try {
            if (!file.exists() || !file.canRead()) {
                Log.w(TAG, "File not exists or cannot read: ${file.path}")
                return null
            }

            file.inputStream().use { fis ->
                BufferedInputStream(fis).use { bis ->
                    val zipInputStream = ZipInputStream(bis)
                    extractFromZip(zipInputStream)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract EPUB metadata from ${file.path}", e)
            null
        }
    }

    /**
     * 从ZIP流提取元数据
     */
    private fun extractFromZip(zipInputStream: ZipInputStream): EpubMetadata? {
        var opfPath: String? = null
        var coverImagePath: String? = null
        var title = ""
        var author = ""
        val manifestItems = mutableMapOf<String, String>() // id -> href

        // 第一次遍历：查找 container.xml 和构建manifest
        val zipEntries = mutableListOf<ZipEntryWrapper>()
        zipInputStream.use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val entryBytes = zis.readBytes()
                zipEntries.add(ZipEntryWrapper(entry.name, entryBytes))
                zis.closeEntry()
            }
        }

        // 查找并解析 container.xml
        for (zipEntry in zipEntries) {
            if (zipEntry.name.contains("container.xml", ignoreCase = true)) {
                opfPath = parseContainerXml(String(zipEntry.data))
                break
            }
        }

        if (opfPath == null) {
            Log.w(TAG, "container.xml not found")
            return null
        }

        // 规范化OPF路径（处理相对路径）
        opfPath = normalizePath(opfPath)

        // 查找并解析 OPF 文件
        for (zipEntry in zipEntries) {
            if (zipEntry.name.endsWith(opfPath!!, ignoreCase = true)) {
                val opfResult = parseOpf(String(zipEntry.data))
                title = opfResult.title
                author = opfResult.author
                coverImagePath = opfResult.coverId
                manifestItems.putAll(opfResult.manifest)
                break
            }
        }

        // 查找封面图像
        var coverImageData: ByteArray? = null
        Log.d(TAG, "查找封面: coverId=$coverImagePath, manifest keys=${manifestItems.keys.take(5)}")
        if (coverImagePath != null && coverImagePath in manifestItems) {
            val coverHref = manifestItems[coverImagePath]!!
            val normalizedCoverPath = normalizePath(coverHref)
            Log.d(TAG, "Found cover in manifest: coverHref=$coverHref, normalized=$normalizedCoverPath")

            // 尝试从相对于OPF的路径或根目录查找
            for (zipEntry in zipEntries) {
                val entryName = normalizePath(zipEntry.name)
                if (entryName.endsWith(normalizedCoverPath) ||
                    zipEntry.name.endsWith(coverHref)) {
                    Log.d(TAG, "Found cover image in ZIP: ${zipEntry.name}")
                    coverImageData = zipEntry.data
                    break
                }
            }
        } else {
            Log.w(TAG, "Cover not found in manifest: coverId=$coverImagePath")
        }
        Log.d(TAG, "Cover extraction result: ${if (coverImageData != null) "SUCCESS (${coverImageData.size} bytes)" else "NULL"}")

        // 使用文件名作为后备标题
        if (title.isEmpty()) {
            // 尝试从文件名提取
            val fileName = opfPath?.substringAfterLast('/')?.substringBeforeLast(".opf") ?: ""
            title = fileName
        }

        return EpubMetadata(
            title = title,
            author = author.takeIf { it.isNotEmpty() } ?: "未知",
            coverImage = coverImageData
        )
    }

    /**
     * 解析 container.xml，获取 OPF 文件路径
     */
    private fun parseContainerXml(xmlContent: String): String? {
        return try {
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = false
            val parser = factory.newPullParser()
            parser.setInput(xmlContent.reader())

            var opfPath: String? = null
            var eventType = parser.eventType

            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    when (parser.name.lowercase()) {
                        "rootfile" -> {
                            opfPath = parser.getAttributeValue(null, "full-path")
                        }
                    }
                }
                eventType = parser.next()
            }
            opfPath
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse container.xml", e)
            null
        }
    }

    /**
     * OPF 解析结果
     */
    private data class OpfParseResult(
        val title: String,
        val author: String,
        val coverId: String?,
        val manifest: Map<String, String>
    )

    /**
     * 解析 OPF 文件，提取标题、作者和封面信息
     */
    private fun parseOpf(xmlContent: String): OpfParseResult {
        return try {
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = true
            val parser = factory.newPullParser()
            parser.setInput(xmlContent.reader())

            var title = ""
            var author = ""
            var coverId: String? = null
            val manifest = mutableMapOf<String, String>()

            var inMetadata = false
            var inTitle = false
            var inCreator = false
            var inManifest = false
            var eventType = parser.eventType

            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tagName = parser.name.lowercase()
                        when {
                            tagName == "metadata" -> inMetadata = true
                            tagName == "title" && inMetadata -> inTitle = true
                            tagName.contains("creator") && inMetadata -> inCreator = true
                            tagName == "manifest" -> inManifest = true
                            tagName == "item" && inManifest -> {
                                val itemId = parser.getAttributeValue(null, "id")
                                val itemHref = parser.getAttributeValue(null, "href")
                                if (itemId != null && itemHref != null) {
                                    manifest[itemId.lowercase()] = itemHref
                                }
                            }
                            tagName == "meta" && inMetadata -> {
                                val name = parser.getAttributeValue(null, "name")
                                if (name == "cover") {
                                    coverId = parser.getAttributeValue(null, "content")?.lowercase()
                                }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inTitle) {
                            title = parser.text?.trim() ?: ""
                        } else if (inCreator) {
                            author = parser.text?.trim() ?: ""
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tagName = parser.name.lowercase()
                        when {
                            tagName == "metadata" -> inMetadata = false
                            tagName == "title" -> inTitle = false
                            tagName.contains("creator") -> inCreator = false
                            tagName == "manifest" -> inManifest = false
                        }
                    }
                }
                eventType = parser.next()
            }

            OpfParseResult(title, author, coverId, manifest)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse OPF", e)
            OpfParseResult("", "", null, emptyMap())
        }
    }

    /**
     * 规范化路径，去除 ../
     */
    private fun normalizePath(path: String): String {
        val parts = path.split("/")
        val result = mutableListOf<String>()
        for (part in parts) {
            when (part) {
                "", "." -> continue
                ".." -> {
                    if (result.isNotEmpty()) result.removeLast()
                }
                else -> result.add(part)
            }
        }
        return result.joinToString("/")
    }

    /**
     * ZIP条目包装类
     */
    private data class ZipEntryWrapper(
        val name: String,
        val data: ByteArray
    )

    /**
     * 将字节数组转换为Bitmap
     */
    fun bytesToBitmap(bytes: ByteArray?): Bitmap? {
        return try {
            bytes?.let {
                BitmapFactory.decodeByteArray(it, 0, it.size)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode bitmap from bytes", e)
            null
        }
    }

    /**
     * 缩放Bitmap到指定尺寸
     */
    fun scaleBitmap(bitmap: Bitmap, maxWidth: Int, maxHeight: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height

        val scaleWidth = maxWidth.toFloat() / width
        val scaleHeight = maxHeight.toFloat() / height
        val scale = minOf(scaleWidth, scaleHeight)

        val matrix = android.graphics.Matrix()
        matrix.postScale(scale, scale)

        return Bitmap.createBitmap(bitmap, 0, 0, width, height, matrix, true)
    }
}
