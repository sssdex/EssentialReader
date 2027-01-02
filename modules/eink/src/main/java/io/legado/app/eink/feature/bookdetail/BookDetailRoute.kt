package io.legado.app.eink.feature.bookdetail

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.eink.R
import io.legado.app.eink.app.EInkPagerInput
import io.legado.app.eink.contract.BookCoverKind
import io.legado.app.eink.contract.BookCoverOptionUiModel
import io.legado.app.eink.contract.BookDetailUiModel
import io.legado.app.eink.designsystem.R as DesignSystemR
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkInfoRow
import io.legado.app.eink.designsystem.content.EInkLoading
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.content.einkVerticalScroll
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkDialog
import io.legado.app.eink.designsystem.interaction.EInkPressBlock
import io.legado.app.eink.designsystem.interaction.einkClickable
import io.legado.app.eink.designsystem.navigation.EInkOperationBar
import io.legado.app.eink.designsystem.navigation.EInkOperationBarIcon
import io.legado.app.eink.designsystem.navigation.EInkPageArrowsWidth
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.navigation.OperationBarIconButtonMaxWidth
import io.legado.app.eink.designsystem.refresh.EInkRefreshIntent
import io.legado.app.eink.designsystem.refresh.LocalEInkRefreshController
import io.legado.app.eink.designsystem.theme.EInkShapes
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import io.legado.app.eink.feature.common.EInkBookCover
import kotlinx.coroutines.launch

/** 详情页头部封面尺寸（封面左、信息右；66:90 等比）。 */
private val DetailCoverWidth = 104.dp
private val DetailCoverHeight = DetailCoverWidth * (90f / 66f)

/** 切换封面候选缩略图尺寸。 */
private val CoverOptionThumbWidth = 44.dp
private val CoverOptionThumbHeight = 60.dp

/** 底栏槽位最小宽度（触控目标下限，与 EInkOperationBarIcon 的自适应注释一致）。 */
private val CompactBottomSlotMinWidth = 48.dp

/** 非紧凑模式信息区动作按钮（目录/换源）。 */
private val DetailActionButtonHeight = 32.dp
private val DetailActionButtonIconSize = 16.dp

/**
 * 书籍详情 Route — ViewModel 感知层。
 *
 * 信息架构对齐原版 Legado 详情页（墨水屏灰度适配）：
 * 顶栏（返回 + 刷新）→ 封面左 / 书名·作者·书源·分类·字数·章节在右的
 * 头部 → 阅读进度与最新章节摘要 → 简介 → 底部操作栏（返回/阅读/加书架/
 * 目录/换源 + 上下翻页）。
 */
@Composable
fun BookDetailRoute(
    name: String,
    author: String,
    bookUrl: String,
    onBack: () -> Unit,
    onOpenToc: (String) -> Unit,
    onRead: (String) -> Unit,
    onChangeSource: (String) -> Unit,
    viewModel: BookDetailViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 移出书架二次确认（eink 误触防护）：入口按钮只打开确认框，确认后才
    // 真正执行移出（与阅读页弹窗一致，可见性为本层 remember 局部状态）
    var showRemoveConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(name, author, bookUrl) {
        viewModel.loadBook(name, author, bookUrl)
    }
    // 一次性消息 → Toast
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { msg ->
            Toast.makeText(context, msg.format(context), Toast.LENGTH_SHORT).show()
        }
    }

    val effectiveBookUrl = uiState.book?.bookUrl ?: bookUrl
    BookDetailScreen(
        state = uiState,
        onBack = onBack,
        onAddToShelf = viewModel::addToBookshelf,
        onRemoveFromShelf = { showRemoveConfirm = true },
        onOpenToc = { onOpenToc(effectiveBookUrl) },
        onRead = { onRead(effectiveBookUrl) },
        // 换源后本页经 bookChanged 事件跟随刷新，effectiveBookUrl 即新源地址
        onChangeSource = { onChangeSource(effectiveBookUrl) },
        onRefresh = viewModel::refreshDetail,
        onCoverClick = viewModel::openCoverPicker,
        onCloseCoverPicker = viewModel::closeCoverPicker,
        onApplyCover = viewModel::applyCover,
        onSearchOnlineCovers = viewModel::searchOnlineCovers,
    )

    if (showRemoveConfirm) {
        EInkDialog(
            onDismiss = { showRemoveConfirm = false },
            title = "移出书架",
            onConfirm = {
                showRemoveConfirm = false
                viewModel.removeFromBookshelf()
            },
        ) {
            EInkText(
                text = "确定要将《${uiState.book?.name.orEmpty()}》移出书架吗？",
                style = EInkTheme.typography.bodyMedium
            )
        }
    }
}

