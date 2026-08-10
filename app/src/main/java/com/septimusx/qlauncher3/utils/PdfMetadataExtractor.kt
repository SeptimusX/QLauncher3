package com.septimusx.qlauncher3.utils

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.regex.Pattern
import java.util.zip.Inflater
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * PDF元数据提取器
 * 用于从PDF文件中提取标题、作者等元数据信息
 */
class PdfMetadataExtractor {

    companion object {
        private const val TAG = "PdfMetadataExtractor"
        
        // PDF元数据字段标识符
        private const val TITLE_KEY = "/Title"
        private const val AUTHOR_KEY = "/Author"
        
        // XMP XML命名空间
        private const val DC_NAMESPACE = "http://purl.org/dc/elements/1.1/"
        private const val PDF_NAMESPACE = "http://ns.adobe.com/pdf/1.3/"
        private const val XMP_NAMESPACE = "http://ns.adobe.com/xap/1.0/"
        
        // PDF对象引用模式
        private val OBJ_REF_PATTERN = Pattern.compile("(\\d+)\\s+(\\d+)\\s+obj")
        
        // PDF元数据流模式
        private val METADATA_STREAM_PATTERN = Pattern.compile("/Metadata\\s+(\\d+)\\s+\\d+\\s+R", Pattern.CASE_INSENSITIVE)
        
        // PDF对象模式 - 更精确地匹配文档信息字典
        private val CATALOG_PATTERN = Pattern.compile("/Type\\s*/Catalog", Pattern.CASE_INSENSITIVE)
        private val INFO_REF_PATTERN = Pattern.compile("/Info\\s+(\\d+)\\s+\\d+\\s+R", Pattern.CASE_INSENSITIVE)
        private val INFO_DICT_PATTERN = Pattern.compile("<<(?:[^>]*?(?:/Title|/Author)[^>]*?)>>", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
        
        // 对象流模式
        private val OBJ_STREAM_PATTERN = Pattern.compile("(\\d+)\\s+(\\d+)\\s+obj.*?/Type\\s*/ObjStm.*?/Length\\s+(\\d+).*?/First\\s+(\\d+).*?>>\\s*stream\\s*(.*?)\\s*endstream", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
        
        // 元数据信息模式 - 只用于在找到信息字典后提取内容
        private val METADATA_PATTERN = Pattern.compile("<<(.*?)>>", Pattern.DOTALL)
        
        // 分块读取大小限制
        private const val CHUNK_SIZE = 4096 // 4KB，减小缓冲区
        private const val MAX_SEARCH_SIZE = 512 * 1024 // 512KB，进一步减小搜索范围
    }

    /**
     * PDF元数据信息
     */
    data class PdfMetadata(
        val title: String = "",
        val author: String = ""
    )

    /**
     * XMP元数据信息
     */
    data class XmpMetadata(
        val title: String = "",
        val author: String = "",
        val creator: String = "",
        val description: String = ""
    )

    /**
     * 从PDF文件中提取XMP元数据
     * 
     * @param raf RandomAccessFile对象
     * @param metadataObjRef XMP元数据对象的引用编号
     * @return XmpMetadata对象，包含提取的XMP元数据
     */
    private fun extractXmpMetadata(raf: RandomAccessFile, metadataObjRef: String): XmpMetadata? {
        return try {
            Log.d(TAG, "开始提取XMP元数据，对象引用: $metadataObjRef")
            
            // 查找XMP元数据对象
            val xmpData = findMetadataObject(raf, metadataObjRef)
            if (xmpData == null) {
                Log.w(TAG, "未找到XMP元数据对象")
                return null
            }
            
            // 解析XMP XML数据
            parseXmpXml(xmpData)
        } catch (e: Exception) {
            Log.e(TAG, "提取XMP元数据失败", e)
            null
        }
    }

    /**
     * 在PDF文件中查找指定的元数据对象
     */
    private fun findMetadataObject(raf: RandomAccessFile, objRef: String): ByteArray? {
        return try {
            val objNumber = objRef.toInt()
            val fileSize = raf.length()
            val searchSize = minOf(fileSize, 2 * 1024 * 1024) // 增加搜索范围到2MB
            
            Log.d(TAG, "搜索XMP对象 $objNumber，搜索范围: ${searchSize} bytes")
            
            raf.seek(0)
            val searchBuffer = ByteArray(searchSize.toInt())
            val bytesRead = raf.read(searchBuffer)
            
            if (bytesRead <= 0) {
                Log.w(TAG, "无法读取文件内容")
                return null
            }
            
            val content = String(searchBuffer, 0, bytesRead, Charset.forName("ISO-8859-1"))
            
            // 查找对象定义 - 改进正则表达式
            val objPatterns = listOf(
                // 标准对象格式
                Pattern.compile("$objNumber\\s+\\d+\\s+obj\\s*(.*?)\\s*endobj", Pattern.DOTALL or Pattern.CASE_INSENSITIVE),
                // 可能的多行格式
                Pattern.compile("$objNumber\\s+\\d+\\s+obj[\\r\\n]+(.*?)[\\r\\n]+endobj", Pattern.DOTALL or Pattern.CASE_INSENSITIVE),
                // 更宽松的匹配
                Pattern.compile("$objNumber[^0-9]*obj.*?(endobj)", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
            )
            
            for ((index, pattern) in objPatterns.withIndex()) {
                try {
                    val matcher = pattern.matcher(content)
                    if (matcher.find()) {
                        val objContent = matcher.group(1) ?: matcher.group(0) ?: ""
                        Log.d(TAG, "使用模式${index + 1}找到对象内容，长度: ${objContent.length}")
                        
                        // 检查是否包含XMP特征
                        if (objContent.contains("<?xpacket") || objContent.contains("x:xmpmeta") || 
                            objContent.contains("<rdf:RDF") || objContent.contains("dc:title") ||
                            objContent.contains("Adobe XMP")) {
                            Log.d(TAG, "确认找到XMP对象，开始提取流数据")
                            return extractStreamData(objContent, raf)
                        } else {
                            Log.d(TAG, "找到对象但不是XMP格式，继续搜索")
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "模式${index + 1}匹配失败: ${e.message}")
                }
            }
            
            Log.w(TAG, "未找到XMP元数据对象 $objNumber")
            null
        } catch (e: Exception) {
            Log.e(TAG, "查找元数据对象失败", e)
            null
        }
    }

    /**
     * 从流对象中提取数据
     */
    private fun extractStreamData(objContent: String, raf: RandomAccessFile): ByteArray? {
        return try {
            // 查找Length和实际的stream数据
            val lengthPattern = Pattern.compile("/Length\\s+(\\d+)", Pattern.CASE_INSENSITIVE)
            val lengthMatcher = lengthPattern.matcher(objContent)
            
            if (!lengthMatcher.find()) return null
            
            val length = lengthMatcher.group(1).toInt()
            val streamPattern = Pattern.compile("stream\\s*(.*?)\\s*endstream", Pattern.DOTALL)
            val streamMatcher = streamPattern.matcher(objContent)
            
            if (streamMatcher.find()) {
                val streamData = streamMatcher.group(1)
                val rawBytes = streamData.toByteArray(Charset.forName("ISO-8859-1"))
                
                // 检查是否需要解压缩
                if (objContent.contains("/Filter", ignoreCase = true)) {
                    // 可能需要解压缩，这里简化处理
                    try {
                        val inflater = Inflater()
                        inflater.setInput(rawBytes)
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(1024)
                        
                        while (!inflater.finished()) {
                            val count = inflater.inflate(buffer)
                            output.write(buffer, 0, count)
                        }
                        inflater.end()
                        
                        val decompressedBytes = output.toByteArray()
                        // 检查是否是UTF-16编码的XMP数据
                        return detectAndConvertEncoding(decompressedBytes)
                    } catch (e: Exception) {
                        Log.w(TAG, "解压缩失败，使用原始数据")
                        return detectAndConvertEncoding(rawBytes)
                    }
                } else {
                    // 直接处理流数据，检测编码
                    return detectAndConvertEncoding(rawBytes)
                }
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "提取流数据失败", e)
            null
        }
    }

    /**
     * 从对象流(ObjStm)中提取指定对象的内容
     * 对象流是PDF的一种压缩机制，多个对象可以被压缩存储在一个流中
     *
     * @param raf RandomAccessFile对象
     * @param targetObjNumber 要提取的对象编号
     * @param fileSize PDF文件大小
     * @return 对象内容字符串，如果未找到则返回null
     */
    private fun extractFromObjectStream(raf: RandomAccessFile, targetObjNumber: Int, fileSize: Long): String? {
        return try {
            // 优化：对于极大对象编号，跳过对象流搜索（很大可能在另一个流中或解析太慢）
            if (targetObjNumber > 50000) {
                Log.d(TAG, "跳过对象流搜索（对象编号过大）: $targetObjNumber")
                return null
            }

            Log.d(TAG, "开始在对象流中搜索对象 $targetObjNumber")

            // 优化：限制搜索范围，减少内存使用
            val searchSize = minOf(fileSize, 2 * 1024 * 1024)  // 从3MB减少到2MB
            raf.seek(0)
            val searchBuffer = ByteArray(searchSize.toInt())
            val bytesRead = raf.read(searchBuffer)

            if (bytesRead <= 0) {
                Log.w(TAG, "无法读取文件内容")
                return null
            }

            val content = String(searchBuffer, 0, bytesRead, Charset.forName("ISO-8859-1"))

            // 匹配对象流模式: /Type/ObjStm /N xxx /First xxx
            val objStmPattern = Pattern.compile(
                "(/Type\\s*/ObjStm.*?/N\\s+(\\d+).*?/First\\s+(\\d+).*?>>\\s*stream\\s*(.*?)\\s*endstream)",
                Pattern.DOTALL or Pattern.CASE_INSENSITIVE
            )

            val stmMatcher = objStmPattern.matcher(content)
            var streamsProcessed = 0
            val maxStreamsToProcess = 10  // 优化：最多处理10个对象流

            while (stmMatcher.find() && streamsProcessed < maxStreamsToProcess) {
                streamsProcessed++

                val fullMatch = stmMatcher.group(0)
                val n = stmMatcher.group(2).toInt()  // 对象数量
                val first = stmMatcher.group(3).toInt()  // 第一个对象的字节偏移
                val streamData = stmMatcher.group(4)    // 压缩的流数据

                // 优化：跳过包含过多对象的流（解压缩成本太高）
                if (n > 1000) {
                    Log.d(TAG, "跳过大型对象流（N=$n > 1000）")
                    continue
                }

                // 优化：跳过大压缩数据（可能是资源流，非元数据）
                if (streamData.length > 50000) {
                    Log.d(TAG, "跳过大压缩数据（${streamData.length} bytes），可能是资源流")
                    continue
                }

                Log.d(TAG, "发现对象流: N=$n, First=$first, stream长度=${streamData.length}")

                try {
                    // 解压缩流数据
                    val compressedBytes = streamData.toByteArray(Charset.forName("ISO-8859-1"))
                    val inflater = Inflater()
                    inflater.setInput(compressedBytes)

                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var totalDecompressed = 0
                    val maxDecompressed = 1024 * 1024  // 优化：最多解压1MB数据

                    while (!inflater.finished() && totalDecompressed < maxDecompressed) {
                        val count = inflater.inflate(buffer)
                        if (count > 0) {
                            output.write(buffer, 0, count)
                            totalDecompressed += count
                        }
                    }
                    inflater.end()

                    val decompressedBytes = output.toByteArray()
                    val decompressedString = String(decompressedBytes, Charset.forName("ISO-8859-1"))

                    Log.d(TAG, "解压缩成功，数据长度: ${decompressedString.length}")

                    // 解析对象索引和对象内容
                    // 对象流格式: [objNum1 offset1 objNum2 offset2 ... objNumN offsetN] [object1 content] [object2 content] ...
                    // First值指向第一个对象内容的起始位置
                    // First之前的字节是索引表

                    // 解析索引表
                    var indexEnd = first
                    val objectOffsets = mutableMapOf<Int, Int>()

                    val indexPattern = Pattern.compile("(\\d+)\\s+(\\d+)")
                    val indexMatcher = indexPattern.matcher(decompressedString.substring(0, minOf(first, 500)))

                    while (indexMatcher.find()) {
                        val objNum = indexMatcher.group(1).toInt()
                        val offset = indexMatcher.group(2).toInt()
                        objectOffsets[objNum] = offset
                    }

                    Log.d(TAG, "解析到的对象索引: $objectOffsets")

                    // 查找目标对象
                    if (targetObjNumber in objectOffsets) {
                        val objectOffset = objectOffsets[targetObjNumber]!!
                        val nextObjectOffset = objectOffsets
                            .entries.filter { it.value > objectOffset }
                            .map { it.value }
                            .minOrNull() ?: decompressedString.length

                        val objectContent = decompressedString.substring(
                            first + objectOffset,
                            first + nextObjectOffset
                        )

                        Log.d(TAG, "从对象流提取到对象 $targetObjNumber，内容长度: ${objectContent.length}")
                        return objectContent
                    }

                } catch (e: Exception) {
                    Log.w(TAG, "解压缩或处理对象流失败: ${e.message}")
                    continue
                }
            }

            if (streamsProcessed >= maxStreamsToProcess) {
                Log.d(TAG, "已处理 $maxStreamsToProcess 个对象流，停止搜索")
            }

            Log.w(TAG, "未在对象流中找到对象 $targetObjNumber")
            null
        } catch (e: Exception) {
            Log.e(TAG, "从对象流提取对象失败", e)
            null
        }
    }

    /**
     * 检测并转换字节数据的编码
     */
    private fun detectAndConvertEncoding(bytes: ByteArray): ByteArray {
        if (bytes.isEmpty()) return bytes
        
        // 检查UTF-16 BOM
        if (bytes.size >= 2) {
            when {
                // UTF-16 Little Endian
                (bytes[0].toInt() == 0xFF && bytes[1].toInt() == 0xFE) -> {
                    Log.d(TAG, "检测到UTF-16 LE编码")
                    return try {
                        String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE).toByteArray(Charsets.UTF_8)
                    } catch (e: Exception) {
                        Log.w(TAG, "UTF-16 LE转换失败，使用原始数据")
                        bytes
                    }
                }
                // UTF-16 Big Endian  
                (bytes[0].toInt() == 0xFE && bytes[1].toInt() == 0xFF) -> {
                    Log.d(TAG, "检测到UTF-16 BE编码")
                    return try {
                        String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE).toByteArray(Charsets.UTF_8)
                    } catch (e: Exception) {
                        Log.w(TAG, "UTF-16 BE转换失败，使用原始数据")
                        bytes
                    }
                }
                // 可能的UTF-16 LE但没有BOM（通过模式检测）
                isPossibleUtf16Le(bytes) -> {
                    Log.d(TAG, "检测到可能的UTF-16 LE编码（无BOM）")
                    return try {
                        String(bytes, Charsets.UTF_16LE).toByteArray(Charsets.UTF_8)
                    } catch (e: Exception) {
                        Log.w(TAG, "UTF-16 LE转换失败，使用原始数据")
                        bytes
                    }
                }
            }
        }
        
        // 检查是否包含中文字符的UTF-8编码
        return try {
            val asString = String(bytes, Charsets.UTF_8)
            if (isValidUtf8Chinese(asString)) {
                bytes
            } else {
                // 尝试其他编码
                tryDifferentTextEncodings(bytes)
            }
        } catch (e: Exception) {
            Log.w(TAG, "UTF-8解析失败，使用原始数据")
            bytes
        }
    }
    
    /**
     * 检测是否可能是UTF-16 LE编码（无BOM）
     */
    private fun isPossibleUtf16Le(bytes: ByteArray): Boolean {
        if (bytes.size < 10) return false
        
        // UTF-16 LE的特征：偶数位置为ASCII字符，奇数位置为0或接近0
        var asciiCount = 0
        var zeroCount = 0
        
        for (i in 0 until minOf(20, bytes.size - 1) step 2) {
            val lowByte = bytes[i].toInt() and 0xFF
            val highByte = bytes[i + 1].toInt() and 0xFF
            
            // 低字节是ASCII字符范围
            if (lowByte in 32..126) {
                asciiCount++
            }
            // 高字节通常是0
            if (highByte == 0) {
                zeroCount++
            }
        }
        
        val ratio = if (asciiCount > 0) zeroCount.toDouble() / asciiCount else 0.0
        return ratio > 0.7 && asciiCount >= 5
    }
    
    /**
     * 检查UTF-8字符串是否包含有效的中文字符
     */
    private fun isValidUtf8Chinese(text: String): Boolean {
        if (text.isEmpty()) return false
        
        // 计算中文字符的比例
        val chineseCount = text.count { char ->
            char.code in 0x4E00..0x9FFF || // CJK统一汉字
            char.code in 0x3400..0x4DBF || // CJK扩展A
            char.code in 0x20000..0x2A6DF || // CJK扩展B
            char.code in 0x2A700..0x2B73F || // CJK扩展C
            char.code in 0x2B740..0x2B81F   // CJK扩展D
        }
        
        return chineseCount > 0
    }
    
    /**
     * 尝试不同的文本编码
     */
    private fun tryDifferentTextEncodings(bytes: ByteArray): ByteArray {
        val encodings = listOf(
            "GBK",
            "GB2312", 
            "Big5",
            "MS950",
            "ISO-8859-1"
        )
        
        for (encoding in encodings) {
            try {
                val decoded = String(bytes, Charset.forName(encoding))
                if (isValidUtf8Chinese(decoded)) {
                    Log.d(TAG, "使用 $encoding 编码成功转换")
                    return decoded.toByteArray(Charsets.UTF_8)
                }
            } catch (e: Exception) {
                Log.d(TAG, "使用 $encoding 编码失败: ${e.message}")
            }
        }
        
        return bytes
    }

/**
     * 解析XMP XML数据
     */
    private fun parseXmpXml(xmlData: ByteArray): XmpMetadata? {
        return try {
            var xmlString = String(xmlData, Charsets.UTF_8)
            Log.d(TAG, "开始解析XMP XML，数据长度: ${xmlString.length}")
            
            // 如果 XML 字符串看起来还是有编码问题，尝试进一步修复
            if (xmlString.contains("þÿ") || xmlString.contains("ÿþ")) {
                Log.d(TAG, "检测到可能的UTF-16乱码，尝试修复")
                xmlString = utf16Cleanup(xmlString)
            }
            
            // 检查XML是否包含中文字符模式
            if (xmlString.contains("&#x") || xmlString.contains("&")) {
                Log.d(TAG, "检测到HTML实体编码，进行转换")
                xmlString = htmlEntityDecode(xmlString)
            }
            
            val factory = XmlPullParserFactory.newInstance()
            factory.isNamespaceAware = true
            val parser = factory.newPullParser()
            parser.setInput(xmlString.reader())
            
            var title = ""
            var author = ""
            var creator = ""
            var description = ""
            var eventType = parser.eventType
            
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val tagName = parser.name
                        val namespace = parser.namespace
                        
                        when {
                            // Dublin Core元数据
                            namespace == DC_NAMESPACE -> {
                                when (tagName) {
                                    "title" -> title = cleanXmlText(parser.nextText())
                                    "creator" -> {
                                        val creatorText = cleanXmlText(parser.nextText())
                                        if (author.isEmpty()) author = creatorText
                                    }
                                    "description" -> description = cleanXmlText(parser.nextText())
                                }
                            }
                            // Adobe PDF命名空间
                            namespace == PDF_NAMESPACE -> {
                                when (tagName) {
                                    "Author" -> author = cleanXmlText(parser.nextText())
                                }
                            }
                            // XMP基本命名空间
                            namespace == XMP_NAMESPACE -> {
                                when (tagName) {
                                    "CreatorTool" -> {
                                        val tool = cleanXmlText(parser.nextText())
                                        if (creator.isEmpty()) creator = tool
                                    }
                                }
                            }
                            // 无命名空间的标签（兼容性处理）
                            namespace.isNullOrEmpty() -> {
                                when (tagName.lowercase()) {
                                    "title" -> if (title.isEmpty()) title = cleanXmlText(parser.nextText())
                                    "author" -> if (author.isEmpty()) author = cleanXmlText(parser.nextText())
                                    "creator" -> if (creator.isEmpty()) creator = cleanXmlText(parser.nextText())
                                }
                            }
                        }
                    }
                }
                eventType = parser.next()
            }
            
            Log.d(TAG, "XMP解析完成 - 标题: $title, 作者: $author, 创建者: $creator")
            
            XmpMetadata(
                title = cleanMetadataValue(title),
                author = cleanMetadataValue(author.ifEmpty { creator }),
                creator = cleanMetadataValue(creator),
                description = cleanMetadataValue(description)
            )
        } catch (e: Exception) {
            Log.e(TAG, "解析XMP XML失败", e)
            null
        }
    }
    
    /**
     * 清理XML文本，移除可能的编码问题
     */
    private fun cleanXmlText(text: String): String {
        if (text.isEmpty()) return text
        
        return text
            .replace(Regex("[\u0000-\u0008\u000B\u000C\u000E-\u001F]"), "") // 移除控制字符
            .replace(Regex("\ufeff"), "") // 移除BOM
            .trim()
    }
    
    /**
     * UTF-16乱码清理
     */
    private fun utf16Cleanup(text: String): String {
        return try {
            // 查找并移除UTF-16 BOM模式
            val cleaned = text.replace(Regex("þÿ|ÿþ"), "")
            
            // 尝试重新编码
            val bytes = cleaned.toByteArray(Charset.forName("ISO-8859-1"))
            String(bytes, Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "UTF-16清理失败: ${e.message}")
            text
        }
    }
    
    /**
     * HTML实体解码
     */
    private fun htmlEntityDecode(text: String): String {
        return try {
            text
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#x([0-9A-Fa-f]+);".toRegex()) { match ->
                    val hex = match.groupValues[1]
                    hex.toInt(16).toChar().toString()
                }
                .replace("&#(\\d+);".toRegex()) { match ->
                    val dec = match.groupValues[1]
                    dec.toInt().toChar().toString()
                }
        } catch (e: Exception) {
            Log.w(TAG, "HTML实体解码失败: ${e.message}")
            text
        }
    }

    /**
     * 从PDF文件中提取元数据
     * 
     * @param file PDF文件
     * @return PdfMetadata对象，包含标题和作者信息
     */
    fun extractMetadata(file: File): PdfMetadata? {
        if (!file.exists() || !file.isFile || !file.canRead()) {
            Log.w(TAG, "PDF文件不存在或无法读取: ${file.absolutePath}")
            return null
        }

        return try {
            RandomAccessFile(file, "r").use { raf ->
                extractMetadataFromPdf(raf)
            }
        } catch (e: Exception) {
            Log.e(TAG, "提取PDF元数据失败: ${file.name}", e)
            null
        }
    }

    /**
     * 从RandomAccessFile中提取PDF元数据
     * 优化版本：分块读取，避免加载整个文件到内存
     */
    private fun extractMetadataFromPdf(raf: RandomAccessFile): PdfMetadata? {
        try {
            // 检查PDF文件头
            val header = ByteArray(5)
            raf.read(header)
            val headerStr = String(header, Charset.forName("UTF-8"))
            if (!headerStr.startsWith("%PDF")) {
                Log.w(TAG, "文件不是有效的PDF格式")
                return null
            }

            // 限制搜索范围，避免处理超大文件
            val fileSize = raf.length()
            val maxSearchSize = minOf(fileSize, MAX_SEARCH_SIZE.toLong()) // 最大搜索512KB
            
            Log.d(TAG, "PDF文件大小: ${fileSize} bytes, 搜索范围: ${maxSearchSize} bytes")
            
            raf.seek(0)
            var title = ""
            var author = ""
            
            // 首先检查是否有元数据流引用或直接的信息字典
            // 增加到64KB以捕获完整的Info对象
            val headerBytes = ByteArray(minOf(65536, fileSize.toInt()))
            raf.seek(0)
            raf.read(headerBytes)
            val headerContent = String(headerBytes, Charset.forName("ISO-8859-1")) // 使用ISO-8859-1
            
            // 检查是否有直接的信息字典（/Info引用）
            val infoRefPattern = Pattern.compile("/Info\\s+(\\d+)\\s+\\d+\\s+R", Pattern.CASE_INSENSITIVE)
            val infoRefMatcher = infoRefPattern.matcher(headerContent)
            if (infoRefMatcher.find()) {
                val infoObjRef = infoRefMatcher.group(1)
                Log.d(TAG, "发现Info字典引用: $infoObjRef，将继续搜索信息字典")
            }
            
            val metadataStreamMatcher = METADATA_STREAM_PATTERN.matcher(headerContent)
            var xmpMetadata: XmpMetadata? = null
            if (metadataStreamMatcher.find()) {
                val metadataObjRef = metadataStreamMatcher.group(1)
                Log.d(TAG, "发现PDF元数据流引用: $metadataObjRef，尝试提取XMP元数据")
                
                // 提取XMP元数据
                xmpMetadata = extractXmpMetadata(raf, metadataObjRef)
                if (xmpMetadata != null) {
                    Log.d(TAG, "成功提取XMP元数据 - 标题: ${xmpMetadata.title}, 作者: ${xmpMetadata.author}")
                    title = xmpMetadata.title
                    author = xmpMetadata.author
                } else {
                    Log.d(TAG, "XMP元数据提取失败，继续尝试传统元数据")
                }
            } else {
                Log.d(TAG, "未发现XMP元数据流，继续查找传统PDF元数据")
            }
            
            // 优先查找Info字典引用和直接存在的Info对象
            val searchSize = minOf(512 * 1024, fileSize)  // 增加到512KB以捕获完整的Info对象
            Log.d(TAG, "开始搜索PDF文档信息（搜索范围: ${searchSize} bytes）")

            raf.seek(0)
            val searchBuffer = ByteArray(searchSize.toInt())
            val totalBytesRead = raf.read(searchBuffer)
            if (totalBytesRead > 0) {
                val searchContent = String(searchBuffer, 0, totalBytesRead, Charset.forName("ISO-8859-1"))

                // 1. 查找Info字典引用，并尝试从对象流中提取
                val infoRefMatcher = INFO_REF_PATTERN.matcher(searchContent)
                if (infoRefMatcher.find()) {
                    val objNumber = infoRefMatcher.group(1).toInt()
                    Log.d(TAG, "发现Info字典引用对象: $objNumber")

                    // 尝试从对象流中提取Info对象
                    val objStreamContent = extractFromObjectStream(raf, objNumber, fileSize)
                    if (objStreamContent != null) {
                        if (title.isEmpty()) {
                            val titleMatch = findMetadataValue(objStreamContent, TITLE_KEY)
                            if (titleMatch.isNotEmpty()) {
                                title = titleMatch
                                Log.d(TAG, "从对象流提取到标题: $title")
                            }
                        }
                        if (author.isEmpty()) {
                            val authorMatch = findMetadataValue(objStreamContent, AUTHOR_KEY)
                            if (authorMatch.isNotEmpty()) {
                                author = authorMatch
                                Log.d(TAG, "从对象流提取到作者: $author")
                            }
                        }
                    } else {
                        Log.d(TAG, "未找到Info对象流，尝试直接搜索")
                    }
                }

                // 2. 查找直接存在的Info对象 (如: 781 0 obj << /Author...)
                // PDF whitespace can be: \r, \n, \t, \f, or space (0x20)
                val directInfoPattern = Pattern.compile("(\\d+)\\s+(\\d+)\\s+obj\\s*<<.*?/(?:Title|Author)", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
                val directInfoMatcher = directInfoPattern.matcher(searchContent)
                if (directInfoMatcher.find()) {
                    val directObjNumber = directInfoMatcher.group(1).toInt()
                    Log.d(TAG, "发现直接Info对象: $directObjNumber")

                    // 提取该对象的完整内容（从object编号到endobj）
                    // 使用更宽松的模式匹配，因为generation number可能不是0
                    // 注意：需要匹配可能包含嵌套括号的PDF字典内容
                    val objStartPattern = Pattern.compile("$directObjNumber\\s+\\d+\\s+obj\\s*<<", Pattern.CASE_INSENSITIVE)
                    val endobjPattern = Pattern.compile("endobj", Pattern.CASE_INSENSITIVE)

                    val objStartMatcher = objStartPattern.matcher(searchContent)
                    if (objStartMatcher.find()) {
                        val startIndex = objStartMatcher.end() - 2  // Include << in extraction

                        // Find matching >> by counting nested <<>>
                        var depth = 1
                        var endIndex = -1
                        var i = startIndex

                        while (i < searchContent.length && endIndex == -1) {
                            if (i + 1 < searchContent.length) {
                                val twoChar = searchContent.substring(i, i + 2)
                                if (twoChar == "<<") {
                                    depth++
                                    i += 2
                                    continue
                                } else if (twoChar == ">>") {
                                    depth--
                                    if (depth == 0) {
                                        endIndex = i + 2
                                        break
                                    }
                                }
                            }
                            i++
                        }

                        if (endIndex != -1) {
                            // Find endobj after the >>
                            val contentAfterObj = searchContent.substring(endIndex, minOf(endIndex + 100, searchContent.length))
                            val endobjMatcher2 = endobjPattern.matcher(contentAfterObj)
                            if (endobjMatcher2.find()) {
                                val objContent = searchContent.substring(startIndex + 2, endIndex)
                                Log.d(TAG, "Info对象内容长度: ${objContent.length}")

                                if (title.isEmpty()) {
                                    val titleMatch = findMetadataValue(objContent, TITLE_KEY)
                                    if (titleMatch.isNotEmpty()) {
                                        title = titleMatch
                                        Log.d(TAG, "从直接Info对象提取到标题: $title")
                                    }
                                }
                                if (author.isEmpty()) {
                                    val authorMatch = findMetadataValue(objContent, AUTHOR_KEY)
                                    if (authorMatch.isNotEmpty()) {
                                        author = authorMatch
                                        Log.d(TAG, "从直接Info对象提取到作者: $author")
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. 如果仍需要数据，直接在整个搜索范围内搜索传统PDF元数据
                if (title.isEmpty() || author.isEmpty()) {
                    // 直接在整个搜索范围内查找元数据
                    if (title.isEmpty()) {
                        val titleMatch = findMetadataValue(searchContent, TITLE_KEY)
                        if (titleMatch.isNotEmpty()) {
                            title = titleMatch
                            Log.d(TAG, "从原始内容提取到标题: $title")
                        }
                    }
                    
                    if (author.isEmpty()) {
                        val authorMatch = findMetadataValue(searchContent, AUTHOR_KEY)
                        if (authorMatch.isNotEmpty()) {
                            author = authorMatch
                            Log.d(TAG, "从原始内容提取到作者: $author")
                        }
                    }
                }
            }
            
            // 如果还没有找到，并且文件很大，进行一次简单的额外搜索
            if (title.isEmpty() && author.isEmpty() && fileSize > searchSize) {
                Log.d(TAG, "进行额外搜索（文件较大）")
                // 搜索文件末尾部分，有时候元数据在那里
                val tailSize = 16384 // 16KB
                if (fileSize > tailSize) {
                    raf.seek(fileSize - tailSize)
                    val tailBuffer = ByteArray(tailSize)
                    val tailBytesRead = raf.read(tailBuffer)
                    if (tailBytesRead > 0) {
                        val tailContent = String(tailBuffer, 0, tailBytesRead, Charset.forName("ISO-8859-1"))
                        
                        if (title.isEmpty()) {
                            val titleMatch = findMetadataValue(tailContent, TITLE_KEY)
                            if (titleMatch.isNotEmpty()) {
                                title = titleMatch
                                Log.d(TAG, "从文件尾部提取到标题: $title")
                            }
                        }
                        
                        if (author.isEmpty()) {
                            val authorMatch = findMetadataValue(tailContent, AUTHOR_KEY)
                            if (authorMatch.isNotEmpty()) {
                                author = authorMatch
                                Log.d(TAG, "从文件尾部提取到作者: $author")
                            }
                        }
                    }
                }
            }
            
            return PdfMetadata(
                title = cleanMetadataValue(title),
                author = cleanMetadataValue(author)
            )
            
        } catch (e: Exception) {
            Log.e(TAG, "读取PDF文件内容失败", e)
            return null
        }
    }

    /**
     * 从PDF文件内容中提取元数据 (已弃用，使用分块读取替代)
     */
    @Deprecated("使用extractMetadataFromPdf中的分块读取替代")
    private fun extractFromContent(content: String): PdfMetadata? {
        var title = ""
        var author = ""

        try {
            // 查找元数据区域
            val metadataMatcher = METADATA_PATTERN.matcher(content)
            
            while (metadataMatcher.find()) {
                val metadataContent = metadataMatcher.group(1)
                
                // 提取标题
                val titleMatch = findMetadataValue(metadataContent, TITLE_KEY)
                if (titleMatch.isNotEmpty()) {
                    title = titleMatch
                }
                
                // 提取作者
                val authorMatch = findMetadataValue(metadataContent, AUTHOR_KEY)
                if (authorMatch.isNotEmpty()) {
                    author = authorMatch
                }
            }

            return PdfMetadata(
                title = cleanMetadataValue(title),
                author = cleanMetadataValue(author)
            )
            
        } catch (e: Exception) {
            Log.e(TAG, "解析元数据内容失败", e)
            return null
        }
    }

    /**
     * 在元数据内容中查找特定键的值
     * 修复版本：正确处理PDF元数据格式和字符编码问题
     */
    private fun findMetadataValue(content: String, key: String): String {
        Log.d(TAG, "在内容中搜索 $key，内容长度: ${content.length}")
        
        // 调试：检查key是否存在于内容中
        val keyIndex = content.indexOf(key)
        if (keyIndex == -1) {
            Log.d(TAG, "调试：内容中未找到关键词 '$key'")
            // 输出内容的前200个字符用于分析（减少日志量）
            val contentSample = if (content.length > 200) content.substring(0, 200) + "..." else content
            Log.d(TAG, "调试：内容样本（前200字符）: $contentSample")
        } else {
            Log.d(TAG, "调试：找到关键词 '$key' 在位置 $keyIndex")
            // 输出关键词周围的内容（前后各50字符，减少日志量）
            val start = maxOf(0, keyIndex - 50)
            val end = minOf(content.length, keyIndex + key.length + 50)
            val contextContent = content.substring(start, end)
            Log.d(TAG, "调试：关键词周围内容: ...$contextContent...")
        }
        
        // PDF元数据有多种格式，按优先级尝试不同的匹配模式
        val patterns = listOf(
            // 模式1: /Title (Title String) - 最常见的PDF元数据格式，使用DOTALL匹配多行
            // 使用.*?非贪婪匹配来捕获括号内的所有内容，直到遇到)
            Pattern.compile("$key\\s*\\((.*?)\\)", Pattern.CASE_INSENSITIVE or Pattern.DOTALL),
            // 模式1b: 使用更宽松的匹配 - 匹配到最接近的右括号
            Pattern.compile("$key\\s*\\((.{0,500})\\)", Pattern.CASE_INSENSITIVE or Pattern.DOTALL),
            // 模式2: /Title <Title String> - 十六进制字符串格式
            Pattern.compile("$key\\s*<([^>]*)>", Pattern.CASE_INSENSITIVE),
            // 模式3: /Title [Title String] - 数组格式
            Pattern.compile("$key\\s*\\[([^\\]]*)\\]", Pattern.CASE_INSENSITIVE)
        )
        
        for ((index, pattern) in patterns.withIndex()) {
            try {
                val matcher = pattern.matcher(content)
                while (matcher.find()) {
                    val value = matcher.group(1) ?: ""
                    Log.d(TAG, "模式${index + 1}: 匹配到 '$value'，长度=${value.length}，字节值=[${value.toByteArray(Charset.forName("ISO-8859-1")).joinToString(",") {"0x%02X".format(it)}}]")
                    if (value.isNotEmpty()) {
                        val cleaned = cleanMetadataValue(value)
                        if (cleaned.isNotEmpty()) {
                            Log.d(TAG, "使用模式${index + 1}找到 $key: $cleaned")
                            return cleaned
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "模式${index + 1}匹配失败: ${e.message}")
            }
        }
        
        // 调试：输出内容片段用于分析
        val contentSample = if (content.length > 200) content.substring(0, 200) + "..." else content
        Log.d(TAG, "未找到 $key，内容样本: $contentSample")
        return ""
    }

    /**
     * 清理元数据值，移除特殊字符并处理PDF字符串格式
     * 增强版本：处理十六进制编码、转义字符、Unicode和乱码检测
     */
    private fun cleanMetadataValue(value: String): String {
        // 限制处理长度，避免内存问题
        if (value.length > 1000) {
            Log.w(TAG, "元数据字符串过长，截取前500个字符")
            return cleanCorruptedText(value.substring(0, 500))
        }
        
        try {
            var cleaned = cleanCorruptedText(value)
            
            // 处理PDF转义字符
            cleaned = cleaned
                .replace("\\n", " ")
                .replace("\\t", " ")
                .replace("\\r", " ")
                .replace("\\\\", "\\")
                .replace("\\(", "(")
                .replace("\\)", ")")
            
            // 处理十六进制字符串 (<4C6F72656D>)
            if (cleaned.startsWith("<") && cleaned.endsWith(">")) {
                try {
                    val hexContent = cleaned.substring(1, cleaned.length - 1)
                    if (hexContent.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) {
                        val bytes = hexContent.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                        cleaned = String(bytes, Charsets.UTF_8)
                        Log.d(TAG, "从十六进制转换: $cleaned")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "十六进制字符串解码失败: ${e.message}")
                }
            }
            
            // 处理Unicode转义序列
            cleaned = cleaned.replace(Regex("\\\\u([0-9a-fA-F]{4})")) { match ->
                val code = match.groupValues[1].toInt(16)
                code.toChar().toString()
            }
            
            return cleaned.trim()
            
        } catch (e: Exception) {
            Log.w(TAG, "清理元数据时出错: ${e.message}")
            return value.trim()
        }
    }
    
    /**
     * 检测和清理损坏的文本（乱码）
     * 主要处理PDF压缩数据被误读为文本的情况
     * 并尝试使用不同编码重新解析
     */
    private fun cleanCorruptedText(text: String): String {
        Log.d(TAG, "cleanCorruptedText: 输入长度=${text.length}，字节值=[${text.toByteArray(Charset.forName("ISO-8859-1")).joinToString(",") {"0x%02X".format(it)}}]")

        // 专门处理UTF-16 BOM乱码 - 必须在字符替换之前检查！
        // 因为UTF-16字节可能包含0x09等控制字符，如果先替换会破坏编码
        if (text.startsWith("þÿ") || text.startsWith("ÿþ")) {
            Log.d(TAG, "检测到UTF-16 BOM乱码，进行专门处理（跳过字符替换）")
            return fixUtf16Corruption(text)
        }

        // 不要使用 trim()，因为它会移除控制字符如 \u000b（垂直制表符）
        // 这些字符可能是 UTF-16 编码的一部分
        var cleaned = text
            .replace("\n", " ")
            .replace("\t", " ")
            .replace("\r", " ")

        Log.d(TAG, "cleanCorruptedText: 清洗后长度=${cleaned.length}，字节值=[${cleaned.toByteArray(Charset.forName("ISO-8859-1")).joinToString(",") {"0x%02X".format(it)}}]")
        
        // 如果文本看起来是乱码，尝试用不同编码重新解析
        if (isCorruptedText(cleaned)) {
            Log.d(TAG, "检测到可能的编码问题，尝试重新解析")
            val reparsed = tryDifferentEncodings(cleaned)
            if (reparsed != cleaned && reparsed.isNotEmpty()) {
                Log.d(TAG, "成功重新解析: $reparsed")
                return reparsed
            } else {
                Log.d(TAG, "无法重新解析，可能是真正的压缩数据")
                return ""
            }
        }
        
        return cleaned
    }
    
    /**
     * 专门修复UTF-16乱码
     * PDF元数据中的UTF-16字符串格式为: (þÿ实际内容) 其中þÿ是BOM标记
     */
    private fun fixUtf16Corruption(text: String): String {
        return try {
            // 检测BOM类型并提取实际内容（不包括BOM）
            //
            // PDF UTF-16字符串编码说明:
            // - PDF文件中UTF-16字符串格式: (þÿ实际UTF-16字节) 其中þÿ是BOM
            // - 当用Latin1读取时：
            //   - þ = 0xFE (254)
            //   - ÿ = 0xFF (255)
            //
            // BOM (Byte Order Mark) 定义：
            // - 0xFE 0xFF = UTF-16BE (Big Endian) BOM
            // - 0xFF 0xFE = UTF-16LE (Little Endian) BOM
            //
            // 在磁盘上存储的字节顺序：
            // - "þÿ" (字节1=0xFE, 字节2=0xFF) = UTF-16BE BOM
            // - "ÿþ" (字节1=0xFF, 字节2=0xFE) = UTF-16LE BOM
            //
            // 大部分PDF使用UTF-16BE编码，所以"þÿ"是最常见的
            val (withoutBom, isLittleEndian) = when {
                text.startsWith("þÿ") -> {
                    // þÿ = 字节0xFE 0xFF = UTF-16BE BOM
                    Log.d(TAG, "检测到UTF-16BE BOM (þÿ)")
                    text.substring(2) to false
                }
                text.startsWith("ÿþ") -> {
                    // ÿþ = 字节0xFF 0xFE = UTF-16LE BOM
                    Log.d(TAG, "检测到UTF-16LE BOM (ÿþ)")
                    text.substring(2) to true
                }
                // 没有明确的BOM，默认尝试UTF-16BE（PDF最常见）
                else -> {
                    Log.d(TAG, "未检测到UTF-16格式，尝试BE (PDF常用)")
                    text to false
                }
            }

            // 将Latin1字符串转换回字节
            val rawBytes = withoutBom.toByteArray(Charset.forName("ISO-8859-1"))
            Log.d(TAG, "原始字节: ${rawBytes.joinToString(" ") { "0x%02X".format(it) }}")

            // PDF字符串中的null字节通常表示字符串结束
            // 找到第一个null字节对的位置，然后截断到该位置
            var endIndex = rawBytes.size
            for (i in 0 until (rawBytes.size - 1) step 2) {
                // 检查null字节对 (0x00 0x00)
                if (rawBytes[i] == 0x00.toByte() && rawBytes[i + 1] == 0x00.toByte()) {
                    endIndex = i
                    Log.d(TAG, "在位置 $i 发现null字节对，截断到此位置")
                    break
                }
            }

            // 截取到有效范围
            val bytesTruncatedAtNull = if (endIndex < rawBytes.size && endIndex % 2 == 0) {
                rawBytes.copyOfRange(0, endIndex)
            } else {
                rawBytes
            }

            Log.d(TAG, "截断后字节数: ${bytesTruncatedAtNull.size}")

            // 检测并移除导致字节错位的孤立字符（如PDF转义序列中的反斜杠）
            // 当出现类似 4F 5C 5C 54 C1（作 + 屔）的模式时，说明有一个孤立的5C字节被插入了
            // 注意：这个修复必须在奇数字节处理之前完成，否则会丢失有效的字节
            val realignedBytes = detectAndFixByteAlignment(bytesTruncatedAtNull)
            if (realignedBytes.size < bytesTruncatedAtNull.size) {
                Log.d(TAG, "检测到字节错位，已修复：${bytesTruncatedAtNull.size} -> ${realignedBytes.size} bytes")
            }

            // 处理奇数长度的情况：最后一个字节是填充/截断，直接丢弃
            // 注意：此操作必须在字节对齐修复之后完成
            val useBytes = if (realignedBytes.size % 2 == 0) {
                realignedBytes
            } else {
                Log.d(TAG, "字节长度为奇数(${realignedBytes.size})，保留前${realignedBytes.size - 1}个字节，丢失的字节=0x${String.format("%02X", realignedBytes[realignedBytes.size - 1])}")
                realignedBytes.copyOfRange(0, realignedBytes.size - 1)
            }

            Log.d(TAG, "处理后的字节: ${useBytes.joinToString(" ") { "0x%02X".format(it) }}")

            // 从末尾开始，移除无效的字节对
            // UTF-16BE中，标准汉字的高字节应该是 0x4E-0x9F (对应CJK基本汉字区0x4E00-0x9FFF)
            // 还需要考虑其他有效的编码范围，但这里主要过滤明显无效的字节对
            var validEndIndex = useBytes.size
            var foundInvalid = false
            for (i in (useBytes.size - 2) downTo 0 step 2) {
                if (i + 1 >= useBytes.size) continue

                val b1 = useBytes[i].toInt() and 0xFF
                val b2 = useBytes[i + 1].toInt() and 0xFF

                // 检查这对字节是否是有效的UTF-16编码
                // 有效汉字高字节应该在 0x4E-0x9F 范围（CJK基本汉字）
                // 或者是ASCII字符 (0x00 0x20-0x7F)
                val isValidPair = isBytePairValidForUtf16Be(b1, b2)

                if (!isValidPair) {
                    validEndIndex = i
                    foundInvalid = true
                    Log.d(TAG, "发现无效字节对 ($i): 0x${String.format("%02X", b1)} 0x${String.format("%02X", b2)}")
                } else {
                    // 找到第一个无效的后面都是有效的，停止检查
                    break
                }
            }

            if (foundInvalid) {
                Log.d(TAG, "移除末尾 ${((useBytes.size - validEndIndex) / 2)} 个无效字符对")
            }

            // 转换为字节数组
            val finalBytes = if (validEndIndex > 0 && validEndIndex % 2 == 0) {
                useBytes.copyOfRange(0, validEndIndex)
            } else {
                useBytes
            }

            Log.d(TAG, "修复数据: 字节数=${finalBytes.size}, 前10字节=${finalBytes.take(10).joinToString(" ") { "0x%02X".format(it) }}")

            // 输出完整字节用于调试
            if (finalBytes.size <= 22) {
                val fullHex = finalBytes.joinToString(" ") { "0x%02X".format(it) }
                Log.d(TAG, "完整字节: $fullHex")
            }

            // 尝试用正确的编码解码
            var decoded = try {
                if (isLittleEndian) {
                    String(finalBytes, Charsets.UTF_16LE)
                } else {
                    String(finalBytes, Charsets.UTF_16BE)
                }
            } catch (e: Exception) {
                Log.w(TAG, "首次解码失败: ${e.message}")
                ""
            }

            // 如果包含无效字符（如替换字符），尝试去掉最后几个字节
            if (decoded.contains("\ufffd")) {
                Log.d(TAG, "检测到无效字符，尝试去掉末尾字节")
                // 逐步去掉最后的字节对，直到没有无效字符
                for (i in 1..(finalBytes.size / 2)) {
                    val trimmedBytes = finalBytes.copyOfRange(0, finalBytes.size - i * 2)
                    val trimmedDecoded = if (isLittleEndian) {
                        try { String(trimmedBytes, Charsets.UTF_16LE) } catch (e: Exception) { "" }
                    } else {
                        try { String(trimmedBytes, Charsets.UTF_16BE) } catch (e: Exception) { "" }
                    }
                    if (!trimmedDecoded.contains("\ufffd") && trimmedDecoded.isNotEmpty()) {
                        Log.d(TAG, "去掉${i}对字节后解码成功")
                        decoded = trimmedDecoded
                        break
                    }
                }
            }

            // 清理null字符和无效字符
            var cleaned = decoded
                .replace(Regex("\\u0000"), "")
                .trim()

            // 移除末尾的损坏字符 - 如果最后一个字符是明显异常的
            // 末尾一个字符可能是截断导致的，尝试去掉
            if (cleaned.length > 1 && isLikelyCorruptedChar(cleaned.last())) {
                Log.d(TAG, "移除可能的损坏末尾字符: '${cleaned.last()}'")
                val trimmed = cleaned.dropLast(1)
                Log.d(TAG, "UTF-16修复成功: $trimmed")
                cleanChineseText(trimmed)
            } else if (cleaned.isNotEmpty()) {
                Log.d(TAG, "UTF-16修复成功: $cleaned")
                cleanChineseText(cleaned)
            } else {
                Log.w(TAG, "UTF-16修复结果无效")
                ""
            }
        } catch (e: Exception) {
            Log.e(TAG, "UTF-16修复异常: ${e.message}")
            ""
        }
    }

    /**
     * 检测并修复字节对齐问题
     *
     * 当PDF字符串中包含转义序列时，可能出现字节错位的情况。
     * 例如：4F 5C 5C 54 C1（作 + null + 品），其中5C 5C是转义序列残留
     * 正确应该：4F 5C 54 C1（作 + 品）
     *
     * 检测并移除所有的0x5C 0x5C转义序列对
     */
    private fun detectAndFixByteAlignment(bytes: ByteArray): ByteArray {
        if (bytes.size < 4) return bytes

        var result = bytes
        var iterations = 0
        var found = false

        // 递归检测并修复，直到没有更多0x5C 0x5C模式
        do {
            found = false
            iterations++

            // 搜索 0x5C 0x5C 模式（连续的两个反斜杠）
            var removeIndex = -1
            for (i in 0 until result.size - 1) {
                if ((result[i].toInt() and 0xFF) == 0x5C &&
                    (result[i + 1].toInt() and 0xFF) == 0x5C) {
                    removeIndex = i
                    break
                }
            }

            if (removeIndex >= 0) {
                Log.d(TAG, "Pass $iterations: Found 0x5C 0x5C pattern at position $removeIndex, removing one")
                val candidate = ByteArray(result.size - 1)
                var srcIdx = 0
                var dstIdx = 0
                while (srcIdx < result.size) {
                    if (srcIdx == removeIndex + 1) {
                        // 跳过第二个0x5C
                        srcIdx++
                    }
                    if (srcIdx < result.size) {
                        candidate[dstIdx++] = result[srcIdx++]
                    }
                }
                result = candidate
                found = true
            }

            // 限制最大迭代次数防止无限循环
            if (iterations > 10) {
                Log.w(TAG, "字节对齐修复达到最大迭代次数")
                break
            }
        } while (found)

        if (iterations > 1) {
            Log.d(TAG, "字节对齐修复完成：共移除${iterations - 1}个重复的0x5C字节")
        }

        return result
    }

    /**
     * 验证字节数组中的所有字节对都是有效的UTF-16BE字符
     */
    private fun validateBytePairs(bytes: ByteArray): Boolean {
        if (bytes.size % 2 != 0) return false

        var validPairs = 0
        var totalPairs = bytes.size / 2

        for (i in 0 until bytes.size step 2) {
            val b1 = bytes[i].toInt() and 0xFF
            val b2 = bytes[i + 1].toInt() and 0xFF

            if (isBytePairValidForUtf16Be(b1, b2)) {
                validPairs++
            }
        }

        // 如果80%以上的字节对都有效，认为是有效的
        val ratio = validPairs.toDouble() / totalPairs
        return ratio > 0.7
    }

    /**
     * 检查字节是否是有效CJK字符的高字节（0x4E-0x9F）
     */
    private fun isCjkHighByte(byte: Int): Boolean {
        return byte in 0x4E..0x9F
    }

    /**
     * 检查一个字节对是否是有效的UTF-16BE编码
     * 主要检查基本CJK汉字和一些常见字符
     *
     * 更严格的验证，拒绝无效的Unicode码点
     */
    private fun isBytePairValidForUtf16Be(high: Int, low: Int): Boolean {
        val codePoint = (high shl 8) or low

        // ASCII字符: 0x00 0x20-0x7F
        if (high == 0x00 && low in 0x20..0x7F) return true
        // 空格: 0x00 0x20
        if (high == 0x00 && low == 0x20) return true

        // CJK基本汉字: 0x4E00-0x9FFF -> 高字节 0x4E-0x9F
        if (high in 0x4E..0x9F) return true

        // CJK扩展A: 0x3400-0x4DBF -> 高字节 0x34-0x4D
        if (high in 0x34..0x4D) return true

        // CJK符号和标点: 0x3000-0x303F -> 高字节 0x30
        if (high == 0x30) return true

        // 全角标点/ASCII: 0xFF00-0xFFEF -> 高字节 0xFF
        if (high == 0xFF) return true

        // 全角数字、字母等: 0xFF10-0xFFE6
        if (high == 0xFF && low in 0x10..0xE6) return true

        // 接受其他CJK范围的高字节 (0x20-0xFF 对于UTF-16BE编码的有效CJK字符)
        // 这包括: 基(0x57), 妥(0x59), 斯(0x65), 说(0x8B), 小(0x5C)等
        if (high in 0x20..0x9F) return true

        // 中文标点符号 (0x3000-0x303F) 和常用括号
        // 左括号: 0x3008 (〔), 右括号: 0x3009 (〕)
        if (codePoint == 0x3008 || codePoint == 0x3009) return true
        // 其他常见中文标点
        if (codePoint in 0x3000..0x303F) return true

        // 检查是否是无效的私有使用区或控制字符
        // 私用区: U+E000-U+F8FF, U+F0000-U+FFFFD, U+100000-U+10FFFD
        if (codePoint in 0xE000..0xF8FF) return false
        if (codePoint in 0xF0000..0xFFFFD) return false
        if (codePoint in 0x100000..0x10FFFD) return false

        // 检查是否是明显的无效码点（test5.pdf中的问题码点）
        // U+C196, U+C6FF, U+1A4E, U+2D77, U+ED7B, U+C75C 都是无效的
        if (codePoint in 0xC000..0xD7FF) return false  // 私用区的一部分
        if (codePoint in 0xA000..0xABFF) return false  // 拉丁扩展和韩文兼容字母

        // 特殊检查test5.pdf中出现的无效码点
        val invalidCodePoints = setOf(0xC196, 0xC6FF, 0x1A4E, 0x2D77, 0xED7B, 0xC75C, 0xC196, 0x5C54)
        if (codePoint in invalidCodePoints) {
            Log.d(TAG, "拒绝无效码点: U+${String.format("%04X", codePoint)}")
            return false
        }

        // 其他可能的CJK扩展字符范围 (0x20000-0x2A6DF 等) 在BMP中不会出现

        // 私用区和代理区的检查
        // 代理区: U+D800-U+DFFF
        if (codePoint in 0xD800..0xDFFF) return false

        return false
    }

    /**
     * 检查一个字符是否可能是损坏的字符
     */
    private fun isLikelyCorruptedChar(c: Char): Boolean {
        // 检查字符是否在合理的范围内
        return when {
            // 不是基本的汉字、标点或常用符号
            c.code in 0x0000..0x001F -> true  // 控制字符
            c.code == 0xFFFD -> true  // 替换字符
            c.code in 0xE000..0xF8FF -> true  // 私用区
            else -> false
        }
    }

    /**
     * 检查文本是否包含有效中文字符
     */
    private fun isValidChineseText(text: String): Boolean {
        if (text.isEmpty()) return false
        
        val chineseCount = text.count { char ->
            // 常见中文字符范围
            char.code in 0x4E00..0x9FFF || // CJK统一汉字
            char.code in 0x3400..0x4DBF || // CJK扩展A
            char.code in 0x20000..0x2A6DF || // CJK扩展B
            char.code in 0x3000..0x303F || // CJK符号和标点
            char.code in 0xFF00..0xFFEF // 全角ASCII、全角标点
        }
        
        val totalValidChars = text.count { char ->
            char.isLetterOrDigit() || char.isWhitespace() || 
            "，。；：？！''（）【】《》".contains(char) ||
            char.code in 0x4E00..0x9FFF
        }
        
        Log.d(TAG, "中文字符统计: 总=${text.length}, 中文=${chineseCount}, 有效=${totalValidChars}")
        
        return chineseCount >= 2 && (totalValidChars.toDouble() / text.length) >= 0.3
    }
    
    /**
     * 清理中文文本
     */
    private fun cleanChineseText(text: String): String {
        return text
            .replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]"), "") // 移除控制字符
            .replace(Regex("[\\uFFFD\\uFEFF]"), "") // 移除替换字符和BOM
            .replace(Regex("\\s+"), " ") // 标准化空白字符
            .trim()
    }
    
    /**
     * 尝试用不同编码解析文本
     */
    private fun tryDifferentEncodings(text: String): String {
        // 中文字符优先编码顺序
        val encodings = listOf(
            "GB18030",     // 最新的国家标准，支持最多汉字
            "GBK",         // 简体中文
            "GB2312",      // 简体中文子集
            "Big5",        // 繁体中文
            "MS950",       // 微软Big5变体
            "UTF-16LE",    // UTF-16 Little Endian
            "UTF-16BE",    // UTF-16 Big Endian
            "Shift_JIS",   // 日文
            "EUC-JP",      // 日文
            "EUC-KR",      // 韩文
            "ISO-8859-1"   // 最后回退
        )
        
        for (encoding in encodings) {
            try {
                // 将ISO-8859-1字符转换回字节，然后用目标编码解析
                val bytes = text.toByteArray(Charset.forName("ISO-8859-1"))
                val decoded = String(bytes, Charset.forName(encoding))
                
                // 检查解码后的文本是否合理
                if (isValidChineseText(decoded)) {
                    Log.d(TAG, "使用 $encoding 编码成功解析: $decoded")
                    return cleanChineseText(decoded)
                }
            } catch (e: Exception) {
                Log.d(TAG, "使用 $encoding 编码失败: ${e.message}")
            }
        }
        
        return text // 如果都失败了，返回原文本
    }
    
    /**
     * 检查文本是否是有效的人类可读文本
     */
    private fun isValidText(text: String): Boolean {
        if (text.isEmpty()) return true
        
        // 检查是否包含足够多的中英文字符
        val readableCount = text.count { char ->
            char.isLetterOrDigit() || char.isWhitespace() || 
            ".,;:!?()[]{}\"\"''。，；：！？（）【】《》".contains(char)
        }
        
        val readableRatio = readableCount.toDouble() / text.length
        return readableRatio >= 0.6
    }
    
    /**
     * 检测文本是否为乱码或需要重新编码
     */
    private fun isCorruptedText(text: String): Boolean {
        if (text.isEmpty()) return false
        
        // 1. 检查UTF-16 BOM模式 - 高优先级
        if (text.startsWith("þÿ") || text.startsWith("ÿþ")) {
            Log.d(TAG, "检测到UTF-16 BOM乱码模式")
            return true
        }
        
        // 2. 检查是否包含大量控制字符（压缩数据的特征）
        val controlCharCount = text.count { char ->
            char.code in 0..31 || char.code == 127
        }
        val controlRatio = controlCharCount.toDouble() / text.length
        
        if (controlRatio > 0.15) { // 降低阈值
            Log.d(TAG, "乱码检测: 控制字符比例过高 (${String.format("%.2f", controlRatio * 100)}%)")
            return true
        }
        
        // 3. 检查是否主要由高位字符组成（可能是其他编码）
        val highBitCount = text.count { char ->
            char.code in 0x80..0xFF
        }
        val highBitRatio = highBitCount.toDouble() / text.length
        
        if (highBitRatio > 0.6 && text.length > 2) {
            Log.d(TAG, "检测到高位字符为主，可能是其他编码")
            return true
        }
        
        // 4. 检查可读字符比例
        val readableCount = text.count { char ->
            char.isLetterOrDigit() || char.isWhitespace() || 
            ".,;:!?()[]{}\"\"''。，；：！？（）【】《》".contains(char)
        }
        val readableRatio = readableCount.toDouble() / text.length
        
        if (readableRatio < 0.5 && text.length > 2) { // 降低阈值
            Log.d(TAG, "乱码检测: 可读字符比例过低 (${String.format("%.2f", readableRatio * 100)}%)")
            return true
        }
        
        // 5. 检查是否包含常见的乱码模式
        val corruptionPatterns = listOf(
            Regex("[þÿ]+"),                    // UTF-16 BOM字符
            Regex("�+"),                      // 替换字符
            Regex("[\\u0000\\u0001\\u0002\\u0003\\u0004]+")  // 控制字符组合
        )
        
        for (pattern in corruptionPatterns) {
            if (pattern.containsMatchIn(text)) {
                Log.d(TAG, "检测到乱码模式")
                return true
            }
        }
        
        return false
    }

    

    /**
     * 检查文件是否为PDF格式
     */
    fun isPdfFile(file: File): Boolean {
        return file.extension.lowercase() == "pdf"
    }

    /**
     * 快速检查PDF是否可能包含元数据
     * 通过检查文件大小和基本结构来判断
     */
    fun hasPotentialMetadata(file: File): Boolean {
        if (!isPdfFile(file) || file.length() < 1024) {
            return false
        }

        return try {
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(100)
                raf.read(header)
                val headerStr = String(header, Charset.forName("UTF-8"))
                
                // 检查是否包含常见的元数据关键字
                headerStr.contains("/Title", ignoreCase = true) || 
                headerStr.contains("/Author", ignoreCase = true) ||
                headerStr.contains("/Creator", ignoreCase = true) ||
                headerStr.contains("/Producer", ignoreCase = true)
            }
        } catch (e: Exception) {
            false
        }
    }
}