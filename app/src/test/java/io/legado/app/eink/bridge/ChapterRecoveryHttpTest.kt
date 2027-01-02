package io.legado.app.eink.bridge

import android.app.Application
import com.sun.net.httpserver.HttpServer
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.SearchBook
import io.legado.app.data.entities.rule.BookInfoRule
import io.legado.app.data.entities.rule.ContentRule
import io.legado.app.data.entities.rule.SearchRule
import io.legado.app.data.entities.rule.TocRule
import io.legado.app.domain.gateway.BookSearchGateway
import io.legado.app.domain.model.BookSearchScope
import io.legado.app.domain.model.MatchMode
import io.legado.app.domain.usecase.BookSearchControl
import io.legado.app.domain.usecase.BookSearchRequest
import io.legado.app.domain.usecase.SearchBooksUseCase
import io.legado.app.domain.usecase.SearchRunEvent
import io.legado.app.domain.gateway.DownloadCacheSettingsGateway
import io.legado.app.domain.gateway.OtherSettingsGateway
import io.legado.app.domain.gateway.ReadSettingsGateway
import io.legado.app.domain.model.settings.DownloadCacheSettings
import io.legado.app.domain.model.settings.OtherSettings
import io.legado.app.domain.model.settings.ReadSettings
import io.legado.app.help.book.BookHelp
import io.legado.app.model.webBook.ChapterParametersRejected
import io.legado.app.model.webBook.WebBook
import io.legado.app.support.InMemoryAppDatabaseFixture
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ChapterRecoveryHttpTest {
    private val requests = CopyOnWriteArrayList<String>()
    private lateinit var database: InMemoryAppDatabaseFixture
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base = "http://127.0.0.1:" + server.address.port
    private val book = Book(bookUrl = "$base/book", tocUrl = "$base/toc", origin = base, name = "Fixture")
    private val chapter = BookChapter(bookUrl = book.bookUrl, url = "$base/old", title = "One")
    private val source = BookSource(
        bookSourceUrl = base,
        ruleToc = TocRule(chapterList = "tag.a", chapterName = "text", chapterUrl = "href"),
        ruleContent = ContentRule(content = "tag.p@text"),
    )
    @Volatile private var freshBody = "Recovered text"

    @Before
    fun setup() {
        val context = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        stopKoin()
        val read = object : ReadSettingsGateway {
            override val settings = MutableStateFlow(ReadSettings(tocCountWords = false))
            override val currentSettings get() = settings.value
            override suspend fun update(transform: (ReadSettings) -> ReadSettings) {
                settings.value = transform(settings.value)
            }
        }
        val downloadCache = object : DownloadCacheSettingsGateway {
            override val settings = MutableStateFlow(DownloadCacheSettings())
            override val currentSettings get() = settings.value
            override suspend fun update(transform: (DownloadCacheSettings) -> DownloadCacheSettings) {
                settings.value = transform(settings.value)
            }
        }
        val other = object : OtherSettingsGateway {
            override val settings = MutableStateFlow(OtherSettings())
            override val currentSettings get() = settings.value
            override suspend fun update(transform: (OtherSettings) -> OtherSettings) {
                settings.value = transform(settings.value)
            }
        }
        startKoin {
            modules(module {
                single<ReadSettingsGateway> { read }
                single<DownloadCacheSettingsGateway> { downloadCache }
                single<OtherSettingsGateway> { other }
            })
        }
        database = InMemoryAppDatabaseFixture(context)
        server.createContext("/") { e ->
            requests.add(e.requestURI.path)
            val body = when (e.requestURI.path) {
                "/fast" -> "<a href='/book'>Fast</a>"
                "/slow" -> {
                    Thread.sleep(250)
                    "<a href='/other'>Slow</a>"
                }
                "/book" -> "<a href='/toc'>Contents</a>"
                "/toc" -> "<a href='/fresh'>One</a>"
                "/fresh" -> "<p>$freshBody</p>"
                else -> "<p>参数错误</p>"
            }.toByteArray()
            e.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            e.sendResponseHeaders(200, body.size.toLong())
            e.responseBody.use { it.write(body) }
        }
        server.start()
    }

    @After
    fun cleanup() {
        server.stop(0)
        BookHelp.clearCache(book)
        database.close()
        stopKoin()
    }

    @Test
    fun searchPrefersFastSourceAndStillDeliversBothResults() = runBlocking(Dispatchers.IO) {
        fun searchSource(path: String, ms: Long) = BookSource(
            bookSourceUrl = "$base/$path", bookSourceName = path, respondTime = ms,
            searchUrl = "$base/$path?q={{key}}",
            ruleSearch = SearchRule(bookList = "tag.a", name = "text", bookUrl = "href"),
        )
        val configured = listOf(searchSource("slow", 250), searchSource("fast", 5))
        database.database.bookSourceDao.insert(*configured.toTypedArray())
        suspend fun search(rows: List<BookSource>): Long {
            val gateway = object : BookSearchGateway {
                override suspend fun loadSearchSources(scope: BookSearchScope) = rows
                override suspend fun getBookSourceParts(scope: BookSearchScope) = error("unexpected lookup")
                override suspend fun getBookSource(sourceUrl: String) = error("unexpected lookup")
                override suspend fun saveSearchBooks(books: List<SearchBook>) {
                    database.database.searchBookDao.insert(books)
                }
            }
            val request = BookSearchRequest("test", 1, BookSearchScope(""), MatchMode.DEFAULT, 1)
            val received = mutableListOf<String>()
            var firstMs = -1L
            val start = System.nanoTime()
            SearchBooksUseCase(gateway).execute(request, BookSearchControl()).collect { event ->
                if (event is SearchRunEvent.Progress && event.upsertBooks.isNotEmpty()) {
                    if (received.isEmpty()) firstMs = (System.nanoTime() - start) / 1_000_000
                    received.addAll(event.upsertBooks.map { it.name })
                }
            }
            assertEquals(rows.map { it.bookSourceName }, received.map { it.lowercase() })
            return firstMs
        }
        val ordered = configured.inSearchOrder()
        search(ordered) // Warm the HTTP client and parser before comparing the two orders.
        requests.clear()
        val before = search(configured)
        val after = search(ordered)
        assertEquals(listOf("/slow", "/fast", "/fast", "/slow"), requests)
        println("loopback first result ms configured=$before ordered=$after")
    }

    @Test
    fun searchRecordRoundTripsThroughDetailTocAndContent() = runBlocking(Dispatchers.IO) {
        source.searchUrl = "$base/fast?q={{key}}"
        source.ruleSearch = SearchRule(bookList = "tag.a", name = "text", bookUrl = "href")
        source.ruleBookInfo = BookInfoRule(tocUrl = "tag.a@href")
        val db = database.database
        db.bookSourceDao.insert(source)
        val rows = WebBook.searchBookAwait(source, "Fast", 1)
        assertEquals("$base/book", rows.single().bookUrl)
        db.searchBookDao.insert(rows)
        val found = checkNotNull(db.searchBookDao.getSearchBook(rows.single().bookUrl)).toBook()
        try {
            assertEquals(base, found.origin)
            WebBook.getBookInfoAwait(source, found, canReName = false)
            assertEquals("$base/toc", found.tocUrl)
            val first = WebBook.getChapterListAwait(source, found, runPerJs = true).getOrThrow().single()
            val text = WebBook.getContentAwait(source, found, first)
            assertEquals(listOf("/fast", "/book", "/toc", "/fresh"), requests)
            assertTrue(text.contains(freshBody))
            assertEquals(text, BookHelp.getContent(found, first))
        } finally {
            BookHelp.clearCache(found)
        }
    }

    @Test
    fun staleRequestRefreshesTocAndCachesOnlyValidContent() = runBlocking(Dispatchers.IO) {
        val content = WebBook.getContentAwait(source, book, chapter, nextChapterUrl = "next")
        assertTrue(content.contains(freshBody))
        assertEquals(listOf("/old", "/toc", "/fresh"), requests)
        assertEquals(content, BookHelp.getContent(book, chapter))
        assertEquals("$base/old", chapter.url)
    }

    @Test
    fun refreshesDetailBeforeTocAndIgnoresOldErrorCache() = runBlocking(Dispatchers.IO) {
        book.tocUrl = "$base/stale-toc"
        source.ruleBookInfo = BookInfoRule(tocUrl = "tag.a@href")
        val old = BookHelp.getChapterContentFile(book, chapter)
        old.parentFile!!.mkdirs()
        old.writeText("参数错误")
        assertNull(BookHelp.getContent(book, chapter))
        val content = WebBook.getContentAwait(source, book, chapter)
        assertTrue(content.contains(freshBody))
        assertEquals(listOf("/old", "/book", "/toc", "/fresh"), requests)
        assertEquals(content, BookHelp.getContent(book, chapter))
        assertEquals("$base/stale-toc", book.tocUrl)
    }

    @Test
    fun backgroundRequestDoesNotFanOut() = runBlocking(Dispatchers.IO) {
        book.durChapterIndex = 1
        val failure = runCatching { WebBook.getContentAwait(source, book, chapter) }.exceptionOrNull()
        assertTrue(failure.toString(), failure is ChapterParametersRejected)
        assertEquals(listOf("/old"), requests)
        assertFalse(BookHelp.getChapterContentFile(book, chapter).exists())
    }

    @Test
    fun repeatedRejectionStopsWithoutWritingOrRetryingAgain() = runBlocking(Dispatchers.IO) {
        freshBody = "参数错误"
        val failure = runCatching { WebBook.getContentAwait(source, book, chapter) }.exceptionOrNull()
        assertTrue(failure.toString(), failure is ChapterParametersRejected)
        assertEquals(listOf("/old", "/toc", "/fresh"), requests)
        assertFalse(BookHelp.getChapterContentFile(book, chapter).exists())
    }
}
