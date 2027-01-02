package io.legado.app.eink.bridge

import android.net.Uri
import io.legado.app.eink.contract.ReviewCommentUiModel
import io.legado.app.eink.contract.ReviewEngine
import io.legado.app.eink.contract.ReviewLoadResult
import io.legado.app.eink.contract.ReviewReplyLoadResult
import io.legado.app.eink.contract.ReviewReplyUiModel
import io.legado.app.eink.contract.ReviewRequest
import io.legado.app.eink.contract.ReviewTabUiModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 墨水屏原生段评/评论引擎：兼容墨阅与光遇聚合（番茄等）书源的评论页。
 *
 * 书源 JS 打开评论页时会调用 `java.showBrowser(url, html, ...)`；宿主在
 * [io.legado.app.ui.login.SourceLoginJsExtensions] 里把 URL 交给本引擎
 * [recognize] 识别。识别成功后评论数据不走 WebView，而是直接请求两端
 * 的 JSON 接口并在原生 [ReviewScreen] 渲染；识别失败返回 false，仍走原
 * WebView 回退（登录/付费/其它书源不受影响）。
 *
 * 两端接口形态：
 * - 墨阅：
 *   - 段评列表 `/api/v1/review/para_page`，回复 `/api/v1/review/para_reply`，
 *     段落原文 `/api/v1/review/para_text`；
 *   - 本章说 `/api/v1/review/chapter`（`page_info.next` 分页），回复
 *     `/api/v1/review/reply`。
 * - 光遇聚合：
 *   - 番茄来源（带 author_user_id + item_version）走
 *     `/api/fanqie/comment/paragraph/list` 与 `/api/fanqie/comment/paragraph/replies`；
 *   - 其它来源走通用 `/para_review`（page 分页）；
 *   - 章节互动 `/get_review`：本章说 `/api/fanqie/comment/chapter/list`
 *     （next_offset 五项游标），作家说 `/api/fanqie/comment/author/topics`，
 *     本书评论 `/api/fanqie/comment/book/list`，讨论圈
 *     `/api/fanqie/comment/forum/hot`；回复走对应 `/replies` 接口。
 *
 * 数据解析对番茄嵌套结构与扁平/起点大写字段做兼容（与网页端映射一致）。
 */
object ReviewEngineImpl : ReviewEngine {

    private val repeatedSpaces = Regex("[\\t ]+")
    private val repeatedBreaks = Regex("\\n{3,}")

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 13; Leaf5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private val _pendingOpen = MutableStateFlow<ReviewRequest?>(null)
    override val pendingOpen: StateFlow<ReviewRequest?> = _pendingOpen.asStateFlow()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .callTimeout(24, TimeUnit.SECONDS)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    override fun recognize(url: String): ReviewRequest? = recognizeReviewUrl(url)

    override fun enqueue(request: ReviewRequest) {
        _pendingOpen.value = request
    }

    override fun consumePendingOpen() {
        _pendingOpen.value = null
    }

    override suspend fun loadReview(
        request: ReviewRequest,
        tabId: String?,
        cursor: String?,
    ): ReviewLoadResult = withContext(Dispatchers.IO) {
        val parsed = parseReviewUrl(request.url)
            ?: throw IOException("无法识别的评论地址")
        when (parsed.platform) {
            ReviewPlatform.MOYUE -> loadMoyue(parsed, request, cursor)
            ReviewPlatform.GUANGYU -> loadGuangyu(parsed, request, tabId, cursor)
        }
    }

    override suspend fun loadReplies(
        request: ReviewRequest,
        tabId: String?,
        commentId: String,
        cursor: String?,
    ): ReviewReplyLoadResult = withContext(Dispatchers.IO) {
        val parsed = parseReviewUrl(request.url)
            ?: throw IOException("无法识别的评论地址")
        when (parsed.platform) {
            ReviewPlatform.MOYUE -> loadMoyueReplies(parsed, commentId, cursor)
            ReviewPlatform.GUANGYU -> loadGuangyuReplies(parsed, tabId, commentId, cursor)
        }
    }

    // ====================================================================
    // 墨阅
    // ====================================================================

