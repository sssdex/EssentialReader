package io.legado.app.eink.feature.booksource

import io.legado.app.eink.contract.BookSourceEntryUiModel

/** 检测关键词留空时的宿主默认关键词（与完整模式检测服务同值）。 */
internal const val DEFAULT_CHECK_KEYWORD = "我的"

/** 分组原始串拆分：逗号/分号（中英文）分隔，去空去重；null/空白 → 空列表。 */
internal fun splitSourceGroups(group: String?): List<String> =
    group?.split(',', '，', ';', '；')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.distinct()
        .orEmpty()

/** 全部书源上的去重分组列表（按名称排序，供筛选 chip 与分组管理复用）。 */
internal fun allSourceGroups(sources: List<BookSourceEntryUiModel>): List<String> =
    sources.flatMap { splitSourceGroups(it.group) }.distinct().sorted()

/** 检测关键词归一化：去空白，空串回落默认「我的」。 */
internal fun effectiveCheckKeyword(raw: String?): String =
    raw?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_CHECK_KEYWORD

/** 列表筛选与排序（名称/地址包含 + 分组命中；customOrder 升序，同序按名称）。 */
internal fun filterBookSources(
    sources: List<BookSourceEntryUiModel>,
    query: String,
    groupFilter: String?,
): List<BookSourceEntryUiModel> {
    val filtered = matchSourceQuery(sources, query)
    val grouped = if (groupFilter == null) filtered else filtered.filter {
        groupFilter in splitSourceGroups(it.group)
    }
    return grouped.sortedWith(compareBy({ it.customOrder }, { it.name }))
}

internal fun matchSourceQuery(
    sources: List<BookSourceEntryUiModel>,
    query: String,
): List<BookSourceEntryUiModel> {
    val q = query.trim()
    if (q.isEmpty()) return sources
    return sources.filter { it.name.contains(q, true) || it.url.contains(q, true) }
}

/** 批量检测目标：选择模式且已选中时只测所选，否则测当前可见列表。 */
internal fun chooseCheckTargets(
    visible: List<BookSourceEntryUiModel>,
    selectedUrls: Set<String>,
    selecting: Boolean,
): List<String> =
    if (selecting && selectedUrls.isNotEmpty()) selectedUrls.toList() else visible.map { it.url }

/** 登录状态短文案（未配置登录地址的源恒为未配置）。 */
internal fun sourceLoginStatus(hasLoginUrl: Boolean, loggedIn: Boolean): String = when {
    !hasLoginUrl -> "未配置登录"
    loggedIn -> "已登录"
    else -> "未登录"
}

/** 书源行副文案：启停 · 分组 · 登录状态。 */
internal fun sourceSupportLine(src: BookSourceEntryUiModel, loggedIn: Boolean): String {
    val groups = splitSourceGroups(src.group)
    return buildString {
        append(if (src.enabled) "已启用" else "已停用")
        if (groups.isNotEmpty()) {
            append(" · ")
            append(groups.joinToString("/"))
        }
        if (src.hasLoginUrl) {
            append(" · ")
            append(if (loggedIn) "已登录" else "未登录")
        }
    }
}

/** 书源类型中文标签（宿主 BookSourceType 0..4）。 */
internal fun bookSourceTypeLabel(type: Int): String = when (type) {
    0 -> "文本"
    1 -> "音频"
    2 -> "图片"
    3 -> "文件"
    4 -> "视频"
    else -> "文本"
}

/** 书源类型循环切换（0→1→2→3→4→0）。 */
internal fun nextBookSourceType(current: Int): Int =
    if (current in 0..3) current + 1 else 0
