package com.septimusx.qlauncher3.ui.books

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.*
import com.septimusx.qlauncher3.model.BookInfo
import com.septimusx.qlauncher3.utils.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class BooksViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "BooksViewModel"
        private const val BOOKS_DIR = "Books"
    }

    private val context: Context = application.applicationContext
    private val preferencesManager = PreferencesManager(context)

    private val booksDir: File
        get() = File(Environment.getExternalStorageDirectory(), BOOKS_DIR)

    private val progressReader = BookProgressReader()
    private val epubExtractor = EpubMetadataExtractor()
    private val pdfExtractor = PdfCoverExtractor()
    private val pdfMetadataExtractor = PdfMetadataExtractor()
    private val pdfBoxMetadataExtractor = PdfBoxMetadataExtractor
    private val mobiMetadataExtractor = MobiMetadataExtractor()
    private val mobiCoverExtractor = MobiCoverExtractor()

    private var fileObserver: BooksFileObserver? = null

    private val cacheDir: File
        get() = File(context.cacheDir, "book_covers")

    // 文件状态缓存：路径 -> (大小, 修改时间)
    private val fileStateCache = mutableMapOf<String, FileState>()

    // 书籍列表缓存（用于增量更新）
    private val booksCacheMap = mutableMapOf<String, BookInfo>()

    // 数据类：记录文件状态
    data class FileState(
        val size: Long,
        val lastModified: Long
    )

    // SharedPreferences 键
    private val fileStatePrefs by lazy {
        context.getSharedPreferences("file_state_cache", Context.MODE_PRIVATE)
    }

    init {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        // 从 SharedPreferences 加载文件状态缓存
        loadFileStateCache()
    }

    /**
     * 从 SharedPreferences 加载文件状态缓存
     */
    private fun loadFileStateCache() {
        val prefs = fileStatePrefs
        val allKeys = prefs.all.keys

        // 收集每个文件的大小和修改时间
        val fileSizeMap = mutableMapOf<String, Long>()
        val fileModifiedMap = mutableMapOf<String, Long>()

        allKeys.forEach { key ->
            if (key.startsWith("state|") && key.endsWith("|size")) {
                val path = key.removePrefix("state|").removeSuffix("|size")
                fileSizeMap[path] = prefs.getLong(key, -1)
            } else if (key.startsWith("state|") && key.endsWith("|modified")) {
                val path = key.removePrefix("state|").removeSuffix("|modified")
                fileModifiedMap[path] = prefs.getLong(key, -1)
            }
        }

        // 整合数据
        fileSizeMap.forEach { (path, size) ->
            val modified = fileModifiedMap[path]
            if (size >= 0 && modified != null && modified >= 0 && File(path).exists()) {
                fileStateCache[path] = FileState(size, modified)
            }
        }

        Log.d(TAG, "Loaded ${fileStateCache.size} file states from SharedPreferences")
    }

    /**
     * 将文件状态缓存保存到 SharedPreferences
     */
    private fun saveFileStateCache() {
        val editor = fileStatePrefs.edit()

        // 清除旧的缓存
        fileStatePrefs.all.keys.forEach { editor.remove(it) }

        // 保存新的缓存
        fileStateCache.forEach { (path, state) ->
            editor.putLong("state|$path|size", state.size)
            editor.putLong("state|$path|modified", state.lastModified)
        }

        editor.apply()
        Log.d(TAG, "Saved ${fileStateCache.size} file states to SharedPreferences")
    }

    private val allBooksFlow = MutableStateFlow<List<BookInfo>>(emptyList())

    // 暴露书籍列表的 Flow，经过排序
    val booksListFlow: Flow<List<BookInfo>> = allBooksFlow.map { books ->
        sortBooks(books)
    }

    val booksFlow: Flow<PagingData<BookInfo>> = booksListFlow.flatMapLatest { sortedBooks ->
        Pager(
            config = PagingConfig(
                pageSize = BookInfo.PAGE_SIZE,
                enablePlaceholders = false,
                prefetchDistance = BookInfo.PAGE_SIZE / 2
            ),
            pagingSourceFactory = {
                BooksPagingSource(sortedBooks)
            }
        ).flow
    }.cachedIn(viewModelScope)

    suspend fun refreshBooks() = withContext(Dispatchers.IO) {
        val books = loadBooks()
        allBooksFlow.value = books
        Log.d(TAG, "Updated allBooksFlow with " + books.size + " books")
    }

    /**
     * 只重新排序现有列表，不重新扫描文件（即时反馈）
     */
    fun resortBooks() {
        // 触发 Flow 更新即可，Flow 会自动重新排序
        // 由于 booksListFlow = allBooksFlow.map { sortBooks(it) }
        // 我们只需要让 Flow 发出新值即可
        val current = allBooksFlow.value
        if (current.isNotEmpty()) {
            // 更新每本书的打开时间
            val updated = current.map { book ->
                val appLastOpened = preferencesManager.getBookLastOpened(book.file.absolutePath)
                if (appLastOpened > 0 && book.lastReadTime != appLastOpened) {
                    book.copy(
                        progress = if (book.progress == 0) 1 else book.progress,
                        lastReadTime = appLastOpened
                    )
                } else {
                    book
                }
            }
            allBooksFlow.value = updated
            Log.d(TAG, "Re-sorted " + updated.size + " books")
        }
    }

    private fun getCachedCoverPath(bookName: String): String? {
        val coverFile = File(cacheDir, bookName + "_cover.png")
        return if (coverFile.exists()) coverFile.absolutePath else null
    }

    private suspend fun loadBooks(): List<BookInfo> = withContext(Dispatchers.IO) {
        val dirPath = booksDir.absolutePath

        Log.d(TAG, "Loading books from: $dirPath")

        // 检查目录是否存在
        if (!booksDir.exists()) {
            Log.w(TAG, "Books directory does not exist: $dirPath")
            if (booksDir.mkdirs()) {
                Log.d(TAG, "Created Books directory")
            } else {
                Log.e(TAG, "Failed to create Books directory")
            }
            return@withContext emptyList()
        }

        // 尝试列出文件
        val files = try {
            booksDir.listFiles()
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException: No permission to list files", e)
            return@withContext emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Exception listing files", e)
            return@withContext emptyList()
        }

        if (files == null) {
            Log.e(TAG, "Cannot list files - listFiles() returned null")
            return@withContext emptyList()
        }

        Log.d(TAG, "Found ${files.size} files in Books directory")

        // 过滤支持的格式文件
        val supportedFiles = files.filter { it.isFile && BookInfo.isSupportedFormat(it) }

        if (supportedFiles.isEmpty()) {
            Log.d(TAG, "No supported books found")
            // 清空缓存
            fileStateCache.clear()
            booksCacheMap.clear()
            return@withContext emptyList()
        }

        // 打印缓存状态
        Log.d(TAG, "Current cache: ${fileStateCache.size} files, booksMap: ${booksCacheMap.size} books")

        // 分类文件：新增的、修改的、未变更的、删除的
        val filesToProcess = mutableListOf<File>()  // 需要处理的文件
        val unchangedFiles = mutableListOf<BookInfo>()  // 未变更的文件
        val currentFilePaths = mutableSetOf<String>()

        for (file in supportedFiles) {
            currentFilePaths.add(file.absolutePath)
            val currentSize = file.length()
            val currentModified = file.lastModified()

            val cachedState = fileStateCache[file.absolutePath]

            if (cachedState == null) {
                // 新增文件
                Log.d(TAG, "New file detected: ${file.name}")
                filesToProcess.add(file)
            } else if (cachedState.size != currentSize || cachedState.lastModified != currentModified) {
                // 文件已修改
                Log.d(TAG, "File modified: ${file.name} (size: ${cachedState.size}->$currentSize, modified: ${cachedState.lastModified}->$currentModified)")
                filesToProcess.add(file)
            } else {
                // 文件未变化，使用缓存
                val cachedBook = booksCacheMap[file.absolutePath]
                if (cachedBook != null) {
                    // 更新进度信息（可能用户在其他应用中阅读）
                    val progressData = progressReader.readProgress(file)
                    val appLastOpened = preferencesManager.getBookLastOpened(file.absolutePath)

                    var effectiveLastReadTime = if (appLastOpened > 0) {
                        appLastOpened
                    } else {
                        progressData.lastReadTime
                    }
                    var effectiveProgress = progressData.percentFinished

                    if (appLastOpened > 0 && effectiveProgress == 0) {
                        effectiveProgress = 1
                    }

                    val updatedBook = if (effectiveProgress > 0 || appLastOpened > 0) {
                        cachedBook.copy(
                            progress = effectiveProgress,
                            lastReadTime = effectiveLastReadTime
                        )
                    } else {
                        cachedBook
                    }

                    unchangedFiles.add(updatedBook)
                    Log.d(TAG, "File unchanged, using cache: ${file.name}")
                } else {
                    // 缓存不一致，需要重新处理
                    Log.d(TAG, "Cache mismatch for ${file.name}, reprocessing")
                    filesToProcess.add(file)
                }
            }
        }

        // 检测删除的文件
        val deletedFiles = fileStateCache.keys - currentFilePaths
        if (deletedFiles.isNotEmpty()) {
            Log.d(TAG, "Deleted files detected: ${deletedFiles.map { File(it).name }}")
            deletedFiles.forEach { path ->
                fileStateCache.remove(path)
                booksCacheMap.remove(path)
            }
        }

        Log.d(TAG, "Files to process: ${filesToProcess.size}, unchanged: ${unchangedFiles.size}")

        if (filesToProcess.isEmpty()) {
            Log.d(TAG, "No new or modified files, returning cached data (${unchangedFiles.size} books)")
            return@withContext unchangedFiles
        }

        // 并行处理变化的文件
        Log.d(TAG, "Processing ${filesToProcess.size} modified/new files in parallel...")
        val bookInfoDeferred = filesToProcess.map { file ->
            async(Dispatchers.IO) {
                try {
                    val cachedBook = booksCacheMap[file.absolutePath]
                    createBookInfo(file, cachedBook)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to create book info for ${file.name}", e)
                    null
                }
            }
        }

        // 等待所有任务完成
        val processedBooks = bookInfoDeferred.mapNotNull { it.await() }

        // 更新缓存
        for (book in processedBooks) {
            fileStateCache[book.file.absolutePath] = FileState(
                size = book.file.length(),
                lastModified = book.file.lastModified()
            )
            booksCacheMap[book.file.absolutePath] = book
        }

        // 合并结果
        val allBooks = unchangedFiles + processedBooks
        Log.d(TAG, "Total books loaded: ${allBooks.size} (${unchangedFiles.size} cached, ${processedBooks.size} new/updated)")

        // 保存文件状态缓存到 SharedPreferences（持久化）
        saveFileStateCache()

        allBooks
    }

    private suspend fun createBookInfo(file: File, cachedBook: BookInfo? = null): BookInfo = withContext(Dispatchers.IO) {
        val format = file.extension.lowercase()

        // 如果有缓存，复用缓存中的数据（标题、作者、封面）
        val cachedTitle = cachedBook?.title
        val cachedAuthor = cachedBook?.author
        val cachedCoverPath = cachedBook?.coverPath

        var title = cachedTitle ?: file.nameWithoutExtension
        var author = cachedAuthor ?: "未知"
        var coverPath: String? = cachedCoverPath

        // 检查缓存封面是否存在
        val cachedCoverFile = getCachedCoverPath(file.name)

        val progressData = progressReader.readProgress(file)

        // 获取从我们的应用中记录的最后打开时间（优先级最高）
        val appLastOpened = preferencesManager.getBookLastOpened(file.absolutePath)
        var effectiveLastReadTime = if (appLastOpened > 0) {
            appLastOpened  // 使用应用内记录的时间
        } else {
            progressData.lastReadTime  // 否则使用KOReader/AlReader的进度时间
        }
        var effectiveProgress = progressData.percentFinished

        // 如果应用内记录了打开时间但KOReader没有进度，算作已打开
        if (appLastOpened > 0 && effectiveProgress == 0) {
            effectiveProgress = 1  // 设置一个最小进度值表示已打开过
        }

        if (effectiveProgress > 0 || appLastOpened > 0) {
            Log.d(TAG, "Book '$title': progress=$effectiveProgress%, lastRead=$effectiveLastReadTime (from app:${appLastOpened}, from progressReader:${progressData.lastReadTime})")
        }

        when (format) {
            "epub" -> {
                // 如果有缓存且封面、标题、作者都有，跳过提取
                if (cachedBook != null && cachedCoverPath != null && cachedTitle != null) {
                    // 复用缓存，不重新提取
                    Log.d(TAG, "Using cached metadata for EPUB: ${file.name}")
                } else {
                    val metadata = epubExtractor.extractMetadata(file)
                    if (metadata != null) {
                        if (metadata.title.isNotEmpty()) {
                            title = metadata.title
                            if (!isValidTitle(title)) {
                                title = cleanFileName(file.nameWithoutExtension)
                                Log.d(TAG, "EPUB标题无效，使用文件名: $title")
                            }
                        }
                        if (metadata.author.isNotEmpty()) {
                            author = metadata.author
                            if (!isValidAuthor(author)) {
                                author = "未知作者"
                                Log.d(TAG, "EPUB作者无效")
                            }
                        }
                        // 仅当缓存不存在时才提取封面
                        if (coverPath == null && metadata.coverImage != null) {
                            coverPath = saveCover(file.name, metadata.coverImage)
                        }
                    } else {
                        title = cleanFileName(file.nameWithoutExtension)
                        Log.d(TAG, "EPUB未提取到元数据，使用文件名: $title")
                    }
                }
            }
            "pdf" -> {
                // 如果有缓存且封面、标题、作者都有，跳过提取
                if (cachedBook != null && cachedCoverPath != null && cachedTitle != null) {
                    // 复用缓存，不重新提取
                    Log.d(TAG, "Using cached metadata for PDF: ${file.name}")
                } else {
                    // 使用修复后的原始提取器提取PDF元数据
                    val metadata = pdfMetadataExtractor.extractMetadata(file)
                    if (metadata != null) {
                        if (metadata.title.isNotEmpty()) {
                            title = metadata.title
                            Log.d(TAG, "PDF元数据标题: ${metadata.title}")
                        } else {
                            // 标题为空，从文件名提取
                            title = cleanFileName(file.nameWithoutExtension)
                            Log.d(TAG, "PDF标题为空，从文件名提取: $title")
                        }
                        if (metadata.author.isNotEmpty()) {
                            // 验证作者是否有效（检查是否有乱码字符）
                            if (isValidAuthor(metadata.author)) {
                                author = metadata.author
                                Log.d(TAG, "PDF元数据作者: ${metadata.author}")
                            } else {
                                // 作者无效，从文件名提取
                                val authorFromFilename = extractAuthorFromFileName(file.nameWithoutExtension)
                                if (authorFromFilename.isNotEmpty()) {
                                    author = authorFromFilename
                                    Log.d(TAG, "PDF作者无效，从文件名提取: ${authorFromFilename}")
                                } else {
                                    author = "未知"
                                }
                            }
                        } else {
                            // 作者为空，尝试从文件名提取
                            val authorFromFilename = extractAuthorFromFileName(file.nameWithoutExtension)
                            if (authorFromFilename.isNotEmpty()) {
                                author = authorFromFilename
                            }
                        }
                    } else {
                        // 没有提取到元数据，使用文件名
                        title = cleanFileName(file.nameWithoutExtension)
                        val authorFromFilename = extractAuthorFromFileName(file.nameWithoutExtension)
                        if (authorFromFilename.isNotEmpty()) {
                            author = authorFromFilename
                        }
                        Log.d(TAG, "PDF未提取到元数据，使用文件名: $title")
                    }

                    // 仅当缓存不存在时才提取PDF封面
                    if (coverPath == null) {
                        val cover = pdfExtractor.extractCover(file)
                        if (cover != null) {
                            coverPath = saveCover(file.name, cover)
                        }
                    }
                }
            }
            "mobi", "azw3", "azw", "prc" -> {
                // 如果有缓存且封面、标题、作者都有，跳过提取
                if (cachedBook != null && cachedCoverPath != null && cachedTitle != null) {
                    // 复用缓存，不重新提取
                    Log.d(TAG, "Using cached metadata for MOBI: ${file.name}")
                } else {
                    // 提取MOBI元数据
                    val metadata = mobiMetadataExtractor.extractMetadata(file)
                    if (metadata != null) {
                        if (metadata.title.isNotEmpty()) {
                            title = metadata.title
                            Log.d(TAG, "MOBI元数据标题: ${metadata.title}")
                        }
                        if (metadata.author.isNotEmpty()) {
                            author = metadata.author
                            Log.d(TAG, "MOBI元数据作者: ${metadata.author}")
                        }
                    } else {
                        title = cleanFileName(file.nameWithoutExtension)
                        Log.d(TAG, "MOBI未提取到元数据，使用文件名: $title")
                    }

                    // 仅当缓存不存在时才提取MOBI封面
                    if (coverPath == null) {
                        val cover = mobiCoverExtractor.extractCover(file)
                        if (cover != null) {
                            coverPath = saveCover(file.name, cover)
                        } else {
                            Log.d(TAG, "MOBI封面提取失败（未找到任何封面图像）")
                        }
                    }
                }
            }
        }

        // 如果封面文件缓存存在且当前没有封面路径，使用文件缓存
        if (coverPath == null) {
            coverPath = cachedCoverFile
        }

        BookInfo(
            file = file,
            title = title,
            author = author,
            coverPath = coverPath,
            progress = effectiveProgress,
            lastReadTime = effectiveLastReadTime,
            fileModifiedTime = file.lastModified()
        )
    }

    private fun saveCover(bookName: String, bitmap: android.graphics.Bitmap): String {
        val coverFile = File(cacheDir, bookName + "_cover.png")
        if (coverFile.exists()) return coverFile.absolutePath
        FileOutputStream(coverFile).use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, out)
        }
        return coverFile.absolutePath
    }
    
    /**
     * 检查标题是否有效（不是乱码）
     */
    private fun isValidTitle(title: String): Boolean {
        if (title.isEmpty()) return false
        
        // 检查是否有足够多的可读字符
        val readableCount = title.count { char ->
            char.isLetterOrDigit() || char.isWhitespace() || 
            "._-[]()（），。、；：？！".contains(char)
        }
        
        val readableRatio = readableCount.toDouble() / title.length
        return readableRatio >= 0.6 && title.length >= 2
    }

    /**
     * 检查作者是否有效
     */
    private fun isValidAuthor(author: String): Boolean {
        if (author.isEmpty() || author == "未知") return false

        // 检查是否有UTF-16解码错误的标志（替换字符、私密用区字符）
        val hasCorruptionMarker = author.any { char ->
            char.code == 0xFFFD ||  // 替换字符
            char.code in 0xE000..0xF8FF ||  // 私用区
            // 检查明显的无效码点（可能是字节错位导致的乱码）
            (char.code in 0x7000..0x8000 && !isCjkLike(char))
        }
        if (hasCorruptionMarker) {
            Log.d(TAG, "检测到作者名含乱码标志，判定为无效: $author")
            return false
        }

        // 检查是否包含足够多的CJK字符或西文字符
        val chineseCount = author.count { char ->
            char.code in 0x4E00..0x9FFF || // CJK基本汉字
            char.code in 0x3400..0x4DBF || // CJK扩展A
            char.isLetter() // 西文字母
        }

        // 对作者名稍微宽松一些
        val readableCount = author.count { char ->
            char.isLetterOrDigit() || char.isWhitespace() || "._-".contains(char)
        }

        val readableRatio = readableCount.toDouble() / author.length
        val isChineseAuthor = chineseCount >= 2 && chineseCount.toDouble() / author.length >= 0.5

        // 作者有效条件：可读比例足够 或 包含足够汉字
        return (readableRatio >= 0.5 && author.length >= 2) || isChineseAuthor
    }

    /**
     * 检查字符是否像CJK字符
     */
    private fun isCjkLike(char: Char): Boolean {
        val code = char.code
        // CJK基本汉字、扩展、标点
        return code in 0x4E00..0x9FFF ||
               code in 0x3400..0x4DBF ||
               code in 0x3000..0x303F ||
               code in 0xFF00..0xFFEF
    }
    
    /**
     * 清理文件名，移除文件扩展名、分类标签等，提取可读的书名
     */
    private fun cleanFileName(fileName: String): String {
        var cleaned = fileName.trim()

        // 移除常见的分类标签
        cleaned = cleaned.replace(Regex("^\\[.*?\\]\\s*"), "") // 移除开头的 [分类]

        // 提取标题部分（Author - Title 格式）
        val dashMatch = Regex("\\s*-\\s*").find(cleaned)
        if (dashMatch != null) {
            cleaned = cleaned.substring(dashMatch.range.last + 1).trim()
        }

        cleaned = cleaned.replace(Regex("\\s*\\..*$"), "") // 移除扩展名
        cleaned = cleaned.replace(Regex("\\.[A-Z0-9]{10}$"), "") // 移除Amazon ASIN

        // 移除常见的分隔符和多余空格
        cleaned = cleaned.replace(Regex("[-_\\.]{2,}"), " ") // 多个分隔符
        cleaned = cleaned.replace(Regex("\\s+"), " ") // 多个空格

        // 处理常见格式
        cleaned = cleaned.replace(Regex("(\\w+)\\s*-\\s*(\\w+)"), "$1 - $2") // 标准化破折号
        cleaned = cleaned.replace("·", "·") // 保持中文点

        return cleaned.trim()
    }

    /**
     * 从文件名提取作者名
     * 格式: [Category].Author - Title.pdf
     * 提取 ].和 - 之间的部分作为作者名
     */
    private fun extractAuthorFromFileName(fileName: String): String {
        val input = fileName.trim()

        // 查找 ]. 作为起始位置
        val dotAfterBracketIndex = input.indexOf("].")
        if (dotAfterBracketIndex < 0) {
            // 尝试简单格式: Author - Title
            val dashIndex = input.indexOf(" - ")
            if (dashIndex > 0) {
                return input.substring(0, dashIndex).trim()
            }
            return ""
        }

        // 查找 - 作为结束位置
        val dashIndex = input.indexOf(" - ", dotAfterBracketIndex + 2)
        if (dashIndex < 0) {
            return ""
        }

        // 提取 ]. 和 - 之间的内容
        return input.substring(dotAfterBracketIndex + 2, dashIndex).trim()
    }

    private fun saveCover(bookName: String, bytes: ByteArray): String {
        val coverFile = File(cacheDir, bookName + "_cover.png")
        if (coverFile.exists()) return coverFile.absolutePath
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap == null) return ""
        return saveCover(bookName, bitmap)
    }

    private fun sortBooks(books: List<BookInfo>): List<BookInfo> {
        val sorted = books.sortedWith(
           compareByDescending<BookInfo> { it.isRead }
                .thenByDescending { if (it.isRead) it.lastReadTime else 0 }
                .thenBy { it.fileModifiedTime }
        )
        // 打印排序后的前5本书，用于调试
        sorted.take(5).forEachIndexed { index, book ->
            Log.d(TAG, "Sort result #$index: ${book.title} (read=${book.isRead}, progress=${book.progress}, lastRead=${book.lastReadTime}, fileTime=${book.fileModifiedTime})")
        }
        return sorted
    }

    fun startWatching() {
        stopWatching()
        fileObserver = BooksFileObserver(booksDir) {
            viewModelScope.launch {
                val newBooks = loadBooks()
                allBooksFlow.value = newBooks
            }
        }
        fileObserver?.startWatching()
    }

    fun stopWatching() {
        fileObserver?.stopWatching()
        fileObserver = null
    }

    /**
     * 记录书籍最后打开时间（用于排序），并立即更新列表排序
     */
    fun recordBookOpened(book: BookInfo) {
        val now = System.currentTimeMillis()
        preferencesManager.setBookLastOpened(book.file.absolutePath)
        Log.d(TAG, "Recorded book opened: ${book.title} at $now")

        // 立即更新列表排序（在应用内预排序，用户返回APP时已就绪）
        val current = allBooksFlow.value
        val bookIndex = current.indexOfFirst { it.file.absolutePath == book.file.absolutePath }
        if (bookIndex >= 0) {
            val updated = current.toMutableList()
            updated[bookIndex] = book.copy(
                progress = if (book.progress == 0) 1 else book.progress,
                lastReadTime = now
            )
            allBooksFlow.value = updated
            Log.d(TAG, "Updated book in list for immediate sort: ${book.title}")
        }
    }

    fun openBook(book: BookInfo, useChooser: Boolean = false): Intent? {
        val mimeType = book.mimeType
        val uri: Uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            book.file
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
    }

    /**
     * 获取用于"选择打开方式"的 Intent（带伪造参数以绕过默认应用）
     */
    fun getOpenWithIntent(book: BookInfo): Intent? {
        val mimeType = book.mimeType
        val uri: Uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            book.file
        )
        // 使用伪造的 MIME type 后缀来绕过系统默认应用缓存
        // 原始: application/x-mobipocket-ebook
        // 伪造: application/x-mobipocket-ebook.chooser
        val fakeMimeType = "$mimeType.chooser"

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, fakeMimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            // 添加排除标志来绕过缓存
            addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
    }

    /**
     * 获取原始 Intent（用于正常打开，不带伪造参数）
     */
    fun getOriginalOpenIntent(book: BookInfo): Intent? {
        val mimeType = book.mimeType
        val uri: Uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            book.file
        )

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
    }

    fun setPreferredReader(format: String, packageName: String?) {
        preferencesManager.setPreferredReader(format, packageName)
    }

    /**
     * 获取支持指定文件格式的应用列表
     * @param book 书籍信息
     * @return 支持的应用列表
     */
    fun getSupportedApps(book: BookInfo): List<ResolveInfo> {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            book.file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, book.mimeType)
        }
        val packageManager: PackageManager = context.packageManager
        return packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    }

    /**
     * 获取是否首次打开指定格式
     * @param format 文件格式
     * @return true 表示是首次打开
     */
    fun isFirstOpenFormat(format: String): Boolean {
        return preferencesManager.isFirstOpenFormat(format)
    }

    /**
     * 获取格式对应的应用内默认阅读器包名
     * @param format 文件格式
     * @return 包名，null 表示未设置
     */
    fun getPreferredReaderFormat(format: String): String? {
        return preferencesManager.getPreferredReader(format)
    }

    /**
     * 删除书籍（从缓存中删除封面）
     * @param book 书籍信息
     */
    fun removeBook(book: BookInfo) {
        viewModelScope.launch(Dispatchers.IO) {
            // 删除封面缓存
            book.coverPath?.let { coverPath ->
                try {
                    File(coverPath).delete()
                    Log.d(TAG, "Deleted cover: $coverPath")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to delete cover: ${e.message}")
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopWatching()
    }
}

class BooksPagingSource(
    private val books: List<BookInfo>
) : PagingSource<Int, BookInfo>() {

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, BookInfo> {
        return try {
            val key = params.key ?: 0
            val pageSize = BookInfo.PAGE_SIZE
            val fromIndex = key * pageSize
            val toIndex = minOf((key + 1) * pageSize, books.size)
            val pageBooks = if (fromIndex < books.size) {
                books.subList(fromIndex, toIndex)
            } else {
                emptyList()
            }
            LoadResult.Page(
                data = pageBooks,
                prevKey = if (key == 0) null else key - 1,
                nextKey = if (toIndex >= books.size) null else key + 1
            )
        } catch (e: Exception) {
            LoadResult.Error(e)
        }
    }

    override fun getRefreshKey(state: PagingState<Int, BookInfo>): Int? {
        return state.anchorPosition?.let { anchorPosition ->
            state.closestPageToPosition(anchorPosition)?.prevKey?.plus(1)
                ?: state.closestPageToPosition(anchorPosition)?.nextKey?.minus(1)
        }
    }
}
