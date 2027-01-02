package io.legado.app.eink.bridge

import io.legado.app.data.entities.Book
import io.legado.app.help.coil.DefaultCoverPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookDetailHelpersTest {

    @Test
    fun `default cover sentinel maps to placeholder cover url`() {
        val book = Book(bookUrl = "u", name = "书", originName = "源").apply {
            coverUrl = "https://example.org/cover.jpg"
            customCoverUrl = DefaultCoverPath
        }
        assertNull(displayCoverUrlForEink(book))
        book.customCoverUrl = null
        assertEquals("https://example.org/cover.jpg", displayCoverUrlForEink(book))
    }

    @Test
    fun `intro is cleaned from html wrapper and tags`() {
        assertEquals("第一段 第二段", cleanIntroForEink("<usehtml><p>第一段</p><p>第二段</p><"))
        assertNull(cleanIntroForEink("   "))
        assertEquals("纯文本简介", cleanIntroForEink("<p>纯文本简介</p>"))
    }
}
