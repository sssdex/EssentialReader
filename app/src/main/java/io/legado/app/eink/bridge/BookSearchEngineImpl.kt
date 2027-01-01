package io.legado.app.eink.bridge

import io.legado.app.data.appDb
import io.legado.app.data.repository.SearchContentRepository
import io.legado.app.eink.contract.BookSearchEngine
import io.legado.app.eink.contract.BookSearchResultUiModel
import io.legado.app.ui.book.searchContent.SearchResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 正文搜索端口实现：直接复用完整模式 [SearchContentRepository] 的逐章
 * 渐进搜索（净化规则/简繁/正则超时保护与阅读页语义坐标一致），只做模型
 * 投影；搜索历史交宿主仓储记录（失败静默，不阻断搜索）。
 */
internal object BookSearchEngineImpl : BookSearchEngine, KoinComponent {

    private val repository: SearchContentRepository by inject()

    override fun search(
        bookUrl: String,
        query: String,
        regex: Boolean,
    ): Flow<List<BookSearchResultUiModel>> = flow {
        val q = query.trim()
        if (q.isEmpty()) {
            emit(emptyList())
            return@flow
        }
        val book = appDb.bookDao.getBook(bookUrl)
        if (book == null) {
            emit(emptyList())
            return@flow
        }
        repository.beginSearch(book, q, replaceEnabled = true, regexReplace = regex)
        repository.search(book, q, replaceEnabled = true, regexReplace = regex).collect { results ->
            emit(results.map { it.toUiModel() })
        }
    }

    override suspend fun saveHistory(bookUrl: String, query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val book = appDb.bookDao.getBook(bookUrl) ?: return
        runCatching { repository.saveHistory(book, q) }
    }

    private fun SearchResult.toUiModel() = BookSearchResultUiModel(
        chapterIndex = chapterIndex,
        chapterTitle = chapterTitle,
        resultText = resultText,
        queryIndexInResult = queryIndexInResult,
        matchLength = matchLength,
        queryIndexInChapter = queryIndexInChapter,
        resultCountWithinChapter = resultCountWithinChapter,
        progressPercent = progressPercent,
    )
}
