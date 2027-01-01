package io.legado.app.eink.bridge

import android.text.TextUtils
import androidx.core.net.toUri
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppPattern
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.data.repository.BookSourceRepository
import io.legado.app.data.repository.UploadRepository
import io.legado.app.domain.gateway.BookSourceCheckFailure
import io.legado.app.domain.gateway.BookSourceCheckGateway
import io.legado.app.domain.gateway.BookSourceCheckStatus
import io.legado.app.eink.contract.BookSourceCheckFailureCount
import io.legado.app.eink.contract.BookSourceCheckUiState
import io.legado.app.eink.contract.BookSourceDebugEventKind
import io.legado.app.eink.contract.BookSourceDebugEventUi
import io.legado.app.eink.contract.BookSourceDebugPreset
import io.legado.app.eink.contract.BookSourceDebugTarget
import io.legado.app.eink.contract.BookSourceEditField
import io.legado.app.eink.contract.BookSourceEditSaveResult
import io.legado.app.eink.contract.BookSourceEditSnapshot
import io.legado.app.eink.contract.BookSourceEditTab
import io.legado.app.eink.contract.BookSourceEngine
import io.legado.app.eink.contract.BookSourceEntryUiModel
import io.legado.app.eink.contract.BookSourceImportResult
import io.legado.app.eink.contract.BookSourceUploadResult
import io.legado.app.help.CacheManager
import io.legado.app.help.ConcurrentRateLimiter.Companion.concurrentRecordMap
import io.legado.app.help.config.SourceConfig
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.source.SourceHelp
import io.legado.app.help.source.clearExploreKindsCache
import io.legado.app.help.source.exploreKinds
import io.legado.app.model.Debug
import io.legado.app.model.SharedJsScope
import io.legado.app.service.BookSourceCheckService
import io.legado.app.ui.book.source.manage.BookSourceImportDocument
import io.legado.app.ui.book.source.manage.BookSourceImportFormatException
import io.legado.app.ui.book.source.manage.parseBookSourceImport
import io.legado.app.utils.GSON
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isUri
import io.legado.app.utils.splitNotBlank
import java.io.Reader
import java.io.StringReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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
    private val uploadRepository: UploadRepository by inject()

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


    // ---- 分组增删改 ----

    override suspend fun addToGroup(urls: List<String>, group: String) =
        withContext(Dispatchers.IO) {
            val name = group.trim()
            if (name.isEmpty() || urls.isEmpty()) return@withContext
            val targets = urls.toSet()
            val changed = appDb.bookSourceDao.allPart
                .filter { it.bookSourceUrl in targets }
                .map { part -> part.copy().apply { addGroup(name) } }
            if (changed.isNotEmpty()) {
                bookSourceRepository.updateGroups(changed)
            }
        }

    override suspend fun removeFromGroup(urls: List<String>, group: String) =
        withContext(Dispatchers.IO) {
            val name = group.trim()
            if (name.isEmpty() || urls.isEmpty()) return@withContext
            val targets = urls.toSet()
            val changed = appDb.bookSourceDao.allPart
                .filter { it.bookSourceUrl in targets }
                .map { part -> part.copy().apply { removeGroup(name) } }
            if (changed.isNotEmpty()) {
                bookSourceRepository.updateGroups(changed)
            }
        }

    override suspend fun renameGroup(oldName: String, newName: String) =
        withContext(Dispatchers.IO) {
            val old = oldName.trim()
            val new = newName.trim()
            if (old.isEmpty() || old == new) return@withContext
            val sources = bookSourceRepository.getByGroup(old)
            if (sources.isEmpty()) return@withContext
            sources.forEach { source ->
                source.bookSourceGroup?.splitNotBlank(",")?.toHashSet()
                    ?.apply {
                        remove(old)
                        if (new.isNotEmpty()) add(new)
                    }
                    ?.let { source.bookSourceGroup = TextUtils.join(",", it) }
            }
            bookSourceRepository.updateSources(*sources.toTypedArray())
        }

    override suspend fun deleteGroups(groups: List<String>) =
        withContext(Dispatchers.IO) {
            val toRemove = groups.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            if (toRemove.isEmpty()) return@withContext
            val allSources = mutableMapOf<String, BookSource>()
            toRemove.forEach { group ->
                bookSourceRepository.getByGroup(group).forEach { source ->
                    val current = allSources.getOrPut(source.bookSourceUrl) { source }
                    current.bookSourceGroup?.splitNotBlank(",")?.toHashSet()?.let { set ->
                        set.removeAll(toRemove)
                        current.bookSourceGroup = TextUtils.join(",", set)
                    }
                }
            }
            if (allSources.isNotEmpty()) {
                bookSourceRepository.updateSources(*allSources.values.toTypedArray())
            }
        }

    // ---- 导出 / 上传 ----

    override suspend fun exportSources(urls: List<String>): String =
        withContext(Dispatchers.IO) {
            val selected = selectSources(urls)
            GSON.toJson(selected)
        }

    override suspend fun uploadSources(urls: List<String>): BookSourceUploadResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val selected = selectSources(urls)
                uploadRepository.upload(
                    fileName = "bookSource.json",
                    file = GSON.toJson(selected),
                    contentType = "application/json",
                )
            }.fold(
                onSuccess = { BookSourceUploadResult.Success(it) },
                onFailure = { BookSourceUploadResult.Failed(it.localizedMessage ?: "上传失败") },
            )
        }

    private suspend fun selectSources(urls: List<String>): List<BookSource> {
        val ids = urls.toSet()
        val all = bookSourceRepository.getAll()
        return if (ids.isEmpty()) all else all.filter { it.bookSourceUrl in ids }
    }

    // ---- 编辑 ----

    override suspend fun loadSourceForEdit(sourceUrl: String?): BookSourceEditSnapshot =
        withContext(Dispatchers.IO) {
            val source = sourceUrl?.let { bookSourceRepository.getBookSource(it) } ?: BookSource()
            val json = JsonParser.parseString(GSON.toJson(source)).asJsonObject
            val fields = EDIT_FIELD_SPECS.map { spec ->
                BookSourceEditField(
                    tab = spec.tab,
                    path = spec.path,
                    label = spec.labelRes?.let { appCtx.getString(it) } ?: spec.label.orEmpty(),
                    value = json.stringAt(spec.path),
                )
            }
            BookSourceEditSnapshot(
                originalUrl = sourceUrl,
                fields = fields,
                enabled = source.enabled,
                enabledExplore = source.enabledExplore,
                enabledCookieJar = source.enabledCookieJar == true,
                eventListener = source.eventListener,
                customButton = source.customButton,
                bookSourceType = source.bookSourceType,
            )
        }

    override suspend fun saveSourceEdit(snapshot: BookSourceEditSnapshot): BookSourceEditSaveResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val old = snapshot.originalUrl?.let { bookSourceRepository.getBookSource(it) }
                val draft = JsonParser.parseString(GSON.toJson(old ?: BookSource())).asJsonObject
                val allowed = EDIT_FIELD_SPECS.map { it.path }.toSet()
                snapshot.fields.forEach { field ->
                    if (field.path in allowed) {
                        draft.setPath(field.path, field.value)
                    }
                }
                val source = GSON.fromJson(draft, BookSource::class.java).apply {
                    enabled = snapshot.enabled
                    enabledExplore = snapshot.enabledExplore
                    enabledCookieJar = snapshot.enabledCookieJar
                    eventListener = snapshot.eventListener
                    customButton = snapshot.customButton
                    bookSourceType = snapshot.bookSourceType
                }
                if (source.bookSourceUrl.isBlank() || source.bookSourceName.isBlank()) {
                    return@runCatching BookSourceEditSaveResult.Failed("书名和地址不能为空")
                }
                val baseline = old ?: BookSource()
                if (!source.equal(baseline)) {
                    source.lastUpdateTime = System.currentTimeMillis()
                    if (baseline.exploreUrl != source.exploreUrl) baseline.clearExploreKindsCache()
                    if (baseline.jsLib != source.jsLib) SharedJsScope.remove(baseline.jsLib)
                }
                if (old != null) {
                    if (old.bookSourceUrl != source.bookSourceUrl) {
                        SourceHelp.deleteBookSource(old.bookSourceUrl)
                    } else {
                        bookSourceRepository.delete(old)
                        SourceConfig.removeSource(old.bookSourceUrl)
                    }
                }
                bookSourceRepository.insert(source)
                concurrentRecordMap.remove(source.bookSourceUrl)
                ContentProcessor.upReplaceRules()
                BookSourceEditSaveResult.Success(source.bookSourceUrl)
            }.getOrElse { error ->
                BookSourceEditSaveResult.Failed(error.localizedMessage ?: "保存失败")
            }
        }

    // ---- 调试 ----

    override suspend fun debugPresets(sourceUrl: String): List<BookSourceDebugPreset> =
        withContext(Dispatchers.IO) {
            val source = bookSourceRepository.getBookSource(sourceUrl) ?: return@withContext emptyList()
            val configuredKeyword = source.ruleSearch?.checkKeyWord
            val keyword = if (configuredKeyword.isNullOrBlank()) "我的" else configuredKeyword
            buildList {
                add(BookSourceDebugPreset(keyword, BookSourceDebugTarget.Search, keyword))
                add(BookSourceDebugPreset("系统", BookSourceDebugTarget.Search, "系统"))
                val kinds = runCatching { source.exploreKinds() }.getOrDefault(emptyList())
                kinds.filter { !it.url.isNullOrBlank() }.forEach { kind ->
                    add(BookSourceDebugPreset(kind.title, BookSourceDebugTarget.Explore, kind.url.orEmpty()))
                }
            }.distinctBy { it.target to it.value }
        }

    override fun debug(
        sourceUrl: String,
        target: BookSourceDebugTarget,
        query: String,
    ) = flow {
        val source = withContext(Dispatchers.IO) {
            bookSourceRepository.getBookSource(sourceUrl)
        } ?: throw IllegalStateException("未获取到书源")
        val key = when (target) {
            BookSourceDebugTarget.Search -> query
            BookSourceDebugTarget.Explore -> "发现::${query.removePrefix("发现::")}"
            BookSourceDebugTarget.Info -> query
            BookSourceDebugTarget.Toc -> "++${query.removePrefix("++")}"
            BookSourceDebugTarget.Content -> "--${query.removePrefix("--")}"
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val session = Debug.startDebug(scope, source, key)
        try {
            session.events.collect { event ->
                emit(
                    BookSourceDebugEventUi(
                        kind = event.kind.toEinkKind(),
                        message = event.message,
                        elapsedMillis = event.elapsedMillis,
                    )
                )
            }
        } finally {
            session.cancel()
            scope.cancel()
        }
    }

    private fun Debug.EventKind.toEinkKind(): BookSourceDebugEventKind = when (this) {
        Debug.EventKind.Message -> BookSourceDebugEventKind.Message
        Debug.EventKind.SearchSource -> BookSourceDebugEventKind.SearchSource
        Debug.EventKind.InfoSource -> BookSourceDebugEventKind.InfoSource
        Debug.EventKind.TocSource -> BookSourceDebugEventKind.TocSource
        Debug.EventKind.ContentSource -> BookSourceDebugEventKind.ContentSource
        Debug.EventKind.Error -> BookSourceDebugEventKind.Error
        Debug.EventKind.Completed -> BookSourceDebugEventKind.Completed
    }

    private fun BookSourceCheckFailure.label(): String = when (this) {
        BookSourceCheckFailure.CheckFailed -> "检测失败"
        BookSourceCheckFailure.SourceMissing -> "书源缺失"
        BookSourceCheckFailure.SaveFailed -> "结果保存失败"
        BookSourceCheckFailure.Incomplete -> "未完成"
    }
}