    private suspend fun loadMoyue(
        parsed: ParsedReviewUrl,
        request: ReviewRequest,
        cursor: String?,
    ): ReviewLoadResult {
        val q = parsed.query
        val base = parsed.origin
        return if (parsed.kind == ReviewKind.PARAGRAPH) {
            val params = buildList {
                add("book_id" to q["book_id"].orEmpty())
                add("item_id" to q["item_id"].orEmpty())
                add("para" to (q["para"] ?: q["para_index"] ?: "0"))
                add("source" to (q["source"] ?: ""))
                q["item_version"]?.takeIf { it.isNotBlank() }?.let { add("item_version" to it) }
                q["total"]?.takeIf { it.isNotBlank() }?.let { add("total" to it) }
                cursor?.takeIf { it.isNotBlank() }?.let { add("cursor" to it) }
            }
            val json = fetchJson(buildUrl("$base/api/v1/review/para_page", params))
            val data = requireData(json)
            val items = parseCommentArray(data.optJSONArray("data_list") ?: data.optJSONArray("comments"))
            val info = data.optJSONObject("common_list_info")
                ?: data.optJSONObject("comment_list_info")
            val total = info?.intOrNull("total")?.takeIf { it > 0 }
                ?: q["total"]?.toIntOrNull()
                ?: items.size
            val hasMore = info?.bool("has_more") == true
            val nextCursor = info?.str("cursor")?.takeIf { it.isNotBlank() && it != "null" }
            val quote = if (cursor.isNullOrBlank()) {
                runCatching {
                    val quoteParams = buildList {
                        add("book_id" to q["book_id"].orEmpty())
                        add("item_id" to q["item_id"].orEmpty())
                        add("para" to (q["para"] ?: q["para_index"] ?: "0"))
                        add("source" to (q["source"] ?: ""))
                        q["item_version"]?.takeIf { it.isNotBlank() }?.let { add("item_version" to it) }
                    }
                    val quoteJson = fetchJson(buildUrl("$base/api/v1/review/para_text", quoteParams))
                    quoteJson.optJSONObject("data")?.str("para_text") ?: ""
                }.getOrElse {
                    if (it is CancellationException) throw it
                    ""
                }
            } else ""
            ReviewLoadResult(
                title = request.label.ifBlank { "段评" },
                quote = quote,
                totalCount = total,
                comments = items,
                hasMore = hasMore && !nextCursor.isNullOrBlank(),
                nextCursor = if (hasMore) nextCursor else null,
            )
        } else {
            val params = buildList {
                add("book_id" to q["book_id"].orEmpty())
                add("item_id" to q["item_id"].orEmpty())
                add("source" to (q["source"] ?: ""))
                q["item_version"]?.takeIf { it.isNotBlank() }?.let { add("item_version" to it) }
                cursor?.takeIf { it.isNotBlank() }?.let {
                    add("comment_next_offset" to it)
                    add("post_next_offset" to it)
                    add("page" to it)
                }
            }
            val json = fetchJson(buildUrl("$base/api/v1/review/chapter", params))
            val data = requireData(json)
            val array = data.optJSONArray("mix_data")
                ?: data.optJSONArray("data")
                ?: data.optJSONArray("list")
                ?: data.optJSONArray("comments")
            val items = parseCommentArray(array)
            val pageInfo = data.optJSONObject("page_info")
            val total = maxOf(data.intOrNull("item_related_count") ?: 0, data.intOrNull("total") ?: 0)
            val nextCursor = data.str("comment_next_offset").takeIf { it.isNotBlank() }
                ?: data.optJSONObject("next_offset")?.str("post_next_offset")?.takeIf { it.isNotBlank() }
                ?: pageInfo?.str("next")?.takeIf { it.isNotBlank() }
            val hasMore = data.bool("has_more") || pageInfo?.bool("has_more") == true
            ReviewLoadResult(
                title = if (request.label.isBlank() || request.label == "段评") "本章说" else request.label,
                totalCount = if (total > 0) total else items.size,
                comments = items,
                hasMore = hasMore && !nextCursor.isNullOrBlank(),
                nextCursor = if (hasMore) nextCursor else null,
            )
        }
    }

    private suspend fun loadMoyueReplies(
        parsed: ParsedReviewUrl,
        commentId: String,
        cursor: String?,
    ): ReviewReplyLoadResult {
        val q = parsed.query
        val base = parsed.origin
        val params = buildList {
            add("book_id" to q["book_id"].orEmpty())
            add("item_id" to q["item_id"].orEmpty())
            add("source" to (q["source"] ?: ""))
            add("comment_id" to commentId)
            if (parsed.kind == ReviewKind.PARAGRAPH) {
                add("para" to (q["para"] ?: q["para_index"] ?: "0"))
            } else {
                add("offset" to (cursor?.takeIf { it.isNotBlank() } ?: "0"))
                add("count" to "20")
            }
        }
        val path = if (parsed.kind == ReviewKind.PARAGRAPH) {
            "$base/api/v1/review/para_reply"
        } else {
            "$base/api/v1/review/reply"
        }
        val data = requireData(fetchJson(buildUrl(path, params)))
        val array = data.optJSONArray("data_list") ?: data.optJSONArray("comments")
        val replies = parseReplyArray(array)
        val info = data.optJSONObject("common_list_info") ?: data.optJSONObject("comment_list_info")
        val hasMore = info?.bool("has_more") == true
        val next = info?.str("cursor")?.takeIf { it.isNotBlank() }
        return ReviewReplyLoadResult(
            replies = replies,
            hasMore = hasMore && !next.isNullOrBlank(),
            nextCursor = if (hasMore) next else null,
        )
    }

    // ====================================================================
    // 光遇聚合
    // ====================================================================

    private suspend fun loadGuangyu(
        parsed: ParsedReviewUrl,
        request: ReviewRequest,
        tabId: String?,
        cursor: String?,
    ): ReviewLoadResult {
        val q = parsed.query
        val base = parsed.origin
        val source = q["source"].orEmpty()
        val bookId = q["book_id"].orEmpty()
        val itemId = q["item_id"].orEmpty()
        return if (parsed.kind == ReviewKind.PARAGRAPH) {
            val para = q["para"] ?: q["para_index"] ?: "0"
            val fanqieDefault = isFanqieParagraphDefault(q)
            if (fanqieDefault) {
                val params = listOf(
                    "book_id" to bookId,
                    "item_id" to itemId,
                    "item_version" to q["item_version"].orEmpty(),
                    "author_user_id" to q["author_user_id"].orEmpty(),
                    "cursor" to (cursor ?: ""),
                    "para_index" to para,
                )
                val data = fetchDataRetry(
                    cursor, buildUrl("$base/api/fanqie/comment/paragraph/list", params)
                ) { d ->
                    !d.optJSONArray("data_list").isNullOrEmpty() ||
                        d.optJSONObject("common_list_info")?.bool("has_more") != true
                }
                val items = parseCommentArray(data.optJSONArray("data_list"))
                val info = data.optJSONObject("common_list_info")
                val total = info?.intOrNull("total") ?: items.size
                val hasMore = info?.bool("has_more") == true
                val next = info?.str("cursor")?.takeIf { it.isNotBlank() }
                val quote = if (cursor.isNullOrBlank()) {
                    data.optJSONObject("extra")?.str("para_content")
                        ?: items.firstOrNull()?.let { "" }
                        ?: ""
                } else ""
                ReviewLoadResult(
                    title = "段评",
                    quote = quote,
                    totalCount = total,
                    comments = items,
                    hasMore = hasMore && !next.isNullOrBlank(),
                    nextCursor = if (hasMore) next else null,
                )
            } else {
                val page = cursor?.toIntOrNull() ?: 1
                val params = buildList {
                    add("book_id" to bookId)
                    add("item_id" to itemId)
                    add("para" to para)
                    add("source" to source)
                    add("page" to page.toString())
                    if (source == "番茄") add("sort_by" to "1")
                }
                val data = requireData(fetchJson(buildUrl("$base/para_review", params)))
                val hot = parseCommentArray(data.optJSONArray("hot_comments"))
                val normal = parseCommentArray(data.optJSONArray("comments"))
                val items = dedupeComments(hot + normal)
                val total = data.intOrNull("total") ?: items.size
                val hasMore = data.bool("has_more") && items.isNotEmpty()
                ReviewLoadResult(
                    title = "段评",
                    quote = data.str("paragraph_content"),
                    totalCount = total,
                    comments = items,
                    hasMore = hasMore,
                    nextCursor = if (hasMore) (page + 1).toString() else null,
                )
            }
        } else {
            loadGuangyuChapter(parsed, tabId, cursor)
        }
    }

