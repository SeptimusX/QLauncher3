# QLauncher3 应用说明

## 项目概述

**QLauncher3** 是一个专为电子墨水屏优化的 Android 启动器，提供书籍管理和应用启动功能。

- **包名**: `com.septimusx.qlauncher3`
- **最低 SDK**: 24 (Android 7.0)
- **目标 SDK**: 34 (Android 14)
- **构建系统**: Gradle with Kotlin DSL
- **开发语言**: Kotlin

---

## 项目结构

```
app/src/main/java/com/septimusx/qlauncher3/
├── MainActivity.kt              # 主入口
├── adapter/                     # 适配器层
│   ├── AppsAdapter.kt
│   ├── AppsPagingAdapter.kt
│   └── BooksPagingAdapter.kt
├── model/                       # 数据模型
│   ├── AppInfo.kt
│   └── BookInfo.kt
├── ui/                          # UI 层
│   ├── apps/                    # 应用标签页
│   │   ├── AppsFragment.kt
│   │   ├── AppsViewModel.kt
│   │   └── AppsPagingSource.kt
│   └── books/                   # 书籍标签页
│       ├── BooksFragment.kt
│       ├── BooksViewModel.kt
│       └── BooksPagingSource.kt
└── utils/                       # 工具类
    ├── BookProgressReader.kt
    ├── BooksFileObserver.kt
    ├── EpubMetadataExtractor.kt
    ├── MobiMetadataExtractor.kt
    ├── MobiCoverExtractor.kt
    ├── PdfMetadataExtractor.kt
    ├── PdfBoxMetadataExtractor.kt
    ├── PdfCoverExtractor.kt
    ├── PermissionUtils.kt
    ├── PreferencesManager.kt
    ├── XmpMetadataTest.kt
    └── XmpTestPdfCreator.kt
```

---

## 1. 主入口 (MainActivity.kt)

### 功能描述
单一活动，作为启动器首页，使用 ViewPager2 实现标签页切换。

### 主要方法

| 方法名 | 功能 |
|--------|------|
| `onCreate(Bundle)` | 初始化 ViewPager2、TabLayout，设置壁纸、导航栏透明 |
| `setupViewPager()` | 配置 ViewPager2 适配器和页面切换回调 |
| `setupTabLayout()` | 配置 TabLayout 并关联 ViewPager2 |
| `showDefaultLauncherDialog()` | 提示用户设为默认启动器 |
| `onBackPressed()` | 返回键处理 - 回到 Books 标签页 |
| `onResume()` | 从其他应用返回时回到 Books 标签页 |

### 数据类/常量

| 名称 | 类型 | 描述 |
|------|------|------|
| `DEFAULT_LAUNCHER_PACKAGE` | String | 默认启动器包名 "com.android.launcher3" |
| `lastSelectedTab` | Int | 记录上次选中的标签页索引 |

---

## 2. 数据模型 (model/)

### 2.1 AppInfo.kt

应用信息数据类。

#### 属性

| 属性 | 类型 | 描述 |
|------|------|------|
| `packageName` | String | 应用包名 |
| `label` | String | 应用显示名称 |
| `icon` | Drawable | 应用图标 |
| `launchIntent` | Intent | 启动 Intent |

#### 常量

| 名称 | 值 | 描述 |
|------|------|------|
| `PAGE_SIZE` | 20 | 每页显示的应用数 (5行×4列) |
| `CREATOR` | Parcelable.Creator | Parcelable 实现 |

#### 伴生对象方法

| 方法名 | 功能 |
|--------|------|
| `isSystemApp(Context, String)` | 判断是否为系统应用 |
| `getSupportedApps(Context, String)` | 获取支持指定 MIME 类型的应用 |

---

### 2.2 BookInfo.kt

电子书信息数据类。

#### 属性

