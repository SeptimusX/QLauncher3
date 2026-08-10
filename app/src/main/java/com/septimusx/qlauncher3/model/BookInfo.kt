package com.septimusx.qlauncher3.model

import android.os.Parcel
import android.os.Parcelable
import java.io.File

/**
 * 电子书信息数据类
 *
 * @param file 书籍文件
 * @param title 书名（优先从元数据提取，否则文件名）
 * @param author 作者（优先从元数据提取，否则"未知"）
 * @param coverPath 封面图片缓存路径
 * @param progress 阅读进度（0-100），无进度则为0
 * @param lastReadTime 最后打开时间（毫秒时间戳），只有实际阅读过才有值
 * @param fileModifiedTime 文件最后修改时间，用于排序新添加的书籍
 */
data class BookInfo(
    val file: File,
    val title: String,
    val author: String = "未知",
    val coverPath: String? = null,
    val progress: Int = 0,
    val lastReadTime: Long = 0L,
    val fileModifiedTime: Long = file.lastModified()
) : Parcelable {
    companion object {
        const val PAGE_SIZE = 12  // 每页12本（4行×3列）

        // 支持的电子书格式
        val SUPPORTED_FORMATS = listOf("epub", "azw3", "pdf", "mobi", "azw", "prc")

        @JvmField
        val CREATOR = object : Parcelable.Creator<BookInfo> {
            override fun createFromParcel(parcel: Parcel): BookInfo {
                return BookInfo(
                    file = File(parcel.readString() ?: ""),
                    title = parcel.readString() ?: "",
                    author = parcel.readString() ?: "未知",
                    coverPath = parcel.readString(),
                    progress = parcel.readInt(),
                    lastReadTime = parcel.readLong(),
                    fileModifiedTime = parcel.readLong()
                )
            }

            override fun newArray(size: Int): Array<BookInfo?> {
                return arrayOfNulls(size)
            }
        }

        /**
         * 获取书籍格式
         */
        fun getFormat(file: File): String {
            return file.extension.lowercase()
        }

        /**
         * 检查是否为支持的格式
         */
        fun isSupportedFormat(file: File): Boolean {
            return SUPPORTED_FORMATS.contains(getFormat(file))
        }

        /**
         * 获取MIME类型
         * 注意：为了让 neo reader (com.onyx.kreader) 正确识别，使用系统的 MIME type 映射
         */
        fun getMimeType(format: String): String {
            return when (format.lowercase()) {
                "pdf" -> "application/pdf"
                "epub" -> "application/epub+zip"
                // 所有 mobi 系列格式都使用标准的 mobipocket MIME type
                // neo reader 支持这个 MIME type
                "mobi", "prc", "azw", "azw3" -> "application/x-mobipocket-ebook"
                else -> "application/octet-stream"
            }
        }
    }

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(file.absolutePath)
        parcel.writeString(title)
        parcel.writeString(author)
        parcel.writeString(coverPath)
        parcel.writeInt(progress)
        parcel.writeLong(lastReadTime)
        parcel.writeLong(fileModifiedTime)
    }

    override fun describeContents(): Int {
        return 0
    }

    /**
     * 是否已读（进度 > 0）
     */
    val isRead: Boolean
        get() = progress > 0

    /**
     * 支持的格式
     */
    val format: String
        get() = getFormat(file)

    /**
     * MIME类型
     */
    val mimeType: String
        get() = getMimeType(format)
}
