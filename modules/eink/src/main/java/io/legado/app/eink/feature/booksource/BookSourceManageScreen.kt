package io.legado.app.eink.feature.booksource

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import io.legado.app.eink.contract.BookSourceCheckUiState
import io.legado.app.eink.contract.BookSourceEngine
import io.legado.app.eink.contract.BookSourceEntryUiModel
import io.legado.app.eink.contract.BookSourceImportResult
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkListItem
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkDialog
import io.legado.app.eink.designsystem.control.EInkTextField
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * 书源管理页（入口：「我的 → 书源管理」，宿主注册 BookSourceEngine 才显示）。
 *
 * 功能：搜索名称/地址、按分组筛选、启用/停用（点按行切换）、选择模式批量
 * 启停/置顶/置底/删除（删除二次确认）、导入（URL / 文件 URI / JSON 文本）、
 * 批量检测（可停止；失败按类别聚合计数，不逐条展示原始报错——报错降噪）。
 * 数据全部经宿主 BookSourceEngine 端口（Room flow + 事务化写 + 检测服务）。
 */
@Composable
fun BookSourceManageRoute(onBack: () -> Unit) {
    val engine = EInkEngineRegistry.bookSourceEngine
    if (engine == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EInkTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持书源管理")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val sources by engine.sourceEntries().collectAsStateWithLifecycle(initialValue = emptyList())
    val checkFlow = remember(engine) { engine.checkState() }
    val checkState by (checkFlow ?: remember { flowOf(null) })
        .collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var groupFilter by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var showImport by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun reportImport(result: BookSourceImportResult) {
        when (result) {
            is BookSourceImportResult.Success ->
                toast("导入 ${result.total} 个书源（新增 ${result.added}，覆盖 ${result.updated}）")
            is BookSourceImportResult.Failed -> toast("导入失败：${result.message}")
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch { reportImport(engine.importSources(uri.toString())) }
        }
    }

    val groups = remember(sources) {
        sources.flatMap { splitSourceGroups(it.group) }.distinct().sorted()
    }
    val trimmedQuery = query.trim()
    val visible = remember(sources, trimmedQuery, groupFilter) {
        sources.filter { src ->
            val queryHit = trimmedQuery.isEmpty() ||
                src.name.contains(trimmedQuery, ignoreCase = true) ||
                src.url.contains(trimmedQuery, ignoreCase = true)
            val groupHit = groupFilter == null || groupFilter in splitSourceGroups(src.group)
            queryHit && groupHit
        }.sortedWith(compareBy({ it.customOrder }, { it.name }))
    }
    val enabledCount = sources.count { it.enabled }
    val selectedUrls = if (selecting) selected.toList() else emptyList()
    val checkBusy = checkState?.running == true

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(
            title = "书源管理",
            onBack = onBack,
            actions = {
                EInkButton(
                    text = "导入",
                    onClick = {
                        importInput = ""
                        showImport = true
                    },
                    bordered = false,
                    height = null,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
                EInkButton(
                    text = if (selecting) "完成" else "选择",
                    onClick = {
                        selecting = !selecting
                        if (!selecting) selected = emptySet()
                    },
                    bordered = false,
                    height = null,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            },
        )
        EInkHorizontalDivider()

        Column(modifier = Modifier.padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s)) {
            val summary = buildString {
                append("共 ${sources.size} 个 · 启用 $enabledCount 个")
                if (selecting) append(" · 已选 ${selected.size}")
            }
            EInkText(
                text = summary,
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
            )
            checkState?.let { state ->
                CheckSummary(state)
            }
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            EInkButton(
                text = if (checkBusy) "停止检测" else "检测书源",
                onClick = {
                    if (checkBusy) {
                        engine.stopCheck()
                    } else {
                        val urls = if (selecting && selected.isNotEmpty()) {
                            selected.toList()
                        } else {
                            visible.map { it.url }
                        }
                        if (urls.isEmpty()) {
                            toast("没有可检测的书源")
                        } else {
                            engine.startCheck(urls, "我的")
                        }
                    }
                },
                bordered = true,
                height = 32.dp,
                contentPadding = PaddingValues(horizontal = EInkSpacing.s),
            )
        }

        EInkTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = EInkSpacing.m),
            hint = "搜索书源名称或地址",
        )
        Spacer(modifier = Modifier.height(EInkSpacing.xs))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = EInkSpacing.m),
            horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
        ) {
            GroupChip("全部", groupFilter == null) { groupFilter = null }
            groups.forEach { group ->
                GroupChip(group, groupFilter == group) { groupFilter = group }
            }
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
                    text = if (sources.isEmpty()) "暂无书源，点右上角“导入”" else "没有匹配的书源",
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(visible, key = { it.url }) { src ->
                    SourceRow(
                        src = src,
                        selecting = selecting,
                        checked = src.url in selected,
                        onClick = {
                            if (selecting) {
                                selected = if (src.url in selected) {
                                    selected - src.url
                                } else {
                                    selected + src.url
                                }
                            } else {
                                scope.launch { engine.setEnabled(listOf(src.url), !src.enabled) }
                            }
                        },
                    )
                    EInkHorizontalDivider()
                }
            }
        }

        if (selecting) {
            EInkHorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = EInkSpacing.s, vertical = EInkSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                BatchButton("启用", selectedUrls.isNotEmpty(), Modifier.weight(1f)) {
                    scope.launch { engine.setEnabled(selectedUrls, true) }
                }
                BatchButton("停用", selectedUrls.isNotEmpty(), Modifier.weight(1f)) {
                    scope.launch { engine.setEnabled(selectedUrls, false) }
                }
                BatchButton("置顶", selectedUrls.isNotEmpty(), Modifier.weight(1f)) {
                    scope.launch { engine.moveToEdge(selectedUrls, true) }
                }
                BatchButton("置底", selectedUrls.isNotEmpty(), Modifier.weight(1f)) {
                    scope.launch { engine.moveToEdge(selectedUrls, false) }
                }
                BatchButton("删除", selectedUrls.isNotEmpty(), Modifier.weight(1f)) {
                    showDeleteConfirm = true
                }
            }
        }
    }

    if (showDeleteConfirm) {
        EInkDialog(
            onDismiss = { showDeleteConfirm = false },
            title = "删除书源",
            confirmText = "删除",
            cancelText = "取消",
            onConfirm = {
                showDeleteConfirm = false
                val urls = selected.toList()
                selected = emptySet()
                selecting = false
                scope.launch {
                    engine.deleteSources(urls)
                    toast("已删除 ${urls.size} 个书源")
                }
            },
            showActions = true,
        ) {
            EInkText(
                text = "确定删除选中的 ${selected.size} 个书源？此操作不可恢复。",
                modifier = Modifier.padding(EInkSpacing.m),
            )
        }
    }

    if (showImport) {
        EInkDialog(
            onDismiss = { showImport = false },
            title = "导入书源",
            confirmText = "导入",
            cancelText = "取消",
            onConfirm = {
                val text = importInput
                showImport = false
                scope.launch { reportImport(engine.importSources(text)) }
            },
            showActions = true,
        ) {
            Column(modifier = Modifier.padding(EInkSpacing.m)) {
                EInkText(
                    text = "粘贴书源 JSON 或 http(s) 链接，或从文件选择：",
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
                        filePicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                    },
                    bordered = true,
                )
            }
        }
    }
}

