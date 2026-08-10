package com.septimusx.qlauncher3.utils

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File

/**
 * PDF封面提取工具
 *
 * 使用 PdfRenderer 渲染PDF第一页作为封面
 */
class PdfCoverExtractor {

    companion object {
        private const val TAG = "PdfCoverExtractor"
        private const val COVER_WIDTH = 300
        private const val COVER_HEIGHT = 400
    }

    /**
     * 从PDF文件提取封面（第一页）
     *
     * @param file PDF文件
     * @return 封面Bitmap，提取失败返回null
     */
    fun extractCover(file: File): Bitmap? {
        if (!file.exists() || !file.canRead()) {
            Log.w(TAG, "File not exists or cannot read: ${file.path}")
            return null
        }

        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null

        return try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)

            if (renderer.pageCount == 0) {
                Log.w(TAG, "PDF has no pages: ${file.path}")
                return null
            }

            // 打开第一页
            val page = renderer.openPage(0)

            // 计算目标尺寸（保持宽高比）
            val pageWidth = page.width
            val pageHeight = page.height
            val aspectRatio = pageWidth.toFloat() / pageHeight.toFloat()

            val targetWidth = COVER_WIDTH
            val targetHeight = (targetWidth / aspectRatio).toInt()

            // 创建Bitmap
            val bitmap = Bitmap.createBitmap(
                targetWidth,
                targetHeight,
                Bitmap.Config.ARGB_8888
            )

            // 渲染页面
            page.render(
                bitmap,
                null,
                null,
                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
            )

            page.close()

            bitmap
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract PDF cover from ${file.path}", e)
            null
        } finally {
            try {
                renderer?.close()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to close PdfRenderer", e)
            }
            try {
                pfd?.close()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to close ParcelFileDescriptor", e)
            }
        }
    }
}
