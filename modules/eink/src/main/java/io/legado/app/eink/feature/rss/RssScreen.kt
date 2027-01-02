package io.legado.app.eink.feature.rss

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.contract.RssArticleUiModel
import io.legado.app.eink.contract.RssSortUiModel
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

/** 订阅源（RSS）页：选源 → 分类 → 文章列表 → 正文。 */
@Composable
fun RssRoute(
    onBack: (() -> Unit)?,
    bottomBar: (@Composable (Boolean, Boolean, () -> Unit, () -> Unit) -> Unit)? = null,
) {
    val engine = EInkEngineRegistry.rssEngine
    if (engine == null) {
        Box(
            modifier = Modifier.fillMaxSize().background(EInkTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持订阅源")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                if (onBack != null) EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }
    val sources by remember(engine) { engine.sources() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var sourceUrl by remember { mutableStateOf<String?>(null) }
    var sorts by remember { mutableStateOf<List<RssSortUiModel>>(emptyList()) }
    var sort by remember { mutableStateOf<RssSortUiModel?>(null) }
    var page by remember { mutableIntStateOf(1) }
    var articles by remember { mutableStateOf<List<RssArticleUiModel>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("请选择订阅源") }
    var showPicker by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<RssArticleUiModel?>(null) }
    var detailText by remember { mutableStateOf("") }
    var detailLoading by remember { mutableStateOf(false) }
    var detailStatus by remember { mutableStateOf("") }

    LaunchedEffect(sources) {
        if (sourceUrl == null && sources.isNotEmpty()) sourceUrl = sources.first().url
    }
    LaunchedEffect(sourceUrl) {
        val url = sourceUrl ?: return@LaunchedEffect
        sorts = emptyList(); sort = null; articles = emptyList(); page = 1
        loading = true; status = "正在加载分类…"
        runCatching { engine.sorts(url) }
            .onSuccess { list ->
                sorts = list
                sort = list.firstOrNull()
                status = if (list.isEmpty()) "该订阅源没有分类" else "共 ${list.size} 个分类"
            }
            .onFailure { if (it is CancellationException) throw it else status = "加载分类失败：${it.localizedMessage ?: "未知错误"}" }
        loading = false
    }
    LaunchedEffect(sourceUrl, sort, page) {
        val url = sourceUrl ?: return@LaunchedEffect
        val s = sort ?: return@LaunchedEffect
        loading = true; refreshing = true
        status = "正在加载第 $page 页…"
        try {
            val result = engine.articles(url, s.title, s.url, page)
            articles = result.articles
            status = if (result.articles.isEmpty()) "第 $page 页无文章" else "第 $page 页 · ${result.articles.size} 篇"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            articles = emptyList()
            status = "加载失败：${e.localizedMessage ?: "未知错误"}"
        } finally {
            loading = false
            refreshing = false
        }
    }

    fun openArticle(article: RssArticleUiModel) {
        detail = article
        detailText = ""
        detailStatus = article.description?.takeIf { it.isNotBlank() } ?: ""
        detailLoading = true
        val url = sourceUrl
        scope.launch {
            if (url == null) {
                detailLoading = false
                detailStatus = "未选择订阅源"
                return@launch
            }
            runCatching { engine.articleContent(url, article) }
                .onSuccess {
                    detailText = it.ifBlank { article.description.orEmpty() }
                    detailStatus = if (detailText.isBlank()) "正文为空" else ""
                }
                .onFailure {
                    detailStatus = "正文加载失败：${it.localizedMessage ?: "未知错误"}"
                }
            detailLoading = false
        }
    }

    val currentArticle = detail
    if (currentArticle != null) {
        androidx.activity.compose.BackHandler { detail = null }
        Column(modifier = Modifier.fillMaxSize().background(EInkTheme.colorScheme.background)) {
            EInkTopBar(title = "订阅文章", onBack = { detail = null })
            EInkHorizontalDivider()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .einkVerticalScroll()
                    .padding(EInkSpacing.m),
            ) {
                EInkText(
                    text = currentArticle.title,
                    style = EInkTheme.typography.titleLarge,
                )
                currentArticle.pubDate?.takeIf { it.isNotBlank() }?.let {
                    Spacer(modifier = Modifier.height(EInkSpacing.xs))
                    EInkText(
                        text = it,
                        style = EInkTheme.typography.bodyMedium,
                        color = EInkTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                when {
                    detailLoading -> EInkText("正在加载正文…")
                    detailText.isNotBlank() -> EInkText(
                        text = detailText,
                        style = EInkTheme.typography.bodyLarge,
                    )
                    else -> EInkText(
                        text = detailStatus.ifBlank { "正文为空" },
                        color = EInkTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (detailLoading.not() && detailText.isNotBlank() && detailStatus.isNotBlank()) {
                    Spacer(modifier = Modifier.height(EInkSpacing.s))
                    EInkText(
                        text = detailStatus,
                        style = EInkTheme.typography.bodyMedium,
                        color = EInkTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            bottomBar?.invoke(false, false, {}, {})
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize().background(EInkTheme.colorScheme.background)) {
        EInkTopBar(
            title = "订阅源",
            titleStyle = EInkTheme.typography.headlineMedium,
            onBack = onBack,
            actions = {
                EInkButton(
                    text = "订阅源",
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
                text = "当前：$currentName · $status",
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                sorts.forEach { item ->
                    EInkButton(
                        text = item.title,
                        onClick = {
                            if (sort != item) {
                                sort = item
                                page = 1
                            }
                        },
                        selected = sort == item,
                        bordered = true,
                        height = 32.dp,
                        contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                        style = EInkTheme.typography.bodyMedium,
                    )
                }
            }
        }
        EInkHorizontalDivider()
        if (articles.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EInkText(
                    text = if (loading) "加载中…" else "暂无文章",
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(articles, key = { it.origin + "|" + it.link + "|" + it.title }) { article ->
                    EInkListItem(
                        headline = article.title.ifBlank { article.link },
                        supportingText = listOfNotNull(
                            article.pubDate?.takeIf { it.isNotBlank() },
                            article.description?.takeIf { it.isNotBlank() }?.take(60),
                        ).joinToString(" · "),
                        onClick = { openArticle(article) },
                    )
                    EInkHorizontalDivider()
                }
            }
        }
        if (bottomBar != null) {
            bottomBar(
                page > 1 && !loading,
                articles.isNotEmpty() && !loading && !refreshing,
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
                    enabled = articles.isNotEmpty() && !loading && !refreshing,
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
            title = "选择订阅源",
            showActions = false,
            onClose = { showPicker = false },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).einkVerticalScroll(),
                verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                if (sources.isEmpty()) {
                    EInkText(
                        text = "暂无启用的订阅源（可在完整模式或云备份恢复订阅源）",
                        style = EInkTheme.typography.bodyMedium,
                        color = EInkTheme.colorScheme.onSurfaceVariant,
                    )
                }
                sources.forEach { item ->
                    EInkButton(
                        text = item.name,
                        onClick = {
                            if (sourceUrl != item.url) {
                                sourceUrl = item.url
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
