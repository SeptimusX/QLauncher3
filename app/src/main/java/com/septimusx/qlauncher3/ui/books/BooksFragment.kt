package com.septimusx.qlauncher3.ui.books

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.septimusx.qlauncher3.R
import com.septimusx.qlauncher3.adapter.BooksPagingAdapter
import com.septimusx.qlauncher3.databinding.FragmentBooksBinding
import com.septimusx.qlauncher3.model.BookInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class BooksFragment : Fragment() {

    companion object {
        private const val TAG = "BooksFragment"
        private const val ITEMS_PER_PAGE = 9 // 每页显示9本书（3*3排列）

        // 静态缓存容器尺寸和padding，确保所有页面使用相同的布局
        private var cachedContainerWidth: Int = 0
        private var cachedContainerHeight: Int = 0
        private var cachedPaddingLR: Int = 0
        private var cachedPaddingTB: Int = 0
        private var isInitialized = false

        fun notifyContainerSizeChanged(width: Int, height: Int, paddingLR: Int, paddingTB: Int) {
            Log.d(TAG, "Cache layout - width=$width, height=$height, paddingLR=$paddingLR, paddingTB=$paddingTB")
            cachedContainerWidth = width
            cachedContainerHeight = height
            cachedPaddingLR = paddingLR
            cachedPaddingTB = paddingTB
            isInitialized = true
        }

        fun getCachedLayoutParams(): Pair<Pair<Int, Int>, Pair<Int, Int>> {
            // 返回 (containerSize, padding)
            return Pair(Pair(cachedContainerWidth, cachedContainerHeight), Pair(cachedPaddingLR, cachedPaddingTB))
        }
    }

    private var _binding: FragmentBooksBinding? = null
    private val binding get() = _binding!!

    private val viewModel: BooksViewModel by viewModels()

    // 分页状态
    private var allBooksList: List<BookInfo> = emptyList()
    private var currentPage = 0
    private var totalPages = 0

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        Log.d(TAG, "Permission result: " + permissions.toString())
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            Toast.makeText(requireContext(), "权限已授予", Toast.LENGTH_SHORT).show()
            loadBooks()
        } else {
            showPermissionRationale()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentBooksBinding.inflate(inflater, container, false)
        return binding.root
    }