    private suspend fun loadGuangyuChapter(
        parsed: ParsedReviewUrl,
        tabId: String?,
        cursor: String?,
    ): ReviewLoadResult {
        val q = parsed.query
        val base = parsed.origin
        val bookId = q["book_id"].orEmpty()
        val itemId = q["item_id"].orEmpty()
        val tabs = listOf(
            ReviewTabUiModel("chapter_say", "本章说"),
            ReviewTabUiModel("author_say", "作家说"),
            ReviewTabUiModel("book_comment", "本书评论"),
            ReviewTabUiModel("forum", "讨论圈", listOf(
                ReviewTabUiModel("forum", "最热"),
                ReviewTabUiModel("forum_latest", "最新"),
                ReviewTabUiModel("forum_author", "作者"),
                ReviewTabUiModel("forum_recommend", "推荐"),
            )),
        )
        val tab = tabId ?: "chapter_say"
        return when (tab) {
            "author_say" -> {
                val data = run {
                    requireData(
                        fetchJson(
                            buildUrl(
                                "$base/api/fanqie/comment/author/topics",
                                listOf("book_id" to bookId, "item_id" to itemId),
                            )
                        )
                    )
                }
                val topic = data.let { d ->
                    d.optJSONObject("topic")
                        ?: d.takeIf { it.str("topic_id").isNotBlank() }
                        ?: d.optJSONArray("topic_list")?.optJSONObject(0)
                }
                val items = if (topic != null) listOfNotNull(parseTopicItem(topic)) else emptyList()
                ReviewLoadResult(
                    title = "章节互动",
                    totalCount = items.size,
                    comments = items,
                    hasMore = false,
                    tabs = tabs,
                    selectedTabId = tab,
                )
            }

            "book_comment" -> {
                val data = fetchDataRetry(
                    cursor,
                    buildUrl(
                        "$base/api/fanqie/comment/book/list",
                        listOf(
                            "book_id" to bookId,
                            "cursor" to (cursor ?: ""),
                            "count" to "20",
                        ),
                    )
                ) { d ->
                    !d.optJSONArray("data_list").isNullOrEmpty() ||
                        d.optJSONObject("common_list_info")?.bool("has_more") != true
                }
                val items = parseCommentArray(data.optJSONArray("data_list"))
                val info = data.optJSONObject("common_list_info")
                val hasMore = info?.bool("has_more") == true
                val next = info?.str("cursor")?.takeIf { it.isNotBlank() }
                ReviewLoadResult(
                    title = "章节互动",
                    totalCount = info?.intOrNull("total") ?: items.size,
                    comments = items,
                    hasMore = hasMore && !next.isNullOrBlank(),
                    nextCursor = if (hasMore) next else null,
                    tabs = tabs,
                    selectedTabId = tab,
                )
            }

            "forum", "forum_latest", "forum_author", "forum_recommend" -> {
                val offsets = parseOffsetCursor(cursor)
                val params = listOf(
                    "book_id" to bookId,
                    "item_id" to itemId,
                    "count" to "10",
                    "forum_id" to q["forum_id"].orEmpty(),
                    "book_next_offset" to offsets["book_next_offset"].orEmpty(),
                    "comment_next_offset" to offsets["comment_next_offset"].orEmpty(),
                    "post_next_offset" to offsets["post_next_offset"].orEmpty(),
                    "self_offset" to offsets["self_offset"].orEmpty(),
                    "topic_next_offset" to offsets["topic_next_offset"].orEmpty(),
                )
                val data = fetchDataRetry(
                    cursor,
                    buildUrl("$base/api/fanqie/comment/forum/${forumFeed(tab)}", params)
                ) { d ->
                    !d.optJSONArray("data").isNullOrEmpty() || !d.bool("has_more")
                }
                val items = parseForumArray(data.optJSONArray("data"))
                val hasMore = data.bool("has_more") && items.isNotEmpty()
                val next = data.optJSONObject("next_offset")?.toString()
                ReviewLoadResult(
                    title = "章节互动",
                    totalCount = data.intOrNull("count") ?: items.size,
                    comments = items,
                    hasMore = hasMore && !next.isNullOrBlank(),
                    nextCursor = if (hasMore) next else null,
                    tabs = tabs,
                    selectedTabId = tab,
                )
            }

            else -> {
                val offsets = parseOffsetCursor(cursor)
                val params = buildList {
                    add("book_id" to bookId)
                    add("item_id" to itemId)
                    if (!q["author_user_id"].isNullOrBlank()) add("author_user_id" to q["author_user_id"]!!)
                    if (!q["item_version"].isNullOrBlank()) add("item_version" to q["item_version"]!!)
                    if (!q["forum_id"].isNullOrBlank()) add("forum_id" to q["forum_id"]!!)
                    add("count" to "20")
                    add("book_next_offset" to offsets["book_next_offset"].orEmpty())
                    add("comment_next_offset" to offsets["comment_next_offset"].orEmpty())
                    add("post_next_offset" to offsets["post_next_offset"].orEmpty())
                    add("self_offset" to offsets["self_offset"].orEmpty())
                    add("topic_next_offset" to offsets["topic_next_offset"].orEmpty())
                }
                val data = fetchDataRetry(
                    cursor,
                    buildUrl("$base/api/fanqie/comment/chapter/list", params)
                ) { d ->
                    !d.optJSONArray("mix_data").isNullOrEmpty() || !d.bool("has_more")
                }
                val items = parseGuangyuChapterItems(data.optJSONArray("mix_data"))
                val hasMore = data.bool("has_more") && items.isNotEmpty()
                val next = data.optJSONObject("next_offset")?.toString()
                val total = data.intOrNull("item_related_count") ?: 0
                ReviewLoadResult(
                    title = "章节互动",
                    totalCount = total,
                    comments = items,
                    hasMore = hasMore && !next.isNullOrBlank(),
                    nextCursor = if (hasMore) next else null,
                    tabs = tabs,
                    selectedTabId = "chapter_say",
                )
            }
        }
    }