/**
 * 无状态书籍详情 Screen — 纯渲染。
 */
@Composable
internal fun BookDetailScreen(
    state: BookDetailUiState,
    onBack: () -> Unit,
    onAddToShelf: () -> Unit,
    onRemoveFromShelf: () -> Unit,
    onOpenToc: () -> Unit,
    onRead: () -> Unit,
    onChangeSource: () -> Unit,
    onRefresh: () -> Unit = {},
    onCoverClick: () -> Unit = {},
    onCloseCoverPicker: () -> Unit = {},
    onApplyCover: (BookCoverOptionUiModel) -> Unit = {},
    onSearchOnlineCovers: () -> Unit = {},
) {
    // 单列连续滚动流（禁用自由滑动），上下箭头/手势按视口整页跳转。
    // 翻页状态用 saveable：进出换源/目录页返回保持位置
    val detailScrollState = rememberSaveable(saver = ScrollState.Saver) {
        ScrollState(0)
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    val refresh = LocalEInkRefreshController.current

    val canPageUp = state.book != null && detailScrollState.value > 0
    val canPageDown = state.book != null &&
        detailScrollState.value < detailScrollState.maxValue
    val pageUp: () -> Unit = {
        if (canPageUp) {
            scope.launch {
                val target = (detailScrollState.value - viewportHeightPx.coerceAtLeast(1))
                    .coerceAtLeast(0)
                detailScrollState.scrollTo(target)
            }
            refresh.requestRefresh(EInkRefreshIntent.PageTurn)
        }
    }
    val pageDown: () -> Unit = {
        if (canPageDown) {
            scope.launch {
                val target = (detailScrollState.value + viewportHeightPx.coerceAtLeast(1))
                    .coerceAtMost(detailScrollState.maxValue)
                detailScrollState.scrollTo(target)
            }
            refresh.requestRefresh(EInkRefreshIntent.PageTurn)
        }
    }

    // 切换到另一本书（换源重建/长按另一本进详情复用 VM）时回到第一页；
    // 同书静默刷新（从阅读/目录页返回）保持当前翻页位置
    var pagedBookUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.book?.bookUrl) {
        val url = state.book?.bookUrl ?: return@LaunchedEffect
        if (pagedBookUrl != null && pagedBookUrl != url) {
            detailScrollState.scrollTo(0)
        }
        pagedBookUrl = url
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background)
    ) {
        // 带宽足够容纳 5 个动作槽 + 翻页胶囊时，目录/换源并入底栏；
        // 否则它们以图标+文字按钮落在信息区（与旧版多设备策略一致）
        val screenWidth = maxWidth
        val compactSlotWidth = ((screenWidth - EInkPageArrowsWidth - EInkSpacing.m) / 5)
            .coerceAtMost(OperationBarIconButtonMaxWidth)
        val useCompactBottomBar = compactSlotWidth >= CompactBottomSlotMinWidth
        val bottomSlotWidth: Dp? = if (useCompactBottomBar) compactSlotWidth else null

        Column(modifier = Modifier.fillMaxSize()) {
            EInkTopBar(
                title = "书籍详情",
                onBack = onBack,
                actionsFillMax = true,
                actions = {
                    EInkOperationBarIcon(
                        icon = painterResource(R.drawable.eink_ic_refresh_black_24dp),
                        contentDescription = if (state.isRefreshing) "刷新中" else "刷新详情",
                        label = if (state.isRefreshing) "刷新中" else "刷新",
                        enabled = !state.isRefreshing && state.book != null,
                        onClick = onRefresh,
                    )
                },
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { viewportHeightPx = it.height }
                    .EInkPagerInput(onPageUp = pageUp, onPageDown = pageDown)
            ) {
                when {
                    state.isLoading -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            EInkLoading(textStyle = EInkTheme.typography.titleLarge)
                        }
                    }

                    state.isEmpty -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            EInkText(
                                text = stringResource(R.string.eink_book_not_found),
                                style = EInkTheme.typography.bodyLarge
                            )
                        }
                    }

                    else -> {
                        val book = state.book ?: return@BoxWithConstraints
                        DetailContent(
                            book = book,
                            showInfoActions = !useCompactBottomBar,
                            onOpenToc = onOpenToc,
                            onChangeSource = onChangeSource,
                            onCoverClick = onCoverClick,
                            scrollState = detailScrollState,
                        )
                    }
                }
            }
            // 底部操作栏：返回 / 阅读 / 加架(移出) /（紧凑）目录 / 换源
            // 居左连续 + 上下翻页箭头
            EInkOperationBar(
                tabs = emptyList(),
                selectedTabIndex = 0,
                onTabSelect = {},
                navigationIcon = {
                    EInkOperationBarIcon(
                        icon = painterResource(DesignSystemR.drawable.eink_ic_arrow_back),
                        contentDescription = "返回",
                        label = "返回",
                        width = bottomSlotWidth,
                        onClick = onBack
                    )
                },
                actions = {
                    EInkOperationBarIcon(
                        icon = painterResource(R.drawable.eink_ic_play_outline_24dp),
                        contentDescription = "阅读",
                        label = "阅读",
                        width = bottomSlotWidth,
                        onClick = onRead
                    )
                    if (state.book != null) {
                        EInkOperationBarIcon(
                            icon = painterResource(
                                // 书页 + 加/减号图标对（源：ic_jiarushujia.svg 及其派生）：
                                // 未加架 = 加号，已在书架 = 减号（点击移出）
                                if (state.isInBookshelf) R.drawable.eink_ic_book_remove
                                else R.drawable.eink_ic_book_add
                            ),
                            contentDescription = if (state.isInBookshelf) "移出书架" else "加入书架",
                            label = if (state.isInBookshelf) "移出" else "加书架",
                            width = bottomSlotWidth,
                            onClick = if (state.isInBookshelf) onRemoveFromShelf else onAddToShelf
                        )
                        if (useCompactBottomBar) {
                            EInkOperationBarIcon(
                                icon = painterResource(R.drawable.eink_ic_toc),
                                contentDescription = "目录",
                                label = "目录",
                                width = bottomSlotWidth,
                                onClick = onOpenToc
                            )
                            EInkOperationBarIcon(
                                icon = painterResource(R.drawable.eink_ic_exchange),
                                contentDescription = "切换书源",
                                label = "换源",
                                width = bottomSlotWidth,
                                onClick = onChangeSource
                            )
                        }
                    }
                },
                pageUpEnabled = canPageUp,
                pageDownEnabled = canPageDown,
                onPageUp = pageUp,
                onPageDown = pageDown
            )
        }
    }

    if (state.showCoverPicker && state.book != null) {
        CoverPickerDialog(
            book = state.book,
            state = state,
            onClose = onCloseCoverPicker,
            onSearchOnline = onSearchOnlineCovers,
            onApply = onApplyCover,
        )
    }
}

