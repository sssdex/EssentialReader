package io.legado.app.eink.bridge

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.runtime.CompositionLocalProvider
import io.legado.app.eink.designsystem.interaction.LocalEInkQuietFeedback
import io.legado.app.eink.feature.review.ReviewRoute
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import io.legado.app.eink.app.EInkApp
import io.legado.app.eink.contract.*
import io.legado.app.eink.designsystem.theme.EInkTheme
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "zh-rCN-w632dp-h840dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeNavigationTest {
    @get:Rule val compose = createComposeRule()

    private inline fun <reified T> port(): T {
        val type = T::class.java
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
            when (method.name) {
                "equals" -> self === args?.first()
                "hashCode" -> System.identityHashCode(self)
                "toString" -> type.simpleName
                "getOperationBarLabels", "getUseDefaultCover" -> true
                "getThreadCount" -> 4
                "getStyle" -> flowOf(BookshelfStyle(gridColumns = 4))
                "observeShelf" -> flowOf(listOf("山居笔记", "星河手记", "远行记", "春日来信",
                    "山海游记", "秋日私语", "小城故事", "海边日记").mapIndexed { index, title ->
                    BookshelfItemUiModel(bookUrl = "sample-$index", name = title, author = "示例",
                        displayAuthor = "示例", coverUrl = null, origin = "local",
                        currentChapterTitle = null, latestChapterTitle = null, unreadCount = 0,
                        hasNewChapter = false)
                })
                "sources" -> flowOf(emptyList<Any>())
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    String::class.java -> ""
                    else -> null
                }
            }
        } as T
    }

    private fun snapshot(name: String) {
        val output = System.getProperty("eink.screenshots") ?: return
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(output, "$name.png").outputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test
    fun chapterImageActionsNavigateToNativeReviewsAndBack() {
        // Keep the actual click, recognition, pending-open and navigation chain. Stub only I/O.
        val review = object : ReviewEngine by ReviewEngineImpl {
            override suspend fun loadReview(request: ReviewRequest, tabId: String?, cursor: String?): ReviewLoadResult {
                val parsed = checkNotNull(parseReviewUrl(request.url))
                check(parsed.kind == ReviewKind.CHAPTER)
                val tabs = if (parsed.platform == ReviewPlatform.GUANGYU) listOf(
                    ReviewTabUiModel("chapter_say", "本章说"), ReviewTabUiModel("author_say", "作家说"),
                    ReviewTabUiModel("book_comment", "本书评论"), ReviewTabUiModel("forum", "讨论圈"),
                ) else emptyList()
                val selected = tabs.firstOrNull { it.id == tabId } ?: tabs.firstOrNull()
                return ReviewLoadResult(
                    request.label, tabs = tabs, selectedTabId = selected?.id,
                    comments = listOf(ReviewCommentUiModel("1", "读者", content = "内容来自" + (selected?.label ?: request.label))),
                )
            }
        }
        EInkEngineRegistry.install(
            globalSettings = port(), bookshelfEngine = port(), searchEngine = port(),
            tocEngine = port(), bookDetailEngine = port(), changeSourceEngine = port(),
            coverEngine = port(), readerEngine = port(), pageTurnEffectEngine = null,
            reviewEngine = review,
        )
        compose.setContent {
            CompositionLocalProvider(LocalEInkQuietFeedback provides true) {
                EInkTheme { EInkApp(onExitToFullMode = null) }
            }
        }
        for ((title, action) in listOf(
            "本章说" to "openReview('http://moyue.app/static/para_review.html?mode=chapter&book_id=b&item_id=c','墨阅','本章说')",
            "章节互动" to "showCmt('https://v7.qingtian618.com/get_review?book_id=b&amp;item_id=c&source=番茄','番茄','本章说' )",
        )) {
            compose.runOnIdle { ReaderEngineImpl.dispatchImageAction(action, "chapter.png") }
            compose.onNodeWithText(title).assertIsDisplayed()
            compose.onNodeWithText("段评").assertDoesNotExist()
            compose.onNodeWithText("内容来自本章说").assertIsDisplayed()
            if (title == "章节互动") {
                for (tab in listOf("作家说", "本书评论", "讨论圈", "本章说")) {
                    compose.onNodeWithText(tab).performClick()
                    compose.onNodeWithText("内容来自$tab").assertIsDisplayed()
                }
            }
            compose.onAllNodesWithText("返回")[0].performClick()
            compose.onNodeWithText("管理").assertIsDisplayed()
        }
    }

    @Test
    fun reviewDialogPagesAndRepliesUseRealControls() {
        val review = object : ReviewEngine {
            override val pendingOpen = MutableStateFlow<ReviewRequest?>(null)
            override fun consumePendingOpen() = Unit
            override fun recognize(url: String): ReviewRequest? = null
            override fun enqueue(request: ReviewRequest) = Unit
            override suspend fun loadReview(request: ReviewRequest, tabId: String?, cursor: String?) =
                ReviewLoadResult("段评", comments = listOf(ReviewCommentUiModel(
                    "one", "测试", replyCount = 1,
                    content = (1..66).joinToString("\n") { "示例段落 $it" },
                )))
            override suspend fun loadReplies(request: ReviewRequest, tabId: String?, commentId: String, cursor: String?) =
                ReviewReplyLoadResult(listOf(ReviewReplyUiModel("reply", "读者", content = "独立回复")))
        }
        EInkEngineRegistry.install(
            globalSettings = port(), bookshelfEngine = port(), searchEngine = port(),
            tocEngine = port(), bookDetailEngine = port(), changeSourceEngine = port(),
            coverEngine = port(), readerEngine = port(), pageTurnEffectEngine = null,
            reviewEngine = review,
        )
        compose.setContent {
            CompositionLocalProvider(LocalEInkQuietFeedback provides true) {
                EInkTheme { ReviewRoute(ReviewRequest("https://example.org/review"), {}) }
            }
        }
        compose.onNodeWithText("查看全文").assertIsDisplayed().performClick()
        compose.onNodeWithText("1 / ", substring = true).assertIsDisplayed()
        val arrows = compose.onAllNodesWithContentDescription("下一页")
        arrows[arrows.fetchSemanticsNodes().lastIndex].performClick()
        compose.onNodeWithText("2 / ", substring = true).assertIsDisplayed()
        snapshot("review-paged")
        compose.onNodeWithText("×").performClick()
        compose.onNodeWithText("回复 1").performClick()
        compose.onNodeWithText("独立回复").assertIsDisplayed()
        compose.onNodeWithText("收起回复").performClick()
        compose.onNodeWithText("独立回复").assertDoesNotExist()
    }

    @Test
    fun switchAllFourDestinationsAndReturnToShelf() {
        EInkEngineRegistry.install(
            globalSettings = port(), bookshelfEngine = port(), searchEngine = port(),
            tocEngine = port(), bookDetailEngine = port(), changeSourceEngine = port(),
            coverEngine = port(), readerEngine = port(), pageTurnEffectEngine = null,
            exploreEngine = port<ExploreEngine>(), rssEngine = port<RssEngine>(),
            bookSourceEngine = port<BookSourceEngine>(),
        )
        compose.setContent {
            CompositionLocalProvider(LocalEInkQuietFeedback provides true) {
                EInkTheme { EInkApp(onExitToFullMode = null) }
            }
        }
        compose.mainClock.advanceTimeBy(400)
        // Cover lettering can be painted on Canvas. Measure the clickable cells
        // after the asynchronous shelf emission, independently of title semantics.
        fun bookBounds() = compose.onAllNodes(hasClickAction(), useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }
            .filter { it.height > 200f && it.width in 200f..340f }
            .distinct().sortedWith(compareBy({ it.top }, { it.left }))
        compose.waitUntil(5_000) { bookBounds().size == 8 }
        val initial = bookBounds()
        compose.onNodeWithText("管理").performClick()
        compose.onNodeWithText("全选").assertIsDisplayed()
        org.junit.Assert.assertEquals(initial, bookBounds())
        compose.onAllNodesWithText("完成")[0].performClick()
        compose.onNodeWithText("管理").assertIsDisplayed()
        var tabCenters: List<Float>? = null
        for ((index, text) in listOf("书架", "发现", "订阅源", "我的", "书架").withIndex()) {
            val tab = compose.onNode(isSelectable() and hasText(text))
            tab.assertIsDisplayed().performClick()
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
            tab.assertIsSelected()
            val centers = listOf("书架", "发现", "订阅源", "我的").map {
                compose.onNode(isSelectable() and hasText(it)).fetchSemanticsNode().boundsInRoot.center.x
            }
            tabCenters?.let { org.junit.Assert.assertEquals(it, centers) }
            tabCenters = centers
            if (text == "我的") compose.onNodeWithText("字体设置").assertIsDisplayed()
            snapshot("home-$index")
        }
    }
}