    // The source page currently routes its recommendation tab to the hot feed too.
    internal fun forumFeed(tab: String) = when (tab) {
        "forum_author" -> "author"
        "forum_latest" -> "latest"
        else -> "hot"
    }

    internal fun topicRepliesUrl(
        base: String, bookId: String, tab: String, commentId: String, cursor: String?,
    ): String {
        val author = tab == "author_say"
        val topic = author || commentId.startsWith("topic:")
        val path = when {
            author -> "author/comments"
            topic -> "forum/topic/comments"
            else -> "forum/recommend/comments"
        }
        return buildUrl("$base/api/fanqie/comment/$path", listOf(
            "book_id" to bookId,
            (if (topic) "topic_id" else "post_id") to commentId.removePrefix("topic:"),
            "count" to "10",
            "cursor" to cursor.orEmpty(),
        ))
    }

    private suspend fun loadGuangyuReplies(
        parsed: ParsedReviewUrl,
        tabId: String?,
        commentId: String,
        cursor: String?,
    ): ReviewReplyLoadResult {
        val q = parsed.query
        val base = parsed.origin
        val bookId = q["book_id"].orEmpty()
        val itemId = q["item_id"].orEmpty()
        val source = q["source"].orEmpty()
        if (parsed.kind == ReviewKind.PARAGRAPH) {
            if (isFanqieParagraphDefault(q)) {
                val data = requireData(
                    fetchJson(
                        buildUrl(
                            "$base/api/fanqie/comment/paragraph/replies",
                            listOf(
                                "book_id" to bookId,
                                "item_id" to itemId,
                                "comment_id" to commentId,
                                "cursor" to (cursor ?: ""),
                            ),
                        )
                    )
                )
                val replies = parseReplyArray(
                    data.optJSONArray("reply_list") ?: data.optJSONArray("replies")
                        ?: data.optJSONArray("data_list")
                )
                val info = data.optJSONObject("comment_list_info")
                val hasMore = info?.bool("has_more") == true
                val next = info?.str("cursor")?.takeIf { it.isNotBlank() }
                return ReviewReplyLoadResult(
                    replies = replies,
                    hasMore = hasMore && !next.isNullOrBlank(),
                    nextCursor = if (hasMore) next else null,
                )
            }
            val page = cursor?.toIntOrNull() ?: 1
            val data = requireData(
                fetchJson(
                    buildUrl(
                        "$base/para_review",
                        listOf(
                            "book_id" to bookId,
                            "item_id" to itemId,
                            "comment_id" to commentId,
                            "source" to source,
                            "page" to page.toString(),
                        ),
                    )
                )
            )
            val replies = parseReplyArray(data.optJSONArray("replies"))
            val hasMore = data.bool("has_more") && replies.isNotEmpty()
            return ReviewReplyLoadResult(
                replies = replies,
                hasMore = hasMore,
                nextCursor = if (hasMore) (page + 1).toString() else null,
            )
        }
        val tab = tabId ?: "chapter_say"
        return when (tab) {
            "author_say", "forum", "forum_latest", "forum_author", "forum_recommend" -> {
                val data = requireData(fetchJson(
                    topicRepliesUrl(base, bookId, tab, commentId, cursor)
                ))
                val replies = parseForumReplies(data)
                val info = data.optJSONObject("common_list_info")
                val hasMore = info?.bool("has_more") == true
                val next = info?.str("cursor")?.takeIf { it.isNotBlank() }
                ReviewReplyLoadResult(
                    replies = replies,
                    hasMore = hasMore && !next.isNullOrBlank(),
                    nextCursor = if (hasMore) next else null,
                )
            }

            "book_comment" -> {
                val data = requireData(
                    fetchJson(
                        buildUrl(
                            "$base/api/fanqie/comment/book/replies",
                            listOf(
                                "book_id" to bookId,
                                "comment_id" to commentId,
                                "count" to "10",
                                "cursor" to (cursor ?: ""),
                            ),
                        )
                    )
                )
                val replies = parseReplyArray(
                    data.optJSONArray("reply_list") ?: data.optJSONArray("replies")
                        ?: data.optJSONArray("data")
                )
                val info = data.optJSONObject("comment_list_info")
                val hasMore = info?.bool("has_more") == true || data.bool("has_more")
                val next = (info?.str("cursor") ?: data.str("cursor")).takeIf { it.isNotBlank() }
                ReviewReplyLoadResult(
                    replies = replies,
                    hasMore = hasMore && !next.isNullOrBlank(),
                    nextCursor = if (hasMore) next else null,
                )
            }

            else -> {
                val offset = cursor?.takeIf { it.isNotBlank() } ?: "0"
                val data = requireData(
                    fetchJson(
                        buildUrl(
                            "$base/api/fanqie/comment/chapter/replies",
                            listOf(
                                "book_id" to bookId,
                                "item_id" to itemId,
                                "comment_id" to commentId,
                                "offset" to offset,
                                "count" to "10",
                            ),
                        )
                    )
                )
                val replies = parseReplyArray(
                    data.optJSONArray("reply_list") ?: data.optJSONArray("replies")
                        ?: data.optJSONArray("data")
                )
                val info = data.optJSONObject("comment_list_info")
                val hasMore = info?.bool("has_more") == true || data.bool("has_more")
                val next = (info?.str("cursor") ?: data.str("cursor")).takeIf { it.isNotBlank() }
                ReviewReplyLoadResult(
                    replies = replies,
                    hasMore = hasMore && !next.isNullOrBlank(),
                    nextCursor = if (hasMore) next else null,
                )
            }
        }
    }

