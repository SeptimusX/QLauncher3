package com.septimusx.qlauncher3.ui.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.septimusx.qlauncher3.model.AppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Apps分页数据源 - 获取设备上已安装的可启动应用
 */
class AppsPagingSource(
    private val context: Context,
    private val packageManager: PackageManager
) : PagingSource<Int, AppInfo>() {

    private val mainIntent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
    }

    /**
     * 缓存所有应用信息
     */
    private var allApps: List<AppInfo>? = null

    /**
     * 获取所有可启动应用
     */
    private suspend fun getAllApps(): List<AppInfo> {
        allApps?.let { return it }

        return withContext(Dispatchers.IO) {
            val apps = mutableListOf<AppInfo>()
            val resolveInfoList = packageManager.queryIntentActivities(mainIntent, 0)

            for (info in resolveInfoList) {
                try {
                    val packageName = info.activityInfo.packageName
                    val appName = info.loadLabel(packageManager).toString()
                    val icon = info.loadIcon(packageManager)
                    val launchIntent = packageManager.getLaunchIntentForPackage(packageName)

                    if (launchIntent != null) {
                        apps.add(AppInfo(packageName, appName, icon, launchIntent))
                    }
                } catch (e: Exception) {
                    // 忽略加载失败的应用
                    continue
                }
            }

            // 按应用名称排序
            apps.sortBy { it.label }

            allApps = apps
            apps
        }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, AppInfo> {
        return try {
            val allApps = getAllApps()
            val pageSize = AppInfo.PAGE_SIZE
            val key = params.key ?: 0

            val fromIndex = key * pageSize
            val toIndex = minOf((key + 1) * pageSize, allApps.size)

            val apps = if (fromIndex < allApps.size) {
                allApps.subList(fromIndex, toIndex)
            } else {
                emptyList()
            }

            LoadResult.Page(
                data = apps,
                prevKey = if (key == 0) null else key - 1,
                nextKey = if (toIndex >= allApps.size) null else key + 1
            )
        } catch (e: Exception) {
            LoadResult.Error(e)
        }
    }

    override fun getRefreshKey(state: PagingState<Int, AppInfo>): Int? {
        return state.anchorPosition?.let { anchorPosition ->
            state.closestPageToPosition(anchorPosition)?.prevKey?.plus(1)
                ?: state.closestPageToPosition(anchorPosition)?.nextKey?.minus(1)
        }
    }

    /**
     * 刷新应用列表
     */
    fun refresh() {
        allApps = null
    }
}
