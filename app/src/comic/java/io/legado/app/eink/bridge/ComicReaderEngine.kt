package io.legado.app.eink.bridge

import androidx.lifecycle.lifecycleScope
import com.script.rhino.runScriptWithContext
import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.repository.BookRepository
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.eink.contract.ReaderEngine
import io.legado.app.eink.contract.ReaderEngine.ReaderInPageNoteResult
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isOnLineTxt
import io.legado.app.help.readaloud.cast.CastAssignmentStore
import io.legado.app.model.ParagraphBubbleSource
import io.legado.app.model.ReadBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setChapter
import io.legado.app.model.analyzeRule.AnalyzeRule.Companion.setCoroutineContext
import io.legado.app.ui.login.SourceLoginJsExtensions
import io.legado.app.ui.login.forcedFullscreenBrowserConfig
import io.legado.app.ui.widget.dialog.BottomWebViewDialog
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isTrue
import io.legado.app.utils.showDialogFragment
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext

/** 仅双模式宿主提供脚本弹窗、付费页和多角色注释。 */
internal object ComicReaderEngine : ReaderEngine by ReaderEngineImpl, KoinComponent {
    private val readSettingsRepository: ReadSettingsRepository by inject()
    private val bookRepository: BookRepository by inject()
    private val readAloudSettingsGateway: ReadAloudSettingsGateway by inject()

    /** 页内注释加载器（墨水屏书内链接取文；见 [ReaderInPageNoteLoader]）。 */
    private val inPageNoteLoader by lazy {
        ReaderInPageNoteLoader(bookRepository) { book, chapter ->
            // 与完整模式 ReadBookmarkNavigateDelegate 同一规则：定位坐标必须含实时正文里的多角色标记
            if (readAloudSettingsGateway.currentSettings.multiRoleCast) {
                CastAssignmentStore.labelsForChapter(book.bookUrl, chapter.index)
            } else {
                emptyMap()
            }
        }
    }

    // ---- 图片动作 ----

    /** 图片点击分派防抖（毫秒窗口，对齐全模式 ReadBookController 图点连击间隔）。 */
    private var lastImageActionAt = 0L

