package com.septimusx.qlauncher3.ui.apps

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.viewpager2.widget.ViewPager2
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.septimusx.qlauncher3.R
import com.septimusx.qlauncher3.adapter.AppsPagingAdapter
import com.septimusx.qlauncher3.databinding.FragmentAppsBinding
import com.septimusx.qlauncher3.model.AppInfo
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class AppsFragment : Fragment() {

    companion object {
        private const val TAG = "AppsFragment"
        private const val ITEMS_PER_PAGE = 16 // 每页显示16个应用（4列 x 4行）
    }

    private var _binding: FragmentAppsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: AppsViewModel by viewModels()

    // 分页状态
    private var allAppsList: List<AppInfo> = emptyList()
    private var currentPage = 0
    private var totalPages = 0

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAppsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        Log.d(TAG, "AppsFragment.onViewCreated()")

        // 配置 ViewPager
        binding.viewPager.orientation = ViewPager2.ORIENTATION_HORIZONTAL
        binding.viewPager.offscreenPageLimit = 1

        observeData()

        // 监听 ViewPager 页面变化
        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPage = position
                binding.tvPageInfo.text = "${currentPage + 1} / $totalPages"
            }
        })
    }

    /**
     * 观察数据变化
     */
    private fun observeData() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.appsListFlow.collectLatest { apps: List<AppInfo> ->
                    Log.d(TAG, "Received ${apps.size} apps")
                    allAppsList = apps
                    totalPages = (allAppsList.size + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE
                    if (totalPages == 0) totalPages = 1
                    Log.d(TAG, "Total apps: ${allAppsList.size}, pages: $totalPages")
                    currentPage = 0
                    updateViewPager()
                }
            }
        }
    }

    private fun updateViewPager() {
        Log.d(TAG, "updateViewPager: apps=${allAppsList.size}, pages=$totalPages")

        // 为每个应用启动 Intent 添加 FLAG_ACTIVITY_NEW_TASK 标记
        allAppsList.forEach { it.launchIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

        binding.viewPager.adapter = AppPagerAdapter(
            this,
            allAppsList.map { it.packageName }.toTypedArray(),
            allAppsList.map { it.label }.toTypedArray(),
            ITEMS_PER_PAGE
        ) { packageName, label ->
            val app = allAppsList.find { it.packageName == packageName }
            app?.launchIntent?.let { startActivity(it) }
        }

        binding.tvPageInfo.text = "1 / $totalPages"

        Log.d(TAG, "ViewPager adapter set, item count: ${binding.viewPager.adapter?.itemCount}")
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    class AppPagerAdapter(
        fragment: Fragment,
        private val allPackages: Array<String>,
        private val allLabels: Array<String>,
        private val itemsPerPage: Int,
        private val onAppClick: (String, String) -> Unit
    ) : FragmentStateAdapter(fragment) {

        override fun getItemCount(): Int {
            return if (allPackages.isEmpty()) 0
            else (allPackages.size + itemsPerPage - 1) / itemsPerPage
        }

        override fun createFragment(position: Int): Fragment {
            Log.d("AppPagerAdapter", "Creating fragment at position $position, total items: ${allPackages.size}")
            val startIndex = position * itemsPerPage
            val endIndex = (startIndex + itemsPerPage).coerceAtMost(allPackages.size)
            val pagePackages = allPackages.sliceArray(startIndex until endIndex)
            val pageLabels = allLabels.sliceArray(startIndex until endIndex)
            Log.d("AppPagerAdapter", "Page items: ${pagePackages.size}")
            return AppPageFragment.newInstance(pagePackages, pageLabels, onAppClick)
        }
    }

    class AppPageFragment : Fragment() {
        companion object {
            const val PACKAGES_ARRAY = "packages_array"
            const val LABELS_ARRAY = "labels_array"
            fun newInstance(
                packages: Array<String>,
                labels: Array<String>,
                onAppClick: (String, String) -> Unit
            ): AppPageFragment {
                Log.d("AppPageFragment", "newInstance with ${packages.size} apps")
                return AppPageFragment().apply {
                    arguments = Bundle().apply {
                        putStringArray(PACKAGES_ARRAY, packages)
                        putStringArray(LABELS_ARRAY, labels)
                    }
                    this.onAppClick = onAppClick
                }
            }
        }

        private var onAppClick: ((String, String) -> Unit)? = null

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
            return RecyclerView(requireContext()).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                clipToPadding = false
                setPadding(8, 8, 8, 8)
            }
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            val recyclerView = view as RecyclerView
            val packages = arguments?.getStringArray(PACKAGES_ARRAY) ?: emptyArray()
            val labels = arguments?.getStringArray(LABELS_ARRAY) ?: emptyArray()

            val items = packages.mapIndexed { index, pkg ->
                Pair(pkg, labels.getOrElse(index) { "" })
            }

            Log.d("AppPageFragment", "onViewCreated with ${items.size} apps")

            recyclerView.layoutManager = GridLayoutManager(requireContext(), 4)
            recyclerView.adapter = AppSimpleAdapter(items) { onAppClick?.invoke(it.first, it.second) }
            recyclerView.isNestedScrollingEnabled = false
        }
    }

    class AppSimpleAdapter(
        private val items: List<Pair<String, String>>,
        private val onItemClick: (Pair<String, String>) -> Unit
    ) : RecyclerView.Adapter<AppSimpleAdapter.AppViewHolder>() {

        class AppViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
            Log.d("AppSimpleAdapter", "onCreateViewHolder called")
            return AppViewHolder(LayoutInflater.from(parent.context)
                .inflate(R.layout.simple_app_item, parent, false))
        }

        override fun getItemCount(): Int {
            Log.d("AppSimpleAdapter", "getItemCount: ${items.size}")
            return items.size
        }

        override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
            val item = items[position]
            val (packageName, label) = item

            // Set app name
            (holder.itemView.findViewById<TextView>(R.id.app_name_text)).apply {
                text = label
            }

            // Load app icon using PackageManager
            try {
                val packageManager = holder.itemView.context.packageManager
                val appInfo = packageManager.getApplicationInfo(packageName, 0)
                val icon = packageManager.getApplicationIcon(appInfo)
                (holder.itemView.findViewById<ImageView>(android.R.id.icon)).apply {
                    setImageDrawable(icon)
                    background = null
                }
            } catch (e: Exception) {
                // Keep default background if icon loading fails
            }

            holder.itemView.setOnClickListener { onItemClick(item) }
        }
    }
}
