package io.legado.app.eink.feature.booksource

import io.legado.app.eink.contract.BookSourceEntryUiModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 书源管理纯函数：分组拆分、筛选排序、检测目标与文案。 */
class BookSourceUiLogicTest {

    private fun source(
        url: String = "u",
        name: String = url,
        group: String? = null,
        enabled: Boolean = true,
        hasLoginUrl: Boolean = false,
        customOrder: Int = 0,
    ) = BookSourceEntryUiModel(
        url = url,
        name = name,
        group = group,
        enabled = enabled,
        hasLoginUrl = hasLoginUrl,
        customOrder = customOrder,
        weight = 0,
        lastUpdateTime = 0L,
        respondTime = 180000L,
    )

    @Test
    fun `分组拆分兼容中英文逗号分号并去重`() {
        assertEquals(listOf("分组A", "分组B", "分组C"), splitSourceGroups(" 分组A, 分组B，分组A;分组C；"))
        assertEquals(emptyList<String>(), splitSourceGroups(null))
        assertEquals(emptyList<String>(), splitSourceGroups("  ,  "))
    }

    @Test
    fun `检测关键词留空回落默认我的`() {
        assertEquals("我的", effectiveCheckKeyword(null))
        assertEquals("我的", effectiveCheckKeyword("   "))
        assertEquals("系统", effectiveCheckKeyword(" 系统 "))
    }

    @Test
    fun `筛选按名称地址与分组并保持排序`() {
        val list = listOf(
            source(url = "https://b", name = "B 源", group = "精选,小说", customOrder = 2),
            source(url = "https://a", name = "A 源", group = "小说", customOrder = 1),
            source(url = "https://c", name = "C 源", group = null, customOrder = 0),
        )
        assertEquals(listOf("https://c", "https://a", "https://b"), filterBookSources(list, "", null).map { it.url })
        assertEquals(listOf("https://a"), filterBookSources(list, "a 源", null).map { it.url })
        assertEquals(listOf("https://a", "https://b"), filterBookSources(list, "", "小说").map { it.url })
        assertEquals(listOf("https://b"), filterBookSources(list, "", "精选").map { it.url })
        assertTrue(filterBookSources(list, "不存在", null).isEmpty())
        assertFalse(filterBookSources(list, "", "无此分组").isNotEmpty())
    }

    @Test
    fun `批量检测优先所选否则可见列表`() {
        val visible = listOf(source(url = "a"), source(url = "b"))
        assertEquals(listOf("a", "b"), chooseCheckTargets(visible, setOf("c"), selecting = false))
        assertEquals(listOf("a", "b"), chooseCheckTargets(visible, emptySet(), selecting = true))
        assertEquals(listOf("c"), chooseCheckTargets(visible, setOf("c"), selecting = true))
    }

    @Test
    fun `登录状态与行副文案`() {
        assertEquals("未配置登录", sourceLoginStatus(false, true))
        assertEquals("已登录", sourceLoginStatus(true, true))
        assertEquals("未登录", sourceLoginStatus(true, false))
        assertEquals("已启用 · 小说/精选 · 已登录", sourceSupportLine(source(group = "小说,精选", hasLoginUrl = true), true))
        assertEquals("已停用", sourceSupportLine(source(enabled = false), false))
        assertEquals("已启用 · 未登录", sourceSupportLine(source(hasLoginUrl = true), false))
    }

    @Test
    fun `书源类型标签与循环`() {
        assertEquals("文本", bookSourceTypeLabel(0))
        assertEquals("音频", bookSourceTypeLabel(1))
        assertEquals("图片", bookSourceTypeLabel(2))
        assertEquals("文件", bookSourceTypeLabel(3))
        assertEquals("视频", bookSourceTypeLabel(4))
        assertEquals("文本", bookSourceTypeLabel(99))
        assertEquals(1, nextBookSourceType(0))
        assertEquals(4, nextBookSourceType(3))
        assertEquals(0, nextBookSourceType(4))
    }
}