| 属性 | 类型 | 描述 |
|------|------|------|
| `file` | File | 书籍文件 |
| `title` | String | 书名 |
| `author` | String | 作者 |
| `coverPath` | String? | 封面缓存路径 |
| `progress` | Int | 阅读进度 (0-100) |
| `lastReadTime` | Long | 最后阅读时间 |
| `fileModifiedTime` | Long | 文件修改时间 |

#### 常量

| 名称 | 值 | 描述 |
|------|------|------|
| `PAGE_SIZE` | 12 | 每页显示的书籍数 (4行×3列) |
| `SUPPORTED_FORMATS` | List<String> | 支持的格式: `epub`, `azw3`, `pdf`, `mobi`, `azw`, `prc` |

#### 伴生对象方法

| 方法名 | 功能 |
|--------|------|
| `getFormat(File)` | 获取书籍格式 |
| `isSupportedFormat(File)` | 检查格式是否支持 |
| `getMimeType(String)` | 获取 MIME 类型 |
| `PDF` → `application/pdf` |
| `EPUB` → `application/epub+zip` |
| `MOBI系列` → `application/x-mobipocket-ebook` |

#### 计算属性

| 属性 | 返回值 | 描述 |
|------|--------|------|
| `isRead` | Boolean | 是否已读 (`progress > 0`) |
| `format` | String | 书籍格式 |
| `mimeType` | String | MIME 类型 |

---

## 3. UI 层 (ui/)

### 3.1 Books 标签页 (ui/books/)

#### 3.1.1 BooksFragment.kt

书籍标签页 Fragment。

##### 属性

| 名称 | 类型 | 描述 |
|------|------|------|
| `ITEMS_PER_PAGE` | Int | 每页9本书 (3×3布局) |
| `_binding` | FragmentBooksBinding? | 视图绑定 |
| `viewModel` | BooksViewModel | ViewModel |
| `allBooksList` | List<BookInfo> | 所有书籍列表 |
| `currentPage` | Int | 当前页码 |
| `totalPages` | Int | 总页数 |

##### 主要方法

| 方法名 | 功能 |
|--------|------|
| `checkAndRequestPermissions()` | 检查并请求存储权限 |
| `showManageStorageRequest()` | 显示 MANAGE_EXTERNAL_STORAGE 权限请求对话框 |
| `loadBooks()` | 加载书籍列表 |
| `observeData()` | 监听书籍列表 Flow |
| `updateViewPager()` | 更新 ViewPager 适配器 |
| `openBook(BookInfo)` | 打开书籍 |
| `openBookWithIntent(BookInfo)` | 使用 Intent 打开书籍 |
| `showFormat???Dialog(BookInfo, List)` | 显示首次格式选择的对话框 |
| `showBookMenu(BookInfo)` | 显示长按菜单（选择打开方式、删除） |
| `showOpenWithDialog(BookInfo)` | 显示选择打开方式对话框 |
| `showDeleteBookDialog(BookInfo)` | 显示删除书籍对话框 |
| `deleteBook(BookInfo, Boolean)` | 删除书籍 |
| `onResume()` | 重新排序书籍列表 |

##### 内部类

###### BookPagerAdapter
ViewPager2 适配器，管理书页。

| 方法 | 功能 |
|------|------|
| `getItemCount()` | 获取总页数 |
| `createFragment(Int)` | 创建指定位置的 Fragment |

###### BookPageFragment
单页书籍显示 Fragment，内部使用 RecyclerView。

| 方法 | 功能 |
|------|------|
| `newInstance(Array<BookInfo>, ...): BookPageFragment` | 创建实例 |
| `onCreateView()` | 创建 RecyclerView 视图 |
| `onViewCreated()` | 配置 RecyclerView、设置 padding、适配器 |

###### BookSimpleAdapter
书籍列表适配器。

| 方法 | 功能 |
|------|------|
| `updateItemSize(Int, Int)` | 更新 item 尺寸 |
| `onCreateViewHolder()` | 创建 ViewHolder |
| `onBindViewHolder()` | 绑定数据，异步加载封面 |

---

#### 3.1.2 BooksViewModel.kt

