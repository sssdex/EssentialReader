package io.legado.app.eink.contract

import kotlinx.coroutines.flow.StateFlow

/**
 * 墨水屏原生段评/章评请求（由宿主从书源 `showBrowser` 的评论页 URL 识别并交给模块）。
 *
 * [url] 是书源 JS 传入的评论页地址（墨阅 `/get_para_review`、
 * `/static/para_review.html?...`；光遇 `/get_para_review`、`/get_review`），
 * 宿主据此解析平台与参数，模块 UI 只把它当不透明标识透传。
 *
 * [sourceTag] 展示用来源名（如「墨阅」「番茄」）；[label] 展示用标签
 * （「段评」「本章说」）。
 */
data class ReviewRequest(
    val url: String,
    val sourceTag: String = "",
    val label: String = "",
)

/** 评论页页签（光遇「章节互动」的本章说 / 作家说 / 本书评论 / 讨论圈）。 */
data class ReviewTabUiModel(
    val id: String,
    val label: String,
    val children: List<ReviewTabUiModel> = emptyList(),
)

/** 一条主评论（段评 / 本章说 / 书评 / 讨论帖统一投影）。 */
data class ReviewCommentUiModel(
    val id: String,
    val author: String,
    /** 「作者」/「VIP」等身份徽标；null = 无。 */
    val badge: String? = null,
    /** 神评/置顶标记（界面展示「神评」）。 */
    val isGod: Boolean = false,
    /** 楼层（0 = 不展示）。 */
    val floor: Int = 0,
    /** 已格式化的时间文案（「3小时前」/「2026-10-01 12:00」）。 */
    val time: String = "",
    val content: String = "",
    /** 配图数量（墨水屏不内嵌评论图，展示「[配图 N 张]」提示）。 */
    val imageCount: Int = 0,
    val likes: Int = 0,
    val replyCount: Int = 0,
    /** 评分（书评页有；null = 不展示）。 */
    val score: String? = null,
)

/** 一条楼中楼回复。 */
data class ReviewReplyUiModel(
    val id: String,
    val author: String,
    /** 被回复者昵称；null = 直接回复主评论。 */
    val replyTo: String? = null,
    val time: String = "",
    val content: String = "",
    val imageCount: Int = 0,
    val likes: Int = 0,
)

/** 评论首屏/下一页结果。 */
data class ReviewLoadResult(
    /** 页面标题（「段评」「本章说」「章节互动」）。 */
    val title: String,
    /** 段评引用的原文段落（非段评页为空）。 */
    val quote: String = "",
    /** 服务端给出的总条数（0 = 未知，界面只显示已加载条数）。 */
    val totalCount: Int = 0,
    val comments: List<ReviewCommentUiModel> = emptyList(),
    val hasMore: Boolean = false,
    /** 下一页游标（不透明字符串，由引擎自行解释）。 */
    val nextCursor: String? = null,
    val tabs: List<ReviewTabUiModel> = emptyList(),
    val selectedTabId: String? = null,
)

/** 楼中楼回复结果。 */
data class ReviewReplyLoadResult(
    val replies: List<ReviewReplyUiModel> = emptyList(),
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
)

/**
 * 段评/评论引擎端口（可选；未注册时宿主不接管评论 URL，走原有 WebView 回退）。
 *
 * 宿主在书源 JS 调用 `java.showBrowser(...)` 打开墨阅/光遇的评论页时，
 * 经 [open] 交给本端口：识别成功后页面由墨水屏原生 [ReviewScreen] 呈现，
 * 不再弹出 WebView；识别失败返回 null / false，调用方照旧弹浏览器。
 */
interface ReviewEngine {

    /** 宿主已识别但尚未进入导航的段评请求（EInkApp 观察后入栈）。 */
    val pendingOpen: StateFlow<ReviewRequest?>

    /** 取走当前待打开请求（导航后调用，防止重复入栈）。 */
    fun consumePendingOpen()

    /**
     * 识别评论页 URL。返回非 null 表示该 URL 由原生段评页接管；
     * 返回 null 表示不属于评论页（登录/付费/其它书源），继续走 WebView。
     */
    fun recognize(url: String): ReviewRequest?

    /**
     * 入队一个原生段评请求（[SourceLoginJsExtensions.showBrowser] 调用）。
     * 返回 true 表示已接管，调用方不得再弹 WebView。
     */
    fun open(url: String): Boolean = recognize(url)?.let { request ->
        enqueue(request)
        true
    } ?: false

    /** 入队实现（测试/自定义宿主可覆写）。 */
    fun enqueue(request: ReviewRequest)

    /**
     * 加载一页评论。
     *
     * @param tabId 页签（光遇章节互动：chapter_say / author_say / book_comment / forum；
     *   null = 默认页签，段评场景忽略）。
     * @param cursor 上一页返回的 [ReviewLoadResult.nextCursor]；null = 第一页。
     */
    suspend fun loadReview(
        request: ReviewRequest,
        tabId: String? = null,
        cursor: String? = null,
    ): ReviewLoadResult

    /**
     * 加载某条评论的楼中楼回复。
     *
     * @param cursor 上一页 [ReviewReplyLoadResult.nextCursor]；null = 第一页。
     */
    suspend fun loadReplies(
        request: ReviewRequest,
        tabId: String?,
        commentId: String,
        cursor: String? = null,
    ): ReviewReplyLoadResult
}
