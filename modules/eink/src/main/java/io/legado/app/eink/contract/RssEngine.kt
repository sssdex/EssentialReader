package io.legado.app.eink.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** 启用的 RSS 订阅源。 */
data class RssSourceUiModel(
    val url: String,
    val name: String,
    val group: String?,
)

/** 订阅源分类/排序（sortUrls）。 */
data class RssSortUiModel(
    val title: String,
    val url: String,
)

/** 订阅文章条目。 */
data class RssArticleUiModel(
    val origin: String,
    val sort: String,
    val title: String,
    val link: String,
    val pubDate: String?,
    val description: String?,
    val image: String?,
)

/** 文章列表结果（下一页仅需 page+1，由模块分页）。 */
data class RssArticlesPage(
    val articles: List<RssArticleUiModel>,
    val hasMore: Boolean,
)

/**
 * 订阅源（RSS）端口（可选端口）：复用宿主 RssRepository + Rss.sortUrls /
 * Rss.getArticlesAwait / Rss.getContentAwait；未注册 = 入口不渲染。
 */
interface RssEngine {
    /** 启用的订阅源流。 */
    fun sources(): Flow<List<RssSourceUiModel>> = emptyFlow()

    /** 解析某订阅源的分类/排序列表。 */
    suspend fun sorts(sourceUrl: String): List<RssSortUiModel> = emptyList()

    /** 加载某分类某页文章（page 从 1 开始）。 */
    suspend fun articles(
        sourceUrl: String,
        sortTitle: String,
        sortUrl: String,
        page: Int = 1,
    ): RssArticlesPage = RssArticlesPage(emptyList(), false)

    /** 加载文章正文（纯文本，HTML 已转文本）。 */
    suspend fun articleContent(sourceUrl: String, article: RssArticleUiModel): String = ""
}