书籍数据管理 ViewModel。

##### 属性

| 名称 | 类型 | 描述 |
|------|------|------|
| `booksDir` | File | 书籍目录 (`/sdcard/Books`) |
| `cacheDir` | File | 封面缓存目录 (`/cache/book_covers`) |
| `fileStateCache` | Map<String, FileState> | 文件状态缓存 |
| `booksCacheMap` | Map<String, BookInfo> | 书籍缓存 |
| `allBooksFlow` | MutableStateFlow<List<BookInfo>> | 所有书籍 Flow |
| `booksListFlow` | Flow<List<BookInfo>> | 排序后的书籍 Flow |
| `booksFlow` | Flow<PagingData<BookInfo>> | 分页书籍 Flow |

##### 数据类

| 名称 | 属性 | 描述 |
|------|------|------|
| `FileState` | `size: Long, lastModified: Long` | 文件状态记录 |

##### 主要方法

| 方法名 | 功能 | 挂起 |
|--------|------|------|
| `refreshBooks()` | 刷新书籍列表 | ✗ |
| `resortBooks()` | 重新排序书籍列表 | ✗ |
| `loadBooks()` | 加载书籍（从文件系统） | ✓ |
| `createBookInfo(File, BookInfo?)` | 创建书籍信息（提取元数据） | ✓ |
| `saveCover(bookName, ByteArray)` | 保存封面到缓存 | ✗ |
| `sortBooks(List<BookInfo>)` | 排序书籍（已读优先→最后阅读时间→文件时间） | ✗ |
| `startWatching()` | 开始监听文件变化 | ✗ |
| `stopWatching()` | 停止监听 | ✗ |
| `recordBookOpened(BookInfo)` | 记录书籍打开时间 | ✗ |
| `openBook(BookInfo)` | 打开书籍（创建 Intent） | ✗ |
| `getOpenWithIntent(BookInfo)` | 获取选择打开方式 Intent | ✗ |
| `setPreferredReader(String, String?)` | 设置默认阅读器 | ✗ |
| `removeBook(BookInfo)` | 删除书籍（移除缓存） | ✓ |

##### 读取相关方法

| 方法名 | 功能 | 挂起 |
|--------|------|------|
| `getSupportedApps(BookInfo)` | 获取支持该格式的应用 | ✗ |
| `isFirstOpenFormat(String)` | 检查是否首次打开格式 | ✗ |
| `getPreferredReaderFormat(String)` | 获取默认阅读器包名 | ✗ |

##### 验证方法

| 方法名 | 功能 |
|--------|------|
| `isValidTitle(String)` | 检查标题是否有效 |
| `isValidAuthor(String)` | 检查作者是否有效（检测乱码） |
| `isCjkLike(Char)` | 检查字符是否像 CJK 字符 |
| `cleanFileName(String)` | 清理文件名（移除分类标签、扩展名） |
| `extractAuthorFromFileName(String)` | 从文件名提取作者 |

##### 分页相关

| 类名 | 描述 |
|------|------|
| `BooksPagingSource` | 分页数据源，管理书籍分页加载 |

---

#### 3.1.3 BooksPagingSource.kt

Paging 3 分页数据源。

| 方法 | 功能 |
|------|------|
| `load(LoadParams<Int>)` | 加载指定页数据 |
| `getRefreshKey(PagingState<Int, BookInfo>)` | 获取刷新键 |

---

### 3.2 Apps 标签页 (ui/apps/)

#### 3.2.1 AppsFragment.kt

应用标签页 Fragment。

##### 属性

| 名称 | 类型 | 描述 |
|------|------|------|
| `_binding` | FragmentAppsBinding? | 视图绑定 |
| `viewModel` | AppsViewModel | ViewModel |
| `ITEMS_PER_PAGE` | Int | 每页16个应用 (4×4布局) |
| `totalApps` | Int | 总应用数 |
| `totalPages` | Int | 总页数 |

##### 主要方法

