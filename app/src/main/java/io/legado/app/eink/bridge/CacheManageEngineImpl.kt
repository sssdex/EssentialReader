package io.legado.app.eink.bridge

import io.legado.app.data.appDb
import io.legado.app.data.repository.BookCacheCleanupRepository
import io.legado.app.data.repository.BookCacheManageRepository
import io.legado.app.eink.contract.BookCacheUiModel
import io.legado.app.eink.contract.CacheManageEngine
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isLocal
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 缓存管理端口实现。
 *
 * 统计：复用 [BookCacheManageRepository.chapterCacheInventory] 的缓存章节判定
 * （与完整模式缓存管理同口径），目录体积按 `BookHelp.cachePath/<bookFolder>`
 * 递归求和；清理：复用 [BookCacheCleanupRepository]（`BookHelp.clearCache`）。
 */
internal object CacheManageEngineImpl : CacheManageEngine, KoinComponent {

    private val manageRepository: BookCacheManageRepository by inject()
    private val cleanupRepository = BookCacheCleanupRepository(appDb.bookDao)

    override suspend fun loadBookCaches(): List<BookCacheUiModel> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<BookCacheUiModel>()
            for (book in appDb.bookDao.all) {
                if (book.isLocal) continue
                val model = runCatching {
                    val inventory = manageRepository.chapterCacheInventory(book)
                    val cached = inventory.cachedChapters().count()
                    val dir = File(BookHelp.cachePath, book.getFolderName())
                    BookCacheUiModel(
                        bookUrl = book.bookUrl,
                        name = book.name,
                        cachedChapters = cached,
                        totalChapters = inventory.chapters.size,
                        sizeBytes = directorySize(dir),
                    )
                }.getOrNull()
                if (model != null) result.add(model)
            }
            result.sortedWith(compareByDescending<BookCacheUiModel> { it.sizeBytes }.thenBy { it.name })
        }

    override suspend fun clearBookCache(bookUrl: String): Boolean =
        withContext(Dispatchers.IO) { cleanupRepository.clear(bookUrl) }

    override suspend fun clearAllCache(): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                cleanupRepository.clearAll()
                true
            }.getOrDefault(false)
        }

    private fun directorySize(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
