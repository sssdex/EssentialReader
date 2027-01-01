package io.legado.app.eink.feature.replacerule

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.contract.ReplaceRuleDraft
import io.legado.app.eink.contract.ReplaceRuleEntryUiModel
import io.legado.app.eink.contract.ReplaceRuleImportResult
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkListItem
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkDialog
import io.legado.app.eink.designsystem.control.EInkSwitchRow
import io.legado.app.eink.designsystem.control.EInkTextField
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 替换净化管理页（入口：「我的 → 替换净化」，宿主注册 ReplaceRuleEngine
 * 才显示）。
 *
 * 功能：搜索规则（名称/匹配/替换/范围/分组）、点按行启停、编辑/新建规则
 * （名称/分组/匹配/替换/作用与排除范围/正则/标题正文/启用）、导入（JSON
 * 文本 / 文件 URI / http(s) 链接）、导出（全部或所选，写入文件）、选择模式
 * 批量启停/置顶置底/删除（删除二次确认）。
 */
@Composable
fun ReplaceRuleManageRoute(onBack: () -> Unit) {
    val engine = EInkEngineRegistry.replaceRuleEngine
    if (engine == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EInkTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持替换净化")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val rules by engine.ruleEntries().collectAsStateWithLifecycle(initialValue = emptyList())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var showImport by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var editorDraft by remember { mutableStateOf<ReplaceRuleDraft?>(null) }
    var editorError by remember { mutableStateOf<String?>(null) }
    var exportRequested by remember { mutableStateOf(false) }
    var pendingExportIds by remember { mutableStateOf<List<Long>?>(null) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun reportImport(result: ReplaceRuleImportResult) {
        when (result) {
            is ReplaceRuleImportResult.Success ->
                toast("导入 ${result.total} 条规则（新增 ${result.added}，覆盖 ${result.updated}）")
            is ReplaceRuleImportResult.Failed -> toast("导入失败：${result.message}")
        }
    }

    val importPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch { reportImport(engine.importRules(uri.toString())) }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null && exportRequested) {
            exportRequested = false
            val ids = pendingExportIds
            scope.launch {
                runCatching {
                    val json = engine.exportRules(ids)
                    withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openOutputStream(uri)
                            ?: error("无法写入所选文件")
                        stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    }
                }.onSuccess {
                    toast("已导出规则文件")
                }.onFailure {
                    toast("导出失败：${it.message ?: "未知错误"}")
                }
            }
        }
    }

    fun requestExport(ids: List<Long>?, fileName: String) {
        pendingExportIds = ids
        exportRequested = true
        exportPicker.launch(fileName)
    }

    val trimmedQuery = query.trim()
    val visible = remember(rules, trimmedQuery) {
        rules.filter { replaceRuleMatchesQuery(it, trimmedQuery) }
    }
    val enabledCount = rules.count { it.enabled }
    val selectedIds = if (selecting) selected.toList() else emptyList()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(
            title = "替换净化",
            onBack = onBack,
            actions = {
                TopAction("新建") {
                    editorError = null
                    editorDraft = ReplaceRuleDraft()
                }
                TopAction("导入") {
                    importInput = ""
                    showImport = true
                }
                TopAction(if (selecting) "完成" else "选择") {
                    selecting = !selecting
                    if (!selecting) selected = emptySet()
                }
            },
        )
        EInkHorizontalDivider()

        Column(modifier = Modifier.padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val summary = buildString {
                    append("共 ${rules.size} 条 · 启用 $enabledCount 条")
                    if (selecting) append(" · 已选 ${selected.size}")
                }
                EInkText(
                    text = summary,
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (!selecting) {
                    EInkButton(
                        text = "导出全部",
                        onClick = { requestExport(null, "replace-rules.json") },
                        bordered = false,
                        height = 32.dp,
                        contentPadding = PaddingValues(horizontal = EInkSpacing.xs),
                    )
                }
            }
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            EInkTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                hint = "搜索规则名称、匹配内容或替换内容",
            )
        }
        Spacer(modifier = Modifier.height(EInkSpacing.xs))
        EInkHorizontalDivider()

        if (visible.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                EInkText(
                    text = if (rules.isEmpty()) {
                        "暂无净化规则，点右上角“新建”或“导入”"
                    } else {
                        "没有匹配的规则"
                    },
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(visible, key = { it.id }) { rule ->
                    ReplaceRuleRow(
                        rule = rule,
                        selecting = selecting,
                        checked = rule.id in selected,
                        onClick = {
                            if (selecting) {
                                selected = if (rule.id in selected) {
                                    selected - rule.id
                                } else {
                                    selected + rule.id
                                }
                            } else {
                                scope.launch { engine.setEnabled(listOf(rule.id), !rule.enabled) }
                            }
                        },
                        onEdit = {
                            editorError = null
                            editorDraft = rule.toDraft()
                        },
                    )
                    EInkHorizontalDivider()
                }
            }
        }

        if (selecting) {
            EInkHorizontalDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = EInkSpacing.s, vertical = EInkSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                ) {
                    BatchButton("启用", selectedIds.isNotEmpty(), Modifier.weight(1f)) {
                        scope.launch { engine.setEnabled(selectedIds, true) }
                    }
                    BatchButton("停用", selectedIds.isNotEmpty(), Modifier.weight(1f)) {
                        scope.launch { engine.setEnabled(selectedIds, false) }
                    }
                    BatchButton("置顶", selectedIds.isNotEmpty(), Modifier.weight(1f)) {
                        scope.launch { engine.moveToEdge(selectedIds, true) }
                    }
                    BatchButton("置底", selectedIds.isNotEmpty(), Modifier.weight(1f)) {
                        scope.launch { engine.moveToEdge(selectedIds, false) }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                ) {
                    BatchButton("导出所选", selectedIds.isNotEmpty(), Modifier.weight(1f)) {
                        requestExport(selectedIds, "replace-rules-selected.json")
                    }
                    BatchButton("删除", selectedIds.isNotEmpty(), Modifier.weight(1f)) {
                        showDeleteConfirm = true
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        EInkDialog(
            onDismiss = { showDeleteConfirm = false },
            title = "删除净化规则",
            confirmText = "删除",
            cancelText = "取消",
            onConfirm = {
                showDeleteConfirm = false
                val ids = selected.toList()
                selected = emptySet()
                selecting = false
                scope.launch {
                    engine.delete(ids)
                    toast("已删除 ${ids.size} 条规则")
                }
            },
            showActions = true,
        ) {
            EInkText(
                text = "确定删除选中的 ${selected.size} 条净化规则？此操作不可恢复。",
                modifier = Modifier.padding(EInkSpacing.m),
            )
        }
    }

    if (showImport) {
        EInkDialog(
            onDismiss = { showImport = false },
            title = "导入净化规则",
            confirmText = "导入",
            cancelText = "取消",
            onConfirm = {
                val text = importInput
                showImport = false
                scope.launch { reportImport(engine.importRules(text)) }
            },
            showActions = true,
        ) {
            Column(modifier = Modifier.padding(EInkSpacing.m)) {
                EInkText(
                    text = "粘贴净化规则 JSON 或 http(s) 链接，或从文件选择：",
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(EInkSpacing.s))
                EInkTextField(
                    value = importInput,
                    onValueChange = { importInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    hint = "https://… 或 JSON 文本",
                    singleLine = false,
                )
                Spacer(modifier = Modifier.height(EInkSpacing.s))
                EInkButton(
                    text = "从文件选择…",
                    onClick = {
                        showImport = false
                        importPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                    bordered = true,
                )
            }
        }
    }

    editorDraft?.let { draft ->
        EInkDialog(
            onDismiss = {
                editorDraft = null
                editorError = null
            },
            title = if (draft.id == null) "新建净化规则" else "编辑净化规则",
            confirmText = "保存",
            cancelText = "取消",
            onConfirm = {
                val target = draft
                scope.launch {
                    val error = engine.save(target)
                    if (error == null) {
                        editorDraft = null
                        editorError = null
                        toast("已保存")
                    } else {
                        editorError = error
                    }
                }
            },
            showActions = true,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .padding(EInkSpacing.m)
                    .verticalScroll(rememberScrollState()),
            ) {
                editorError?.let { message ->
                    EInkText(
                        text = message,
                        style = EInkTheme.typography.bodyMedium,
                        color = EInkTheme.colorScheme.error,
                    )
                    Spacer(modifier = Modifier.height(EInkSpacing.xs))
                }
                EditorField(
                    label = "名称",
                    value = draft.name,
                    onValueChange = { editorDraft = draft.copy(name = it) },
                    hint = "可选，便于识别",
                )
                EditorField(
                    label = "分组",
                    value = draft.group,
                    onValueChange = { editorDraft = draft.copy(group = it) },
                    hint = "可选，逗号分隔多分组",
                )
                EditorField(
                    label = "匹配内容",
                    value = draft.pattern,
                    onValueChange = { editorDraft = draft.copy(pattern = it) },
                    hint = "要查找的文本或正则表达式",
                    singleLine = false,
                )
                EditorField(
                    label = "替换为",
                    value = draft.replacement,
                    onValueChange = { editorDraft = draft.copy(replacement = it) },
                    hint = "留空表示删除匹配内容",
                    singleLine = false,
                )
                EditorField(
                    label = "作用范围",
                    value = draft.scope,
                    onValueChange = { editorDraft = draft.copy(scope = it) },
                    hint = "留空 = 全部书籍；书名或书源地址",
                )
                EditorField(
                    label = "排除范围",
                    value = draft.excludeScope,
                    onValueChange = { editorDraft = draft.copy(excludeScope = it) },
                    hint = "可选；书名或书源地址",
                )
                EInkSwitchRow(
                    label = "使用正则表达式",
                    checked = draft.isRegex,
                    onToggle = { editorDraft = draft.copy(isRegex = !draft.isRegex) },
                )
                EInkSwitchRow(
                    label = "作用于标题",
                    checked = draft.scopeTitle,
                    onToggle = { editorDraft = draft.copy(scopeTitle = !draft.scopeTitle) },
                )
                EInkSwitchRow(
                    label = "作用于正文",
                    checked = draft.scopeContent,
                    onToggle = { editorDraft = draft.copy(scopeContent = !draft.scopeContent) },
                )
                EInkSwitchRow(
                    label = "启用规则",
                    checked = draft.enabled,
                    onToggle = { editorDraft = draft.copy(enabled = !draft.enabled) },
                )
            }
        }
    }
}

@Composable
private fun TopAction(label: String, onClick: () -> Unit) {
    EInkButton(
        text = label,
        onClick = onClick,
        bordered = false,
        height = null,
        contentPadding = PaddingValues(horizontal = EInkSpacing.s),
    )
}

@Composable
private fun EditorField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    singleLine: Boolean = true,
) {
    EInkText(
        text = label,
        style = EInkTheme.typography.titleMedium,
        modifier = Modifier.padding(top = EInkSpacing.s, bottom = EInkSpacing.xxs),
    )
    EInkTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        hint = hint,
        singleLine = singleLine,
    )
}