/**
 * 连续分页滚动列：头部（封面+信息）→ 阅读进度摘要 → 简介。
 * 只有整页跳转（verticalScroll enabled=false），由上下箭头驱动。
 */
@Composable
private fun DetailContent(
    book: BookDetailUiModel,
    showInfoActions: Boolean,
    onOpenToc: () -> Unit,
    onChangeSource: () -> Unit,
    onCoverClick: () -> Unit,
    scrollState: ScrollState,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState, enabled = false)
    ) {
        BookHeader(
            book = book,
            onCoverClick = onCoverClick,
            onChangeSource = onChangeSource,
        )
        EInkHorizontalDivider()
        ChapterAndActions(
            book = book,
            showActions = showInfoActions,
            onOpenToc = onOpenToc,
            onChangeSource = onChangeSource,
        )
        EInkHorizontalDivider()
        IntroSection(book = book)
        Spacer(modifier = Modifier.height(EInkSpacing.l))
    }
}

/**
 * 头部：封面居左（可点击切换封面，下方提示文字）+ 右侧书名列：
 * 书名 → 作者 → 书源（下划线可点换源）→ 字数/章节元信息 → 分类与分组标签。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookHeader(
    book: BookDetailUiModel,
    onCoverClick: () -> Unit,
    onChangeSource: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.m),
        horizontalArrangement = Arrangement.spacedBy(EInkSpacing.m),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(DetailCoverWidth)
                .einkClickable(
                    role = Role.Button,
                    onClickLabel = "切换封面",
                    onClick = onCoverClick,
                )
        ) {
            EInkBookCover(
                url = book.coverUrl,
                name = book.name,
                author = book.displayAuthor,
                sourceOrigin = book.origin,
                modifier = Modifier
                    .width(DetailCoverWidth)
                    .height(DetailCoverHeight),
                width = DetailCoverWidth,
                height = DetailCoverHeight,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            EInkText(
                text = "点击封面切换",
                style = EInkTheme.typography.labelSmall,
                color = EInkTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
        ) {
            EInkText(
                text = book.name,
                style = EInkTheme.typography.headlineSmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            EInkText(
                text = book.displayAuthor.ifBlank { "佚名" },
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            book.displaySource?.takeIf { it.isNotBlank() }?.let { source ->
                EInkText(
                    text = source,
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                    textDecoration = TextDecoration.Underline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.einkClickable(
                        role = Role.Button,
                        onClickLabel = "切换书源",
                        onClick = onChangeSource,
                    ),
                )
            }
            val metaLine = buildList {
                book.wordCount?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (book.totalChapterNum > 0) add("共 ${book.totalChapterNum} 章")
            }.joinToString(" · ")
            if (metaLine.isNotBlank()) {
                EInkText(
                    text = metaLine,
                    style = EInkTheme.typography.bodySmall,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (book.groupNames.isNotEmpty() || book.kindLabels.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                ) {
                    book.groupNames.forEach { name -> TagChip("分组：$name") }
                    book.kindLabels.forEach { label -> TagChip(label) }
                }
            }
        }
    }
}

/** 墨水屏标签：白底黑框直角小标签（不用填充色块，避免灰阶反白闪烁）。 */
@Composable
private fun TagChip(text: String) {
    Box(
        modifier = Modifier
            .border(1.dp, EInkTheme.colorScheme.outline, EInkShapes.small)
            .padding(horizontal = EInkSpacing.xs, vertical = EInkSpacing.xxs)
    ) {
        EInkText(
            text = text,
            style = EInkTheme.typography.labelSmall,
            color = EInkTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 阅读进度与最新章节摘要 +（非紧凑模式）目录/换源按钮行。
 */
@Composable
private fun ChapterAndActions(
    book: BookDetailUiModel,
    showActions: Boolean,
    onOpenToc: () -> Unit,
    onChangeSource: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s),
        verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
    ) {
        val progressText = if (book.totalChapterNum > 0) {
            val readIndex = (book.durChapterIndex + 1).coerceIn(1, book.totalChapterNum)
            "已读至第 $readIndex 章 / 共 ${book.totalChapterNum} 章"
        } else if (book.durChapterIndex > 0 || book.durChapterPos > 0) {
            "已读至第 ${book.durChapterIndex + 1} 章"
        } else {
            "尚未开始阅读"
        }
        EInkText(
            text = progressText,
            style = EInkTheme.typography.titleSmall,
            color = EInkTheme.colorScheme.onSurface,
        )
        book.currentChapterTitle?.takeIf { it.isNotBlank() }?.let {
            EInkInfoRow(
                iconRes = R.drawable.eink_ic_history,
                text = "当前：$it",
                style = EInkTheme.typography.bodyMedium,
            )
        }
        book.latestChapterTitle?.takeIf { it.isNotBlank() }?.let {
            EInkInfoRow(
                iconRes = R.drawable.eink_ic_book_last,
                text = "最新：$it",
                style = EInkTheme.typography.bodyMedium,
            )
        }
        if (showActions) {
            Row(
                modifier = Modifier.padding(top = EInkSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.m)
            ) {
                DetailActionButton(
                    iconRes = R.drawable.eink_ic_toc,
                    label = "查看目录",
                    onClick = onOpenToc
                )
                DetailActionButton(
                    iconRes = R.drawable.eink_ic_exchange,
                    label = "切换书源",
                    onClick = onChangeSource
                )
            }
        }
    }
}

/** 简介区：标题 + 正文（纯黑白正文大字号，适合墨水屏长文阅读）。 */
@Composable
private fun IntroSection(book: BookDetailUiModel) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s),
        verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
    ) {
        EInkText(
            text = "简介",
            style = EInkTheme.typography.titleMedium,
            color = EInkTheme.colorScheme.onSurface,
        )
        EInkText(
            text = book.intro?.takeIf { it.isNotBlank() } ?: "暂无简介",
            style = EInkTheme.typography.bodyLarge,
            color = if (book.intro.isNullOrBlank()) {
                EInkTheme.colorScheme.onSurfaceVariant
            } else {
                EInkTheme.colorScheme.onSurface
            },
        )
    }
}