    // ====================================================================
    // 解析：评论 / 回复 / 帖子
    // ====================================================================

    internal fun parseCommentArray(array: JSONArray?): List<ReviewCommentUiModel> {
        if (array == null) return emptyList()
        val out = ArrayList<ReviewCommentUiModel>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            parseCommentItem(item)?.let(out::add)
        }
        return out
    }

    internal fun parseCommentItem(item: JSONObject): ReviewCommentUiModel? {
        val c = item.optJSONObject("comment") ?: item
        val parsed = parseCommentObject(c) ?: return null
        return parsed
    }

    private fun parseCommentObject(c: JSONObject): ReviewCommentUiModel? {
        val id = c.firstStr("comment_id", "id", "Id", "review_id", "post_id", "topic_id")
        val common = c.optJSONObject("common")
        val contentObj = common?.optJSONObject("content") ?: c.optJSONObject("content")
        val expand = c.optJSONObject("expand")
        val rawText = firstNonBlank(
            contentObj?.str("text"),
            c.str("text"),
            c.str("pure_content"),
            c.str("Content"),
            contentObj?.str("content"),
            c.stringOrNull("content"),
            common?.stringOrNull("content"),
        )
        val content = normalizeReviewContent(rawText)
        val imageCount = extractImageCount(contentObj, c, common, expand)
        if (id.isBlank() && content.isBlank() && imageCount == 0) return null
        val userInfo = common?.optJSONObject("user_info")
            ?: c.optJSONObject("user_info")
            ?: c.optJSONObject("user")
            ?: c
        val base = userInfo.optJSONObject("base_info") ?: userInfo
        val userTag = userInfo.optJSONObject("user_tag")
        val author = firstNonBlank(
            base.str("user_name"),
            base.str("user_name_str"),
            base.str("nickname"),
            base.str("name"),
            userInfo.str("user_name"),
            userInfo.str("name"),
            c.str("user_name"),
            c.str("UserName"),
            "匿名用户",
        )
        val isAuthor = base.bool("is_author") ||
            userTag?.bool("is_author") == true ||
            c.intOrNull("AuthorReviewStatus") == 1
        val isVip = base.bool("is_vip") ||
            base.bool("is_blue_vip") ||
            userTag?.bool("is_vip") == true ||
            userTag?.bool("is_blue_vip") == true ||
            c.intOrNull("user_type") == 1
        val badge = when {
            isAuthor -> "作者"
            isVip -> "VIP"
            else -> null
        }
        val isGod = c.bool("is_god") || c.bool("is_top") ||
            (c.intOrNull("level") ?: 0) > 1 ||
            c.intOrNull("EssenceType") == 2
        val stat = c.optJSONObject("stat") ?: JSONObject()
        val likes = firstPositiveInt(
            stat.intOrNull("digg_count"),
            c.intOrNull("digg_count"),
            c.intOrNull("digg_cnt"),
            c.intOrNull("like_count"),
            c.intOrNull("AgreeAmount"),
        )
        val replyCount = firstPositiveInt(
            stat.intOrNull("reply_count"),
            c.intOrNull("reply_count"),
            c.intOrNull("sub_comment_count"),
            c.intOrNull("ReviewCount"),
        )
        val floor = maxOf(c.intOrNull("floor") ?: 0, c.intOrNull("Floor") ?: 0)
        val timeText = commentTime(common, c)
        val score = expand?.str("score")?.takeIf { it.isNotBlank() }
            ?: c.str("score").takeIf { it.isNotBlank() }
        return ReviewCommentUiModel(
            id = id.ifBlank { content.hashCode().toString() },
            author = author,
            badge = badge,
            isGod = isGod,
            floor = floor,
            time = timeText,
            content = content,
            imageCount = imageCount,
            likes = likes,
            replyCount = replyCount,
            score = score,
        )
    }

    internal fun parseReplyArray(array: JSONArray?): List<ReviewReplyUiModel> {
        if (array == null) return emptyList()
        val out = ArrayList<ReviewReplyUiModel>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            parseReplyObject(item)?.let(out::add)
        }
        return out
    }

    private fun parseReplyObject(item: JSONObject): ReviewReplyUiModel? {
        val c = item.optJSONObject("comment") ?: item
        val common = c.optJSONObject("Common") ?: c.optJSONObject("common") ?: c
        val contentObj = common.optJSONObject("content") ?: c.optJSONObject("content")
        val rawText = firstNonBlank(
            contentObj?.str("text"),
            c.str("text"),
            c.str("pure_content"),
            c.str("Content"),
            c.stringOrNull("content"),
            common.stringOrNull("content"),
        )
        val content = normalizeReviewContent(rawText)
        val imageCount = extractImageCount(contentObj, c, common, null)
        if (content.isBlank() && imageCount == 0) return null
        val userInfo = common.optJSONObject("user_info")
            ?: c.optJSONObject("user_info")
            ?: c.optJSONObject("user")
            ?: c
        val base = userInfo.optJSONObject("base_info") ?: userInfo
        val author = firstNonBlank(
            base.str("user_name"),
            base.str("user_name_str"),
            base.str("nickname"),
            userInfo.str("user_name"),
            c.str("user_name"),
            "匿名用户",
        )
        val replyUser = c.optJSONObject("reply_to_user_info")
            ?: c.optJSONObject("reply_to_user")
            ?: c.optJSONObject("replied_user")
        val replyUserBase = replyUser?.optJSONObject("base_info") ?: replyUser
        val replyTo = firstNonBlank(
            replyUserBase?.str("user_name"),
            replyUserBase?.str("nickname"),
            replyUser?.str("user_name"),
            c.str("reply_to_user_name"),
        ).takeIf { it.isNotBlank() }
        val stat = c.optJSONObject("stat") ?: JSONObject()
        val likes = firstPositiveInt(
            stat.intOrNull("digg_count"),
            c.intOrNull("digg_count"),
            c.intOrNull("digg_cnt"),
            c.intOrNull("like_count"),
            c.intOrNull("AgreeAmount"),
        )
        val timeText = commentTime(common, c)
        val id = c.firstStr("reply_id", "comment_id", "id", "Id")
        return ReviewReplyUiModel(
            id = id.ifBlank { "${author}_${content.hashCode()}" },
            author = author,
            replyTo = replyTo,
            time = timeText,
            content = content,
            imageCount = imageCount,
            likes = likes,
        )
    }

    private fun parseTopicItem(topic: JSONObject): ReviewCommentUiModel? {
        val id = topic.firstStr("topic_id", "post_id", "id")
        val userInfo = topic.optJSONObject("user_info") ?: JSONObject()
        val author = userInfo.firstStr("user_name", "nickname").ifBlank { "作者" }
        val rawContent = firstNonBlank(
            topic.str("pure_content"),
            topic.str("topic_content"),
            topic.str("content"),
        )
        val title = topic.str("topic_title").takeIf { it.isNotBlank() }
        val body = normalizeReviewContent(rawContent)
        val content = buildString {
            if (title != null) append("【").append(title).append("】\n")
            append(body)
        }.trim()
        if (id.isBlank() && content.isBlank()) return null
        return ReviewCommentUiModel(
            id = id.ifBlank { "topic_${content.hashCode()}" },
            author = author,
            badge = "作者",
            time = commentTime(null, topic),
            content = content,
            likes = firstPositiveInt(topic.intOrNull("digg_count"), topic.intOrNull("like_count")),
            replyCount = firstPositiveInt(topic.intOrNull("comment_count"), topic.intOrNull("reply_count")),
        )
    }

    internal fun parseGuangyuChapterItems(array: JSONArray?): List<ReviewCommentUiModel> {
        if (array == null) return emptyList()
        val out = ArrayList<ReviewCommentUiModel>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val parsed = when {
                item.intOrNull("data_type") == 3 && item.optJSONObject("post_data") != null ->
                    parsePostObject(item.optJSONObject("post_data")!!)
                item.optJSONObject("topic") != null ->
                    parseTopicItem(item.optJSONObject("topic")!!)
                else -> parseCommentItem(item)
            }
            parsed?.let(out::add)
        }
        return dedupeComments(out)
    }

    internal fun parseForumArray(array: JSONArray?): List<ReviewCommentUiModel> {
        if (array == null) return emptyList()
        val out = ArrayList<ReviewCommentUiModel>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val parsed = when {
                item.optJSONObject("topic") != null -> parseTopicItem(item.getJSONObject("topic"))
                    ?.let { it.copy(id = "topic:" + it.id) }
                item.optJSONObject("post_data") != null -> parsePostObject(item.optJSONObject("post_data")!!)
                else -> parsePostObject(item)
            }
            parsed?.let(out::add)
        }
        return dedupeComments(out)
    }

    private fun parsePostObject(post: JSONObject): ReviewCommentUiModel? {
        val id = post.firstStr("post_id", "id", "topic_id")
        val userInfo = post.optJSONObject("user_info") ?: JSONObject()
        val base = userInfo.optJSONObject("base_info") ?: userInfo
        val author = base.firstStr("user_name", "nickname", "name").ifBlank { "匿名用户" }
        val content = normalizeReviewContent(
            firstNonBlank(post.str("content"), post.str("pure_content"), post.str("text"))
        )
        val imageCount = extractImageCount(null, post, null, null)
        if (id.isBlank() && content.isBlank() && imageCount == 0) return null
        return ReviewCommentUiModel(
            id = id.ifBlank { "post_${content.hashCode()}" },
            author = author,
            time = commentTime(null, post),
            content = content,
            imageCount = imageCount,
            likes = firstPositiveInt(post.intOrNull("digg_cnt"), post.intOrNull("digg_count"), post.intOrNull("like_count")),
            replyCount = firstPositiveInt(post.intOrNull("reply_cnt"), post.intOrNull("reply_count"), post.intOrNull("comment_count")),
        )
    }

    internal fun parseForumReplies(data: JSONObject): List<ReviewReplyUiModel> {
        val list = data.optJSONArray("data_list")
            ?: data.optJSONArray("reply_list")
            ?: data.optJSONArray("replies")
            ?: return emptyList()
        val out = ArrayList<ReviewReplyUiModel>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            parseReplyObject(item)?.let(out::add)
            val subs = item.optJSONArray("reply_list")
            if (subs != null) {
                out.addAll(parseReplyArray(subs))
            }
        }
        return out
    }

    private fun dedupeComments(list: List<ReviewCommentUiModel>): List<ReviewCommentUiModel> {
        val seen = HashSet<String>()
        return list.filter { seen.add(it.id) }
    }

    // ====================================================================
    // 解析辅助
    // ====================================================================

    private fun requireData(json: JSONObject): JSONObject {
        val code = json.intOrNull("code")
        if (code != null && code != 0) {
            val msg = json.str("msg").ifBlank { json.str("message") }.ifBlank { "接口返回错误($code)" }
            throw IOException(msg)
        }
        return json.optJSONObject("data") ?: throw IOException("接口无数据")
    }

    private fun commentTime(common: JSONObject?, c: JSONObject): String {
        val raw = firstNonBlank(
            common?.str("create_timestamp"),
            common?.str("create_time"),
            c.str("create_timestamp"),
            c.str("create_time"),
            c.str("time"),
            c.str("CreateTime"),
        )
        val num = raw.toLongOrNull()
        if (num != null && num > 0) return formatReviewTime(num)
        return raw
    }

    internal fun normalizeReviewContent(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        if (s.startsWith("{")) {
            val json = runCatching { JSONObject(s) }.getOrNull()
            if (json != null) {
                val skeletonData = json.optJSONObject("skeleton")?.str("data").orEmpty()
                if (skeletonData.isNotBlank()) {
                    s = skeletonData
                } else {
                    val materials = json.optJSONArray("materials")
                    if (materials != null) {
                        val sb = StringBuilder()
                        for (i in 0 until materials.length()) {
                            val m = materials.optJSONObject(i) ?: continue
                            if (m.str("type") == "text") {
                                val d = m.opt("data") ?: continue
                                val text = when (d) {
                                    is JSONObject -> d.str("content")
                                    is String -> d
                                    else -> ""
                                }
                                if (text.isNotBlank()) {
                                    if (sb.isNotEmpty()) sb.append('\n')
                                    sb.append(text)
                                }
                            }
                        }
                        if (sb.isNotEmpty()) s = sb.toString()
                    }
                }
            }
        }
        if (s.contains("<") || s.contains("&")) {
            val plain = runCatching { Jsoup.parse(s).text() }.getOrNull()
            if (!plain.isNullOrBlank()) s = plain
        }
        return s.replace("\r\n", "\n")
            .replace(repeatedSpaces, " ")
            .replace(repeatedBreaks, "\n\n")
            .trim()
    }

    internal fun formatReviewTime(value: Long, now: Long = System.currentTimeMillis()): String {
        if (value <= 0) return ""
        val ms = if (value < 100_000_000_000L) value * 1000L else value
        val diff = now - ms
        return when {
            diff in 0 until 60_000L -> "刚刚"
            diff in 0 until 3_600_000L -> "${diff / 60_000L}分钟前"
            diff in 0 until 86_400_000L -> "${diff / 3_600_000L}小时前"
            diff in 0 until 7 * 86_400_000L -> "${diff / 86_400_000L}天前"
            else -> SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ms))
        }
    }

    private fun extractImageCount(
        contentObj: JSONObject?,
        c: JSONObject,
        common: JSONObject?,
        expand: JSONObject?,
    ): Int {
        val candidates = listOfNotNull(
            contentObj?.optJSONArray("image_data_list"),
            contentObj?.optJSONArray("image_urls"),
            contentObj?.optJSONArray("images"),
            c.optJSONArray("image_data_list"),
            c.optJSONArray("image_urls"),
            c.optJSONArray("images"),
            c.optJSONArray("PreImage"),
            common?.optJSONArray("image_data_list"),
        )
        for (arr in candidates) {
            if (arr.length() > 0) return arr.length()
        }
        val simple = runCatching {
            val img = contentObj?.optJSONObject("image_data_list")
            val dataArr = img?.optJSONArray("image_data")
            if (dataArr != null && dataArr.length() > 0) return dataArr.length()
            val single = firstNonBlank(
                contentObj?.str("image"),
                c.str("image"),
                c.str("image_url"),
                expand?.str("image"),
            )
            if (single.isNotBlank()) 1 else 0
        }.getOrDefault(0)
        return simple
    }

    private fun isFanqieParagraphDefault(q: Map<String, String>): Boolean =
        q["source"] == "番茄" &&
            !q["author_user_id"].isNullOrBlank() &&
            !q["item_version"].isNullOrBlank()

    private fun parseOffsetCursor(cursor: String?): Map<String, String> {
        val defaults = mapOf(
            "book_next_offset" to "0",
            "comment_next_offset" to "0",
            "post_next_offset" to "0",
            "self_offset" to "0",
            "topic_next_offset" to "0",
        )
        if (cursor.isNullOrBlank()) return defaults
        val json = runCatching { JSONObject(cursor) }.getOrNull() ?: return defaults
        return defaults.mapValues { (k, _) -> json.str(k).ifBlank { "0" } }
    }

    private fun buildUrl(base: String, params: List<Pair<String, String>>): String {
        if (params.isEmpty()) return base
        val separator = if (base.contains("?")) "&" else "?"
        val query = params.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }
        return base + separator + query
    }

    private suspend fun fetchJson(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", MOBILE_UA)
            .header("Accept", "application/json, text/plain, */*")
            .build()
        // Cancellation must also interrupt reads after headers have arrived.
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    val parsed = try {
                        response.use {
                            if (!it.isSuccessful) throw IOException("HTTP " + it.code)
                            val body = it.body.string()
                            if (body.isBlank()) throw IOException("接口返回为空")
                            JSONObject(body)
                        }
                    } catch (e: Exception) {
                        continuation.resumeWithException(
                            if (e is IOException) e else IOException("接口返回格式错误", e)
                        )
                        return
                    }
                    continuation.resume(parsed)
                }
            })
        }
    }

    /** Only a contradictory first page (empty, yet has_more) warrants a retry. */
    private suspend fun fetchDataRetry(
        cursor: String?,
        url: String,
        accept: (JSONObject) -> Boolean,
    ): JSONObject {
        val first = requireData(fetchJson(url))
        if (!cursor.isNullOrBlank() || accept(first)) return first
        delay(300L)
        val second = requireData(fetchJson(url))
        if (!accept(second)) throw IOException("书源暂未返回评论，请稍后重试")
        return second
    }

    // JSON 读取小工具：org.json 的 optString 对 JSONObject/JSONArray 会返回
    // 其 toString，这里统一只接受标量字符串/数字，避免把嵌套对象当正文。
    private fun JSONObject.stringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key) ?: return null) {
            is String -> v.trim()
            is Number, is Boolean -> v.toString()
            else -> null
        }
    }

    private fun JSONObject.str(key: String): String = stringOrNull(key).orEmpty()

    private fun JSONObject.firstStr(vararg keys: String): String {
        for (key in keys) {
            val v = stringOrNull(key)
            if (!v.isNullOrBlank()) return v
        }
        return ""
    }

    private fun JSONObject.intOrNull(key: String): Int? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key)) {
            null -> null
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            is Boolean -> if (v) 1 else 0
            else -> null
        }
    }

    private fun JSONObject.bool(key: String): Boolean {
        if (!has(key) || isNull(key)) return false
        return when (val v = opt(key) ?: return false) {
            is Boolean -> v
            is Number -> v.toInt() != 0
            is String -> v.equals("true", true) || v == "1"
            else -> false
        }
    }

    private fun firstPositiveInt(vararg values: Int?): Int =
        values.firstOrNull { it != null && it > 0 } ?: 0

    private fun JSONArray?.isNullOrEmpty(): Boolean = this == null || length() == 0

    private fun firstNonBlank(vararg values: String?): String =
        values.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
}