@Composable
private fun ReplaceRuleRow(
    rule: ReplaceRuleEntryUiModel,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
) {
    EInkListItem(
        headline = if (selecting) {
            (if (checked) "■ " else "□ ") + replaceRuleHeadline(rule)
        } else {
            replaceRuleHeadline(rule)
        },
        supportingText = replaceRuleSummary(rule),
        onClick = onClick,
        onClickLabel = if (selecting) {
            if (checked) "取消选择${replaceRuleHeadline(rule)}" else "选择${replaceRuleHeadline(rule)}"
        } else {
            if (rule.enabled) "停用${replaceRuleHeadline(rule)}" else "启用${replaceRuleHeadline(rule)}"
        },
        trailing = if (selecting) {
            null
        } else {
            { _ ->
                EInkButton(
                    text = "编辑",
                    onClick = onEdit,
                    bordered = false,
                    height = 32.dp,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.xs),
                )
            }
        },
    )
}

@Composable
private fun BatchButton(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    EInkButton(
        text = label,
        onClick = onClick,
        enabled = enabled,
        bordered = true,
        modifier = modifier,
        height = 36.dp,
        contentPadding = PaddingValues(horizontal = 2.dp),
        style = EInkTheme.typography.bodyMedium,
    )
}

/** 列表行标题：名称优先，空白回落匹配串截断，再回落占位。 */
internal fun replaceRuleHeadline(rule: ReplaceRuleEntryUiModel): String =
    rule.name.ifBlank { rule.pattern.take(20).ifBlank { "（未命名规则）" } }

