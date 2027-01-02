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

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 13; Leaf5) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private val _pendingOpen = MutableStateFlow<ReviewRequest?>(null)
    override val pendingOpen: StateFlow<ReviewRequest?> = _pendingOpen.asStateFlow()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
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

    private fun loadMoyue(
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
                }.getOrDefault("")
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
            var nextCursor = data.str("comment_next_offset").takeIf { it.isNotBlank() }
                ?: data.optJSONObject("next_offset")?.str("post_next_offset")?.takeIf { it.isNotBlank() }
                ?: pageInfo?.str("next")?.takeIf { it.isNotBlank() }
            var hasMore = data.bool("has_more") || pageInfo?.bool("has_more") == true
            if (nextCursor.isNullOrBlank()) hasMore = false
            if (nextCursor == null) nextCursor = null
            ReviewLoadResult(
                title = if (request.label.isBlank() || request.label == "段评") "本章说" else request.label,
                totalCount = if (total > 0) total else items.size,
                comments = items,
                hasMore = hasMore && !nextCursor.isNullOrBlank(),
                nextCursor = if (hasMore) nextCursor else null,
            )
        }
    }

    private fun loadMoyueReplies(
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

    private fun loadGuangyu(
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
                val data = requireData(
                    fetchJson(buildUrl("$base/api/fanqie/comment/paragraph/list", params))
                )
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

    private fun loadGuangyuChapter(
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
            ReviewTabUiModel("forum", "讨论圈"),
        )
        val tab = tabId ?: "chapter_say"
        return when (tab) {
            "author_say" -> {
                val data = runCatching {
                    requireData(
                        fetchJson(
                            buildUrl(
                                "$base/api/fanqie/comment/author/topics",
                                listOf("book_id" to bookId, "item_id" to itemId),
                            )
                        )
                    )
                }.getOrNull()
                val topic = data?.let { d ->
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

            "forum" -> {
                val offsets = parseOffsetCursor(cursor)
                val params = listOf(
                    "book_id" to bookId,
                    "item_id" to itemId,
                    "count" to "10",
                    "book_next_offset" to offsets["book_next_offset"].orEmpty(),
                    "comment_next_offset" to offsets["comment_next_offset"].orEmpty(),
                    "post_next_offset" to offsets["post_next_offset"].orEmpty(),
                    "self_offset" to offsets["self_offset"].orEmpty(),
                    "topic_next_offset" to offsets["topic_next_offset"].orEmpty(),
                )
                val data = fetchDataRetry(
                    buildUrl("$base/api/fanqie/comment/forum/hot", params)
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

    private fun loadGuangyuReplies(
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
            "author_say" -> ReviewReplyLoadResult()
            "forum" -> {
                val data = requireData(
                    fetchJson(
                        buildUrl(
                            "$base/api/fanqie/comment/forum/recommend/comments",
                            listOf(
                                "book_id" to bookId,
                                "post_id" to commentId,
                                "count" to "10",
                            ),
                        )
                    )
                )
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
                item.optJSONObject("topic") != null -> parseTopicItem(item.optJSONObject("topic")!!)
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

    private fun parseForumReplies(data: JSONObject): List<ReviewReplyUiModel> {
        val list = data.optJSONArray("data_list")
            ?: data.optJSONArray("reply_list")
            ?: data.optJSONArray("replies")
            ?: return emptyList()
        val out = ArrayList<ReviewReplyUiModel>()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val cmt = item.optJSONObject("comment")
            if (cmt != null) {
                parseReplyObject(JSONObject().put("comment", cmt))?.let(out::add)
            }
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
                                val d = m.opt("data")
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
            .replace(Regex("[\\t ]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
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

    private fun fetchJson(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", MOBILE_UA)
            .header("Accept", "application/json, text/plain, */*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body.string()
            if (body.isBlank()) throw IOException("接口返回为空")
            return try {
                JSONObject(body)
            } catch (e: Exception) {
                throw IOException("接口返回格式错误", e)
            }
        }
    }

    /**
     * 光遇列表接口偶发返回空 data（同一 URL 立刻重试即恢复，网页端也做多次
     * 重试）；首屏空列表且 has_more 仍为真时自动补试两次。
     */
    private fun fetchDataRetry(
        url: String,
        attempts: Int = 3,
        accept: (JSONObject) -> Boolean,
    ): JSONObject {
        var last: JSONObject? = null
        var lastError: Throwable? = null
        for (i in 0 until attempts) {
            try {
                val data = requireData(fetchJson(url))
                last = data
                if (accept(data)) return data
            } catch (e: Throwable) {
                lastError = e
            }
            if (i < attempts - 1) Thread.sleep(300L)
        }
        return last ?: throw (lastError ?: IOException("接口无响应"))
    }

    // JSON 读取小工具：org.json 的 optString 对 JSONObject/JSONArray 会返回
    // 其 toString，这里统一只接受标量字符串/数字，避免把嵌套对象当正文。
    private fun JSONObject.stringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return when (val v = opt(key)) {
            null, JSONObject.NULL -> null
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
        return when (val v = opt(key)) {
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

internal fun parseReviewUrl(url: String): ParsedReviewUrl? {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
    val host = uri.host?.lowercase().orEmpty()
    if (host.isBlank()) return null
    val path = uri.path.orEmpty().trimEnd('/')
    val query = uri.queryParameterNames.associateWith { key ->
        uri.getQueryParameter(key).orEmpty()
    }
    if (host == "moyue.app" || host.endsWith(".moyue.app")) {
        val kind = when (path) {
            "/get_para_review" -> ReviewKind.PARAGRAPH
            "/static/para_review.html" -> {
                if (query["mode"] == "chapter" || query["tag"] == "本章说") {
                    ReviewKind.CHAPTER
                } else {
                    ReviewKind.PARAGRAPH
                }
            }
            "/get_review", "/get_chapter_review" -> ReviewKind.CHAPTER
            else -> return null
        }
        return ParsedReviewUrl(
            platform = ReviewPlatform.MOYUE,
            kind = kind,
            origin = "https://moyue.app",
            query = query,
        )
    }
    val isReviewPath = path == "/get_para_review" || path == "/get_review"
    if (!isReviewPath) return null
    if (query["book_id"].isNullOrBlank() || query["item_id"].isNullOrBlank()) return null
    val scheme = uri.scheme?.takeIf { it == "https" || it == "http" } ?: "https"
    return ParsedReviewUrl(
        platform = ReviewPlatform.GUANGYU,
        kind = if (path == "/get_para_review") ReviewKind.PARAGRAPH else ReviewKind.CHAPTER,
        origin = "$scheme://$host",
        query = query,
    )
}

private val reviewActionUrlRegex =
    Regex("""(?:showCmt|openReview)\(\s*(['"])(.*?)\1""")

/**
 * 从图片点击动作 JS（光遇 `showCmt(...)` / 墨阅 `openReview(...)`）里直接取出
 * 评论页 URL，命中时无需再执行书源 JS（省掉光遇首次 ajax 下载整页 HTML 与
 * 初始化 toast）。无法识别返回 null，交回原有脚本执行路径。
 */
internal fun extractReviewActionUrl(action: String): String? {
    val match = reviewActionUrlRegex.find(action) ?: return null
    return match.groupValues[2].takeIf { it.isNotBlank() }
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
