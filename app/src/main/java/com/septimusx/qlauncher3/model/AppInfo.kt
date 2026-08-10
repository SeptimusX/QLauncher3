package com.septimusx.qlauncher3.model

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes

/**
 * 已安装应用信息数据类
 *
 * @param packageName 应用包名
 * @param label 应用显示名称
 * @param icon 应用图标
 * @param launchIntent 启动应用的Intent
 */
data class AppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable? = null,
    val launchIntent: Intent? = null
) {
    companion object {
        const val PAGE_SIZE = 20  // 每页20个APP（5行×4列）
    }
}
