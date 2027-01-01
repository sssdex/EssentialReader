package io.legado.app.eink.feature.booksearch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.legado.app.eink.contract.BookSearchResultUiModel
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkTextField
import io.legado.app.eink.designsystem.interaction.EInkPressBlock
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 正文搜索页（入口：阅读页顶栏「搜索」，宿主注册 BookSearchEngine 才显示
 * 入口）。输入关键词（可选正则）后逐章渐进展示命中；点击结果先把阅读进度
 * 落库，再在阅读会话上 jumpToPosition 到命中章节与字符位置，最后返回阅读页。
 */
@Composable
fun BookSearchRoute(
    bookUrl: String,
    onBack: () -> Unit,
) {
    val engine = EInkEngineRegistry.bookSearchEngine
    if (engine == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EInkTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持正文搜索")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    var trigger by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<BookSearchResultUiModel>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    fun startSearch() {
        if (query.isBlank()) {
            searched = false
            results = emptyList()
            error = null
            return
        }
        trigger++
    }

    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        val myTrigger = trigger
        val q = query.trim()
        val useRegex = regex
        searching = true
        searched = true
        error = null
        results = emptyList()
        try {
            engine.saveHistory(bookUrl, q)
            engine.search(bookUrl, q, useRegex).collect { results = it }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            error = e.localizedMessage ?: "搜索失败"
        } finally {
            if (trigger == myTrigger) searching = false
        }
    }

    fun openResult(result: BookSearchResultUiModel) {
        scope.launch {
            EInkEngineRegistry.tocEngine.saveReadingProgress(
                bookUrl = bookUrl,
                chapterIndex = result.chapterIndex,
                chapterTitle = result.chapterTitle,
                chapterPos = result.queryIndexInChapter,
            )
            EInkEngineRegistry.readerEngine
                .takeIf { it.sessionBookUrl == bookUrl }
                ?.jumpToPosition(result.chapterIndex, result.queryIndexInChapter)
            onBack()
        }
    }

    val statusText = when {
        searching -> "正在搜索…（已找到 ${results.size} 处）"
        error != null -> "搜索失败：$error"
        searched -> if (results.isEmpty()) "未找到匹配内容" else "共找到 ${results.size} 处"
        else -> "输入关键词后点击搜索"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(title = "搜索正文", onBack = onBack, actions = {})
        Column(modifier = Modifier.padding(EInkSpacing.m)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EInkTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    hint = "输入关键词",
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { startSearch() }),
                )
                Spacer(modifier = Modifier.width(EInkSpacing.s))
                EInkButton(
                    text = "搜索",
                    onClick = { startSearch() },
                    height = 40.dp,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            }
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EInkButton(
                    text = if (regex) "正则：开" else "正则：关",
                    onClick = { regex = !regex },
                    selected = regex,
                    height = 32.dp,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
                Spacer(modifier = Modifier.width(EInkSpacing.s))
                EInkText(
                    text = statusText,
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        EInkHorizontalDivider()

        if (results.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                EInkText(
                    text = if (searching) "正在搜索…" else if (searched && error == null) "没有匹配结果" else "输入关键词开始搜索",
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(
                    items = results,
                    key = { _, r -> "${r.chapterIndex}:${r.resultCountWithinChapter}" },
                ) { _, result ->
                    SearchResultRow(result = result, onClick = { openResult(result) })
                    EInkHorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    result: BookSearchResultUiModel,
    onClick: () -> Unit,
) {
    EInkPressBlock(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) { colors, _ ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                EInkText(
                    text = result.chapterTitle.ifBlank { "第 ${result.chapterIndex + 1} 章" },
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                EInkText(
                    text = "${result.progressPercent.toInt()}%",
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(EInkSpacing.xxs))
            EInkText(
                text = buildSearchResultAnnotated(
                    text = result.resultText,
                    queryIndexInResult = result.queryIndexInResult,
                    matchLength = result.matchLength,
                ),
                style = EInkTheme.typography.bodyMedium,
                color = colors.contentColor,
            )
        }
    }
}

/** 结果片段高亮：命中区间加粗 + 下划线（越界自动收敛到文本区间）。 */
internal fun buildSearchResultAnnotated(
    text: String,
    queryIndexInResult: Int,
    matchLength: Int,
): AnnotatedString {
    val start = queryIndexInResult.coerceIn(0, text.length)
    val end = (start + matchLength.coerceAtLeast(0)).coerceIn(start, text.length)
    return buildAnnotatedString {
        append(text)
        if (end > start) {
            addStyle(
                style = SpanStyle(
                    fontWeight = FontWeight.Bold,
                    textDecoration = TextDecoration.Underline,
                ),
                start = start,
                end = end,
            )
        }
    }
}
