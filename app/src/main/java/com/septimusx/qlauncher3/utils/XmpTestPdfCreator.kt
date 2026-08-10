package com.septimusx.qlauncher3.utils

import android.util.Log

/**
 * 创建测试用的PDF文件来验证XMP元数据提取功能
 */
class XmpTestPdfCreator {

    companion object {
        private const val TAG = "XmpTestPdfCreator"

        /**
         * 测试XMP元数据提取
         */
        @JvmStatic
        fun testXmpExtraction() {
            Log.d(TAG, "开始测试XMP元数据提取功能")
            
            val extractor = PdfMetadataExtractor()
            
            // 测试用例1: 模拟XMP数据
            val xmpXml = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/">
   <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
      <rdf:Description rdf:about=""
            xmlns:dc="http://purl.org/dc/elements/1.1/">
         <dc:title>
            <rdf:Alt>
               <rdf:li xml:lang="x-default">测试XMP书籍标题</rdf:li>
            </rdf:Alt>
         </dc:title>
         <dc:creator>
            <rdf:Seq>
               <rdf:li>张三</rdf:li>
               <rdf:li>李四</rdf:li>
            </rdf:Seq>
         </dc:creator>
         <dc:description>
            <rdf:Alt>
               <rdf:li xml:lang="x-default">这是一个测试PDF文件，用于验证XMP元数据提取功能</rdf:li>
            </rdf:Alt>
         </dc:description>
      </rdf:Description>
   </rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>"""

            try {
                // 使用反射访问私有方法进行测试
                val method = PdfMetadataExtractor::class.java.getDeclaredMethod(
                    "parseXmpXml", 
                    ByteArray::class.java
                )
                method.isAccessible = true
                
                val result = method.invoke(extractor, xmpXml.toByteArray(Charsets.UTF_8)) as? PdfMetadataExtractor.XmpMetadata
                
                if (result != null) {
                    Log.i(TAG, "✅ XMP解析成功!")
                    Log.i(TAG, "   标题: ${result.title}")
                    Log.i(TAG, "   作者: ${result.author}")
                    Log.i(TAG, "   创建者: ${result.creator}")
                    Log.i(TAG, "   描述: ${result.description}")
                } else {
                    Log.e(TAG, "❌ XMP解析失败")
                }
            } catch (e: Exception) {
                Log.e(TAG, "❌ XMP测试异常: ${e.message}", e)
            }
        }

        /**
         * 在设备上创建测试PDF目录
         */
        @JvmStatic
        fun createTestEnvironment() {
            Log.d(TAG, "创建测试环境...")
            
            try {
                // 创建Books目录
                val booksDir = java.io.File("/sdcard/Books")
                if (!booksDir.exists()) {
                    if (booksDir.mkdirs()) {
                        Log.d(TAG, "✅ Books目录创建成功: ${booksDir.absolutePath}")
                    } else {
                        Log.e(TAG, "❌ Books目录创建失败")
                    }
                } else {
                    Log.d(TAG, "✅ Books目录已存在")
                }
                
                // 创建测试信息
                val testInfo = java.io.File(booksDir, "xmp_test_info.txt")
                testInfo.writeText("""

XMP元数据测试信息
================

此APK包含以下增强功能:
1. ✅ XMP元数据解析器
2. ✅ PDF XMP流提取
3. ✅ XML命名空间支持
4. ✅ 中文编码支持
5. ✅ 兼容性保证

测试步骤:
1. 将包含XMP元数据的PDF文件复制到 /sdcard/Books/ 目录
2. 打开QLauncher3应用
3. 切换到Books标签页
4. 查看PDF文件的标题和作者显示

支持的XMP字段:
- dc:title (标题)
- dc:creator (创建者)
- pdf:Author (作者)  
- dc:description (描述)

技术特点:
- 优先使用XMP元数据
- 失败时回退到传统PDF元数据
- 内存优化，分块读取
- 完善的错误处理

""")
                Log.d(TAG, "✅ 测试信息文件已创建")
                
            } catch (e: Exception) {
                Log.e(TAG, "❌ 创建测试环境失败: ${e.message}", e)
            }
        }
    }
}