package io.legado.app.eink.bridge

import androidx.core.net.toUri
import io.legado.app.constant.AppConst
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.domain.gateway.BookSourceCheckFailure
import io.legado.app.domain.gateway.BookSourceCheckGateway
import io.legado.app.domain.gateway.BookSourceCheckStatus
import io.legado.app.eink.contract.BookSourceCheckFailureCount
import io.legado.app.eink.contract.BookSourceCheckUiState
import io.legado.app.eink.contract.BookSourceEngine
import io.legado.app.eink.contract.BookSourceEntryUiModel
import io.legado.app.eink.contract.BookSourceImportResult
import io.legado.app.help.CacheManager
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.SourceHelp
import io.legado.app.service.BookSourceCheckService
import io.legado.app.ui.book.source.manage.BookSourceImportDocument
import io.legado.app.ui.book.source.manage.BookSourceImportFormatException
import io.legado.app.ui.book.source.manage.parseBookSourceImport
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isUri
import java.io.Reader
import java.io.StringReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import splitties.init.appCtx

/**
 * 书源管理端口实现。
 *
 * 读路径直连 `book_sources_part` 数据库视图的 Room flow（与完整模式
 * 书源管理列表同源），写操作复用 [BookSourceRepository] 的事务化路径
 * （置顶/置底的边界偏移与序号溢出全表重排语义同完整模式）；删除走
 * [io.legado.app.help.source.SourceHelp]（级联清理源变量缓存与选中源
 * 配置，不可恢复）。
 *
 * 登录状态按 [CacheManager] `userInfo_<key>` 的存在性判定（与
 * BaseSource.putLoginInfo 同键）：登录信息不是 Room 表、无失效通知，
 * 由模块在进入页面/ON_RESUME 时拉取快照合并。
 */
internal object BookSourceEngineImpl : BookSourceEngine, KoinComponent {

    private val bookSourceRepository: BookSourceRepository by inject()
    private val checkGateway: BookSourceCheckGateway by inject()

    override fun sourceEntries(): Flow<List<BookSourceEntryUiModel>> =
        appDb.bookSourceDao.flowAll().map { parts -> parts.map { it.toUiModel() } }

    private fun BookSourcePart.toUiModel(): BookSourceEntryUiModel = BookSourceEntryUiModel(
        url = bookSourceUrl,
        name = bookSourceName,
        group = bookSourceGroup,
        enabled = enabled,
        hasLoginUrl = ProductEngines.login != null && hasLoginUrl,
        customOrder = customOrder,
        weight = weight,
        lastUpdateTime = lastUpdateTime,
        respondTime = respondTime,
    )

    override suspend fun loginStates(): Map<String, Boolean> = withContext(Dispatchers.IO) {
        if (ProductEngines.login == null) return@withContext emptyMap()
        // 只查配置了登录地址的源（BookSourcePart 视图内联 hasLoginUrl 条件）
        appDb.bookSourceDao.allPart
            .filter { it.hasLoginUrl }
            .associate { it.bookSourceUrl to (CacheManager.get("userInfo_${it.bookSourceUrl}") != null) }
    }

    override suspend fun setEnabled(urls: List<String>, enabled: Boolean) =
        withContext(Dispatchers.IO) {
            // dao 批量启停为按 url 逐条 UPDATE 的事务包装，最小 Part 只需 url
            appDb.bookSourceDao.enable(enabled, urls.map { BookSourcePart(bookSourceUrl = it) })
        }

    override suspend fun setExploreEnabled(urls: List<String>, enabled: Boolean) =
        withContext(Dispatchers.IO) {
            appDb.bookSourceDao.enableExplore(
                enabled,
                urls.map { BookSourcePart(bookSourceUrl = it) },
            )
        }

    override suspend fun moveToEdge(urls: List<String>, toTop: Boolean) =
        withContext(Dispatchers.IO) {
            // 置顶/置底要按现有 customOrder 保持块内相对顺序，先取真实 Part
            val selected = urls.mapNotNull { appDb.bookSourceDao.getBookSourcePart(it) }
            if (selected.isNotEmpty()) {
                bookSourceRepository.moveToEdge(selected, toTop)
            }
        }