    /**
     * 图片点击动作分派（[ReaderEngine.dispatchImageAction] 实现）：复刻
     * 完整模式 `ReadBookController.clickImg` 的执行环境——书源 JS 上下文
     * 里求值图片选项的 `click` 脚本，注入 java（[SourceLoginJsExtensions]）/
     * book / chapter / result 绑定；脚本通常调 `java.showBrowser` 弹
     * [io.legado.app.ui.widget.dialog.BottomWebViewDialog]（段评 WebView
     * 评论页，弹窗高度遵循宿主段评弹窗设置）。
     *
     * 「点击图片方式」设置语义：禁用（3）不分派；仅在线书（2）对本地书
     * 不分派；其余按单次点击分派——图片查看器（1）与双击触发（4）在
     * E-Ink 无对应交互（模块无图片查看器、无图点双击手势），降级为单次
     * 点击分派脚本，弹层内容不因此变化。段评气泡弹窗高度沿用完整模式
     * 同键设置（[io.legado.app.domain.model.settings.ReadSettings.paragraphCommentHeightPercent]），
     * 不再强制全屏或覆盖书源弹窗配置。
     */
    override fun dispatchImageAction(action: String, source: String) {
        val now = System.currentTimeMillis()
        if (now - lastImageActionAt < 300L) return
        when (readSettingsRepository.currentSettings.clickImgWay) {
            "3" -> return
            "2" -> if (ReadBook.book?.isOnLineTxt != true) return
            else -> Unit
        }
        val activity = EInkBridge.hostActivity() ?: return
        lastImageActionAt = now
        activity.lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bookSource = ReadBook.bookSource ?: return@launch
                val heightPercent =
                    readSettingsRepository.currentSettings.paragraphCommentHeightPercent
                val java = SourceLoginJsExtensions(
                    activity, bookSource, BookType.text,
                    browserHeightPercent =
                        ParagraphBubbleSource.paragraphCommentHeightPercent(heightPercent, source),
                )
                val book = ReadBook.book ?: return@launch
                val chapter = appDb.bookChapterDao.getChapter(
                    book.bookUrl,
                    ReadBook.durChapterIndex
                ) ?: throw NoStackTraceException("no find chapter")
                runScriptWithContext {
                    bookSource.evalJS(action) {
                        put("java", java)
                        put("book", book)
                        put("chapter", chapter)
                        put("result", source)
                    }
                }
            } catch (e: Throwable) {
                AppLog.put("执行图片链接click键值出错\n${e.localizedMessage}", e, true)
            }
        }
    }

    // ---- 页内注释 ----

    /**
     * [ReaderEngine.loadInPageNote]：会话书在位才解析；契约要求不抛，异常
     * 按目标无法定位处理（取消照常重抛）。
     */
    override suspend fun loadInPageNote(link: String): ReaderInPageNoteResult {
        val book = ReadBook.book ?: return ReaderInPageNoteResult.NotFound
        return try {
            inPageNoteLoader.load(book, link, ReadBook.durChapterIndex)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.put("解析书内链接失败\n${e.localizedMessage}", e)
            ReaderInPageNoteResult.NotFound
        }
    }

    // ---- 章节付费 ----

    /**
     * 当前会话书源是否配置了章节付费动作（正文规则 payAction）。
     * 阅读菜单「购买本章」入口按本值渲染；本地书无书源恒 false。
     */
    override fun hasPayAction(): Boolean {
        val book = ReadBook.book ?: return false
        if (book.isLocal) return false
        val source = ReadBook.bookSource ?: return false
        return !source.getContentRule().payAction.isNullOrBlank()
    }

    /**
     * 执行当前章付费动作（[ReaderEngine.requestChapterPay] 实现）：语义
     * 复刻完整模式 ReadBookViewModel.confirmPayAction 与漫画侧
     * MangaReaderActionRepository.payCurrentChapter——书源 JS 上下文里
     * 求值 payAction（绑定 book/chapter）：
     *  - 返回 URL：经 [BottomWebViewDialog] 打开付费页（墨水屏章节付费页
     *    强制全屏呈现 + 翻页控制条；段评 showBrowser 不走该定制，弹窗高度
     *    沿用宿主段评设置），Cookie 随 sourceKey 绑定书源；
     *  - 返回 true：清当前章缓存 → 重拉目录替换入库 →
     *    [ReadBook.onChapterListUpdated] 刷新会话并自动重载当前章
     *    （内容更新经既有回调推送模块）。
     */
    override suspend fun requestChapterPay(): ReaderEngine.ReaderPayResult {
        val book = ReadBook.book
            ?: return ReaderEngine.ReaderPayResult.Failed(
                NoStackTraceException("无阅读会话")
            )
        if (book.isLocal) {
            return ReaderEngine.ReaderPayResult.Failed(
                NoStackTraceException("本地书籍无付费动作")
            )
        }
        val source = ReadBook.bookSource
            ?: return ReaderEngine.ReaderPayResult.Failed(
                NoStackTraceException("无书源")
            )
        val payAction = source.getContentRule().payAction
        if (payAction.isNullOrBlank()) {
            return ReaderEngine.ReaderPayResult.Failed(
                NoStackTraceException("no pay action")
            )
        }
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
            ?: return ReaderEngine.ReaderPayResult.Failed(
                NoStackTraceException("no find chapter")
            )
        return try {
            val callerContext = currentCoroutineContext()
            val result = runScriptWithContext {
                val analyzeRule = AnalyzeRule(book, source)
                analyzeRule.setCoroutineContext(callerContext)
                analyzeRule.setBaseUrl(chapter.url)
                analyzeRule.setChapter(chapter)
                analyzeRule.evalJS(payAction).toString()
            }
            when {
                result.isAbsUrl() -> {
                    // 付费页在宿主 Activity 上弹出（主线程事务）；弹层关闭即
                    // 返回 E-Ink 界面，用户完成购买后自行刷新本章见新内容
                    val activity = EInkBridge.hostActivity()
                        ?: return ReaderEngine.ReaderPayResult.Failed(
                            NoStackTraceException("宿主界面不在前台")
                        )
                    withContext(Dispatchers.Main) {
                        activity.showDialogFragment(
                            BottomWebViewDialog(
                                source.getKey(),
                                BookType.text,
                                result,
                                config = forcedFullscreenBrowserConfig(null),
                                noTransition = true,
                            )
                        )
                    }
                    ReaderEngine.ReaderPayResult.PayPageOpened
                }

                result.isTrue() -> {
                    // 购买成功：清当前章缓存，重拉目录替换入库，会话刷新
                    // （onChapterListUpdated 内部 loadContent(true) 重载当前章）
                    BookHelp.delContent(book, chapter)
                    val chapters = WebBook.getChapterListAwait(source, book, true).getOrThrow()
                    appDb.bookChapterDao.delByBook(book.bookUrl)
                    appDb.bookChapterDao.insert(*chapters.toTypedArray())
                    bookRepository.update(book)
                    ReadBook.onChapterListUpdated(book)
                    ReaderEngine.ReaderPayResult.ChapterRefreshed
                }

                else -> ReaderEngine.ReaderPayResult.Failed(
                    NoStackTraceException("pay action returned $result")
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.put("执行购买操作出错\n${e.localizedMessage}", e, true)
            ReaderEngine.ReaderPayResult.Failed(e)
        }
    }
}
