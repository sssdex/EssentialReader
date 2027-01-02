package io.legado.app.eink.feature.review

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.contract.ReviewCommentUiModel
import io.legado.app.eink.contract.ReviewEngine
import io.legado.app.eink.contract.ReviewReplyUiModel
import io.legado.app.eink.contract.ReviewRequest
import io.legado.app.eink.contract.ReviewTabUiModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 单条主评论的楼中楼状态。 */
@Stable
internal data class ReviewReplyState(
    val expanded: Boolean = false,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val replies: List<ReviewReplyUiModel> = emptyList(),
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
)

@Stable
internal data class ReviewUiState(
    val supported: Boolean = true,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
    val title: String = "段评",
    val quote: String = "",
    val totalCount: Int = 0,
    val comments: List<ReviewCommentUiModel> = emptyList(),
    val hasMore: Boolean = false,
    val tabs: List<ReviewTabUiModel> = emptyList(),
    val selectedTabId: String? = null,
    val replies: Map<String, ReviewReplyState> = emptyMap(),
    /** 每次整页重载（刷新/切页签）自增，界面据此重置分页与滚动。 */
    val resetKey: Int = 0,
)

/**
 * 原生段评/章评页状态机：首屏加载、分页加载更多、切页签、展开楼中楼。
 *
 * 所有数据经 [ReviewEngine] 端口；本 VM 只持页面快照与游标。
 * 网络请求在 IO 外由端口内部切线程（suspend），结果回到 viewModelScope。
 */
internal class ReviewViewModel : ViewModel() {

    private val engine: ReviewEngine? = EInkEngineRegistry.reviewEngine

    private val _uiState = MutableStateFlow(
        ReviewUiState(supported = engine != null, loading = engine != null)
    )
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    private var request: ReviewRequest? = null
    private var boundRequest: ReviewRequest? = null
    private var cursor: String? = null
    private var reloadJob: Job? = null
    private var loadMoreJob: Job? = null
    private val replyJobs = mutableMapOf<String, Job>()
    private var generation = 0

    /** 绑定当前导航项请求；同一请求重复组合不重复拉取。 */
    fun bind(request: ReviewRequest) {
        if (boundRequest == request) return
        boundRequest = request
        this.request = request
        reload(tabId = null)
    }

    /** 刷新当前页签（顶栏「刷新」）。 */
    fun refresh() {
        val req = request ?: return
        reload(tabId = _uiState.value.selectedTabId)
    }

    /** 切换页签（光遇章节互动）。 */
    fun selectTab(tabId: String) {
        if (_uiState.value.selectedTabId == tabId) return
        reload(tabId = tabId)
    }