| 方法名 | 功能 |
|--------|------|
| `onCreateView()` | 创建视图 |
| `onViewCreated()` | 设置 ViewPager2、配置页面信息 |
| `observeData()` | 监听应用列表 Flow |
| `loadApps()` | 加载应用列表 |
| `onResume()` | 重新排序应用列表 |
| `onOptionsItemSelected()` | 处理菜单项 |

##### 内部类

###### AppPagerAdapter
ViewPager2 适配器。

| 方法 | 功能 |
|------|------|
| `getItemCount()` | 获取总页数 |
| `createFragment(Int)` | 创建指定位置的 Fragment |

###### AppPageFragment
单页应用显示 Fragment。

| 方法 | 功能 |
|------|------|
| `newInstance(Array<AppInfo>, ...): AppPageFragment` | 创建实例 |
| `onCreateView()` | 创建 RecyclerView |
| `onViewCreated()` | 配置 RecyclerView、适配器 |

###### AppSimpleAdapter
应用列表适配器。

| 方法 | 功能 |
|------|------|
| `updateItemSize(Int, Int)` | 更新 item 尺寸 |
| `onCreateViewHolder()` | 创建 ViewHolder |
| `onBindViewHolder()` | 绑定数据（应用图标和名称） |

---

#### 3.2.2 AppsViewModel.kt

应用数据管理 ViewModel。

##### 属性

| 名称 | 类型 | 描述 |
|------|------|------|
| `allAppsFlow` | MutableStateFlow<List<AppInfo>> | 所有应用 Flow |
| `appsFlow` | Flow<List<AppInfo>> | 排序后的应用 Flow |

##### 主要方法

| 方法名 | 功能 | 挂起 |
|--------|------|------|
| `loadApps()` | 加载应用列表 | ✓ |
| `sortApps(List<AppInfo>)` | 排序应用（非系统优先→名称排序） | ✗ |

---

#### 3.2.3 AppsPagingSource.kt

Paging 3 分页数据源。

| 方法 | 功能 |
|------|------|
| `load(LoadParams<Int>)` | 加载指定页数据 |
| `getRefreshKey(PagingState<Int, AppInfo>)` | 获取刷新键 |

---

## 4. 适配器层 (adapter/)

### 4.1 AppsAdapter.kt

应用列表适配器（Legacy）。

| 方法 | 功能 |
|------|------|
| `onCreateViewHolder()` | 创建 ViewHolder |
| `onBindViewHolder()` | 绑定数据 |
| `onViewRecycled()` | 回收 View |

### 4.2 AppsPagingAdapter.kt

应用分页适配器（Paging 3）。

| 方法 | 功能 |
|------|------|
| `onCreateViewHolder()` | 创建 ViewHolder |
| `onBindViewHolder()` | 绑定数据 |

### 4.3 BooksPagingAdapter.kt

书籍分页适配器（Paging 3）。

| 方法 | 功能 |
|------|------|
| `onCreateViewHolder()` | 创建 ViewHolder |
| `onBindViewHolder()` | 绑定数据，显示封面、标题、作者、进度条 |

---

## 5. 工具类 (utils/)

### 5.1 PreferencesManager.kt

SharedPreferences 管理类。

#### 属性

| 名称 | 类型 | 描述 |
|------|------|------|
| `prefs` | SharedPreferences | SharedPreferences 实例 |

#### 常量

| 名称 | 值 | 描述 |
|------|------|------|
| `PREFS_NAME` | "q_launcher_prefs" | SharedPreferences 名称 |

#### 方法

| 方法名 | 功能 |
|--------|------|
| `hasShownLauncherDialog` | 是否已显示设为默认启动器对话框 |
| `getPreferredReader(format)` | 获取指定格式的默认阅读器包名 |
| `setPreferredReader(format, packageName)` | 设置指定格式的默认阅读器 |
| `clearPreferredReaders()` | 清除所有默认阅读器设置 |
| `isFirstOpenFormat(format)` | 检查是否首次打开指定格式 |
| `setBookLastOpened(bookPath)` | 记录书籍最后打开时间 |
| `getBookLastOpened(bookPath)` | 获取书籍最后打开时间 |
| `getAllOpenedBooks()` | 获取所有已打开书籍记录 |

