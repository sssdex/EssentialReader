package io.legado.app.eink.feature.review

import io.legado.app.eink.contract.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReviewViewModelTest {
    private val request = ReviewRequest("https://example.org/review")
    private val comment = ReviewCommentUiModel("one", "reader", replyCount = 3)
    private val page = ReviewLoadResult(
        "chapter", comments = listOf(comment, comment), selectedTabId = "chapter",
        totalCount = 10, hasMore = true, nextCursor = "next",
    )
    private val calls = mutableListOf<String?>()
    private var load: suspend (String?, String?) -> ReviewLoadResult = { _, _ -> page }
    private var replyCalls = 0
    private val engine = object : ReviewEngine {
        override val pendingOpen = MutableStateFlow<ReviewRequest?>(null)
        override fun consumePendingOpen() = Unit
        override fun recognize(url: String): ReviewRequest? = null
        override fun enqueue(request: ReviewRequest) = Unit
        override suspend fun loadReview(request: ReviewRequest, tabId: String?, cursor: String?): ReviewLoadResult {
            calls.add(cursor)
            return load(tabId, cursor)
        }
        override suspend fun loadReplies(
            request: ReviewRequest, tabId: String?, commentId: String, cursor: String?,
        ): ReviewReplyLoadResult {
            replyCalls++
            val reply = ReviewReplyUiModel("r", "author")
            return ReviewReplyLoadResult(listOf(reply, reply), true, "same")
        }
    }
    private lateinit var vm: ReviewViewModel
    private val state get() = vm.uiState.value

    @Before fun setup() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        vm = ReviewViewModel(engine)
        vm.bind(request)
    }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun chapterTitleSurvivesLoadingAndFailure() {
        for (label in listOf("本章说", "章节互动")) {
            val gate = CompletableDeferred<ReviewLoadResult>()
            load = { _, _ -> gate.await() }
            vm.bind(request.copy(label = label))
            assertTrue(state.loading)
            assertEquals(label, state.title)
            gate.completeExceptionally(IllegalStateException("offline"))
            assertEquals("offline", state.error)
            assertEquals(label, state.title)
        }
    }

    @Test fun duplicateFirstPageAndCursorAreBounded() {
        vm.bind(request)
        repeat(5) { vm.loadMore() }
        assertEquals(listOf(null, "next"), calls)
        assertEquals(listOf(comment), state.comments)
        assertFalse(state.hasMore)
    }

    @Test fun cyclesStopAndTotalsRemainAdvisory() {
        load = { _, cursor -> page.copy(nextCursor = if (cursor == "next") "again" else "next") }
        repeat(5) { vm.loadMore() }
        assertEquals(listOf(null, "next", "again"), calls)
        assertFalse(state.hasMore)
        assertEquals(10, state.totalCount)
    }

    @Test fun failedLoadCanRetrySameCursor() {
        load = { _, _ -> error("offline") }
        vm.loadMore()
        assertTrue(state.hasMore)
        assertEquals("offline", state.loadMoreError)
        load = { _, _ -> page.copy(comments = listOf(comment.copy(id = "two")), nextCursor = null) }
        vm.loadMore()
        assertEquals(listOf(null, "next", "next"), calls)
        assertEquals(2, state.comments.size)
        assertFalse(state.hasMore)
    }

    @Test fun switchingTabsCancelsWorkAndReusesOnlySameRequest() {
        var cancelled = false
        load = { tab, _ ->
            if (tab == "slow") try { awaitCancellation() } finally { cancelled = true }
            page.copy(selectedTabId = tab)
        }
        vm.selectTab("slow")
        vm.selectTab("chapter")
        assertTrue(cancelled)
        assertEquals(2, calls.size)
        assertEquals("chapter", state.selectedTabId)
        vm.bind(ReviewRequest("https://example.org/different"))
        assertNull(state.selectedTabId)
        vm.selectTab("chapter")
        assertEquals(4, calls.size)
    }

    @Test fun refreshDoesNotBlankContentOrDuplicateInflightRequests() {
        val gate = CompletableDeferred<ReviewLoadResult>()
        load = { _, _ -> gate.await() }
        repeat(4) { vm.refresh() }
        vm.loadMore()
        assertTrue(state.loading)
        assertEquals(listOf(comment), state.comments)
        assertEquals(2, calls.size)
        gate.completeExceptionally(IllegalStateException("offline"))
        assertFalse(state.loading)
        assertEquals(listOf(comment), state.comments)
        assertEquals("offline", state.error)
    }

    @Test fun repliesAreIndependentRowsAndCollapseWithoutRefetch() {
        vm.toggleReplies(comment)
        assertEquals(3, reviewRows(state.comments, state.replies).size)
        vm.loadMoreReplies("one")
        assertFalse(state.replies.getValue("one").hasMore)
        assertEquals(2, reviewRows(state.comments, state.replies).size)
        vm.toggleReplies(comment)
        assertEquals(1, reviewRows(state.comments, state.replies).size)
        vm.toggleReplies(comment)
        assertEquals(2, replyCalls)
    }

    @Test fun pageStartsUseRealLinesAndAlwaysAdvance() {
        fun pages(height: Float) = reviewPageStarts(5, height, { it * 4 }, { it * 10f }, { it * 10f + 10f })
        assertEquals(listOf(0, 8, 16), pages(20f))
        assertEquals(listOf(0, 4, 8, 12, 16), pages(1f))
        assertEquals(listOf(0), pages(50f))
    }

    @Test fun sameReplyIdAcrossThreadsHasDistinctKeys() {
        val two = comment.copy(id = "other")
        val replies = ReviewReplyState(expanded = true, replies = listOf(ReviewReplyUiModel("a", "b")))
        val rows = reviewRows(listOf(comment, two), mapOf(comment.id to replies, two.id to replies))
        assertEquals(4, rows.map { it.key }.toSet().size)
    }
}
