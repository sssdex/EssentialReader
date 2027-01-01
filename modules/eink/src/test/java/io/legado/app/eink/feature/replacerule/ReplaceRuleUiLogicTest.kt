package io.legado.app.eink.feature.replacerule

import io.legado.app.eink.contract.ReplaceRuleEntryUiModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 替换净化列表展示/搜索纯函数。 */
class ReplaceRuleUiLogicTest {

    private val regexRule = ReplaceRuleEntryUiModel(
        id = 1L,
        name = "去广告",
        group = "通用",
        pattern = "广告\\d+",
        replacement = "",
        scope = null,
        scopeTitle = false,
        scopeContent = true,
        excludeScope = null,
        enabled = true,
        isRegex = true,
        order = 1,
    )

    @Test
    fun `标题优先名称并回落匹配串`() {
        assertEquals("去广告", replaceRuleHeadline(regexRule))
        assertEquals(
            "广告\\d+",
            replaceRuleHeadline(regexRule.copy(name = "")),
        )
        assertEquals(
            "（未命名规则）",
            replaceRuleHeadline(regexRule.copy(name = "", pattern = "")),
        )
    }

    @Test
    fun `摘要含启停正则分组与匹配替换`() {
        val summary = replaceRuleSummary(regexRule)
        assertTrue(summary.contains("已启用"))
        assertTrue(summary.contains("正则"))
        assertTrue(summary.contains("通用"))
        assertTrue(summary.contains("广告\\d+"))
        assertTrue(summary.contains("（删除）"))

        val titleOnly = replaceRuleSummary(
            regexRule.copy(isRegex = false, scopeTitle = true, scopeContent = false, replacement = "X")
        )
        assertTrue(titleOnly.contains("普通"))
        assertTrue(titleOnly.contains("仅标题"))
        assertTrue(titleOnly.contains("→ X"))
    }

    @Test
    fun `搜索匹配名称匹配替换范围分组且忽略大小写`() {
        assertTrue(replaceRuleMatchesQuery(regexRule, ""))
        assertTrue(replaceRuleMatchesQuery(regexRule, "广告"))
        assertTrue(replaceRuleMatchesQuery(regexRule, "通用"))
        assertFalse(replaceRuleMatchesQuery(regexRule, "不存在"))
        assertTrue(
            replaceRuleMatchesQuery(
                regexRule.copy(pattern = "FooBar", name = "x"),
                "foobar",
            )
        )
    }
}
