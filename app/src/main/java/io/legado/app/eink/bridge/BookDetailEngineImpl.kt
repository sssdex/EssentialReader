package io.legado.app.eink.bridge

import io.legado.app.constant.AppLog
import io.legado.app.constant.BookType
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.SearchBook
import io.legado.app.eink.contract.BookCoverKind
import io.legado.app.eink.contract.BookCoverOptionUiModel
import io.legado.app.eink.contract.BookDetailEngine
import io.legado.app.eink.contract.BookDetailPrefetchResult
import io.legado.app.eink.contract.BookDetailResolved
import io.legado.app.eink.contract.BookDetailUiModel
import io.legado.app.eink.contract.BookHandle
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.addType
import io.legado.app.help.book.getDisplayTagList
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isNotShelf
import io.legado.app.help.book.removeType
import io.legado.app.help.coil.DefaultCoverPath
import io.legado.app.model.webBook.WebBook
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Book 实体句柄（模块侧只持有/回传，不解读）。 */
internal class BookHandleImpl(val book: Book) : BookHandle

/**
 * 详情页展示封面：与完整模式 [Book.getDisplayCover] 同源，但把
 * 「默认封面」哨兵值 [DefaultCoverPath] 折成 null——E-Ink 模块把 null
 * 渲染成文字占位封面，而不是把哨兵字符串当图片地址去抓。
 */
internal fun displayCoverUrlForEink(book: Book): String? =
    book.getDisplayCover()?.takeIf { it.isNotBlank() && it != DefaultCoverPath }

/**
 * 详情简介清洗：原版简介可能带 `<usehtml>` / `<md>` / `<useweb>` 包装
 * 或 HTML 标签；E-Ink 详情页以纯文本展示，这里统一剥包装并去标签。
 */
internal fun cleanIntroForEink(intro: String?): String? {
    val raw = intro?.trim().orEmpty()
    if (raw.isEmpty()) return null
    val body = when {
        raw.startsWith("<usehtml>", ignoreCase = true) -> raw.substring(9).substringBeforeLast("<")
        raw.startsWith("<useweb>", ignoreCase = true) -> raw.substring(8).substringBeforeLast("<")
        raw.startsWith("<md>", ignoreCase = true) -> raw.substring(4).substringBeforeLast("<")
        else -> raw
    }
    return io.legado.app.utils.HtmlFormatter.formatDisplayText(body)
        .replace(Regex("[\\s\\u3000]+"), " ")
        .trim()
        .takeIf { it.isNotEmpty() }
}

/**
 * 详情页书籍解析查找链（bookUrl 主键优先，规格见契约 findBook KDoc）。
 * 同名同作者多条书籍记录（不同书源同书、换源残留——合法状态）下，
 * name+author 单行查询固定命中 DAO 首行、与用户点选的书架条目无关，
 * 故 bookUrl 非空时必须先精确解析；name+author 仅兜底「无 url 身份」
 * 的纯导航参数场景。四个查找步骤惰性求值：前一步命中即短路。
 */
internal fun findBookCandidate(
    bookUrl: String,
    byUrl: () -> Book?,
    byUrlSearch: () -> Book?,
    byNameAuthor: () -> Book?,
    bySearchNameAuthor: () -> Book?,
): Book? {
    if (bookUrl.isNotBlank()) {
        byUrl()?.let { return it }
        byUrlSearch()?.let { return it }
    }
    return byNameAuthor() ?: bySearchNameAuthor()
}

/**
 * 详情页展示书源名解析（优先级锚定）：
 * 1. 书籍记录自带的 [Book.originName]（换源/入库时随源写入）；
 * 2. 书源表按 origin 现查的 bookSourceName（旧记录未回填 originName 的兜底）；
 * 3. origin 原值（书源 URL，仅最后手段）——本地书（loc_book）不展示，
 *    返回 null，模块侧跳过该行。
 */
