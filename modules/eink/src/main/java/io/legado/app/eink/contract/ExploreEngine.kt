package io.legado.app.eink.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** 启用发现的书源（发现页书源选择器）。 */
data class ExploreSourceUiModel(
    val url: String,
    val name: String,
    val group: String?,
)

/** 书源发现分类（exploreKinds）。 */
data class ExploreKindUiModel(
    val title: String,
    val url: String,
)

/** 发现页书籍条目。 */
data class ExploreBookUiModel(
    val bookUrl: String,
    val name: String,
    val author: String,
    val kind: String?,
    val intro: String?,
    val coverUrl: String?,
    val origin: String,
    val originName: String,
)

/**
 * 发现页端口（可选端口）：复用宿主 BookSource exploreUrl/exploreKinds 与
 * WebBook.exploreBookAwait；未注册 = 入口不渲染。
 */
interface ExploreEngine {
    /** 启用发现的书源流（enabledExplore 且 exploreUrl 非空）。 */
    fun sources(): Flow<List<ExploreSourceUiModel>> = emptyFlow()

    /** 上次选中的发现书源 URL（跨 Tab/页面重建保持；null = 尚未选择）。 */
    val selectedSourceUrl: String? get() = null

    /** 记住用户选择的发现书源（发现页在用户切换时调用）。 */
    fun selectSource(url: String) {}

    /** 解析某书源的发现分类列表。 */
    suspend fun kinds(sourceUrl: String): List<ExploreKindUiModel> = emptyList()

    /** 加载某发现分类某页书籍；失败抛异常（message 面向用户）。 */
    suspend fun explore(sourceUrl: String, kindUrl: String, page: Int = 1): List<ExploreBookUiModel> =
        emptyList()
}
