package com.septimusx.qlauncher3.utils

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.fragment.app.Fragment
import kotlin.coroutines.resume

/**
 * 权限工具类 - 处理Android 13+的存储权限
 */
object PermissionUtils {

    /**
     * Android 13 (API 33) 及以上需要分区存储权限
     * 以下版本需要旧的 READ_EXTERNAL_STORAGE
     */
    val REQUIRED_PERMISSIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // Android 13+: 分别的媒体权限
        arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
            // 音频不是必需的，因为我们主要处理PDF/EPUB等电子书
        )
    } else {
        // Android 12 及以下: 传统的存储权限
        arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE
        )
    }

    /**
     * 检查是否有所有必需权限
     */
    fun hasAllPermissions(context: Context): Boolean {
        return REQUIRED_PERMISSIONS.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * 检查单个权限
     */
    fun hasPermission(context: Context, permission: String): Boolean {
        // Android 13+ 的权限处理
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // 新的分区权限需要使用实际方法检查
            when (permission) {
                Manifest.permission.READ_EXTERNAL_STORAGE -> return true // 不再需要此权限
            }
        }
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 尝试访问Books目录（无论权限如何）
     * 对于某些设备，可能需要特殊处理
     */
    fun canAccessBooksDirectory(context: Context): Boolean {
        // 尝试读取环境变量获取 Books 目录
        val booksDir = java.io.File(
            android.os.Environment.getExternalStorageDirectory(),
            "Books"
        )

        // 检查目录是否存在
        return if (booksDir.exists()) {
            // 尝试列出文件
            try {
                booksDir.listFiles() != null
            } catch (e: Exception) {
                false
            }
        } else {
            true // 目录不存在不算权限问题
        }
    }
}

/**
 * Fragment 权限请求扩展
 */
suspend fun Fragment.requestStoragePermissions(): Boolean = suspendCancellableCoroutine { continuation ->
    val permissions = PermissionUtils.REQUIRED_PERMISSIONS

    // 如果已有权限，直接返回成功
    if (PermissionUtils.hasAllPermissions(requireContext())) {
        continuation.resume(true)
        return@suspendCancellableCoroutine
    }

    // 请求权限
    val launcher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val allGranted = result.values.all { it }
        continuation.resume(allGranted)
    }

    launcher.launch(permissions)
}