    override suspend fun deleteSources(urls: List<String>) = withContext(Dispatchers.IO) {
        bookSourceRepository.deleteSourceParts(urls.map { BookSourcePart(bookSourceUrl = it) })
    }

    override fun openSourceLogin(sourceKey: String): Boolean =
        ProductEngines.login?.invoke(sourceKey) ?: false

    override suspend fun importSources(input: String): BookSourceImportResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = input.trim()
                if (trimmed.isEmpty()) return@withContext BookSourceImportResult.Failed("内容为空")
                val sources = when {
                    trimmed.isAbsUrl() -> {
                        val text = fetchImportText(trimmed)
                        StringReader(text).use { parseImportSources(it) }
                    }
                    trimmed.isUri() -> {
                        trimmed.toUri().inputStream(appCtx).getOrThrow()
                            .bufferedReader().use { parseImportSources(it) }
                    }
                    else -> StringReader(trimmed).use { parseImportSources(it) }
                }
                val existingUrls = bookSourceRepository.getAll().map { it.bookSourceUrl }.toSet()
                val updated = sources.count { it.bookSourceUrl in existingUrls }
                val added = sources.size - updated
                SourceHelp.insertBookSource(*sources.toTypedArray())
                ContentProcessor.upReplaceRules()
                BookSourceImportResult.Success(sources.size, added, updated)
            }.getOrElse { error ->
                BookSourceImportResult.Failed(error.localizedMessage ?: "导入失败")
            }
        }

    private suspend fun parseImportSources(reader: Reader): List<BookSource> {
        val document = try {
            parseBookSourceImport(reader)
        } catch (e: BookSourceImportFormatException) {
            throw IllegalStateException("书源格式无效", e)
        }
        val sources = when (document) {
            is BookSourceImportDocument.Sources -> document.sources
            is BookSourceImportDocument.RemoteUrls -> document.urls.flatMap { readRemoteSources(it) }
        }
        require(sources.all { it.bookSourceUrl.isNotBlank() }) { "存在缺少 bookSourceUrl 的书源" }
        return sources
    }

    private suspend fun readRemoteSources(sourceUrl: String): List<BookSource> =
        StringReader(fetchImportText(sourceUrl)).use { parseImportSources(it) }

    private suspend fun fetchImportText(input: String): String =
        okHttpClient.newCallResponseBody {
            if (input.endsWith("#requestWithoutUA")) {
                url(input.substringBeforeLast("#requestWithoutUA"))
                header(AppConst.UA_NAME, "null")
            } else {
                url(input)
            }
        }.decompressed().byteStream().bufferedReader().use { it.readText() }

    override fun checkState(): Flow<BookSourceCheckUiState> =
        checkGateway.state.map { state ->
            val failures = state.results.values.filter { it.status == BookSourceCheckStatus.Failed }
            val summary = failures
                .groupingBy { it.failure ?: BookSourceCheckFailure.CheckFailed }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .map { (failure, count) -> BookSourceCheckFailureCount(failure.label(), count) }
            BookSourceCheckUiState(
                running = state.isRunning,
                total = state.total,
                completed = state.completed,
                currentSourceName = state.currentSourceName,
                succeeded = state.succeededCount,
                failed = state.failedCount,
                cancelled = state.cancelledCount,
                failureSummary = summary,
            )
        }

    override fun startCheck(urls: List<String>, keyword: String) {
        if (urls.isEmpty()) return
        BookSourceCheckService.start(appCtx, urls.toSet(), keyword.ifBlank { "我的" })
    }

    override fun stopCheck() {
        BookSourceCheckService.stop(appCtx)
    }

    private fun BookSourceCheckFailure.label(): String = when (this) {
        BookSourceCheckFailure.CheckFailed -> "检测失败"
        BookSourceCheckFailure.SourceMissing -> "书源缺失"
        BookSourceCheckFailure.SaveFailed -> "结果保存失败"
        BookSourceCheckFailure.Incomplete -> "未完成"
    }
}