// ========================================================================
// URL 识别（纯函数，单测锚定）
// ========================================================================

internal enum class ReviewPlatform { MOYUE, GUANGYU }

internal enum class ReviewKind { PARAGRAPH, CHAPTER }

internal data class ParsedReviewUrl(
    val platform: ReviewPlatform,
    val kind: ReviewKind,
    val origin: String,
    val query: Map<String, String>,
)

private val htmlAmp = Regex("""&(?:amp|#0*38|#x0*26);""", RegexOption.IGNORE_CASE)

private fun reviewLink(raw: String): String {
    // Decode a wrapped URL only before splitting it. Encoded delimiters inside IDs are data.
    var link = raw.trim().replace("\\/", "/").replace("\\u0026", "&", ignoreCase = true)
    repeat(2) {
        if (link.startsWith("https%", true) || link.startsWith("http%", true)) link = Uri.decode(link)
    }
    link = htmlAmp.replace(link, "&")
    return if (link.startsWith("//")) "https:$link" else link
}

internal fun parseReviewUrl(url: String): ParsedReviewUrl? {
    val uri = Uri.parse(reviewLink(url))
    val scheme = uri.scheme?.lowercase()
    if ((scheme != "https" && scheme != "http") || uri.userInfo != null) return null
    val host = uri.host?.lowercase() ?: return null
    val platform = when {
        host == "moyue.app" || host.endsWith(".moyue.app") -> ReviewPlatform.MOYUE
        host == "qingtian618.com" || host.endsWith(".qingtian618.com") -> ReviewPlatform.GUANGYU
        else -> return null
    }
    val path = uri.path.orEmpty().trimEnd('/')
    val query = uri.queryParameterNames.associateWith { uri.getQueryParameter(it).orEmpty() }
    if (query["book_id"].isNullOrBlank() || query["item_id"].isNullOrBlank()) return null
    val chapter = query["mode"].equals("chapter", true) ||
        Uri.decode(query["tag"].orEmpty()) in listOf("本章说", "章节互动")
    val kind = when (path) {
        "/get_review", "/get_chapter_review" -> ReviewKind.CHAPTER
        "/get_para_review" -> if (chapter) ReviewKind.CHAPTER else ReviewKind.PARAGRAPH
        "/static/para_review.html" -> {
            if (platform != ReviewPlatform.MOYUE) return null
            if (chapter) ReviewKind.CHAPTER else ReviewKind.PARAGRAPH
        }
        else -> return null
    }
    val origin = if (platform == ReviewPlatform.MOYUE) "https://moyue.app"
        else "$scheme://$host" + if (uri.port != -1) ":" + uri.port else ""
    return ParsedReviewUrl(platform, kind, origin, query)
}

