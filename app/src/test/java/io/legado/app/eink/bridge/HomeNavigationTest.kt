package io.legado.app.eink.bridge

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
    fun switchAllFourDestinationsAndReturnToShelf() {
        EInkEngineRegistry.install(
            globalSettings = port(), bookshelfEngine = port(), searchEngine = port(),
            tocEngine = port(), bookDetailEngine = port(), changeSourceEngine = port(),
            coverEngine = port(), readerEngine = port(), pageTurnEffectEngine = null,
            exploreEngine = port<ExploreEngine>(), rssEngine = port<RssEngine>(),
            bookSourceEngine = port<BookSourceEngine>(),
        )
        compose.setContent { EInkTheme { EInkApp(onExitToFullMode = null) } }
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