    private fun reload(tabId: String?) {
        val req = request ?: return
        val eng = engine ?: return
        reloadJob?.cancel()
        loadMoreJob?.cancel()
        replyJobs.values.forEach { it.cancel() }
        replyJobs.clear()
        val gen = ++generation
        cursor = null
        _uiState.update {
            it.copy(
                loading = true,
                loadingMore = false,
                error = null,
                loadMoreError = null,
                comments = emptyList(),
                hasMore = false,
                replies = emptyMap(),
                quote = if (tabId == null || tabId == it.selectedTabId) it.quote else "",
                selectedTabId = tabId ?: it.selectedTabId,
                resetKey = it.resetKey + 1,
            )
        }
        reloadJob = viewModelScope.launch {
            try {
                val result = eng.loadReview(req, tabId, null)
                if (gen != generation) return@launch
                cursor = result.nextCursor
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = null,
                        title = result.title.ifBlank { it.title },
                        quote = result.quote,
                        totalCount = result.totalCount,
                        comments = result.comments,
                        hasMore = result.hasMore,
                        tabs = result.tabs.ifEmpty { it.tabs },
                        selectedTabId = result.selectedTabId ?: tabId ?: it.selectedTabId,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = e.message?.takeIf(String::isNotBlank) ?: "加载失败",
                    )
                }
            }
        }
    }

    /** 加载下一页并追加去重。 */
    fun loadMore() {
        val req = request ?: return
        val eng = engine ?: return
        val state = _uiState.value
        if (state.loading || state.loadingMore || !state.hasMore) return
        if (loadMoreJob?.isActive == true) return
        val gen = generation
        val nextCursor = cursor
        _uiState.update { it.copy(loadingMore = true, loadMoreError = null) }
        loadMoreJob = viewModelScope.launch {
            try {
                val result = eng.loadReview(req, _uiState.value.selectedTabId, nextCursor)
                if (gen != generation) return@launch
                cursor = result.nextCursor
                _uiState.update { cur ->
                    val seen = cur.comments.mapTo(HashSet()) { it.id }
                    val appended = result.comments.filter { seen.add(it.id) }
                    cur.copy(
                        loadingMore = false,
                        loadMoreError = null,
                        totalCount = maxOf(cur.totalCount, result.totalCount),
                        comments = cur.comments + appended,
                        hasMore = result.hasMore,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                _uiState.update {
                    it.copy(
                        loadingMore = false,
                        loadMoreError = e.message?.takeIf(String::isNotBlank) ?: "加载失败",
                    )
                }
            }
        }
    }

    /** 展开/收起某条评论的楼中楼；首次展开才请求接口。 */
    fun toggleReplies(comment: ReviewCommentUiModel) {
        val req = request ?: return
        val eng = engine ?: return
        val existing = _uiState.value.replies[comment.id]
        if (existing != null && existing.loaded) {
            updateReply(comment.id) { it.copy(expanded = !it.expanded) }
            return
        }
        if (existing?.loading == true) return
        updateReply(comment.id) {
            it.copy(expanded = true, loading = true, error = null)
        }
        val gen = generation
        val job = viewModelScope.launch {
            try {
                val result = eng.loadReplies(req, _uiState.value.selectedTabId, comment.id, null)
                if (gen != generation) return@launch
                updateReply(comment.id) {
                    it.copy(
                        loading = false,
                        loaded = true,
                        error = null,
                        replies = result.replies,
                        hasMore = result.hasMore,
                        nextCursor = result.nextCursor,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                updateReply(comment.id) {
                    it.copy(
                        loading = false,
                        loaded = false,
                        expanded = true,
                        error = e.message?.takeIf(String::isNotBlank) ?: "回复加载失败",
                    )
                }
            }
        }
        replyJobs[comment.id] = job
    }

    /** 加载更多楼中楼回复。 */
    fun loadMoreReplies(commentId: String) {
        val req = request ?: return
        val eng = engine ?: return
        val state = _uiState.value.replies[commentId] ?: return
        if (state.loading || !state.hasMore) return
        if (replyJobs[commentId]?.isActive == true) return
        updateReply(commentId) { it.copy(loading = true, error = null) }
        val gen = generation
        val job = viewModelScope.launch {
            try {
                val result = eng.loadReplies(req, _uiState.value.selectedTabId, commentId, state.nextCursor)
                if (gen != generation) return@launch
                updateReply(commentId) { cur ->
                    val seen = cur.replies.mapTo(HashSet()) { it.id }
                    cur.copy(
                        loading = false,
                        error = null,
                        replies = cur.replies + result.replies.filter { seen.add(it.id) },
                        hasMore = result.hasMore,
                        nextCursor = result.nextCursor,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (gen != generation) return@launch
                updateReply(commentId) {
                    it.copy(
                        loading = false,
                        error = e.message?.takeIf(String::isNotBlank) ?: "回复加载失败",
                    )
                }
            }
        }
        replyJobs[commentId] = job
    }

    private fun updateReply(commentId: String, transform: (ReviewReplyState) -> ReviewReplyState) {
        _uiState.update { state ->
            val current = state.replies[commentId] ?: ReviewReplyState()
            state.copy(replies = state.replies + (commentId to transform(current)))
        }
    }
}