internal fun resolveDisplaySource(
    originName: String,
    origin: String,
    lookedUpSourceName: String?,
): String? = when {
    originName.isNotBlank() -> originName
    !lookedUpSourceName.isNullOrBlank() -> lookedUpSourceName
    // 本地书 origin 可能带路径后缀（loc_book/...），按前缀判别（同
    // BookDao 本地/网络源的判别口径），网络源 URL 不受影响
    origin.isNotBlank() && !origin.startsWith(BookType.localTag) -> origin
    else -> null
}

/**
 * 书籍详情端口实现：查找链转发 + 目录预取管线 + 详情页操作
 * （刷新详情 / 切换封面与在线封面候选）。
 *
 * 本上游差异：getDisplayIntro 返回可空（UiModel.intro 为 String?（0.8.0 更名））；
 * getChapterListAwait 返回 Result（getOrThrow 解包）。
 */
internal object BookDetailEngineImpl : BookDetailEngine {

    /** 在线封面候选搜索的书源上限（按书源顺序取启用源）。 */
    private const val COVER_SEARCH_SOURCE_LIMIT = 32

    /** 单书源封面候选搜索超时。 */
    private const val COVER_SEARCH_TIMEOUT_MS = 8_000L

    private fun Book.toUiModel() = BookDetailUiModel(
        bookUrl = bookUrl,
        name = name,
        displayAuthor = getRealAuthor(),
        coverUrl = displayCoverUrlForEink(this),
        intro = cleanIntroForEink(getDisplayIntro()),
        displaySource = resolveDisplaySource(
            originName = originName,
            origin = origin,
            // originName 已有时不查库：预取管线每次回包都会重映射
            lookedUpSourceName = if (originName.isBlank()) {
                appDb.bookSourceDao.getBookSource(origin)?.bookSourceName
            } else {
                null
            },
        ),
        latestChapterTitle = latestChapterTitle,
        currentChapterTitle = durChapterTitle,
        origin = origin,
        wordCount = wordCount?.takeIf { it.isNotBlank() },
        kindLabels = runCatching { getDisplayTagList() }.getOrDefault(emptyList()),
        groupNames = runCatching { appDb.bookGroupDao.getGroupNames(group) }.getOrDefault(emptyList()),
        totalChapterNum = totalChapterNum,
        durChapterIndex = durChapterIndex,
        durChapterPos = durChapterPos,
        coverIsCustom = !customCoverUrl.isNullOrBlank(),
    )

    override suspend fun findBook(
        name: String,
        author: String,
        bookUrl: String,
    ): BookDetailResolved? {
        val book = findBookCandidate(
            bookUrl = bookUrl,
            byUrl = { appDb.bookDao.getBook(bookUrl) },
            byUrlSearch = { appDb.searchBookDao.getSearchBook(bookUrl)?.toBook() },
            byNameAuthor = { appDb.bookDao.getBook(name, author) },
            bySearchNameAuthor = {
                appDb.searchBookDao.getFirstByNameAuthor(name, author)?.toBook()
            },
        ) ?: return null
        return BookDetailResolved(
            handle = BookHandleImpl(book),
            model = book.toUiModel(),
        )
    }

    override suspend fun loadBookDetail(bookUrl: String): BookDetailUiModel? =
        appDb.bookDao.getBook(bookUrl)?.toUiModel()

    override suspend fun isBookInBookshelf(bookUrl: String): Boolean =
        appDb.bookDao.getBook(bookUrl)?.let { !it.isNotShelf } ?: false

