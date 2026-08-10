package com.septimusx.qlauncher3.utils

/**
 * XMP元数据提取测试
 * 
 * 这个示例展示了XMP元数据在PDF中的结构以及如何提取
 */
class XmpMetadataTest {

    companion object {
        /**
         * 示例XMP XML数据（从实际PDF文件中提取）
         */
        const val SAMPLE_XMP_DATA = """<?xpacket begin="﻿" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.4-c005 78.147326, 2012/08/23-13:03:03        ">
   <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
      <rdf:Description rdf:about=""
            xmlns:dc="http://purl.org/dc/elements/1.1/">
         <dc:title>
            <rdf:Alt>
               <rdf:li xml:lang="x-default">算法导论</rdf:li>
            </rdf:Alt>
         </dc:title>
         <dc:creator>
            <rdf:Seq>
               <rdf:li>Thomas H. Cormen</rdf:li>
               <rdf:li>Charles E. Leiserson</rdf:li>
               <rdf:li>Ronald L. Rivest</rdf:li>
               <rdf:li>Clifford Stein</rdf:li>
            </rdf:Seq>
         </dc:creator>
         <dc:description>
            <rdf:Alt>
               <rdf:li xml:lang="x-default">计算机科学经典教材</rdf:li>
            </rdf:Alt>
         </dc:description>
      </rdf:Description>
      <rdf:Description rdf:about=""
            xmlns:pdf="http://ns.adobe.com/pdf/1.3/">
         <pdf:Producer>Adobe PDF Library 15.0</pdf:Producer>
      </rdf:Description>
      <rdf:Description rdf:about=""
            xmlns:xmp="http://ns.adobe.com/xap/1.0/">
         <xmp:CreatorTool>LaTeX with hyperref package</xmp:CreatorTool>
         <xmp:CreateDate>2023-01-15T10:30:00+08:00</xmp:CreateDate>
         <xmp:ModifyDate>2023-01-20T14:45:30+08:00</xmp:ModifyDate>
      </rdf:Description>
   </rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>"""

        /**
         * 测试XMP解析功能
         */
        @JvmStatic
        fun parseSampleXmp(): PdfMetadataExtractor.XmpMetadata? {
            return try {
                val extractor = PdfMetadataExtractor()
                val xmlData = SAMPLE_XMP_DATA.toByteArray(Charsets.UTF_8)
                
                // 使用反射访问私有方法进行测试
                val method = PdfMetadataExtractor::class.java.getDeclaredMethod(
                    "parseXmpXml", 
                    ByteArray::class.java
                )
                method.isAccessible = true
                
                val result = method.invoke(extractor, xmlData) as? PdfMetadataExtractor.XmpMetadata
                
                println("XMP解析结果:")
                println("标题: ${result?.title}")
                println("作者: ${result?.author}")
                println("创建者: ${result?.creator}")
                println("描述: ${result?.description}")
                
                result
            } catch (e: Exception) {
                println("XMP解析测试失败: ${e.message}")
                null
            }
        }
    }
}