/**
 * 信息区动作按钮：图标在左、文案在右的最小样式（labelSmall + 32dp 高）。
 */
@Composable
private fun DetailActionButton(
    iconRes: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EInkPressBlock(
        onClick = onClick,
        onClickLabel = label,
        shape = EInkShapes.small,
        modifier = modifier.height(DetailActionButtonHeight),
    ) { colors, _ ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(
                    1.dp,
                    if (colors.containerColor != androidx.compose.ui.graphics.Color.Transparent) {
                        colors.containerColor
                    } else {
                        EInkTheme.colorScheme.outline
                    },
                    EInkShapes.small
                )
        )
        Row(
            modifier = Modifier.padding(horizontal = EInkSpacing.m),
            horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.foundation.Image(
                painter = painterResource(iconRes),
                contentDescription = null,
                modifier = Modifier
                    .width(DetailActionButtonIconSize)
                    .height(DetailActionButtonIconSize),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(colors.contentColor),
            )
            EInkText(
                text = label,
                style = EInkTheme.typography.labelSmall,
                color = colors.contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 切换封面弹层：默认封面 / 书源封面 / 在线候选（其他书源搜索到的封面图）。
 * 点击候选立即应用；顶部按钮可再补搜一轮在线封面。
 */
@Composable
private fun CoverPickerDialog(
    book: BookDetailUiModel,
    state: BookDetailUiState,
    onClose: () -> Unit,
    onSearchOnline: () -> Unit,
    onApply: (BookCoverOptionUiModel) -> Unit,
) {
    EInkDialog(
        onDismiss = onClose,
        title = "切换封面",
        showActions = false,
        onClose = onClose,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .einkVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.s),
            ) {
                EInkText(
                    text = when {
                        state.coverSearching -> "正在搜索在线封面…"
                        else -> "共 ${state.coverOptions.size} 个候选"
                    },
                    style = EInkTheme.typography.bodySmall,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                EInkButton(
                    text = if (state.coverSearching) "搜索中" else "搜索在线封面",
                    onClick = onSearchOnline,
                    enabled = !state.coverSearching && !state.coverApplying,
                    height = 32.dp,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                    style = EInkTheme.typography.bodySmall,
                )
            }
            state.coverOptions.forEach { option ->
                val isCurrent = when (option.kind) {
                    BookCoverKind.DEFAULT -> book.coverUrl == null
                    BookCoverKind.SOURCE -> !book.coverIsCustom && book.coverUrl == option.coverUrl
                    BookCoverKind.ONLINE -> book.coverIsCustom && book.coverUrl == option.coverUrl
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (isCurrent) EInkTheme.colorScheme.onSurface
                            else EInkTheme.colorScheme.outline,
                            EInkShapes.small,
                        )
                        .einkClickable(
                            enabled = !state.coverApplying,
                            role = Role.Button,
                            onClickLabel = "使用封面：${option.label}",
                            onClick = { onApply(option) },
                        )
                        .padding(EInkSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(EInkSpacing.s),
                ) {
                    EInkBookCover(
                        url = option.coverUrl,
                        name = book.name,
                        author = book.displayAuthor,
                        sourceOrigin = book.origin,
                        modifier = Modifier
                            .width(CoverOptionThumbWidth)
                            .height(CoverOptionThumbHeight),
                        width = CoverOptionThumbWidth,
                        height = CoverOptionThumbHeight,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        EInkText(
                            text = option.label,
                            style = EInkTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        EInkText(
                            text = when (option.kind) {
                                BookCoverKind.DEFAULT -> "默认文字封面"
                                BookCoverKind.SOURCE -> "书源自带封面"
                                BookCoverKind.ONLINE -> "在线封面候选"
                            },
                            style = EInkTheme.typography.bodySmall,
                            color = EInkTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    EInkText(
                        text = if (isCurrent) "当前" else "选择",
                        style = EInkTheme.typography.bodySmall,
                        color = if (isCurrent) EInkTheme.colorScheme.onSurfaceVariant
                        else EInkTheme.colorScheme.onSurface,
                    )
                }
            }
            if (state.coverOptions.isEmpty() && state.coverSearching) {
                EInkText(
                    text = "正在加载候选…",
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = EInkSpacing.m),
                )
            }
        }
    }
}
