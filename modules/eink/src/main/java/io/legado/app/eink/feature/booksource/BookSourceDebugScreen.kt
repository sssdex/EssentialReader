package io.legado.app.eink.feature.booksource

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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.legado.app.eink.contract.BookSourceDebugEventKind
import io.legado.app.eink.contract.BookSourceDebugEventUi
import io.legado.app.eink.contract.BookSourceDebugPreset
import io.legado.app.eink.contract.BookSourceDebugTarget
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkTextField
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 书源调试页（入口：书源管理 → 单源「调试」）。
 *
 * 复用宿主 [io.legado.app.eink.contract.BookSourceEngine.debug]（宿主
 * `Debug.startDebug` 会话与搜索/发现/详情/目录/正文解析链路、日志降噪
 * 原样透传）；本页只展示事件流并支持停止/清空。取消收集或点停止即
 * 取消宿主调试会话。
 */
@Composable
fun BookSourceDebugRoute(
    sourceUrl: String,
    onBack: () -> Unit,
) {
    val engine = EInkEngineRegistry.bookSourceEngine
    if (engine == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EInkTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持书源调试")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var presets by remember { mutableStateOf<List<BookSourceDebugPreset>>(emptyList()) }
    var target by remember { mutableStateOf(BookSourceDebugTarget.Search) }
    var query by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("准备就绪") }
    var events by remember { mutableStateOf<List<BookSourceDebugEventUi>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var runToken by remember { mutableStateOf(0) }

    LaunchedEffect(engine, sourceUrl) {
        val loaded = runCatching { engine.debugPresets(sourceUrl) }.getOrDefault(emptyList())
        presets = loaded
        loaded.firstOrNull()?.let {
            target = it.target
            query = it.value
        }
    }

    LaunchedEffect(events.size) {
        if (events.isNotEmpty()) {
            listState.scrollToItem(events.lastIndex)
        }
    }

    fun stop() {
        runToken += 1
        activeJob?.cancel()
        activeJob = null
        running = false
        status = "已停止"
    }

    fun start() {
        val q = query.trim()
        if (q.isEmpty()) {
            status = "调试内容不能为空"
            return
        }
        activeJob?.cancel()
        val flow = engine.debug(sourceUrl, target, q)
        if (flow == null) {
            status = "当前宿主不支持调试"
            return
        }
        val token = ++runToken
        events = emptyList()
        running = true
        status = "调试中…"
        activeJob = scope.launch {
            try {
                flow.collect { event ->
                    if (token != runToken) return@collect
                    events = (events + event).takeLast(MAX_DEBUG_ENTRIES)
                    when (event.kind) {
                        BookSourceDebugEventKind.Error -> status = "调试失败"
                        BookSourceDebugEventKind.Completed -> status = "调试完成"
                        else -> Unit
                    }
                }
                if (token == runToken && status == "调试中…") status = "调试结束"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (token == runToken) {
                    status = "调试失败：${e.localizedMessage ?: "未知错误"}"
                }
            } finally {
                if (token == runToken) {
                    running = false
                    activeJob = null
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(
            title = "书源调试",
            onBack = onBack,
            actions = {
                EInkButton(
                    text = "清空",
                    onClick = { events = emptyList() },
                    enabled = events.isNotEmpty(),
                    bordered = false,
                    height = null,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            },
        )
        EInkHorizontalDivider()

        Column(modifier = Modifier.padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                BookSourceDebugTarget.entries.forEach { t ->
                    EInkButton(
                        text = t.title,
                        onClick = { target = t },
                        selected = target == t,
                        bordered = true,
                        height = 32.dp,
                        contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                        style = EInkTheme.typography.bodyMedium,
                    )
                }
            }
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                EInkTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    hint = "关键词 / 分类 URL / 详情·目录·正文页 URL",
                )
                EInkButton(
                    text = if (running) "停止" else "开始",
                    onClick = { if (running) stop() else start() },
                    bordered = true,
                    height = 36.dp,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            }
            if (presets.isNotEmpty()) {
                Spacer(modifier = Modifier.height(EInkSpacing.xs))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                ) {
                    EInkText(
                        text = "示例",
                        style = EInkTheme.typography.bodyMedium,
                        color = EInkTheme.colorScheme.onSurfaceVariant,
                    )
                    presets.forEach { preset ->
                        EInkButton(
                            text = preset.title,
                            onClick = {
                                target = preset.target
                                query = preset.value
                            },
                            selected = target == preset.target && query == preset.value,
                            bordered = true,
                            height = 30.dp,
                            contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                            style = EInkTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            EInkText(
                text = "$status · 共 ${events.size} 条日志",
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
            )
        }
        EInkHorizontalDivider()

        if (events.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                EInkText(
                    text = "选择调试目标后点击「开始」",
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                itemsIndexed(events, key = { index, _ -> index }) { _, event ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs),
                    ) {
                        EInkText(
                            text = "${debugKindLabel(event.kind)} · ${formatElapsed(event.elapsedMillis)}",
                            style = EInkTheme.typography.bodyMedium,
                            color = if (event.kind == BookSourceDebugEventKind.Error) {
                                EInkTheme.colorScheme.error
                            } else {
                                EInkTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        EInkText(
                            text = event.message,
                            style = EInkTheme.typography.bodyMedium,
                        )
                    }
                    EInkHorizontalDivider()
                }
            }
        }
    }
}

private const val MAX_DEBUG_ENTRIES = 500

private fun debugKindLabel(kind: BookSourceDebugEventKind): String = when (kind) {
    BookSourceDebugEventKind.Message -> "日志"
    BookSourceDebugEventKind.SearchSource -> "搜索源"
    BookSourceDebugEventKind.InfoSource -> "详情源"
    BookSourceDebugEventKind.TocSource -> "目录源"
    BookSourceDebugEventKind.ContentSource -> "正文源"
    BookSourceDebugEventKind.Error -> "错误"
    BookSourceDebugEventKind.Completed -> "完成"
}

private fun formatElapsed(millis: Long): String =
    String.format(Locale.US, "%.1fs", millis / 1000.0)
