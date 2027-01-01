package io.legado.app.eink.feature.booksearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 正文搜索结果片段高亮纯函数。 */
class BookSearchUiLogicTest {

    @Test
    fun `命中区间加粗下划线且文本不变`() {
        val text = "天地玄黄，宇宙洪荒"
        val annotated = buildSearchResultAnnotated(text, queryIndexInResult = 2, matchLength = 2)
        assertEquals(text, annotated.text)
        assertEquals(1, annotated.spanStyles.size)
        val span = annotated.spanStyles.first()
        assertEquals(2, span.start)
        assertEquals(4, span.end)
        assertTrue(span.item.fontWeight == androidx.compose.ui.text.font.FontWeight.Bold)
    }

    @Test
    fun `越界下标与零长度不崩溃且不加样式`() {
        val text = "abc"
        assertEquals("abc", buildSearchResultAnnotated(text, -5, 2).text)
        assertEquals(1, buildSearchResultAnnotated(text, -5, 2).spanStyles.size)
        assertEquals(0, buildSearchResultAnnotated(text, 1, 0).spanStyles.size)
        assertEquals(0, buildSearchResultAnnotated("", 0, 0).spanStyles.size)
        val clamped = buildSearchResultAnnotated(text, 2, 10)
        assertEquals(2, clamped.spanStyles.first().start)
        assertEquals(3, clamped.spanStyles.first().end)
    }
}