/** 列表行摘要：启停/正则/分组/作用范围 + 匹配→替换。 */
internal fun replaceRuleSummary(rule: ReplaceRuleEntryUiModel): String = buildString {
    append(if (rule.enabled) "已启用" else "已停用")
    append(" · ")
    append(if (rule.isRegex) "正则" else "普通")
    rule.group?.trim()?.takeIf { it.isNotEmpty() }?.let { append(" · ").append(it) }
    val scopeLabel = when {
        rule.scopeTitle && rule.scopeContent -> "标题+正文"
        rule.scopeTitle -> "仅标题"
        rule.scopeContent -> null
        else -> "不作用正文"
    }
    scopeLabel?.let { append(" · ").append(it) }
    append('\n')
    append(rule.pattern.take(60))
    append(" → ")
    append(rule.replacement.take(60).ifEmpty { "（删除）" })
}

/** 搜索匹配：名称 / 匹配串 / 替换串 / 范围 / 分组，忽略大小写；空查询全匹配。 */
internal fun replaceRuleMatchesQuery(rule: ReplaceRuleEntryUiModel, query: String): Boolean {
    if (query.isEmpty()) return true
    return rule.name.contains(query, ignoreCase = true) ||
        rule.pattern.contains(query, ignoreCase = true) ||
        rule.replacement.contains(query, ignoreCase = true) ||
        rule.scope?.contains(query, ignoreCase = true) == true ||
        rule.group?.contains(query, ignoreCase = true) == true
}

private fun ReplaceRuleEntryUiModel.toDraft() = ReplaceRuleDraft(
    id = id,
    name = name,
    group = group.orEmpty(),
    pattern = pattern,
    replacement = replacement,
    scope = scope.orEmpty(),
    scopeTitle = scopeTitle,
    scopeContent = scopeContent,
    excludeScope = excludeScope.orEmpty(),
    enabled = enabled,
    isRegex = isRegex,
)
