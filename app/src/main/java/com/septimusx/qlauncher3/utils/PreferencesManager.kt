package com.septimusx.qlauncher3.utils

import android.content.Context
import android.content.SharedPreferences

/**
 * SharedPreferences 管理类
 */
class PreferencesManager(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(
        PREFS_NAME, Context.MODE_PRIVATE
    )

    companion object {
        private const val PREFS_NAME = "q_launcher_prefs"

        // 首次启动引导对话框标记
        private const val KEY_DEFAULT_LAUNCHER_SHOWN = "default_launcher_shown"

        // 默认阅读器偏好设置
        private const val KEY_PREFERRED_READER_PREFIX = "preferred_reader_"

        // 书籍最后打开时间
        private const val KEY_BOOK_LAST_OPENED_PREFIX = "book_last_opened_"
    }

    /**
     * 是否已显示过设置为默认Launcher的引导对话框
     */
    var hasShownLauncherDialog: Boolean
        get() = prefs.getBoolean(KEY_DEFAULT_LAUNCHER_SHOWN, false)
        set(value) = prefs.edit().putBoolean(KEY_DEFAULT_LAUNCHER_SHOWN, value).apply()

    /**
     * 获取指定格式的默认阅读器包名
     * @param format 文件格式（如 "pdf", "epub"）
     * @return 包名，空字符串表示未设置
     */
    fun getPreferredReader(format: String): String? {
        val key = KEY_PREFERRED_READER_PREFIX + format.lowercase()
        return prefs.getString(key, null)?.takeIf { it.isNotEmpty() }
    }

    /**
     * 设置指定格式的默认阅读器
     * @param format 文件格式（如 "pdf", "epub"）
     * @param packageName 阅读器包名，传 null 表示清除
     */
    fun setPreferredReader(format: String, packageName: String?) {
        val key = KEY_PREFERRED_READER_PREFIX + format.lowercase()
        prefs.edit().putString(key, packageName ?: "").apply()
    }

    /**
     * 清除所有默认阅读器设置
     */
    fun clearPreferredReaders() {
        val editor = prefs.edit()
        prefs.all.keys
            .filter { it.startsWith(KEY_PREFERRED_READER_PREFIX) }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    /**
     * 检查是否首次打开指定格式
     * @param format 文件格式（如 "pdf", "epub"）
     * @return true 表示是首次打开
     */
    fun isFirstOpenFormat(format: String): Boolean {
        val key = KEY_PREFERRED_READER_PREFIX + format.lowercase()
        return !prefs.contains(key)
    }

    /**
     * 记录书籍最后打开时间
     * @param bookPath 书籍文件的绝对路径
     */
    fun setBookLastOpened(bookPath: String) {
        val key = KEY_BOOK_LAST_OPENED_PREFIX + bookPath.hashCode()
        prefs.edit().putLong(key, System.currentTimeMillis()).apply()
    }

    /**
     * 获取书籍最后打开时间
     * @param bookPath 书籍文件的绝对路径
     * @return 最后打开时间（毫秒时间戳），0表示从未打开过
     */
    fun getBookLastOpened(bookPath: String): Long {
        val key = KEY_BOOK_LAST_OPENED_PREFIX + bookPath.hashCode()
        return prefs.getLong(key, 0L)
    }

    /**
     * 获取所有已打开书籍的记录（路径与时间的映射）
     * @return Map<bookHashCode, lastOpenedTime>
     */
    fun getAllOpenedBooks(): Map<String, Long> {
        val result = mutableMapOf<String, Long>()
        prefs.all
            .filterKeys { it.startsWith(KEY_BOOK_LAST_OPENED_PREFIX) }
            .forEach { (key, value) ->
                if (value is Long) {
                    // 提取 hashCode，格式为 "book_last_opened_xxx"
                    val hashCode = key.substringAfter(KEY_BOOK_LAST_OPENED_PREFIX)
                    result[hashCode] = value
                }
            }
        return result
    }
}
