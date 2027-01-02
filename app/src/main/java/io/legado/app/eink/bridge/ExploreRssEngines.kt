package io.legado.app.eink.bridge

import androidx.core.text.HtmlCompat
import io.legado.app.data.appDb
import io.legado.app.data.entities.RssArticle
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.data.repository.RssRepository
import io.legado.app.eink.contract.ExploreBookUiModel
import io.legado.app.eink.contract.ExploreEngine
import io.legado.app.eink.contract.ExploreKindUiModel
import io.legado.app.eink.contract.ExploreSourceUiModel
import io.legado.app.eink.contract.RssArticleUiModel
import io.legado.app.eink.contract.RssArticlesPage
import io.legado.app.eink.contract.RssEngine
import io.legado.app.eink.contract.RssSortUiModel
import io.legado.app.eink.contract.RssSourceUiModel
import io.legado.app.help.source.exploreKinds
import io.legado.app.help.source.sortUrls
import io.legado.app.model.rss.Rss
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import splitties.init.appCtx

/** 发现页端口实现：复用完整模式 BookSource exploreKinds + WebBook.exploreBookAwait。 */
internal object ExploreEngineImpl : ExploreEngine, KoinComponent {

    private val bookSourceRepository: BookSourceRepository by inject()

    private const val KEY_SELECTED_SOURCE = "selected_source_url"

    private val prefs by lazy {
        appCtx.getSharedPreferences("eink_explore", android.content.Context.MODE_PRIVATE)
    }

    override val selectedSourceUrl: String?
        get() = prefs.getString(KEY_SELECTED_SOURCE, null)

    override fun selectSource(url: String) {
        prefs.edit().putString(KEY_SELECTED_SOURCE, url).apply()
    }

    override fun sources(): Flow<List<ExploreSourceUiModel>> =
        bookSourceRepository.flowExploreSources().map { list ->
            list.filter { !it.exploreUrl.isNullOrBlank() }.map {
                ExploreSourceUiModel(url = it.bookSourceUrl, name = it.bookSourceName, group = it.bookSourceGroup)
            }
        }

    override suspend fun kinds(sourceUrl: String): List<ExploreKindUiModel> =
        withContext(Dispatchers.IO) {
            val source = bookSourceRepository.getBookSource(sourceUrl) ?: return@withContext emptyList()
            source.exploreKinds()
                .filter { !it.url.isNullOrBlank() }
                .map { ExploreKindUiModel(title = it.title, url = it.url.orEmpty()) }
        }

    override suspend fun explore(
        sourceUrl: String,
        kindUrl: String,
        page: Int,
    ): List<ExploreBookUiModel> = withContext(Dispatchers.IO) {
        val source = bookSourceRepository.getBookSource(sourceUrl)
            ?: error("未找到书源")
        // The detail route only carries the URL. Persist the full source record first,
        // including tocUrl and rule variables that cannot be reconstructed from the label.
        val books = WebBook.exploreBookAwait(source, kindUrl, page).filter { it.bookUrl.isNotBlank() }
        if (books.isNotEmpty()) appDb.searchBookDao.insert(books)
        books.map { book ->
            ExploreBookUiModel(
                bookUrl = book.bookUrl,
                name = book.name,
                author = book.author,
                kind = book.kind,
                intro = book.intro,
                coverUrl = book.coverUrl,
                origin = book.origin,
                originName = book.originName,
            )
        }
    }
}

/** 订阅源端口实现：复用完整模式 RssRepository + Rss 解析链路。 */
internal object RssEngineImpl : RssEngine, KoinComponent {

    private val rssRepository: RssRepository by inject()

    override fun sources(): Flow<List<RssSourceUiModel>> =
        rssRepository.getEnabledSources().map { list ->
            list.map { RssSourceUiModel(url = it.sourceUrl, name = it.sourceName, group = it.sourceGroup) }
        }

    override suspend fun sorts(sourceUrl: String): List<RssSortUiModel> =
        withContext(Dispatchers.IO) {
            val source = rssRepository.getByKey(sourceUrl) ?: return@withContext emptyList()
            source.sortUrls().map { (title, url) -> RssSortUiModel(title = title, url = url) }
        }

    override suspend fun articles(
        sourceUrl: String,
        sortTitle: String,
        sortUrl: String,
        page: Int,
    ): RssArticlesPage = withContext(Dispatchers.IO) {
        val source = rssRepository.getByKey(sourceUrl) ?: error("未找到订阅源")
        val (articles, _) = Rss.getArticlesAwait(sortTitle, sortUrl, source, page)
        RssArticlesPage(
            articles = articles.map { article ->
                RssArticleUiModel(
                    origin = article.origin.ifBlank { source.sourceUrl },
                    sort = article.sort.ifBlank { sortTitle },
                    title = article.title,
                    link = article.link,
                    pubDate = article.pubDate,
                    description = article.description,
                    image = article.image,
                )
            },
            hasMore = articles.isNotEmpty(),
        )
    }

    override suspend fun articleContent(sourceUrl: String, article: RssArticleUiModel): String =
        withContext(Dispatchers.IO) {
            val source = rssRepository.getByKey(sourceUrl) ?: error("未找到订阅源")
            val entity = RssArticle(
                origin = article.origin,
                sort = article.sort,
                title = article.title,
                link = article.link,
                pubDate = article.pubDate,
                description = article.description,
                image = article.image,
            )
            val raw = Rss.getContentAwait(entity, source.ruleContent.orEmpty(), source)
            val plain = HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_LEGACY).toString()
            plain.replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
        }
}
