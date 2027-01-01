package io.legado.app.eink.bridge

import androidx.core.net.toUri
import io.legado.app.constant.AppConst
import io.legado.app.data.appDb
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.data.repository.ReplaceRuleRepository
import io.legado.app.eink.contract.ReplaceRuleDraft
import io.legado.app.eink.contract.ReplaceRuleEngine
import io.legado.app.eink.contract.ReplaceRuleEntryUiModel
import io.legado.app.eink.contract.ReplaceRuleImportResult
import io.legado.app.help.ReplaceAnalyzer
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.utils.GSON
import io.legado.app.utils.inputStream
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import splitties.init.appCtx

/**
 * 替换净化端口实现。
 *
 * 读路径直连 `replace_rules` 表 Room flow（与完整模式替换净化列表同源）；
 * 写操作复用 [ReplaceRuleRepository]——其每次写入后调用
 * `ContentProcessor.upReplaceRules()` 并发出 `ruleChanges`，阅读侧下一次
 * 装载章节/重排即按新规则净化。导入复用完整模式 [ReplaceAnalyzer] 的 JSON
 * 解析（数组/单对象/旧格式字段），支持 http(s) 地址与 content/file URI。
 */
internal object ReplaceRuleEngineImpl : ReplaceRuleEngine, KoinComponent {

    private val repository: ReplaceRuleRepository by inject()

    override fun ruleEntries(): Flow<List<ReplaceRuleEntryUiModel>> =
        appDb.replaceRuleDao.flowAll().map { list -> list.map { it.toUiModel() } }

    override suspend fun setEnabled(ids: List<Long>, enabled: Boolean) {
        if (ids.isEmpty()) return
        if (enabled) repository.enableByIds(ids.toSet()) else repository.disableByIds(ids.toSet())
    }

    override suspend fun moveToEdge(ids: List<Long>, toTop: Boolean) {
        if (ids.isEmpty()) return
        if (toTop) repository.topByIds(ids.toSet()) else repository.bottomByIds(ids.toSet())
    }

    override suspend fun delete(ids: List<Long>) {
        if (ids.isEmpty()) return
        repository.deleteByIds(ids.toSet())
    }

    override suspend fun save(draft: ReplaceRuleDraft): String? = withContext(Dispatchers.IO) {
        val existing = draft.id?.let { repository.findById(it) }
        val rule = (existing?.copy() ?: ReplaceRule()).apply {
            if (existing == null) {
                id = draft.id ?: System.currentTimeMillis()
            }
            name = draft.name.trim()
            group = draft.group.trim().ifBlank { null }
            pattern = draft.pattern
            replacement = draft.replacement
            scopeTitle = draft.scopeTitle
            scopeContent = draft.scopeContent
            scope = draft.scope.trim().ifBlank { null }
            excludeScope = draft.excludeScope.trim().ifBlank { null }
            isRegex = draft.isRegex
            isEnabled = draft.enabled
        }
        when {
            rule.pattern.isEmpty() -> return@withContext "匹配内容不能为空"
            !rule.scopeTitle && !rule.scopeContent -> return@withContext "至少选择作用于标题或正文"
            rule.isRegex && !rule.isValid() -> return@withContext "正则表达式无效"
        }
        if (existing == null) {
            rule.order = repository.getNextOrder()
        }
        repository.insert(rule)
        null
    }

    override suspend fun importRules(text: String): ReplaceRuleImportResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = text.trim()
                if (trimmed.isEmpty()) return@withContext ReplaceRuleImportResult.Failed("内容为空")
                val raw = when {
                    trimmed.isAbsUrl() -> fetchImportText(trimmed)
                    trimmed.isUri() -> trimmed.toUri().inputStream(appCtx).getOrThrow()
                        .bufferedReader().use { it.readText() }
                    else -> trimmed
                }.trim()
                val parsed = parseRules(raw).filter { it.pattern.isNotEmpty() }
                if (parsed.isEmpty()) {
                    return@withContext ReplaceRuleImportResult.Failed("没有可导入的规则")
                }
                val existingIds = appDb.replaceRuleDao.all.map { it.id }.toSet()
                val updated = parsed.count { it.id in existingIds }
                val added = parsed.size - updated
                var nextOrder = repository.getNextOrder()
                val normalized = parsed.map { rule ->
                    if (rule.order == Int.MIN_VALUE) rule.copy(order = nextOrder++) else rule
                }
                repository.insert(*normalized.toTypedArray())
                ReplaceRuleImportResult.Success(normalized.size, added, updated)
            }.getOrElse { error ->
                ReplaceRuleImportResult.Failed(error.localizedMessage ?: "导入失败")
            }
        }

    private fun parseRules(raw: String): List<ReplaceRule> = when {
        raw.startsWith("[") -> ReplaceAnalyzer.jsonToReplaceRules(raw).getOrThrow()
        raw.startsWith("{") -> listOf(ReplaceAnalyzer.jsonToReplaceRule(raw).getOrThrow())
        else -> throw IllegalArgumentException("格式不正确（需要规则 JSON）")
    }

    private suspend fun fetchImportText(input: String): String =
        okHttpClient.newCallResponseBody {
            if (input.endsWith("#requestWithoutUA")) {
                url(input.substringBeforeLast("#requestWithoutUA"))
                header(AppConst.UA_NAME, "null")
            } else {
                url(input)
            }
        }.decompressed().byteStream().bufferedReader().use { it.readText() }

    override suspend fun exportRules(ids: List<Long>?): String = withContext(Dispatchers.IO) {
        val list = if (ids == null) {
            appDb.replaceRuleDao.all
        } else {
            appDb.replaceRuleDao.findByIds(*ids.toLongArray())
        }
        GSON.toJson(list)
    }

    private fun ReplaceRule.toUiModel() = ReplaceRuleEntryUiModel(
        id = id,
        name = name,
        group = group,
        pattern = pattern,
        replacement = replacement,
        scope = scope,
        scopeTitle = scopeTitle,
        scopeContent = scopeContent,
        excludeScope = excludeScope,
        enabled = isEnabled,
        isRegex = isRegex,
        order = order,
    )
}
