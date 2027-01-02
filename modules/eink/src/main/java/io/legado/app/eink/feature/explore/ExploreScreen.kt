package io.legado.app.eink.feature.explore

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.contract.ExploreBookUiModel
import io.legado.app.eink.contract.ExploreKindUiModel
import io.legado.app.eink.contract.ExploreSourceUiModel
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkListItem
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.content.einkVerticalScroll
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkDialog
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/** 发现页：选择启用的发现书源 → 分类 → 分页浏览。 */
@Composable
fun ExploreRoute(
    onBack: (() -> Unit)?,
    onOpenBook: (ExploreBookUiModel) -> Unit = {},
    bottomBar: (@Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit)? = null,
) {
    val engine = EInkEngineRegistry.exploreEngine
    if (engine == null) {
        Box(
            modifier = Modifier.fillMaxSize().background(EInkTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持发现页")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                if (onBack != null) EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }
    val sources by remember(engine) { engine.sources() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var sourceUrl by remember {
        mutableStateOf(engine.selectedSourceUrl?.takeIf { it.isNotBlank() })
    }
    var kinds by remember { mutableStateOf<List<ExploreKindUiModel>>(emptyList()) }
    var kind by remember { mutableStateOf<ExploreKindUiModel?>(null) }
    var page by remember { mutableIntStateOf(1) }
    var books by remember { mutableStateOf<List<ExploreBookUiModel>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("请选择发现书源") }
    var showPicker by remember { mutableStateOf(false) }

    LaunchedEffect(sources) {
        if (sources.isEmpty()) return@LaunchedEffect
        val current = sourceUrl
        if (current == null || sources.none { it.url == current }) {
            val fallback = sources.first().url
            sourceUrl = fallback
            engine.selectSource(fallback)
        }
    }
    LaunchedEffect(sourceUrl) {
        val url = sourceUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        kinds = emptyList(); kind = null; books = emptyList(); page = 1
        loading = true; status = "正在加载分类…"
        try {
            val list = engine.kinds(url).orEmpty()
            kinds = list
            kind = list.firstOrNull()
            status = if (list.isEmpty()) "该书源没有发现分类" else "共 ${list.size} 个分类"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            status = "加载分类失败：${e.localizedMessage ?: "未知错误"}"
        } finally {
            loading = false
        }
    }
    LaunchedEffect(sourceUrl, kind, page) {
        val url = sourceUrl ?: return@LaunchedEffect
        val k = kind ?: return@LaunchedEffect
        loading = true; status = "正在加载第 $page 页…"
        try {
            val list = engine.explore(url, k.url, page)
            books = list.distinctBy { it.origin to it.bookUrl }
            status = if (list.isEmpty()) "第 $page 页无内容" else "第 $page 页 · ${list.size} 本"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            books = emptyList()
            status = "加载失败：${e.localizedMessage ?: "未知错误"}"
        } finally {
            loading = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(EInkTheme.colorScheme.background)) {
        EInkTopBar(
            title = "发现",
            titleStyle = EInkTheme.typography.headlineMedium,
            onBack = onBack,
            actions = {
                EInkButton(
                    text = "书源",
                    onClick = { showPicker = true },
                    bordered = false,
                    height = null,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            },
        )
        EInkHorizontalDivider()
        Column(modifier = Modifier.padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs)) {
            val currentName = sources.firstOrNull { it.url == sourceUrl }?.name ?: "未选择"
            EInkText(
                text = "当前书源：$currentName · $status",
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                kinds.forEach { item ->
                    EInkButton(
                        text = item.title,
                        onClick = {
                            if (kind != item) {
                                kind = item
                                page = 1
                            }
                        },
                        selected = kind == item,
                        bordered = true,
                        height = 32.dp,
                        contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                        style = EInkTheme.typography.bodyMedium,
                    )
                }
            }
        }
        EInkHorizontalDivider()
        if (books.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EInkText(
                    text = if (loading) "加载中…" else "暂无内容",
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(books, key = { it.bookUrl + it.origin }) { book ->
                    EInkListItem(
                        headline = book.name,
                        supportingText = listOfNotNull(
                            book.author.takeIf { it.isNotBlank() },
                            book.kind?.takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        onClick = { onOpenBook(book) },
                    )
                    EInkHorizontalDivider()
                }
            }
        }
        if (bottomBar != null) {
            bottomBar(
                page > 1 && !loading,
                books.isNotEmpty() && !loading,
                { if (page > 1) page -= 1 },
                { page += 1 },
            )
        } else {
            EInkHorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = EInkSpacing.s, vertical = EInkSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                EInkButton(
                    text = "上一页",
                    onClick = { if (page > 1) page -= 1 },
                    enabled = page > 1 && !loading,
                    bordered = true,
                    height = 36.dp,
                    modifier = Modifier.weight(1f),
                )
                EInkText(
                    text = "#$page",
                    style = EInkTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = EInkSpacing.s),
                )
                EInkButton(
                    text = "下一页",
                    onClick = { page += 1 },
                    enabled = books.isNotEmpty() && !loading,
                    bordered = true,
                    height = 36.dp,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showPicker) {
        EInkDialog(
            onDismiss = { showPicker = false },
            title = "选择发现书源",
            showActions = false,
            onClose = { showPicker = false },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).einkVerticalScroll(),
                verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                if (sources.isEmpty()) {
                    EInkText("暂无启用的发现书源", color = EInkTheme.colorScheme.onSurfaceVariant)
                }
                sources.forEach { item ->
                    EInkButton(
                        text = item.name,
                        onClick = {
                            if (sourceUrl != item.url) {
                                sourceUrl = item.url
                                engine.selectSource(item.url)
                                page = 1
                            }
                            showPicker = false
                        },
                        selected = item.url == sourceUrl,
                        bordered = true,
                        modifier = Modifier.fillMaxWidth(),
                        height = 38.dp,
                    )
                }
            }
        }
    }
}
