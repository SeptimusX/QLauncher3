package com.septimusx.qlauncher3.utils

import android.util.Log
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentInformation
import java.io.File

/**
 * 使用Apache PDFBox Android提取PDF元数据
 * 这是一个更可靠的PDF元数据提取方式
 */
object PdfBoxMetadataExtractor {

    private const val TAG = "PdfBoxMetadataExtractor"

    /**
     * PDF元数据信息
     */
    data class PdfMetadata(
        val title: String = "",
        val author: String = ""
    )

    /**
     * 从PDF文件中提取元数据
     *
     * @param file PDF文件
     * @return PdfMetadata对象，包含标题和作者信息
     */
    fun extractMetadata(file: File): PdfMetadata? {
        if (!file.exists() || !file.isFile || !file.canRead()) {
            Log.w(TAG, "PDF文件不存在或无法读取: ${file.absolutePath}")
            return null
        }

        return try {
            PDDocument.load(file).use { document ->
                val info = document.documentInformation
                if (info != null) {
                    val title = info.title ?: ""
                    val author = info.author ?: ""

                    Log.d(TAG, "PDFBox提取成功 - 标题: '$title', 作者: '$author'")
                    Log.d(TAG, "文档标题: '${info.title}'")
                    Log.d(TAG, "文档作者: '${info.author}'")
                    Log.d(TAG, "创建者: '${info.creator}'")
                    Log.d(TAG, "制作者: '${info.producer}'")
                    Log.d(TAG, "主题: '${info.subject}'")
                    Log.d(TAG, "关键词: '${info.keywords}'")

                    PdfMetadata(
                        title = cleanMetadataValue(title),
                        author = cleanMetadataValue(author)
                    )
                } else {
                    Log.w(TAG, "PDF没有文档信息 (documentInformation为空)")
                    null
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "PDFBox提取PDF元数据失败: ${file.name}", e)
            null
        }
    }

    /**
     * 获取详细的PDF信息用于调试
     */
    fun getDetailedInfo(file: File): String {
        if (!file.exists() || !file.isFile) {
            return "文件不存在或无法读取"
        }

        return try {
            PDDocument.load(file).use { document ->
                val info = document.documentInformation
                val sb = StringBuilder()

                sb.append("=== PDF基本信息 ===\n")
                sb.append("页数: ${document.numberOfPages}\n")

                if (info != null) {
                    sb.append("\n=== 文档信息 ===\n")
                    sb.append("标题: '${info.title}'\n")
                    sb.append("作者: '${info.author}'\n")
                    sb.append("创建者: '${info.creator}'\n")
                    sb.append("制作者: '${info.producer}'\n")
                    sb.append("主题: '${info.subject}'\n")
                    sb.append("关键词: '${info.keywords}'\n")
                    sb.append("创建日期: '${info.creationDate}'\n")
                    sb.append("修改日期: '${info.modificationDate}'\n")
                } else {
                    sb.append("\n文档信息: 空\n")
                }

                // 尝试获取XMP元数据
                try {
                    val metadataStream = document.documentCatalog?.metadata
                    if (metadataStream != null) {
                        val metadataBytes = metadataStream.toByteArray()
                        sb.append("\n=== 元数据流 ===\n")
                        sb.append("长度: ${metadataBytes.size} bytes\n")

                        // 尝试UTF-8解码
                        val metadataStr = try {
                            String(metadataBytes,Charsets.UTF_8)
                        } catch (_: Exception) {
                            String(metadataBytes, Charsets.ISO_8859_1)
                        }

                        // 检查是否包含XMP标记
                        if (metadataStr.contains("<?xpacket") || metadataStr.contains("<x:xmpmeta")) {
                            sb.append("包含XMP元数据\n")
                            sb.append("前500字符:\n${metadataStr.take(500)}\n")
                        } else {
                            sb.append("不包含XMP标记\n")
                            sb.append("前200字符: ${metadataStr.take(200)}\n")
                        }
                    }
                } catch (e: Exception) {
                    sb.append("\n元数据流读取失败: ${e.message}\n")
                }

                sb.toString()
            }
        } catch (e: Exception) {
            "错误: ${e.message}"
        }
    }

    /**
     * 清理元数据值
     */
    private fun cleanMetadataValue(value: String): String {
        return value
            .trim()
            .replace(Regex("\\s+"), " ")  // 标准化空白字符
            .replace(Regex("\\p{Cntrl}"), "")  // 移除控制字符
    }
}
