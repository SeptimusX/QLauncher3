package com.septimusx.qlauncher3

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.get
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import com.septimusx.qlauncher3.databinding.ActivityMainBinding
import com.septimusx.qlauncher3.ui.apps.AppsFragment
import com.septimusx.qlauncher3.ui.books.BooksFragment
import com.septimusx.qlauncher3.utils.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var preferencesManager: PreferencesManager

    companion object {
        private const val TAG = "MainActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        preferencesManager = PreferencesManager(this)

        setupWallpaper()
        setupViewPager()
        checkDefaultLauncherDialog()

        // e-ink优化：纯黑白主题
        setupEinkTheme()
    }

    private fun setupEinkTheme() {
        // 确保状态栏为黑色
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.WHITE
    }

    private fun setupWallpaper() {
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        window.setBackgroundDrawableResource(android.R.color.white)
    }

    private fun setupViewPager() {
        // Books在前，Apps在后
        val fragments = listOf(BooksFragment(), AppsFragment())
        val adapter = MainPagerAdapter(this, fragments)
        binding.viewPager.adapter = adapter

        // 禁用 ViewPager2 滑动，只能通过点击 Tab 切换
        binding.viewPager.isUserInputEnabled = false

        // 禁用页面切换动画
        binding.viewPager.setPageTransformer { _, _ -> }

        TabLayoutMediator(binding.tabLayout, binding.viewPager) { tab, position ->
            tab.text = if (position == 0) "Books" else "Apps"
        }.attach()

        // Fix tab text size
        fixTabTextSizes()
    }

    private fun fixTabTextSizes() {
        val fixedTextSizeDp = 16f

        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                setAllTabTextSizes(fixedTextSizeDp)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {
                setAllTabTextSizes(fixedTextSizeDp)
            }

            override fun onTabReselected(tab: TabLayout.Tab) {
                setAllTabTextSizes(fixedTextSizeDp)
            }
        })

        // Add view tree observer to catch any layout changes
        binding.tabLayout.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                setAllTabTextSizes(fixedTextSizeDp)
            }
        })

        binding.tabLayout.post {
            setAllTabTextSizes(fixedTextSizeDp)
            startTextSizeCheck(fixedTextSizeDp)
        }
    }

    private val textSizeCheckHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val textSizeCheckRunnable = object : Runnable {
        override fun run() {
            setAllTabTextSizes(currentTargetSize)
            textSizeCheckHandler.postDelayed(this, 200) // Check every 200ms
        }
    }
    private var currentTargetSize = 16f

    private fun startTextSizeCheck(sizeDp: Float) {
        currentTargetSize = sizeDp
        textSizeCheckHandler.post(textSizeCheckRunnable)
    }

    private fun stopTextSizeCheck() {
        textSizeCheckHandler.removeCallbacks(textSizeCheckRunnable)
    }

    private fun setAllTabTextSizes(sizeDp: Float) {
        val selectedPos = binding.tabLayout.selectedTabPosition

        for (i in 0 until binding.tabLayout.tabCount) {
            val tab = binding.tabLayout.getTabAt(i) ?: continue
            val tabView = tab.view ?: continue

            // Set minimum height for tab view to ensure enough space
            tabView.minimumHeight = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                60f,
                resources.displayMetrics
            ).toInt()

            val textSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                sizeDp,
                resources.displayMetrics
            )

            val textViews = findTextViews(tabView)
            for (tv in textViews) {
                // Use COMPLEX_UNIT_PX not default SP
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
                // Selected tab is bold, others are normal
                tv.setTypeface(null, if (i == selectedPos) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                tv.includeFontPadding = true
                tv.letterSpacing = 0f
                // Remove padding from TextView to let gravity handle centering
                tv.setPadding(0, 0, 0, 0)
                // Apply centering
                tv.gravity = android.view.Gravity.CENTER
            }
        }
    }

    private fun findTextViews(root: View): List<TextView> {
        val textViews = mutableListOf<TextView>()
        if (root is TextView) {
            textViews.add(root)
        } else if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                textViews.addAll(findTextViews(root.getChildAt(i)))
            }
        }
        return textViews
    }

    private fun checkDefaultLauncherDialog() {
        if (preferencesManager.hasShownLauncherDialog) return
        lifecycleScope.launch {
            delay(500)
            withContext(Dispatchers.Main) {
                if (!isDefaultLauncher()) showSetDefaultLauncherDialog()
            }
        }
    }

    private fun isDefaultLauncher(): Boolean {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
        }
        val resolveInfo = packageManager.resolveActivity(homeIntent, 0)
        return resolveInfo?.activityInfo?.packageName == packageName
    }

    private fun showSetDefaultLauncherDialog() {
        AlertDialog.Builder(this)
            .setTitle("设置为默认主屏幕")
            .setMessage("建议将本应用设置为默认主屏幕以获得最佳体验。")
            .setPositiveButton("确定") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                } catch (e: ActivityNotFoundException) {
                    try {
                        val fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:$packageName")
                        }
                        startActivity(fallbackIntent)
                    } catch (e2: Exception) {
                        Log.e(TAG, "无法打开应用详情", e2)
                    }
                }
            }
            .setNegativeButton("稍后", null)
            .setNeutralButton("不再提示") { _, _ ->
                preferencesManager.hasShownLauncherDialog = true
            }
            .setOnDismissListener {
                preferencesManager.hasShownLauncherDialog = true
            }
            .show()
    }

    override fun onBackPressed() {
        val selectedTabPosition = binding.tabLayout.selectedTabPosition
        if (selectedTabPosition == 1) {
            val tab = binding.tabLayout.getTabAt(0)
            tab?.select()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val tab = binding.tabLayout.getTabAt(0)
        tab?.select()
    }

    override fun onResume() {
        super.onResume()
        Log.d(TAG, "MainActivity onResume, switching to Books tab")
        val tab = binding.tabLayout.getTabAt(0)
        tab?.select()
    }

    inner class MainPagerAdapter(
        activity: AppCompatActivity,
        private val fragments: List<Fragment>
    ) : FragmentStateAdapter(activity) {

        override fun getItemCount(): Int = fragments.size
        override fun createFragment(position: Int): Fragment = fragments[position]
    }
}