---

### 5.2 BookProgressReader.kt

阅读进度读取器，从外部阅读器应用读取进度。

#### 方法

| 方法名 | 功能 |
|--------|------|
| `readProgress(File)` | 读取书籍阅读进度 |

#### 内部类

##### ProgressData
进度数据。

| 属性 | 类型 | 描述 |
|------|------|------|
| `percentFinished` | Int | 完成百分比 (0-100) |
| `lastReadTime` | Long | 最后阅读时间 |
| `currentPage` | Int | 当前页 |
| `totalPages` | Int | 总页数 |

##### 支持的阅读器

| 阅读器 | 进度文件位置 | 进度百分比位置 |
|--------|--------------|----------------|
| KOReader | `{file}.sdr/metadata.pdf.lua` | `["percent_finished"]` |
| AlReader | `AlReader.Books/bookmarks.txt` | `/{bookName}/` |

---

### 5.3 BooksFileObserver.kt

文件监听器，监听 Books 目录变化。

| 属性/方法 | 描述 |
|-----------|------|
| `observer` | FileObserver 实例 |
| `startWatching()` | 开始监听 |
| `stopWatching()` | 停止监听 |

**监听事件**: `CREATE`, `DELETE`, `MODIFY`, `MOVED_FROM`, `MOVED_TO`

---

### 5.4 EpubMetadataExtractor.kt

EPUB 元数据提取器。

#### 方法

| 方法名 | 挂起 | 功能 |
|--------|------|------|
| `extractMetadata(File)` | ✓ | 提取 EPUB 元数据 |

#### 内部类

##### EpubMetadata
元数据结构。

| 属性 | 类型 | 描述 |
|------|------|------|
| `title` | String | 书名 |
| `author` | String | 作者 |
| `coverImage` | ByteArray? | 封面图片数据 |

#### 提取逻辑
1. 解析 ZIP 结构
2. 读取 `META-INF/container.xml` 找到 `.opf` 文件
3. 解析 `.opf` 提取 `dc:title`, `dc:creator`
4. 从 `.opf` 提取封面图片引用并解码

---

### 5.5 MobiMetadataExtractor.kt

MOBI/AZW3 元数据提取器。

#### 方法

| 方法名 | 挂起 | 功能 |
|--------|------|------|
| `extractMetadata(File)` | ✓ | 提取 MOBI 元数据 |

#### 内部类

##### MobiMetadata
元数据结构。

| 属性 | 类型 | 描述 |
|------|------|------|
| `title` | String | 书名 |
| `author` | String | 作者 |
| `description` | String | 描述 |

#### 提取逻辑
1. 检测 PDB 格式
2. 找到 MOBI 头
3. 读取 MOBI header 获取基本信息
4. 解析 EXTH 记录（类型: 100-作者, 101-标题, 103-描述）
5. 处理 packed record

---

### 5.6 MobiCoverExtractor.kt

MOBI/AZW3 封面提取器。

#### 方法

| 方法名 | 挂起 | 功能 |
|--------|------|------|
| `extractCover(File)` | ✗ | 提取 MOBI 封面 |

#### 提取策略
1. **EXTH 方式**: 从 EXTH 记录类型 201 (CoverOffset) 获取封面偏移
2. **搜索方式**: 在文件中搜索 JPEG/PNG 签名，根据尺寸比例评分

#### 封面评分标准
| 条件 | 要求 |
|------|------|
| 宽高比 | 0.4 - 0.9 (竖版) |
| 最小像素 | 200,000 像素 |
| 目标比例 | 0.667 (2:3 标准) |

---

### 5.7 PdfMetadataExtractor.kt

PDF 元数据提取器（自定义实现）。

#### 方法

