package io.legado.app.eink.feature.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.eink.R
import io.legado.app.eink.app.EInkPagerInput
import io.legado.app.eink.contract.ReviewCommentUiModel
import io.legado.app.eink.contract.ReviewReplyUiModel
import io.legado.app.eink.contract.ReviewRequest
import io.legado.app.eink.contract.ReviewTabUiModel
import io.legado.app.eink.designsystem.R as DesignSystemR
import io.legado.app.eink.designsystem.content.EInkEmptyState
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkLoading
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.content.einkVerticalScroll
import io.legado.app.eink.designsystem.control.EInkDialog
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.navigation.EInkOperationBar
import io.legado.app.eink.designsystem.navigation.EInkOperationBarIcon
import io.legado.app.eink.designsystem.navigation.EInkPageArrows
import io.legado.app.eink.designsystem.navigation.EInkTabs
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.pager.rememberEInkFlowPagerState
import io.legado.app.eink.designsystem.theme.EInkShapes
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.launch

/** 评论正文最多展示行数；更长的内容由「展开」弹框看全文。 */
private const val COMMENT_COLLAPSED_LINES = 10

/**
 * 墨水屏原生段评/评论页 Route。
 *
 * 替代书源评论 WebView：墨阅与光遇（番茄等）的段评、本章说、书评统一
 * 走宿主 [ReviewEngine] 接口拉取 JSON，在本页以纯墨水屏组件绘制——
 * 直角、灰阶、无动画、无滚动回弹，页面内翻页（上下箭头/滑动/音量键）
 * + 底部「加载更多」。
 */
@Composable
fun ReviewRoute(
    request: ReviewRequest,
    onBack: () -> Unit,
) {
    val viewModel: ReviewViewModel = viewModel()
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // 每次整页重载（刷新/切页签）换一份分页状态，保证从第一页开始
    val pager = key(ui.resetKey) { rememberEInkFlowPagerState() }
    var fullComment by remember { mutableStateOf<ReviewCommentUiModel?>(null) }

    LaunchedEffect(request) { viewModel.bind(request) }

    if (!ui.supported) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(EInkTheme.colorScheme.background),
        ) {
            EInkTopBar(title = "段评", onBack = onBack)
            EInkEmptyState("当前宿主不支持原生评论页")
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(
            title = ui.title,
            onBack = onBack,
            actions = {
                EInkButton(
                    text = "刷新",
                    onClick = viewModel::refresh,
                    bordered = false,
                    height = null,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            },
        )
        if (ui.tabs.size > 1) {
            val selectedIndex = ui.tabs.indexOfFirst { it.id == ui.selectedTabId }.coerceAtLeast(0)
            EInkTabs(
                labels = ui.tabs.map { it.label },
                selectedIndex = selectedIndex,
                onSelect = { index -> ui.tabs.getOrNull(index)?.let { viewModel.selectTab(it.id) } },
            )
        }
        if (ui.quote.isNotBlank()) {
            QuoteCard(quote = ui.quote)
        }
        ReviewSummaryRow(
            sourceTag = request.sourceTag,
            label = request.label,
            totalCount = ui.totalCount,
            loadedCount = ui.comments.size,
            loading = ui.loading,
        )
        EInkHorizontalDivider()

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                ui.loading -> EInkLoading(modifier = Modifier.fillMaxSize())
                ui.error != null && ui.comments.isEmpty() -> ReviewErrorState(
                    message = ui.error.orEmpty(),
                    onRetry = viewModel::refresh,
                )
                ui.comments.isEmpty() -> EInkEmptyState(
                    when (ui.selectedTabId) {
                        "author_say" -> "暂无作家说"
                        "book_comment" -> "暂无书评"
                        "forum" -> "暂无讨论"
                        else -> "暂无评论"
                    }
                )
                else -> {
                    val itemCount = ui.comments.size + 1
                    LazyColumn(
                        state = pager.listState,
                        userScrollEnabled = false,
                        overscrollEffect = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .EInkPagerInput(
                                onPageUp = { scope.launch { pager.pageUp() } },
                                onPageDown = { scope.launch { pager.pageDown(itemCount) } },
                            ),
                    ) {
                        itemsIndexed(
                            items = ui.comments,
                            key = { index, comment -> "${comment.id}_$index" },
                        ) { _, comment ->
                            ReviewCommentCard(
                                comment = comment,
                                replyState = ui.replies[comment.id],
                                onToggleReplies = { viewModel.toggleReplies(comment) },
                                onLoadMoreReplies = { viewModel.loadMoreReplies(comment.id) },
                                onShowFull = { fullComment = comment },
                            )
                        }
                        item(key = "footer") {
                            ReviewFooter(
                                hasMore = ui.hasMore,
                                loadingMore = ui.loadingMore,
                                error = ui.loadMoreError,
                                loadedCount = ui.comments.size,
                                totalCount = ui.totalCount,
                                onLoadMore = viewModel::loadMore,
                            )
                        }
                    }
                }
            }
        }

        EInkOperationBar(
            tabs = emptyList(),
            selectedTabIndex = 0,
            onTabSelect = {},
            navigationIcon = {
                EInkOperationBarIcon(
                    icon = painterResource(DesignSystemR.drawable.eink_ic_arrow_back),
                    contentDescription = "返回",
                    label = "返回",
                    onClick = onBack,
                )
            },
            actions = {
                EInkOperationBarIcon(
                    icon = painterResource(R.drawable.eink_ic_refresh_black_24dp),
                    contentDescription = "刷新评论",
                    label = "刷新",
                    onClick = viewModel::refresh,
                )
            },
            pageArrows = {
                val itemCount = ui.comments.size + 1
                EInkPageArrows(
                    pageUpEnabled = pager.canPageUp(),
                    pageDownEnabled = !ui.loading && ui.comments.isNotEmpty() &&
                        pager.canPageDown(itemCount),
                    onPageUp = { scope.launch { pager.pageUp() } },
                    onPageDown = { scope.launch { pager.pageDown(itemCount) } },
                )
            },
        )
    }
    fullComment?.let { comment ->
        CommentFullTextDialog(comment = comment, onClose = { fullComment = null })
    }
    }
}