    override suspend fun prefetchChapters(
        handle: BookHandle,
        inShelf: Boolean
    ): BookDetailPrefetchResult {
        val book = (handle as BookHandleImpl).book
        if (book.isLocal) return BookDetailPrefetchResult.Skipped
        if (appDb.bookChapterDao.getChapterList(book.bookUrl).isNotEmpty()) {
            return BookDetailPrefetchResult.Skipped
        }
        val source = appDb.bookSourceDao.getBookSource(book.origin)
            ?: return BookDetailPrefetchResult.Skipped
        val oldBook = book.copy()
        val chapters = try {
            if (book.tocUrl.isEmpty()) {
                WebBook.getBookInfoAwait(source, book, canReName = true)
            }
            WebBook.getChapterListAwait(source, book, runPerJs = inShelf).getOrThrow()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.put("详情页预取目录出错《${book.name}》\n${e.localizedMessage}", e)
            return BookDetailPrefetchResult.Skipped
        }
        if (inShelf) {
            if (oldBook.bookUrl == book.bookUrl) {
                appDb.bookDao.update(book)
            } else {
                // 目录地址重定向，替换书架记录并迁移缓存目录
                appDb.bookDao.replace(oldBook, book)
                BookHelp.updateCacheFolder(oldBook, book)
                appDb.bookChapterDao.delByBook(oldBook.bookUrl)
            }
        } else {
            book.addType(BookType.notShelf)
            book.save()
        }
        appDb.bookChapterDao.insert(*chapters.toTypedArray())
        return BookDetailPrefetchResult.Updated(BookHandleImpl(book), book.toUiModel())
    }

