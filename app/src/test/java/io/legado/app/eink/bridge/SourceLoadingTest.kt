package io.legado.app.eink.bridge

import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.model.webBook.isInvalidCachedChapterBody
import io.legado.app.model.webBook.isRejectedChapterBody
import io.legado.app.model.webBook.matchingRefreshedChapter
import io.legado.app.utils.NetworkUtils
import org.junit.Assert.*
import org.junit.Test

class SourceLoadingTest {
    @Test fun inlineChapterDoesNotResolveAgainstDataPayload() {
        val inline = "data:text/plain;base64,SGVsbG8="
        assertEquals("images/p.png", NetworkUtils.getAbsoluteURL(inline, " images/p.png "))
        assertEquals("https://example.org/p.jpg",
            NetworkUtils.getAbsoluteURL(inline, "https://example.org/p.jpg"))
        val image = "data:image/png;base64,AA=="
        assertEquals(image, NetworkUtils.getAbsoluteURL("DATA:text/html,abc", image))
    }

    @Test fun webChapterStillResolvesRelativeImageAgainstUrlWithoutOptions() {
        assertEquals("https://example.org/books/images/p.png", NetworkUtils.getAbsoluteURL(
            "https://example.org/books/chapter/1,{}", "../images/p.png",
        ))
    }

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
    fun invalidCachedErrorNoticesAreTreatedAsMiss() {
        assertTrue(isInvalidCachedChapterBody("章节是图片，已有数据，暂时不支持显示图片，请先看小说章节"))
        assertTrue(isInvalidCachedChapterBody("获取正文失败\njava.net.SocketTimeoutException"))
        assertTrue(isInvalidCachedChapterBody("加载正文出错\n网络异常"))
        assertTrue(isInvalidCachedChapterBody("您今日免登录访问次数已达上限(10次)! 继续阅读请登录后刷新页面。"))
        assertTrue(isInvalidCachedChapterBody("该章节为VIP收费章节，开通VIP后可阅读"))
        assertTrue(isInvalidCachedChapterBody("参数错误"))
        assertFalse(isInvalidCachedChapterBody("第1章 这是一段正常的正文内容，虽然提到了图片两个字但是不是错误提示。"))
        assertFalse(isInvalidCachedChapterBody("a".repeat(301) + "暂时不支持显示图片"))
        assertFalse(isInvalidCachedChapterBody("他想起登录后刷新界面时看到的那本书。"))
        assertFalse(isInvalidCachedChapterBody("她说：“请登录后再试。”"))
        assertFalse(isInvalidCachedChapterBody("他看到了VIP收费章节的标题"))
        assertTrue(isInvalidCachedChapterBody("温馨提示：请登录后刷新本章"))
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
