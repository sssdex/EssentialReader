package io.legado.app.eink.feature.review

import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.contract.ReviewCommentUiModel
import io.legado.app.eink.contract.ReviewEngine
import io.legado.app.eink.contract.ReviewLoadResult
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
    val title: String = "",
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
internal class ReviewViewModel(
    private val engine: ReviewEngine? = EInkEngineRegistry.reviewEngine,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        ReviewUiState(supported = engine != null, loading = engine != null)
    )
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()
    private var request: ReviewRequest? = null
    private var cursor: String? = null
    private var reloadJob: Job? = null
    private var loadMoreJob: Job? = null
    private val replyJobs = mutableMapOf<String, Job>()
    private var generation = 0

    // A route only retains its own first pages. Never share account/source data across requests.
    private val firstPages = mutableMapOf<String, ReviewLoadResult>()
    private val consumed = mutableSetOf<String>()
    private val replyCursors = mutableMapOf<String, MutableSet<String>>()

    fun bind(request: ReviewRequest) {
        if (this.request == request) return
        this.request = request
        firstPages.clear()
        reload(null, newRequest = true)
    }

    fun refresh() {
        if (reloadJob?.isActive == true) return
        reload(_uiState.value.selectedTabId, force = true)
    }

    fun selectTab(tabId: String) {
        if (_uiState.value.selectedTabId == tabId) return
        reload(tabId)
    }

    private fun reload(tabId: String?, newRequest: Boolean = false, force: Boolean = false) {
        val req = request ?: return
        val eng = engine ?: return
        val gen = ++generation
        reloadJob?.cancel()
        loadMoreJob?.cancel()
        replyJobs.values.forEach { it.cancel() }
        replyJobs.clear()
        val previous = _uiState.value
        val base = if (newRequest) ReviewUiState(title = req.label) else previous
        val keepRows = force && previous.comments.isNotEmpty()
        fun publish(result: ReviewLoadResult) {
            if (gen != generation) return
            val selected = result.selectedTabId ?: tabId
            val comments = result.comments.distinctBy { it.id }
            if (selected != null && comments.isNotEmpty() && firstPages.size < 8) {
                firstPages[selected] = result
            }
            consumed.clear()
            replyCursors.clear()
            cursor = result.nextCursor.validCursor()
            _uiState.value = ReviewUiState(
                loading = false,
                title = result.title.ifBlank { base.title },
                quote = result.quote,
                totalCount = result.totalCount,
                comments = comments,
                hasMore = result.hasMore && cursor != null,
                tabs = result.tabs.ifEmpty { base.tabs },
                selectedTabId = selected,
                resetKey = previous.resetKey + 1,
            )
        }
        if (tabId != null) {
            if (force) firstPages.remove(tabId)
            else firstPages[tabId]?.let { publish(it); return }
        }
        _uiState.value = if (keepRows) {
            previous.copy(loading = true, loadingMore = false, error = null, loadMoreError = null,
                replies = previous.replies.filterValues { !it.loading })
        } else {
            ReviewUiState(title = base.title, tabs = base.tabs, selectedTabId = tabId,
                resetKey = previous.resetKey)
        }
        reloadJob = viewModelScope.launch {
            try {
                publish(eng.loadReview(req, tabId, null))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen != generation) return@launch
                _uiState.update { it.copy(loading = false, error = e.message ?: "加载失败") }
            }
        }
    }

    fun loadMore() {
        val req = request ?: return
        val eng = engine ?: return
        val state = _uiState.value
        if (state.loading || state.loadingMore || !state.hasMore) return
        val gen = generation
        val next = cursor ?: return
        _uiState.update { it.copy(loadingMore = true, loadMoreError = null) }
        loadMoreJob = viewModelScope.launch {
            try {
                val result = eng.loadReview(req, state.selectedTabId, next)
                if (gen != generation) return@launch
                consumed.add(next)
                cursor = result.nextCursor.validCursor()?.takeUnless { it in consumed }
                _uiState.update { cur ->
                    val seen = cur.comments.mapTo(HashSet()) { it.id }
                    val appended = result.comments.filter { seen.add(it.id) }
                    cur.copy(
                        loadingMore = false,
                        totalCount = maxOf(cur.totalCount, result.totalCount),
                        comments = if (appended.isEmpty()) cur.comments else cur.comments + appended,
                        hasMore = result.hasMore && cursor != null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) _uiState.update {
                    it.copy(loadingMore = false, loadMoreError = e.message ?: "加载失败")
                }
            }
        }
    }

    fun toggleReplies(comment: ReviewCommentUiModel) {
        val state = _uiState.value.replies[comment.id]
        if (state?.loaded == true) {
            updateReply(comment.id) { it.copy(expanded = !it.expanded) }
        } else if (state?.loading != true) {
            fetchReplies(comment.id, null)
        }
    }

    fun loadMoreReplies(commentId: String) {
        val state = _uiState.value.replies[commentId] ?: return
        if (!state.expanded || state.loading || !state.hasMore) return
        fetchReplies(commentId, state.nextCursor ?: return)
    }

    private fun fetchReplies(id: String, next: String?) {
        val req = request ?: return
        val eng = engine ?: return
        val tab = _uiState.value.selectedTabId
        if (_uiState.value.loading) return
        val gen = generation
        updateReply(id) { it.copy(expanded = true, loading = true, error = null) }
        val job = viewModelScope.launch {
            try {
                val page = eng.loadReplies(req, tab, id, next)
                if (gen != generation) return@launch
                val history = replyCursors.getOrPut(id) { mutableSetOf() }
                if (next != null) history.add(next)
                val after = page.nextCursor.validCursor()?.takeUnless { it in history }
                updateReply(id) { cur ->
                    val seen = cur.replies.mapTo(HashSet()) { it.id }
                    cur.copy(
                        loading = false, loaded = true,
                        replies = cur.replies + page.replies.filter { seen.add(it.id) },
                        hasMore = page.hasMore && after != null,
                        nextCursor = after,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) updateReply(id) {
                    it.copy(loading = false, error = e.message ?: "回复加载失败")
                }
            } finally {
                if (gen == generation) replyJobs.remove(id)
            }
        }
        if (job.isActive) replyJobs[id] = job
    }

    private fun updateReply(commentId: String, transform: (ReviewReplyState) -> ReviewReplyState) {
        _uiState.update { state ->
            val current = state.replies[commentId] ?: ReviewReplyState()
            state.copy(replies = state.replies + (commentId to transform(current)))
        }
    }

    private fun String?.validCursor() = this?.takeUnless { it.isBlank() || it == "null" }
}