| 方法名 | 挂起 | 功能 |
|--------|------|------|
| `extractMetadata(File)` | ✗ | 提取 PDF 元数据 |

#### 内部类

##### PdfMetadata
元数据结构。

| 属性 | 类型 | 描述 |
|------|------|------|
| `title` | String | 书名 |
| `author` | String | 作者 |

##### XmpMetadata
XMP 元数据结构。

| 属性 | 类型 | 描述 |
|------|------|------|
| `title` | String | 书名 |
| `author` | String | 作者 |
| `creator` | String | 创建者 |
| `description` | String | 描述 |

#### 提取逻辑
1. 检查 PDF 文件头
2. 搜索 XMP 元数据流 (`/Metadata`)
3. 解析 XMP XML (支持 Dublin Core 命名空间)
4. 如果 XMP 不可用，搜索 Info 字典
5. 处理 UTF-16 BE/LE 编码
6. 检测并修复乱码字符

#### 编码支持
- UTF-16 BE/LE (自动检测 BOM)
- GBK/GB2312/GB18030 (中文)
- Big5/MS950 (繁体中文)
- ISO-8859-1 (回退)

#### 字节对齐修复
检测并修复 PDF 转义序列导致的错位 (如 `0x5C 0x5C`)

---

### 5.8 PdfBoxMetadataExtractor.kt

PDF 元数据提取器（基于 Apache PDFBox）。

#### 方法

| 方法名 | 功能 |
|--------|------|
| `extractMetadata(file: File): PdfMetadata?` | 使用 PDFBox 提取 PDF 元数据 |

使用 `com.tom-roush:pdfbox-android` 库。

---

### 5.9 PdfCoverExtractor.kt

PDF 封面提取器。

#### 方法

| 方法名 | 功能 |
|--------|------|
| `extractCover(file: File): Bitmap?` | 提取 PDF 第一页作为封面 |

#### 提取逻辑
1. 使用 Android `PdfRenderer` API
2. 渲染第一页为 `Bitmap`
3. 调整尺寸为 300×400，保持比例

---

### 5.10 PermissionUtils.kt

权限工具类。

#### 方法

| 方法名 | 功能 |
|--------|------|
| `hasVideoPermission(Context)` | 检查视频权限 (Android 13+) |
| `hasImagePermission(Context)` | 检查图片权限 (Android 13+) |
| `hasReadExternalStoragePermission(Context)` | 检查外部存储权限 |
| `hasBooksAccess(Context)` | 检查 Books 目录访问权限 |

---

## 6. 资源文件结构

### 布局文件 (res/layout/)

| 文件名 | 描述 |
|--------|------|
| `activity_main.xml` | 主活动布局 (ViewPager2 + TabLayout) |
| `fragment_apps.xml` | 应用标签页布局 (ViewPager + 页面信息) |
| `fragment_books.xml` | 书籍标签页布局 (ViewPager + 页面信息) |
| `item_app.xml` | 应用 item 布局 |
| `item_book.xml` | 书籍 item 布局 (带进度条) |
| `simple_app_item.xml` | 紧凑应用 item 布局 |
| `simple_book_item.xml` | 紧凑书籍 item 布局 |

### Values 资源 (res/values/)

| 文件名 | 描述 |
|--------|------|
| `strings.xml` | 字符串资源 |
| `colors.xml` | 颜色资源 |
| `dimens.xml` | 尺寸资源 |
| `themes.xml` | 主题资源 |

### Drawable 资源 (res/drawable/)

| 文件名 | 描述 |
|--------|------|
| `book_cover_placeholder.xml` | 书籍封面占位符 |
| `book_cover_with_border.xml` | 带边框的封面 |
| `cover_border.xml` | 封面边框 |
| `cover_border_foreground.xml` | 封面边框前景 |

### XML 资源 (res/xml/)

| 文件名 | 描述 |
|--------|------|
| `file_paths.xml` | FileProvider 配置 |

---

## 7. 应用工作流程

### 7.1 启动流程