private data class EditFieldSpec(
    val tab: BookSourceEditTab,
    val path: String,
    val labelRes: Int? = null,
    val label: String? = null,
)

private fun f(tab: BookSourceEditTab, path: String, labelRes: Int) =
    EditFieldSpec(tab, path, labelRes = labelRes)

private val EDIT_FIELD_SPECS = listOf(
    f(BookSourceEditTab.Base, "bookSourceUrl", R.string.source_url),
    f(BookSourceEditTab.Base, "bookSourceName", R.string.source_name),
    f(BookSourceEditTab.Base, "bookSourceGroup", R.string.source_group),
    f(BookSourceEditTab.Base, "bookSourceComment", R.string.comment),
    f(BookSourceEditTab.Base, "loginUrl", R.string.login_url),
    f(BookSourceEditTab.Base, "loginUi", R.string.login_ui),
    f(BookSourceEditTab.Base, "loginCheckJs", R.string.login_check_js),
    f(BookSourceEditTab.Base, "coverDecodeJs", R.string.cover_decode_js),
    f(BookSourceEditTab.Base, "bookUrlPattern", R.string.book_url_pattern),
    f(BookSourceEditTab.Base, "header", R.string.source_http_header),
    f(BookSourceEditTab.Base, "variableComment", R.string.variable_comment),
    f(BookSourceEditTab.Base, "concurrentRate", R.string.concurrent_rate),
    EditFieldSpec(BookSourceEditTab.Base, "jsLib", label = "jsLib"),
    f(BookSourceEditTab.Search, "searchUrl", R.string.r_search_url),
    f(BookSourceEditTab.Search, "ruleSearch.checkKeyWord", R.string.check_key_word),
    f(BookSourceEditTab.Search, "ruleSearch.bookList", R.string.r_book_list),
    f(BookSourceEditTab.Search, "ruleSearch.name", R.string.r_book_name),
    f(BookSourceEditTab.Search, "ruleSearch.author", R.string.r_author),
    f(BookSourceEditTab.Search, "ruleSearch.kind", R.string.rule_book_kind),
    f(BookSourceEditTab.Search, "ruleSearch.wordCount", R.string.rule_word_count),
    f(BookSourceEditTab.Search, "ruleSearch.lastChapter", R.string.rule_last_chapter),
    f(BookSourceEditTab.Search, "ruleSearch.intro", R.string.rule_book_intro),
    f(BookSourceEditTab.Search, "ruleSearch.coverUrl", R.string.rule_cover_url),
    f(BookSourceEditTab.Search, "ruleSearch.bookUrl", R.string.r_book_url),
    f(BookSourceEditTab.Explore, "exploreUrl", R.string.r_find_url),
    f(BookSourceEditTab.Explore, "ruleExplore.bookList", R.string.r_book_list),
    f(BookSourceEditTab.Explore, "ruleExplore.name", R.string.r_book_name),
    f(BookSourceEditTab.Explore, "ruleExplore.author", R.string.r_author),
    f(BookSourceEditTab.Explore, "ruleExplore.kind", R.string.rule_book_kind),
    f(BookSourceEditTab.Explore, "ruleExplore.wordCount", R.string.rule_word_count),
    f(BookSourceEditTab.Explore, "ruleExplore.lastChapter", R.string.rule_last_chapter),
    f(BookSourceEditTab.Explore, "ruleExplore.intro", R.string.rule_book_intro),
    f(BookSourceEditTab.Explore, "ruleExplore.coverUrl", R.string.rule_cover_url),
    f(BookSourceEditTab.Explore, "ruleExplore.bookUrl", R.string.r_book_url),
    f(BookSourceEditTab.Explore, "ruleExplore.pageParam", R.string.rule_explore_page_param),
    f(BookSourceEditTab.Explore, "homepageModules", R.string.homepage_modules),
    f(BookSourceEditTab.Info, "ruleBookInfo.init", R.string.rule_book_info_init),
    f(BookSourceEditTab.Info, "ruleBookInfo.name", R.string.r_book_name),
    f(BookSourceEditTab.Info, "ruleBookInfo.author", R.string.r_author),
    f(BookSourceEditTab.Info, "ruleBookInfo.kind", R.string.rule_book_kind),
    f(BookSourceEditTab.Info, "ruleBookInfo.wordCount", R.string.rule_word_count),
    f(BookSourceEditTab.Info, "ruleBookInfo.lastChapter", R.string.rule_last_chapter),
    f(BookSourceEditTab.Info, "ruleBookInfo.intro", R.string.rule_book_intro),
    f(BookSourceEditTab.Info, "ruleBookInfo.coverUrl", R.string.rule_cover_url),
    f(BookSourceEditTab.Info, "ruleBookInfo.tocUrl", R.string.rule_toc_url),
    f(BookSourceEditTab.Info, "ruleBookInfo.canReName", R.string.rule_can_re_name),
    f(BookSourceEditTab.Info, "ruleBookInfo.downloadUrls", R.string.download_url_rule),
    f(BookSourceEditTab.Info, "ruleBookInfo.relatedBooks", R.string.related_books),
    f(BookSourceEditTab.Toc, "ruleToc.preUpdateJs", R.string.pre_update_js),
    f(BookSourceEditTab.Toc, "ruleToc.chapterList", R.string.rule_chapter_list),
    f(BookSourceEditTab.Toc, "ruleToc.chapterName", R.string.rule_chapter_name),
    f(BookSourceEditTab.Toc, "ruleToc.chapterUrl", R.string.rule_chapter_url),
    f(BookSourceEditTab.Toc, "ruleToc.formatJs", R.string.format_js_rule),
    f(BookSourceEditTab.Toc, "ruleToc.isVolume", R.string.rule_is_volume),
    f(BookSourceEditTab.Toc, "ruleToc.updateTime", R.string.rule_update_time),
    f(BookSourceEditTab.Toc, "ruleToc.isVip", R.string.rule_is_vip),
    f(BookSourceEditTab.Toc, "ruleToc.isPay", R.string.rule_is_pay),
    f(BookSourceEditTab.Toc, "ruleToc.nextTocUrl", R.string.rule_next_toc_url),
    f(BookSourceEditTab.Content, "ruleContent.content", R.string.rule_book_content),
    f(BookSourceEditTab.Content, "ruleContent.subContent", R.string.rule_sub_content),
    f(BookSourceEditTab.Content, "ruleContent.title", R.string.rule_chapter_name),
    f(BookSourceEditTab.Content, "ruleContent.nextContentUrl", R.string.rule_next_content),
    f(BookSourceEditTab.Content, "ruleContent.webJs", R.string.rule_web_js),
    f(BookSourceEditTab.Content, "ruleContent.sourceRegex", R.string.rule_source_regex),
    f(BookSourceEditTab.Content, "ruleContent.replaceRegex", R.string.rule_replace_regex),
    f(BookSourceEditTab.Content, "ruleContent.imageStyle", R.string.rule_image_style),
    f(BookSourceEditTab.Content, "ruleContent.imageDecode", R.string.rule_image_decode),
    f(BookSourceEditTab.Content, "ruleContent.payAction", R.string.rule_pay_action),
    f(BookSourceEditTab.Content, "ruleContent.callBackJs", R.string.rule_call_back),
)

private fun JsonObject.stringAt(path: String): String {
    val parts = path.split('.')
    var current: JsonObject = this
    parts.dropLast(1).forEach {
        val child = current.get(it)
        if (child == null || !child.isJsonObject) return ""
        current = child.asJsonObject
    }
    return current.get(parts.last())?.takeUnless { it.isJsonNull }?.asString.orEmpty()
}

private fun JsonObject.setPath(path: String, value: String) {
    val parts = path.split('.')
    var current: JsonObject = this
    parts.dropLast(1).forEach { part ->
        val child = current.get(part)
        current = if (child != null && child.isJsonObject) child.asJsonObject
        else JsonObject().also { current.add(part, it) }
    }
    if (value.isBlank()) current.remove(parts.last()) else current.addProperty(parts.last(), value)
}
