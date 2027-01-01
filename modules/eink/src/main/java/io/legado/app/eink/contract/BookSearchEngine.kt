package io.legado.app.eink.contract

import kotlinx.coroutines.flow.Flow

/** 单条正文搜索结果（与宿主 SearchResult 同构的轻量投影）。 */
data class BookSearchResultUiModel(
    val chapterIndex: Int,
    val chapterTitle: String,
    val resultText: String,
    val queryIndexInResult: Int,
    val matchLength: Int,
    val queryIndexInChapter: Int,
    val resultCountWithinChapter: Int,
    val progressPercent: Float,
)

/**
 * 正文搜索端口——**可选**端口：未注册 = 宿主无全书内容搜索能力，
 * 阅读页顶栏「搜索」入口不渲染，不参与 install 必填校验。
 *
 * 宿主实现复用完整模式 `SearchContentRepository`（按章渐进返回命中、
 * 处理净化规则/简繁/正则超时保护、与阅读页语义坐标一致），模块只负责
 * 输入、渐进结果展示与点击结果后的跳转编排。
 */
interface BookSearchEngine {

    /**
     * 在 [bookUrl] 对应书籍中搜索 [query]（[regex] = true 时按正则匹配）。
     * 冷流，逐章增量发射当前累计结果列表；空查询发射空列表。
     */
    fun search(bookUrl: String, query: String, regex: Boolean = false): Flow<List<BookSearchResultUiModel>>

    /** 记录搜索历史（可选，默认无操作）。 */
    suspend fun saveHistory(bookUrl: String, query: String) {}
}