```
启动应用
    ↓
MainActivity.onCreate()
    ↓
setupViewPager() + setupTabLayout()
    ↓
检查是否为默认启动器
    ↓
显示设置默认启动器对话框（首次）
    ↓
加载 Books/Aps 标签页
```

### 7.2 书籍加载流程

```
BooksFragment
    ↓
checkAndRequestPermissions()
    ↓
loadBooks() - 触发 ViewModel
    ↓
BooksViewModel.loadBooks()
    ↓
扫描 /sdcard/Books 目录
    ↓
检查文件状态缓存
    ↓
分类：新增 / 修改 / 未变更 / 删除
    ↓
并行提取元数据 (PDF, EPUB, MOBI)
    ↓
提取封面、读取进度
    ↓
保存到缓存
    ↓
BooksViewModel.sortBooks()
    ↓
更新 UI
```

### 7.3 书籍打开流程

```
点击书籍
    ↓
检查是否首次打开该格式
    ↓
    ├─ 是 → showFormat???Dialog()
    │           ↓
    │      选择阅读器
    │           ↓
    │      setPreferredReader()
    │           ↓
    └─ 否 → openBookWithIntent()
              ↓
         检查默认阅读器
              ↓
         使用指定阅读器打开
              ↓
         recordBookOpened()
```

---

## 8. 依赖库 (build.gradle.kts)

### Android 核心库
- `androidx.core:core-ktx`
- `androidx.appcompat:appcompat`
- `com.google.android.material:material`

### 生命周期
- `androidx.lifecycle:runtime-ktx`
- `androidx.lifecycle:viewmodel-ktx`
- `androidx.lifecycle:livedata-ktx`

### UI 组件
- `androidx.viewpager2:viewpager2`
- `androidx.fragment:fragment-ktx`
- `androidx.constraintlayout:constraintlayout`

### 分页
- `androidx.paging:paging-runtime:3.2.1`

### 协程
- `org.jetbrains.kotlinx:kotlinx-coroutines-android`
- `org.jetbrains.kotlinx:kotlinx-coroutines-core`

### 图片加载
- `io.coil-kt:coil:2.5.0`

### PDF 处理
- `com.tom-roush:pdfbox-android`

---

## 9. 数据流架构

```
┌─────────────────────────────────────────────────────────────┐
│                         MainActivity                         │
│                    (单一入口，管理标签页)                      │
└─────────────────────────────┬───────────────────────────────┘
                              │
              ┌───────────────┴───────────────┐
              │                               │
┌─────────────▼──────────────┐  ┌────────────▼──────────────┐
│      BooksFragment        │  │        AppsFragment       │
│                           │  │                           │
│  - 权限管理                │  │  - 应用列表显示             │
│  - 书籍列表                │  │  - 应用启动               │
│  - 翻页/选择打开方式        │  │  - 分页显示                │
│  - 删除书籍                │  │                           │
└─────────────┬──────────────┘  └────────────┬──────────────┘
              │                               │
┌─────────────▼──────────────┐  ┌────────────▼──────────────┐
│     BooksViewModel        │  │      AppsViewModel        │
│                           │  │                           │
│  - loadBooks()            │  │  - loadApps()             │
│  - 元数据提取             │  │  - sortApps()             │
│  - 封面缓存               │  │  - 应用列表管理            │
│  - 进度读取               │  │                           │
│  - 文件监听               │  │                           │
│  - 默认阅读器管理         │  │                           │
└─────────────┬──────────────┘  └────────────┬──────────────┘
              │                               │
              │         ┌─────────────────────▼─────────────────────┐
              │         │                  Utils Layer               │
              │         │  ┌─────────────────────────────────────┐   │
              │         │  │     Metadata Extraction             │   │
              │         │  │  - EpubMetadataExtractor          │   │
              │         │  │  - MobiMetadataExtractor          │   │
              │         │  │  - PdfMetadataExtractor           │   │
              │         │  │  - PdfBoxMetadataExtractor        │   │
              │         │  └─────────────────────────────────────┘   │
              │         │  ┌─────────────────────────────────────┐   │
              │         │  │       Cover Extraction              │   │
              │         │  │  - MobiCoverExtractor              │   │
              │         │  │  - PdfCoverExtractor              │   │
              │         │  └─────────────────────────────────────┘   │
              │         │  ┌─────────────────────────────────────┐   │
              │         │  │       Utilities                     │   │
              │         │  │  - BookProgressReader             │   │
              │         │  │  - BooksFileObserver             │   │
              │         │  │  - PreferencesManager             │   │
              │         │  │  - PermissionUtils                │   │
              │         │  └─────────────────────────────────────┘   │
              │         └───────────────────────────────────────────┘
              │
┌─────────────▼──────────────┐
│     BooksPagingSource     │  ┌─────────────────────────────────┐
│                           │  │            Models               │
│  - 分页数据管理            │  │  ┌─────────────────────────────┐ │
│  - 页面加载                │  │  │  BookInfo (书籍信息)        │ │
└───────────────────────────┘  │  │  - 封面、进度、元数据       │ │
                              │  └─────────────────────────────┘ │
                              │  ┌─────────────────────────────┐ │
                              │  │  AppInfo (应用信息)         │ │
                              │  │  - 包名、名称、图标         │ │
                              │  └─────────────────────────────┘ │
                              └─────────────────────────────────┘

数据流: ViewModel → Flow → Fragment → Adapter → UI
```