@Composable
private fun CommentFullTextDialog(
    comment: ReviewCommentUiModel,
    onClose: () -> Unit,
) {
    val scroll = rememberScrollState()
    EInkDialog(
        onDismiss = onClose,
        title = "全文 · ${comment.author}",
        onClose = onClose,
        showActions = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .einkVerticalScroll(scroll),
        ) {
            EInkText(
                text = comment.content,
                style = EInkTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun QuoteCard(quote: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s)
            .background(EInkTheme.colorScheme.surfaceVariant, EInkShapes.medium)
            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s),
    ) {
        EInkText(
            text = "原文段落",
            style = EInkTheme.typography.labelMedium,
            color = EInkTheme.colorScheme.secondaryContent,
        )
        Spacer(modifier = Modifier.height(EInkSpacing.xxs))
        EInkText(
            text = quote,
            style = EInkTheme.typography.bodyMedium,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReviewSummaryRow(
    sourceTag: String,
    label: String,
    totalCount: Int,
    loadedCount: Int,
    loading: Boolean,
) {
    val source = sourceTag.ifBlank { label.ifBlank { "评论" } }
    val countText = when {
        loading -> "正在加载…"
        totalCount > 0 && loadedCount < totalCount -> "已加载 $loadedCount / 共 $totalCount 条"
        totalCount > 0 -> "共 $totalCount 条"
        else -> "已加载 $loadedCount 条"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EInkText(
            text = source,
            style = EInkTheme.typography.labelMedium,
            color = EInkTheme.colorScheme.secondaryContent,
            modifier = Modifier.weight(1f),
        )
        EInkText(
            text = countText,
            style = EInkTheme.typography.labelMedium,
            color = EInkTheme.colorScheme.tertiaryContent,
        )
    }
}

@Composable
private fun ReviewErrorState(
    message: String,
    onRetry: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            EInkText(
                text = message,
                style = EInkTheme.typography.bodyLarge,
                color = EInkTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = EInkSpacing.l),
            )
            Spacer(modifier = Modifier.height(EInkSpacing.m))
            EInkButton(text = "重新加载", onClick = onRetry)
        }
    }
}

