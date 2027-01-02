package io.legado.app.eink.bridge

import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.model.webBook.isRejectedChapterBody
import io.legado.app.model.webBook.matchingRefreshedChapter
import org.junit.Assert.*
import org.junit.Test

class SourceLoadingTest {
    @Test
    fun sourceOrderSkipsEmptyRulesAndKeepsConfiguredOrderForTies() {
        fun source(id: String, ms: Long, order: Int, rule: String?) = BookSource(
            bookSourceUrl = id, respondTime = ms, customOrder = order, searchUrl = rule,
        )
        val list = listOf(
            source("slow", 9500, 0, "search"),
            source("empty", 1, 1, " "),
            source("b", 100, 5, "search"),
            source("a", 100, 4, "search"),
        )
        assertEquals(listOf("a", "b", "slow"), list.inSearchOrder().map { it.bookSourceUrl })
    }

    @Test
    fun discoveryResultPreservesRequestOptionsAndVariables() {
        val row = SearchBook(bookUrl = "https://example.org/book,{\"method\":\"POST\"}",
            origin = "https://example.org", tocUrl = "/toc?id=42", variable = "{\"id\":\"42\"}")
        val result = findBookCandidate(row.bookUrl, { null }, { row.toBook() },
            { error("wrong fallback") }, { error("wrong fallback") })!!
        assertEquals(row.bookUrl, result.bookUrl)
        assertEquals(row.tocUrl, result.tocUrl)
        assertEquals(row.variable, result.variable)
        assertEquals(row.origin, result.origin)
    }

    @Test
    fun onlyStandaloneParameterErrorCounts() {
        assertTrue(isRejectedChapterBody("　　参数错误！\n"))
        assertTrue(isRejectedChapterBody("请求参数错误"))
        assertFalse(isRejectedChapterBody("他说参数错误。"))
        assertFalse(isRejectedChapterBody("参数错误\n第二行"))
        assertFalse(isRejectedChapterBody("网络错误"))
    }

    @Test
    fun recoveryDoesNotSubstituteAnotherChapter() {
        val old = BookChapter(bookUrl = "book", title = "第一章", index = 0, url = "/stale")
        val fresh = old.copy(url = "/renewed")
        assertSame(fresh, matchingRefreshedChapter(old, listOf(fresh)))
        assertNull(matchingRefreshedChapter(old, emptyList()))
        assertNull(matchingRefreshedChapter(old, listOf(fresh.copy(title = "序"))))
        assertNull(matchingRefreshedChapter(old, listOf(fresh.copy(bookUrl = "other"))))
        assertNull(matchingRefreshedChapter(old, listOf(fresh.copy(index = 1))))
    }
}