    override suspend fun addToBookshelf(handle: BookHandle): Boolean {
        val book = (handle as BookHandleImpl).book
        return try {
            book.removeType(BookType.notShelf)
            if (book.order == 0) {
                book.order = appDb.bookDao.minOrder - 1
            }
            // 同名进度合并取 DAO 首行：同名同作者多条记录（合法状态）下
            // 「与哪本合并」无既有消解规则，对齐 View 版 saveBook 同款语义
            appDb.bookDao.getBook(book.name, book.author)?.let {
                book.durChapterIndex = it.durChapterIndex
                book.durChapterPos = it.durChapterPos
                book.durChapterTitle = it.durChapterTitle
            }
            book.save()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun removeFromBookshelf(handle: BookHandle): Boolean {
        val book = (handle as BookHandleImpl).book
        return try {
            book.addType(BookType.notShelf)
            book.save()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    override suspend fun refreshDetail(
        handle: BookHandle,
        inShelf: Boolean,
    ): BookDetailPrefetchResult? {
        val book = (handle as BookHandleImpl).book
        if (book.isLocal) return null
        val source = appDb.bookSourceDao.getBookSource(book.origin) ?: return null
        return try {
            // 清掉缓存的详情页 HTML，强制走一次网络重新解析（与完整模式刷新详情同口径）
            book.infoHtml = null
            if (book.originName.isBlank()) book.originName = source.bookSourceName
            WebBook.getBookInfoAwait(source, book, canReName = false)
            val persisted = appDb.bookDao.getBook(book.bookUrl)
            if (persisted != null) {
                appDb.bookDao.update(book)
            } else if (!inShelf) {
                book.addType(BookType.notShelf)
                book.save()
            } else {
                book.save()
            }
            BookDetailPrefetchResult.Updated(BookHandleImpl(book), book.toUiModel())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.put("刷新书籍详情出错《${book.name}》\n${e.localizedMessage}", e)
            null
        }
    }

    override suspend fun applyCover(
        handle: BookHandle,
        option: BookCoverOptionUiModel,
    ): BookDetailPrefetchResult? {
        val book = (handle as BookHandleImpl).book
        val newCustomCover = when (option.kind) {
            BookCoverKind.DEFAULT -> DefaultCoverPath
            BookCoverKind.SOURCE -> null
            BookCoverKind.ONLINE -> option.coverUrl?.takeIf { it.isNotBlank() } ?: return null
        }
        return try {
            book.customCoverUrl = newCustomCover
            appDb.bookDao.getBook(book.bookUrl)?.let { persisted ->
                persisted.customCoverUrl = newCustomCover
                appDb.bookDao.update(persisted)
            }
            BookDetailPrefetchResult.Updated(BookHandleImpl(book), book.toUiModel())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AppLog.put("切换书籍封面出错《${book.name}》\n${e.localizedMessage}", e)
            null
        }
    }

    override suspend fun coverCandidates(
        handle: BookHandle,
        searchOnline: Boolean,
    ): List<BookCoverOptionUiModel> = withContext(Dispatchers.IO) {
        val book = (handle as BookHandleImpl).book
        val cleanAuthor = book.getRealAuthor()
        val cached = mutableListOf<SearchBook>()
        runCatching { appDb.searchBookDao.getEnableHasCover(book.name, cleanAuthor) }
            .getOrNull()
            ?.let { cached.addAll(it) }
        // The current cover and duplicate URLs are not alternatives. Honor an explicit online search.
        if (searchOnline) {
            val found = searchCoverOnline(book, cleanAuthor)
            if (found.isNotEmpty()) {
                runCatching { appDb.searchBookDao.insert(found) }
                cached.addAll(found)
            }
        }
        val currentCover = book.coverUrl?.takeIf { it.isNotBlank() }
        val options = mutableListOf<BookCoverOptionUiModel>()
        options.add(
            BookCoverOptionUiModel(
                key = "default",
                label = "默认封面",
                coverUrl = null,
                kind = BookCoverKind.DEFAULT,
            )
        )
        currentCover?.let {
            options.add(
                BookCoverOptionUiModel(
                    key = "source",
                    label = "书源封面",
                    coverUrl = it,
                    kind = BookCoverKind.SOURCE,
                )
            )
        }
        val online = cached
            .mapNotNull { searchBook ->
                val coverUrl = searchBook.coverUrl?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                BookCoverOptionUiModel(
                    key = "online:${searchBook.origin}:${searchBook.bookUrl}",
                    label = searchBook.originName.ifBlank { searchBook.origin },
                    coverUrl = coverUrl,
                    kind = BookCoverKind.ONLINE,
                )
            }
            .filter { it.coverUrl != currentCover }
            .distinctBy { it.coverUrl }
        options.addAll(online)
        options
    }

    private suspend fun searchCoverOnline(book: Book, cleanAuthor: String): List<SearchBook> =
        coroutineScope {
            val sources = appDb.bookSourceDao.allEnabled.inSearchOrder()
                .take(COVER_SEARCH_SOURCE_LIMIT)
            val found = linkedMapOf<String, SearchBook>()
            // A slow source cannot discard other sources' completed results. Stop scheduling
            // after four distinct alternatives or the overall timeout.
            withTimeoutOrNull(COVER_SEARCH_TIMEOUT_MS) {
                for (batch in sources.chunked(6)) {
                    batch.map { source ->
                        async(Dispatchers.IO) {
                            coverSourceResult(3_500L) {
                                WebBook.searchBookAwait(
                                    source,
                                    book.name,
                                    filter = { name, author, _ ->
                                        matchesCoverBook(book.name, cleanAuthor, name, author)
                                    },
                                ).onEach { it.releaseHtmlData() }
                            }.let { results ->
                                // Publish each source before the overall timeout can cancel its batch.
                                synchronized(found) {
                                    for (candidate in results) {
                                        val url = candidate.coverUrl?.trim().orEmpty()
                                        if (url.isNotEmpty() && url != book.coverUrl && url != book.customCoverUrl) {
                                            found.putIfAbsent(url, candidate)
                                        }
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                    if (found.size >= 4) break
                }
            }
            found.values.toList()
        }
}

internal fun matchesCoverBook(title: String, author: String, name: String, by: String): Boolean {
    fun normalize(value: String) = value.filterNot { it.isWhitespace() || it in "《》" }
    return normalize(title).equals(normalize(name), ignoreCase = true) &&
        (author.isBlank() || normalize(by).contains(normalize(author), ignoreCase = true))
}

internal suspend fun coverSourceResult(
    timeout: Long,
    fetch: suspend () -> List<SearchBook>,
): List<SearchBook> = try {
    withTimeoutOrNull(timeout) { fetch() }.orEmpty()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    emptyList()
}
