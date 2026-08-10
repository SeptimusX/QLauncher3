package com.septimusx.qlauncher3.ui.apps

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.septimusx.qlauncher3.model.AppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppsViewModel(application: Application) : AndroidViewModel(application) {

    private val packageManager = application.packageManager

    private val allAppsFlow = MutableStateFlow<List<AppInfo>>(emptyList())

    // 直接暴露应用列表的 Flow，用于分页显示
    val appsListFlow: Flow<List<AppInfo>> = allAppsFlow

    val appsFlow: Flow<PagingData<AppInfo>> = Pager(
        config = PagingConfig(
            pageSize = AppInfo.PAGE_SIZE,
            enablePlaceholders = false,
            prefetchDistance = AppInfo.PAGE_SIZE / 2
        ),
        pagingSourceFactory = {
            AppsPagingSource(getApplication(), packageManager)
        }
    ).flow.cachedIn(viewModelScope)

    init {
        // 在初始化时加载应用列表
        viewModelScope.launch {
            val apps = loadApps()
            allAppsFlow.value = apps
        }
    }

    fun refreshApps() {
        viewModelScope.launch {
            val apps = loadApps()
            allAppsFlow.value = apps
        }
    }

    private suspend fun loadApps(): List<AppInfo> = withContext(Dispatchers.IO) {
        val apps = mutableListOf<AppInfo>()
        val startTime = System.currentTimeMillis()

        // 使用更高效的查询：只获取应用基本信息
        val packages = packageManager.getInstalledApplications(
            PackageManager.GET_META_DATA
        )

        for (appInfo in packages) {
            val packageName = appInfo.packageName

            // 跳过没有启动意图的应用（通常是系统应用）
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent == null) continue

            // 跳过当前 launcher 应用
            if (packageName == "com.septimusx.qlauncher3") continue

            try {
                val label = appInfo.loadLabel(packageManager).toString()
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

                // 不预加载图标，在适配器中动态加载以提高性能
                apps.add(AppInfo(packageName, label, null, launchIntent))
            } catch (e: Exception) {
                Log.w("AppsViewModel", "Error loading app $packageName: ${e.message}")
            }
        }

        // 按应用名排序
        val sorted = apps.sortedBy { it.label.lowercase() }
        val elapsed = System.currentTimeMillis() - startTime
        Log.d("AppsViewModel", "Loaded ${sorted.size} apps in ${elapsed}ms")
        sorted
    }
}
