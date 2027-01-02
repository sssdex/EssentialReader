package io.legado.app.eink.feature.home

import io.legado.app.eink.contract.LocalBookImportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 本地导入页纯函数：扩展名过滤与结果摘要。 */
class LocalBookImportUiLogicTest {

    @Test
    fun `支持常见书籍与压缩包扩展名且忽略大小写`() {
        assertTrue(isSupportedLocalBookFile("小说.txt"))
        assertTrue(isSupportedLocalBookFile("Book.EPUB"))
        assertTrue(isSupportedLocalBookFile("a.b.c.md"))
        assertTrue(isSupportedLocalBookFile("archive.zip"))
        assertTrue(isSupportedLocalBookFile("comic.cbz"))
        assertTrue(isSupportedLocalBookFile("book.mobi"))
        assertTrue(isSupportedLocalBookFile("book.azw3"))
        assertTrue(isSupportedLocalBookFile("book.umd"))
        assertTrue(isSupportedLocalBookFile("novel.fb2"))
        assertTrue(isSupportedLocalBookFile("page.html"))
        assertTrue(isSupportedLocalBookFile("doc.docx"))
    }

    @Test
    fun `不支持图片、无扩展名与空白`() {
        assertFalse(isSupportedLocalBookFile("cover.jpg"))
        assertFalse(isSupportedLocalBookFile("README"))
        assertFalse(isSupportedLocalBookFile(""))
        assertFalse(isSupportedLocalBookFile("book.txt.bak"))
    }

    @Test
    fun `结果摘要含成功与失败`() {
        assertEquals(
            "成功 2 本",
            localBookImportSummary(LocalBookImportResult(total = 2, imported = 2, failed = 0)),
        )
        assertEquals(
            "成功 1 本，失败 2 本",
            localBookImportSummary(
                LocalBookImportResult(total = 3, imported = 1, failed = 2, failedFiles = listOf("a.txt", "b.txt"))
            ),
        )
    }
}