@Composable
private fun ReviewCommentCard(
    comment: ReviewCommentUiModel,
    replyState: ReviewReplyState?,
    onToggleReplies: () -> Unit,
    onLoadMoreReplies: () -> Unit,
    onShowFull: () -> Unit,
) {
    val scheme = EInkTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
        ) {
            EInkText(
                text = comment.author,
                style = EInkTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (comment.isGod) CommentTag("神评")
            comment.badge?.takeIf { it.isNotBlank() }?.let { CommentTag(it) }
        }
        val meta = buildList {
            if (comment.time.isNotBlank()) add(comment.time)
            if (comment.floor > 0) add("${comment.floor}楼")
        }.joinToString(" · ")
        if (meta.isNotBlank()) {
            EInkText(
                text = meta,
                style = EInkTheme.typography.labelSmall,
                color = scheme.tertiaryContent,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (comment.score?.isNotBlank() == true) {
            EInkText(
                text = "评分 ${comment.score}",
                style = EInkTheme.typography.labelMedium,
                color = scheme.secondaryContent,
                modifier = Modifier.padding(top = EInkSpacing.xxs),
            )
        }
        if (comment.content.isNotBlank()) {
            val truncated = comment.content.length > 180 ||
                comment.content.count { it == '\n' } > 8
            EInkText(
                text = comment.content,
                style = EInkTheme.typography.bodyLarge,
                maxLines = if (truncated) COMMENT_COLLAPSED_LINES else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = EInkSpacing.xs),
            )
            if (truncated) {
                EInkButton(
                    text = "查看全文",
                    onClick = onShowFull,
                    bordered = true,
                    height = 32.dp,
                    style = EInkTheme.typography.labelMedium,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                    modifier = Modifier.padding(top = EInkSpacing.xs),
                )
            }
        }
        if (comment.imageCount > 0) {
            EInkText(
                text = "［配图 ${comment.imageCount} 张］",
                style = EInkTheme.typography.labelMedium,
                color = scheme.secondaryContent,
                modifier = Modifier.padding(top = EInkSpacing.xxs),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = EInkSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(EInkSpacing.s),
        ) {
            EInkText(
                text = "赞 ${comment.likes}",
                style = EInkTheme.typography.labelMedium,
                color = scheme.tertiaryContent,
            )
            if (comment.replyCount > 0) {
                val expanded = replyState?.expanded == true
                val replyLabel = when {
                    expanded && replyState?.loaded == true -> "收起回复"
                    replyState?.loading == true -> "回复加载中…"
                    expanded && replyState?.error != null -> "重试回复"
                    else -> "回复 ${comment.replyCount}"
                }
                EInkButton(
                    text = replyLabel,
                    onClick = onToggleReplies,
                    bordered = true,
                    height = 32.dp,
                    style = EInkTheme.typography.labelMedium,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            }
        }
        if (replyState != null && (replyState.expanded || replyState.error != null)) {
            ReviewReplySection(
                state = replyState,
                onRetry = onToggleReplies,
                onLoadMore = onLoadMoreReplies,
            )
        }
    }
    EInkHorizontalDivider()
}

@Composable
private fun CommentTag(text: String) {
    val scheme = EInkTheme.colorScheme
    EInkText(
        text = text,
        style = EInkTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = scheme.onSurface,
        modifier = Modifier
            .border(1.dp, scheme.outline, EInkShapes.small)
            .padding(horizontal = EInkSpacing.xs, vertical = 1.dp),
    )
}

@Composable
private fun ReviewReplySection(
    state: ReviewReplyState,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val scheme = EInkTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = EInkSpacing.xs)
            .background(scheme.surfaceVariant, EInkShapes.small)
            .padding(EInkSpacing.s),
        verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
    ) {
        when {
            state.loading && state.replies.isEmpty() -> EInkText(
                text = "正在加载回复…",
                style = EInkTheme.typography.labelMedium,
                color = scheme.secondaryContent,
            )
            state.error != null && state.replies.isEmpty() -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.s),
            ) {
                EInkText(
                    text = state.error,
                    style = EInkTheme.typography.labelMedium,
                    color = scheme.error,
                    modifier = Modifier.weight(1f),
                )
                EInkButton(
                    text = "重试",
                    onClick = onRetry,
                    bordered = true,
                    height = 32.dp,
                    style = EInkTheme.typography.labelMedium,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            }
            state.replies.isEmpty() && state.loaded -> EInkText(
                text = "暂无回复",
                style = EInkTheme.typography.labelMedium,
                color = scheme.secondaryContent,
            )
            else -> {
                state.replies.forEach { reply ->
                    ReviewReplyItem(reply)
                }
                if (state.loading) {
                    EInkText(
                        text = "正在加载回复…",
                        style = EInkTheme.typography.labelMedium,
                        color = scheme.secondaryContent,
                    )
                } else if (state.hasMore) {
                    EInkButton(
                        text = "加载更多回复",
                        onClick = onLoadMore,
                        bordered = true,
                        height = 32.dp,
                        style = EInkTheme.typography.labelMedium,
                        contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewReplyItem(reply: ReviewReplyUiModel) {
    val scheme = EInkTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        val head = buildString {
            append(reply.author)
            if (!reply.replyTo.isNullOrBlank()) {
                append(" 回复 ")
                append(reply.replyTo)
            }
        }
        EInkText(
            text = head,
            style = EInkTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = scheme.onSurface,
        )
        EInkText(
            text = reply.content,
            style = EInkTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 2.dp),
        )
        if (reply.imageCount > 0) {
            EInkText(
                text = "［配图 ${reply.imageCount} 张］",
                style = EInkTheme.typography.labelSmall,
                color = scheme.secondaryContent,
            )
        }
        val meta = buildList {
            if (reply.time.isNotBlank()) add(reply.time)
            if (reply.likes > 0) add("赞 ${reply.likes}")
        }.joinToString(" · ")
        if (meta.isNotBlank()) {
            EInkText(
                text = meta,
                style = EInkTheme.typography.labelSmall,
                color = scheme.tertiaryContent,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
    }
}

@Composable
private fun ReviewFooter(
    hasMore: Boolean,
    loadingMore: Boolean,
    error: String?,
    loadedCount: Int,
    totalCount: Int,
    onLoadMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
    ) {
        when {
            loadingMore -> EInkText(
                text = "正在加载更多…",
                style = EInkTheme.typography.labelMedium,
                color = EInkTheme.colorScheme.secondaryContent,
            )
            error != null -> {
                EInkText(
                    text = error,
                    style = EInkTheme.typography.labelMedium,
                    color = EInkTheme.colorScheme.error,
                )
                EInkButton(
                    text = "重试加载更多",
                    onClick = onLoadMore,
                    bordered = true,
                    height = 32.dp,
                    style = EInkTheme.typography.labelMedium,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            }
            hasMore -> {
                EInkText(
                    text = if (totalCount > 0) "已加载 $loadedCount / 共 $totalCount 条" else "已加载 $loadedCount 条",
                    style = EInkTheme.typography.labelMedium,
                    color = EInkTheme.colorScheme.tertiaryContent,
                )
                EInkButton(
                    text = "加载更多",
                    onClick = onLoadMore,
                    bordered = true,
                    height = 34.dp,
                    style = EInkTheme.typography.labelMedium,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.m),
                )
            }
            else -> EInkText(
                text = when {
                    totalCount > loadedCount && loadedCount > 0 -> "已加载 $loadedCount / 共 $totalCount 条"
                    loadedCount > 0 -> "已加载全部评论"
                    else -> ""
                },
                style = EInkTheme.typography.labelMedium,
                color = EInkTheme.colorScheme.tertiaryContent,
            )
        }
    }
}
