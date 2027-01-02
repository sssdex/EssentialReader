package io.legado.app.model.localBook

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SimpleLocalBookFormatsTest {
    @Test fun nestedSectionsPreserveReadingOrderAndVerse() {
        val xml = "<FictionBook><body><section><title><p>上</p></title><p>前</p>" +
            "<section><title>子</title><poem><stanza><v>诗</v></stanza></poem></section>" +
            "<p>后</p></section></body></FictionBook>"
        val rows = Fb2File.parseString(xml)
        assertEquals(listOf("前", "诗", "后"), rows.map { it.body })
        assertEquals(listOf("上", "子", "上"), rows.map { it.title })
    }

    @Test fun htmlKeepsOuterTextAndBreaksWithoutDuplicatingChildren() {
        val source = "<body><h1>标题</h1><div>甲<br>乙<p>丙<b>丁</b></p>戊</div></body>"
        assertEquals("甲\n乙\n丙丁\n戊", HtmlFile.parseString(source).single().body)
    }

    @Test fun docxPreservesRunSpacingAndLineBreaks() {
        val source = "<w:document><w:p><w:r><w:t>one </w:t><w:t>two</w:t>" +
            "<w:br/><w:t>三</w:t><w:tab/><w:t>四</w:t></w:r></w:p></w:document>"
        assertEquals("one two\n三\t四", DocxFile.parseXml(source).single().body)
    }


    @Test
    fun `fb2 splits sections into chapters and keeps title and paragraphs`() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
              <body>
                <section>
                  <title><p>第一章 起</p></title>
                  <p>甲说：“你好。”</p>
                  <p>乙点头。</p>
                </section>
                <section>
                  <title><p>第二章 承</p></title>
                  <p>风起云涌。</p>
                </section>
              </body>
            </FictionBook>
        """.trimIndent()
        val chapters = Fb2File.parseString(xml)
        assertEquals(2, chapters.size)
        assertEquals("第一章 起", chapters[0].title)
        assertTrue(chapters[0].body.contains("甲说：“你好。”"))
        assertTrue(chapters[0].body.contains("乙点头。"))
        assertEquals("第二章 承", chapters[1].title)
        assertEquals("风起云涌。", chapters[1].body)
    }

    @Test
    fun `html splits headings and falls back to single chapter`() {
        val html = """
            <html><head><title>测试</title></head><body>
              <h1>第一回</h1><p>正文一</p><p>正文二</p>
              <h2>第二回</h2><p>正文三</p>
            </body></html>
        """.trimIndent()
        val chapters = HtmlFile.parseString(html)
        assertEquals(2, chapters.size)
        assertEquals("第一回", chapters[0].title)
        assertEquals("正文一\n正文二", chapters[0].body)
        assertEquals("第二回", chapters[1].title)
        assertEquals("正文三", chapters[1].body)

        val plain = HtmlFile.parseString("<html><body><p>只有一段</p></body></html>")
        assertEquals(1, plain.size)
        assertEquals("只有一段", plain[0].body)
    }

    @Test
    fun `docx extracts paragraphs and heading styles`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>第一章</w:t></w:r></w:p>
                <w:p><w:r><w:t>第一段</w:t></w:r></w:p>
                <w:p><w:r><w:t>第二</w:t></w:r><w:r><w:t>段</w:t></w:r></w:p>
                <w:p><w:pPr><w:pStyle w:val="Heading2"/></w:pPr><w:r><w:t>第二章</w:t></w:r></w:p>
                <w:p><w:r><w:t>第三段</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val zipBytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                zip.putNextEntry(ZipEntry("word/document.xml"))
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }.toByteArray()
        val chapters = DocxFile.parseBytes(zipBytes)
        assertEquals(2, chapters.size)
        assertEquals("第一章", chapters[0].title)
        assertEquals("第一段\n第二段", chapters[0].body)
        assertEquals("第二章", chapters[1].title)
        assertEquals("第三段", chapters[1].body)
    }
}