// Only bypass the JS engine for a standalone call with literal arguments. Conditional,
// computed and multi-statement scripts must run normally, including login checks.
private val reviewAction = Regex(
    """(?:javascript:\s*)?(?:return\s+)?(showCmt|openReview|godOpen|java\.(?:showBrowser|showReadingBrowser|startBrowserDp|startBrowser))\s*\(\s*(['"])([^\r\n'"]+)\2((?:\s*,\s*(?:'[^']*'|"[^"]*"|null)){0,3})\s*\)\s*;?"""
)
private val chapterTitle = Regex("""['"][^'"]*(?:本章说|章节互动)['"]\s*$""")

internal fun reviewLinkWithTitle(url: String, title: String): String {
    if (!title.endsWith("本章说") && !title.endsWith("章节互动")) return url
    val link = reviewLink(url)
    if (parseReviewUrl(link)?.kind != ReviewKind.PARAGRAPH) return link
    // Keep the hint in the opaque request URL so both list and reply loads see it.
    val uri = Uri.parse(link)
    return uri.buildUpon().encodedQuery("mode=chapter&" + uri.encodedQuery).build().toString()
}

internal fun extractReviewActionUrl(action: String): String? {
    val match = reviewAction.matchEntire(action.trim()) ?: return null
    val (name, _, raw, args) = match.destructured
    var url = reviewLink(raw)
    if (name in listOf("openReview", "godOpen") && url.startsWith('/')) {
        url = "https://moyue.app$url"
    }
    return if (name != "java.showBrowser" && chapterTitle.containsMatchIn(args)) {
        reviewLinkWithTitle(url, "本章说")
    } else url
}

internal fun recognizeReviewUrl(url: String): ReviewRequest? {
    val parsed = parseReviewUrl(url) ?: return null
    val sourceTag = when (parsed.platform) {
        ReviewPlatform.MOYUE -> "墨阅"
        ReviewPlatform.GUANGYU -> parsed.query["source"].orEmpty().ifBlank { "光遇" }
    }
    val label = when {
        parsed.platform == ReviewPlatform.MOYUE && parsed.kind == ReviewKind.CHAPTER -> "本章说"
        parsed.platform == ReviewPlatform.GUANGYU && parsed.kind == ReviewKind.CHAPTER -> "章节互动"
        else -> "段评"
    }
    return ReviewRequest(url = url, sourceTag = sourceTag, label = label)
}