override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        Log.d(TAG, "ITEMS_PER_PAGE = $ITEMS_PER_PAGE (应该是9，表示3*3布局)")
        checkAndRequestPermissions()

        // 监听 ViewPager 页面变化
        // 禁用 ViewPager2 的默认触摸响应
        binding.viewPager.isUserInputEnabled = false

        // 监听 ViewPager 页面变化
        binding.viewPager.registerOnPageChangeCallback(object : androidx.viewpager2.widget.ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                currentPage = position
                binding.tvPageInfo.text = "${currentPage + 1} / $totalPages"
                Log.d(TAG, "Page selected: $position")
            }
        })
    }

    private fun checkAndRequestPermissions() {
        val context = requireContext()
        val apiLevel = Build.VERSION.SDK_INT
        val externalDir = Environment.getExternalStorageDirectory().absolutePath
        val booksDir = File(externalDir, "Books")

        Log.d(TAG, "API: " + apiLevel + ", Books dir: " + booksDir.absolutePath + ", exists: " + booksDir.exists())

        if (apiLevel >= Build.VERSION_CODES.R) {
            val hasPermission = Environment.isExternalStorageManager()
            Log.d(TAG, "Has MANAGE_EXTERNAL_STORAGE: " + hasPermission)
            if (hasPermission) {
                loadBooks()
                observeData()
            } else {
                showManageStorageRequest()
            }
            return
        }

        if (apiLevel < Build.VERSION_CODES.TIRAMISU) {
            val hasPermission = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED

            Log.d(TAG, "Has READ_EXTERNAL_STORAGE: " + hasPermission)

            if (hasPermission) {
                loadBooks()
                observeData()
            } else {
                requestPermissionLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
            }
        } else {
            showManageStorageRequest()
        }
    }

    private fun showManageStorageRequest() {
        AlertDialog.Builder(requireContext())
            .setTitle("需要存储权限")
            .setMessage("本应用需要访问Books目录来显示您的电子书。请授予全部文件访问权限。")
            .setPositiveButton("授予权限") { _, _ ->
                try {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + requireContext().packageName)
                    )
                    startActivity(intent)
                } catch (e: Exception) {
                    try {
                        val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        startActivity(intent)
                    } catch (e2: Exception) {
                        Toast.makeText(requireContext(), "无法打开权限设置页面", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("取消") { _, _ ->
                Toast.makeText(requireContext(), "没有权限无法访问Books目录", Toast.LENGTH_LONG).show()
            }
            .setOnDismissListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    if (Environment.isExternalStorageManager()) {
                        loadBooks()
                        observeData()
                    }
                }
            }
            .show()
    }

    private fun showPermissionRationale() {
        AlertDialog.Builder(requireContext())
            .setTitle("权限请求")
            .setMessage("需要存储权限才能访问Books目录中的电子书文件。")
            .setPositiveButton("重试") { _, _ -> checkAndRequestPermissions() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun loadBooks() {
        Log.d(TAG, "loadBooks called")

        lifecycleScope.launch {
            try {
                viewModel.refreshBooks()
                viewModel.startWatching()
                Log.d(TAG, "loadBooks completed")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load books", e)
                Toast.makeText(requireContext(), "加载书籍失败: " + e.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun observeData() {
        Log.d(TAG, "observeData called, starting collection")

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.booksListFlow.collectLatest { books: List<BookInfo> ->
                    allBooksList = books
                    totalPages = (allBooksList.size + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE
                    if (totalPages == 0) totalPages = 1
                    Log.d(TAG, "Total books: ${allBooksList.size}, pages: $totalPages (ITEMS_PER_PAGE=$ITEMS_PER_PAGE)")
                    currentPage = 0
                    updateViewPager()
                }
            }
        }
    }

    private fun updateViewPager() {
        // 保存当前页面位置（如果有）
        val previousPage = if (totalPages > 0) currentPage else 0

        binding.viewPager.adapter = BookPagerAdapter(this, allBooksList, ITEMS_PER_PAGE,
            onBookClick = { book -> openBook(book) },
            onBookLongClick = { book -> showBookMenu(book) },
            onPageSwipe = { direction ->
                // direction: 1 下一页, -1 上一页
                if (direction == 1 && currentPage < totalPages - 1) {
                    binding.viewPager.setCurrentItem(currentPage + 1, false)
                    Log.d(TAG, "Swipe to next page: ${currentPage + 1}")
                } else if (direction == -1 && currentPage > 0) {
                    binding.viewPager.setCurrentItem(currentPage - 1, false)
                    Log.d(TAG, "Swipe to prev page: ${currentPage - 1}")
                }
            }
        )
        // 禁用滑动动画效果
        binding.viewPager.setPageTransformer { _, _ -> }

        // 尝试保持之前的页面位置
        val newTotalPages = if (allBooksList.isEmpty()) 1 else (allBooksList.size + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE
        val pageToRestore = minOf(previousPage, newTotalPages - 1)
        currentPage = pageToRestore
        binding.viewPager.setCurrentItem(pageToRestore, false)
        binding.tvPageInfo.text = "${pageToRestore + 1} / $newTotalPages"
    }

    private fun openBook(book: BookInfo) {
        // 检查是否是首次打开该格式
        if (viewModel.isFirstOpenFormat(book.format)) {
            // 获取支持该格式的应用列表
            val supportedApps = viewModel.getSupportedApps(book)
            if (supportedApps.isNotEmpty()) {
                showFormat首次选择Dialog(book, supportedApps)
                return
            }
        }

        // 使用默认方式打开
        openBookWithIntent(book)
    }

    /**
     * 使用 Intent 打开书籍
     * 如果设置了应用内默认阅读器，直接使用；否则使用系统选择器
     */
    private fun openBookWithIntent(book: BookInfo) {
        // 记录打开时间用于排序
        viewModel.recordBookOpened(book)

        // 检查是否有应用内设置的阅读器
        val preferredPackage = viewModel.getPreferredReaderFormat(book.format)

        if (preferredPackage != null && preferredPackage.isNotEmpty() && preferredPackage != "system_default") {
            // 使用应用内设置的阅读器直接打开
            val intent = viewModel.openBook(book) ?: return

            // 找到该包名的 ResolveInfo
            val packageManager = requireContext().packageManager
            val apps = viewModel.getSupportedApps(book)
            val targetApp = apps.find { it.activityInfo.packageName == preferredPackage }

            if (targetApp != null) {
                // 使用 component 直接启动指定的应用
                intent.component = android.content.ComponentName(
                    targetApp.activityInfo.packageName,
                    targetApp.activityInfo.name
                )
                try {
                    startActivity(intent)
                    return
                } catch (e: Exception) {
                    // 启动失败，清除设置并回退到系统选择器
                    viewModel.setPreferredReader(book.format, null)
                }
            } else {
                // 应用不存在，清除设置
                viewModel.setPreferredReader(book.format, null)
            }
        }

        // 没有应用内设置，使用系统选择器
        val intent = viewModel.openBook(book) ?: return
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(requireContext(), "未找到可用的阅读器，请安装支持" + book.format.uppercase() + "格式的应用", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "打开书籍失败: " + e.message, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 显示首次选择默认阅读器对话框（应用内选择）
     */
    private fun showFormat首次选择Dialog(book: BookInfo, apps: List<ResolveInfo>) {
        val packageManager = requireContext().packageManager

        // 创建应用名称列表
        val appNames = apps.map { resolveInfo ->
            "${resolveInfo.loadLabel(packageManager).toString()} (${resolveInfo.activityInfo.packageName})"
        }.toTypedArray()

        AlertDialog.Builder(requireContext())
            .setTitle("选择 ${book.format.uppercase()} 格式的默认阅读器")
            .setMessage("该格式(${book.format.toUpperCase()})的文件将默认使用此阅读器打开\n（仅在本应用内生效）")
            .setItems(appNames) { _, which ->
                val chosenApp = apps[which]
                val packageName = chosenApp.activityInfo.packageName

                // 保存到应用内设置
                viewModel.setPreferredReader(book.format, packageName)

                // 记录打开时间并打开
                viewModel.recordBookOpened(book)
                val intent = viewModel.openBook(book)

                if (intent != null) {
                    // 使用指定的应用打开
                    intent.component = android.content.ComponentName(
                        packageName,
                        chosenApp.activityInfo.name
                    )
                    try {
                        startActivity(intent)
                    } catch (e: Exception) {
                        Toast.makeText(
                            requireContext(),
                            "打开书籍失败: ${e.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .show()
    }

    /**
     * 显示长按菜单
     */
    private fun showBookMenu(book: BookInfo) {
        val items = arrayOf("选择打开方式", "删除书籍")

        AlertDialog.Builder(requireContext())
            .setTitle(book.title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showOpenWithDialog(book)
                    1 -> showDeleteBookDialog(book)
                }
            }
            .show()
    }

    /**
     * 显示选择打开方式对话框（应用内选择）
     */
    private fun showOpenWithDialog(book: BookInfo) {
        // 记录打开时间用于排序（将文件移到列表最前）
        viewModel.recordBookOpened(book)

        // 获取支持该格式的应用列表
        val supportedApps = viewModel.getSupportedApps(book)
        if (supportedApps.isEmpty()) {
            Toast.makeText(requireContext(), "未找到可用的阅读器", Toast.LENGTH_SHORT).show()
            return
        }

        // 获取当前应用内设置的默认阅读器
        val preferredPackage = viewModel.getPreferredReaderFormat(book.format)

        val packageManager = requireContext().packageManager

        // 创建应用名称列表，标记当前默认阅读器
        val appNames = supportedApps.map { resolveInfo ->
            val label = resolveInfo.loadLabel(packageManager).toString()
            val isDefault = (preferredPackage == resolveInfo.activityInfo.packageName)
            if (isDefault) "$label (默认)" else label
        }.toTypedArray()

        // 显示选择对话框
        AlertDialog.Builder(requireContext())
            .setTitle("选择打开方式 - ${book.format.uppercase()}")
            .setItems(appNames) { _, which ->
                val chosenApp = supportedApps[which]
                val packageName = chosenApp.activityInfo.packageName

                // 保存为该格式的新默认阅读器
                viewModel.setPreferredReader(book.format, packageName)

                // 使用指定的应用打开
                val intent = viewModel.openBook(book)
                if (intent != null) {
                    intent.component = android.content.ComponentName(
                        packageName,
                        chosenApp.activityInfo.name
                    )

                    try {
                        startActivity(intent)
                    } catch (e: Exception) {
                        Toast.makeText(requireContext(), "打开失败: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 显示删除书籍对话框
     */
    private fun showDeleteBookDialog(book: BookInfo) {
        // 创建复选框视图
        val checkBox = android.widget.CheckBox(requireContext()).apply {
            text = "同时删除源文件"
            isChecked = false
            setPadding(50, 20, 50, 20)
        }

        AlertDialog.Builder(requireContext())
            .setTitle("删除书籍")
            .setMessage("确定要从列表中删除《${book.title}》吗？")
            .setView(checkBox)
            .setPositiveButton("删除") { _, _ ->
                deleteBook(book, checkBox.isChecked)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 删除书籍
     * @param book 书籍信息
     * @param deleteSourceFile 是否同时删除源文件
     */
    private fun deleteBook(book: BookInfo, deleteSourceFile: Boolean = false) {
        viewModel.removeBook(book)

        // 如果选择了删除源文件，则删除源文件
        if (deleteSourceFile) {
            try {
                if (book.file.exists()) {
                    if (book.file.delete()) {
                        Log.d(TAG, "Deleted source file: ${book.file.absolutePath}")
                    } else {
                        Log.w(TAG, "Failed to delete source file: ${book.file.absolutePath}")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to delete source file: ${e.message}")
            }
        }

        // 刷新列表
        lifecycleScope.launch {
            try {
                viewModel.refreshBooks()
                val message = if (deleteSourceFile) {
                    "已删除《${book.title}》及源文件"
                } else {
                    "已从列表中移除《${book.title}》"
                }
                Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to refresh books", e)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Log.d(TAG, "onResume called, re-sorting books list")
        // 只重新排序现有列表，不重新扫描文件（即时显示）
        viewModel.resortBooks()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        viewModel.stopWatching()
        _binding = null
    }

    class BookPagerAdapter(
        fragment: Fragment,
        private val allBooks: List<BookInfo>,
        private val itemsPerPage: Int,
        private val onBookClick: (BookInfo) -> Unit,
        private val onBookLongClick: (BookInfo) -> Unit,
        private val onPageSwipe: (direction: Int) -> Unit  // direction: 1 下一页, -1 上一页
    ) : FragmentStateAdapter(fragment) {

        override fun getItemCount(): Int {
            return if (allBooks.isEmpty()) 0
            else (allBooks.size + itemsPerPage - 1) / itemsPerPage
        }

        override fun createFragment(position: Int): Fragment {
            Log.d("BookPagerAdapter", "Creating fragment at position $position, total items: ${allBooks.size}")
            val startIndex = position * itemsPerPage
            val endIndex = (startIndex + itemsPerPage).coerceAtMost(allBooks.size)
            val pageBooks = allBooks.subList(startIndex, endIndex)
            Log.d("BookPagerAdapter", "Page items: ${pageBooks.size}")
            return BookPageFragment.newInstance(pageBooks.toTypedArray(), onBookClick, onBookLongClick, onPageSwipe)
        }
    }

    class BookPageFragment : Fragment() {
        companion object {
            const val BOOKS_ARRAY = "books_array"
            fun newInstance(books: Array<BookInfo>, onBookClick: (BookInfo) -> Unit, onBookLongClick: (BookInfo) -> Unit, onPageSwipe: (Int) -> Unit): BookPageFragment {
                Log.d("BookPageFragment", "newInstance with ${books.size} books")
                return BookPageFragment().apply {
                    arguments = Bundle().apply {
                        putParcelableArray(BOOKS_ARRAY, books)
                    }
                    this.onBookClick = onBookClick
                    this.onBookLongClick = onBookLongClick
                    this.onPageSwipe = onPageSwipe
                }
            }
        }

        private var onBookClick: ((BookInfo) -> Unit)? = null
        private var onBookLongClick: ((BookInfo) -> Unit)? = null
        private var onPageSwipe: ((Int) -> Unit)? = null

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
            return RecyclerView(requireContext()).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                clipToPadding = false
            }
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            val recyclerView = view as RecyclerView
            val books = arguments?.getParcelableArray(BOOKS_ARRAY)?.mapNotNull { it as? BookInfo }
                ?: emptyList()

            Log.d("BookPageFragment", "onViewCreated with ${books.size} books")

            // 使用ViewTreeObserver在布局完成后计算尺寸
            recyclerView.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    recyclerView.viewTreeObserver.removeOnGlobalLayoutListener(this)

                    val width = recyclerView.measuredWidth
                    var height = recyclerView.measuredHeight

                    // 使用整数除法确保对称性，避免浮点误差导致不同页面容器宽度不一致
                    var leftRightPadding = (width / 33)  // 约3%
                    var topBottomPadding = (height / 20)  // 5%

                    var containerWidth = width - 2 * leftRightPadding
                    var containerHeight = height - 2 * topBottomPadding

                    // 计算实际传给adapter的尺寸（取整到3的倍数）
                    val adapterContainerWidth = containerWidth / 3 * 3
                    val adapterContainerHeight = containerHeight / 3 * 3

                    // 如果已有缓存布局参数，直接使用
                    val cachedParams = getCachedLayoutParams()
                    val cachedWidth = cachedParams.first.first
                    val cachedHeight = cachedParams.first.second
                    val cachedPaddingLR = cachedParams.second.first
                    val cachedPaddingTB = cachedParams.second.second

                    if (cachedWidth > 0 && cachedHeight > 0) {
                        Log.d("BookPageFragment", "Using cached layout: container=($cachedWidth, $cachedHeight), padding=($cachedPaddingLR, $cachedPaddingTB)")
                        containerWidth = cachedWidth
                        containerHeight = cachedHeight
                        leftRightPadding = cachedPaddingLR
                        topBottomPadding = cachedPaddingTB
                    } else {
                        // 第一次测量，缓存布局参数（包括padding）
                        notifyContainerSizeChanged(adapterContainerWidth, adapterContainerHeight, leftRightPadding, topBottomPadding)
                        Log.d("BookPageFragment", "First measurement, caching: container=($adapterContainerWidth, $adapterContainerHeight), padding=($leftRightPadding, $topBottomPadding)")
                    }

                    recyclerView.setPadding(leftRightPadding, topBottomPadding, leftRightPadding, topBottomPadding)

                    // 更新adapter中的item尺寸 - 确保使用相同尺寸
                    val adapter = recyclerView.adapter as? BookSimpleAdapter
                    adapter?.updateItemSize(containerWidth / 3 * 3, containerHeight / 3 * 3)  // 确保是3的倍数

                    Log.d("BookPageFragment", "Layout - width=$width, height=$height, paddingLR=$leftRightPadding, paddingTB=$topBottomPadding, containerWidth=$containerWidth, containerHeight=$containerHeight")
                }
            })

            recyclerView.layoutManager = GridLayoutManager(requireContext(), 3).apply {
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int): Int = 1
                }
            }

            // 创建adapter
            val adapter = BookSimpleAdapter(books,
                onItemClick = { book -> onBookClick?.invoke(book) },
                onItemLongClick = { book -> onBookLongClick?.invoke(book) }
            )
            recyclerView.adapter = adapter

            // 禁用滚动
            recyclerView.isNestedScrollingEnabled = false
            recyclerView.overScrollMode = android.view.View.OVER_SCROLL_NEVER

            // 使用 OnItemTouchListener 拦截触摸事件
            val touchListener = object : RecyclerView.OnItemTouchListener {
                private var startX = 0f
                private var startY = 0f
                private var startTime = 0L
                private var isSwipe = false

                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    Log.d("BookPageITL", "onInterceptTouchEvent: action=${e.action}, rawX=${e.rawX}, rawY=${e.rawY}")

                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> {
                            startX = e.rawX
                            startY = e.rawY
                            startTime = e.eventTime
                            isSwipe = false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = kotlin.math.abs(e.rawX - startX)
                            val dy = kotlin.math.abs(e.rawY - startY)

                            // 如果水平移动大于垂直移动且移动超过阈值，认为是滑动
                            if (dx > dy && dx > 50) {
                                isSwipe = true
                                Log.d("BookPageITL", "Intercepting as swipe: dx=$dx, dy=$dy")
                                return true  // 拦截事件，不再传给子View
                            }
                        }
                    }
                    return false
                }

                override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
                    Log.d("BookPageITL", "onTouchEvent: action=${e.action}, rawX=${e.rawX}, rawY=${e.rawY}")

                    when (e.action) {
                        MotionEvent.ACTION_UP -> {
                            if (isSwipe) {
                                val diffX = startX - e.rawX
                                val diffY = startY - e.rawY
                                val absDiffX = kotlin.math.abs(diffX)
                                val absDiffY = kotlin.math.abs(diffY)

                                Log.d("BookPageITL", "Swipe detected: diffX=$diffX, diffY=$diffY")

                                // 水平滑动触发翻页
                                if (absDiffX > absDiffY && absDiffX > 150f) {
                                    if (diffX > 0) {
                                        // 左滑：下一页
                                        Log.d("BookPageITL", "--> LEFT swipe, next page")
                                        onPageSwipe?.invoke(1)
                                    } else {
                                        // 右滑：上一页
                                        Log.d("BookPageITL", "--> RIGHT swipe, prev page")
                                        onPageSwipe?.invoke(-1)
                                    }
                                }
                            }
                            isSwipe = false
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            isSwipe = false
                        }
                    }
                }

                override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
                    Log.d("BookPageITL", "onRequestDisallowInterceptTouchEvent: disallowIntercept=$disallowIntercept")
                }
            }

            recyclerView.addOnItemTouchListener(touchListener)
        }
    }

    class BookSimpleAdapter(
        private val books: List<BookInfo>,
        private val onItemClick: (BookInfo) -> Unit,
        private val onItemLongClick: (BookInfo) -> Unit
    ) : RecyclerView.Adapter<BookSimpleAdapter.BookViewHolder>() {

        private var containerWidth: Int = 0
        private var containerHeight: Int = 0

        class BookViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            init {
                // 在ViewHolder构造函数中设置监听器，只设置一次
                Log.d("BookViewHolder", "ViewHolder initialized")
            }
        }

        fun updateItemSize(width: Int, height: Int) {
            containerWidth = width
            containerHeight = height
            Log.d("BookSimpleAdapter", "updateItemSize - containerWidth=$containerWidth, containerHeight=$containerHeight")
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BookViewHolder {
            return BookViewHolder(LayoutInflater.from(parent.context)
                .inflate(R.layout.simple_book_item, parent, false))
        }

        override fun onBindViewHolder(holder: BookViewHolder, position: Int) {
            val book = books[position]

            // 设置item尺寸：宽度=1/3，高度=1/3（确保精确平分，避免不同页面舍入误差不同）
            if (containerWidth > 0 && containerHeight > 0) {
                val itemWidth = containerWidth / 3  // 整数除法，确保一致
                val itemHeight = containerHeight / 3
                holder.itemView.layoutParams = RecyclerView.LayoutParams(itemWidth, itemHeight)

                // 设置Unit内2%边距 - 使用整数除法确保一致性
                val paddingX = itemWidth / 50  // 2%
                val paddingY = itemHeight / 50
                holder.itemView.setPadding(paddingX, paddingY, paddingX, paddingY)

                Log.d("BookSimpleAdapter", "onBindViewHolder pos=$position, book=${book.title}, itemWidth=$itemWidth, itemHeight=$itemHeight, paddingX=$paddingX, paddingY=$paddingY, containerWidth=$containerWidth, containerHeight=$containerHeight")
            }

            (holder.itemView.findViewById<TextView>(android.R.id.text1)).apply {
                text = book.title
            }
            (holder.itemView.findViewById<TextView>(android.R.id.text2)).apply {
                text = book.author
                visibility = if (book.author.isEmpty()) View.GONE else View.VISIBLE
            }

            // 异步加载封面图片（避免阻塞主线程）
            val coverView = holder.itemView.findViewById<ImageView>(R.id.book_cover)
            coverView.setImageBitmap(null)  // 先清空

            book.coverPath?.let { path ->
                // 使用后台线程异步加载
                java.util.concurrent.Executors.newCachedThreadPool().execute {
                    try {
                        // 目标尺寸保持原大小（300x425）
                        val targetWidth = 300
                        val targetHeight = 425

                        // First pass: get image bounds
                        val boundsOptions = BitmapFactory.Options().apply {
                            inJustDecodeBounds = true
                        }
                        BitmapFactory.decodeFile(path, boundsOptions)

                        // Calculate sample size
                        val scaleX = boundsOptions.outWidth.toFloat() / targetWidth
                        val scaleY = boundsOptions.outHeight.toFloat() / targetHeight
                        val scale = Math.max(scaleX, scaleY)

                        var inSampleSize = 1
                        if (scale > 1.0f) {
                            inSampleSize = Integer.highestOneBit(scale.toInt())
                            if (inSampleSize == 0) inSampleSize = 1
                        }

                        // Second pass: decode with sample size
                        val decodeOptions = BitmapFactory.Options().apply {
                            this.inSampleSize = inSampleSize
                        }

                        val bitmap = BitmapFactory.decodeFile(path, decodeOptions)
                        if (bitmap != null) {
                            // 创建带圆角的Bitmap
                            val density = coverView.resources.displayMetrics.density
                            val cornerRadius = (6 * density)

                            val outputBitmap = android.graphics.Bitmap.createBitmap(
                                bitmap.width, bitmap.height, android.graphics.Bitmap.Config.ARGB_8888
                            )
                            val canvas = android.graphics.Canvas(outputBitmap)
                            val paint = android.graphics.Paint()
                            paint.isAntiAlias = true
                            paint.shader = android.graphics.BitmapShader(
                                bitmap, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP
                            )
                            val rect = android.graphics.RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
                            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint)

                            // 创建边框
                            val borderWidth = (2 * density).toInt()
                            val borderDrawable = android.graphics.drawable.GradientDrawable()
                            borderDrawable.shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                            borderDrawable.cornerRadius = cornerRadius
                            borderDrawable.setStroke(borderWidth, android.graphics.Color.parseColor("#CCCCCC"))
                            borderDrawable.setColor(android.graphics.Color.TRANSPARENT)

                            // 组合圆角图和边框
                            val layerDrawable = android.graphics.drawable.LayerDrawable(arrayOf(
                                android.graphics.drawable.BitmapDrawable(coverView.resources, outputBitmap),
                                borderDrawable
                            ))

                            // 切换到主线程设置图片
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                if (holder.itemView.isAttachedToWindow) {
                                    coverView.setImageDrawable(layerDrawable)
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("BookSimpleAdapter", "Failed to load cover: ${e.message}")
                    }
                }
            }

            // 滑动可能导致 itemView 被重新绑定，确保点击监听器正确设置
            holder.itemView.setOnClickListener {
                Log.d("BookSimpleAdapter", "onItemClick: ${book.title}")
                onItemClick(book)
            }
            holder.itemView.setOnLongClickListener {
                Log.d("BookSimpleAdapter", "onItemLongClick: ${book.title}")
                onItemLongClick(book)
                true
            }
        }

        override fun getItemCount(): Int = books.size
    }
}