---

## 10. 支持的电子书格式详解

### PDF (.pdf)
- **元数据提取**: XMP + Info 字典，支持 UTF-16 编码
- **封面提取**: PdfRenderer (第一页)
- **MIME**: `application/pdf`

### EPUB (.epub)
- **元数据提取**: OPF 文件 (DC 命名空间)
- **封面提取**: 嵌入在 EPUB 中的图片
- **MIME**: `application/epub+zip`

### MOBI / AZW3 / AZW / PRC
- **元数据提取**: PDB + MOBI header + EXTH 记录
- **封面提取**: EXTH CoverOffset 或文件签名搜索
- **MIME**: `application/x-mobipocket-ebook`

---

## 11. 阅读进度支持

### KOReader
- **进度文件**: `{book}.sdr/metadata.pdf.lua`
- **字段**: `percent_finished`, `total_page_count`, `last_read_time`

### AlReader
- **进度文件**: `AlReader.Books/bookmarks.txt`
- **格式**: `{bookName}/{percent}%`

---

## 12. 权限管理

| Android 版本 | 所需权限 |
|--------------|----------|
| Android 13+ | `READ_MEDIA_IMAGES` |
| Android 11-12 | `READ_EXTERNAL_STORAGE` |
| Android 10及以下 | `READ_EXTERNAL_STORAGE` |
| 访问任意目录 | `MANAGE_EXTERNAL_STORAGE` |

---

## 13. 特性总结

### 核心功能
- ✅ 双标签页: Books × Apps
- ✅ 3×3 书籍网格布局（每页9本）
- ✅ 4×4 应用网格布局（每页16个）
- ✅ 滑动翻页
- ✅ 书籍封面缓存
- ✅ 阅读进度追踪
- ✅ 元数据提取
- ✅ 按阅读状态排序
- ✅ 按格式设置默认阅读器
- ✅ 长按菜单（打开方式/删除）
- ✅ 文件变化监听

### 性能优化
- ✅ 文件状态缓存（避免重复解析）
- ✅ 封面缓存（避免重复提取）
- ✅ 并行处理（loadBooks）
- ✅ 分页加载（Paging 3）
- ✅ 异步图片加载
- ✅ DiffUtil 高效更新

### 用户体验
- ✅ 电子墨水屏友好的简洁 UI
- ✅ 首次打开时引导设置启动器
- ✅ 阅读器格式记忆
- ✅ 从阅读器返回时自动刷新进度
- ✅ 删除时可选择同时删除源文件