@Composable
private fun CheckSummary(state: BookSourceCheckUiState) {
    if (!state.running && state.total == 0) return
    val line = if (state.running) {
        "检测中 ${state.completed}/${state.total}" +
            if (state.currentSourceName.isNotBlank()) " · ${state.currentSourceName}" else ""
    } else {
        "上次检测：成功 ${state.succeeded} 失败 ${state.failed} 取消 ${state.cancelled}"
    }
    EInkText(
        text = line,
        style = EInkTheme.typography.bodyMedium,
        color = EInkTheme.colorScheme.onSurfaceVariant,
    )
    if (state.failureSummary.isNotEmpty()) {
        // 报错降噪：只按失败类别聚合计数，不逐条展示原始异常文本
        EInkText(
            text = "失败分类：" + state.failureSummary.joinToString("，") {
                "${it.label} ${it.count}"
            },
            style = EInkTheme.typography.bodyMedium,
            color = EInkTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SourceRow(
    src: BookSourceEntryUiModel,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
) {
    val groups = splitSourceGroups(src.group)
    val support = buildString {
        append(if (src.enabled) "已启用" else "已停用")
        if (groups.isNotEmpty()) {
            append(" · ")
            append(groups.joinToString("/"))
        }
        if (src.hasLoginUrl) append(" · 可登录")
    }
    EInkListItem(
        headline = if (selecting) (if (checked) "■ " else "□ ") + src.name else src.name,
        supportingText = support,
        onClick = onClick,
        onClickLabel = if (selecting) {
            if (checked) "取消选择${src.name}" else "选择${src.name}"
        } else {
            if (src.enabled) "停用${src.name}" else "启用${src.name}"
        },
        trailing = if (selecting) {
            null
        } else {
            { _ ->
                EInkText(
                    text = if (src.enabled) "停用" else "启用",
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun GroupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    EInkButton(
        text = label,
        onClick = onClick,
        selected = selected,
        bordered = true,
        height = 32.dp,
        contentPadding = PaddingValues(horizontal = EInkSpacing.s),
        style = EInkTheme.typography.bodyMedium,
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

/** 分组原始串拆分：逗号（中英文）分隔，去空去重；null/空白 → 空列表。 */
private fun splitSourceGroups(group: String?): List<String> =
    group?.split(',', '，')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.distinct()
        .orEmpty()
