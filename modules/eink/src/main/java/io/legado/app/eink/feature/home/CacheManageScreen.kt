package io.legado.app.eink.feature.home

import android.widget.Toast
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.legado.app.eink.contract.BookCacheUiModel
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkListItem
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkDialog
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.launch

/**
 * 缓存管理页（入口：「我的 → 缓存管理」，宿主注册 CacheManageEngine 才显示）。
 * 展示书架在线书籍的缓存章节数/占用空间，支持单本清理与清空全部（二次确认）。
 */
@Composable
fun CacheManageRoute(onBack: () -> Unit) {
    val engine = EInkEngineRegistry.cacheManageEngine
    if (engine == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EInkTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持缓存管理")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var items by remember { mutableStateOf<List<BookCacheUiModel>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showClearAllConfirm by remember { mutableStateOf(false) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    LaunchedEffect(refreshTick) {
        loading = true
        items = runCatching { engine.loadBookCaches() }.getOrDefault(emptyList())
        loading = false
    }

    val totalBytes = remember(items) { items.sumOf { it.sizeBytes } }
    val cachedBookCount = remember(items) { items.count { it.cachedChapters > 0 } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(
            title = "缓存管理",
            onBack = onBack,
            actions = {
                EInkButton(
                    text = "刷新",
                    onClick = { refreshTick++ },
                    bordered = false,
                    height = null,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            },
        )
        EInkHorizontalDivider()

        Column(modifier = Modifier.padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.s)) {
            val summary = if (loading) {
                "正在扫描缓存…"
            } else {
                "已缓存 $cachedBookCount 本 · 共 ${items.sumOf { it.cachedChapters }} 章 · 占用 ${formatCacheSize(totalBytes)}"
            }
            EInkText(
                text = summary,
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            EInkButton(
                text = "清空全部缓存",
                onClick = { showClearAllConfirm = true },
                enabled = !loading && totalBytes > 0,
                bordered = true,
                height = 36.dp,
                contentPadding = PaddingValues(horizontal = EInkSpacing.m),
            )
        }
        EInkHorizontalDivider()

        if (items.isEmpty() && !loading) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                EInkText(
                    text = "书架暂无在线书籍",
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(items, key = { it.bookUrl }) { item ->
                    EInkListItem(
                        headline = item.name,
                        supportingText = "已缓存 ${item.cachedChapters}/${item.totalChapters} 章 · ${formatCacheSize(item.sizeBytes)}",
                        onClick = null,
                        trailing = { _ ->
                            EInkButton(
                                text = "清理",
                                onClick = {
                                    scope.launch {
                                        val ok = engine.clearBookCache(item.bookUrl)
                                        toast(if (ok) "已清理《${item.name}》缓存" else "清理失败")
                                        refreshTick++
                                    }
                                },
                                enabled = item.cachedChapters > 0 || item.sizeBytes > 0,
                                bordered = true,
                                height = 32.dp,
                                contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                            )
                        },
                    )
                    EInkHorizontalDivider()
                }
            }
        }
    }

    if (showClearAllConfirm) {
        EInkDialog(
            onDismiss = { showClearAllConfirm = false },
            title = "清空全部缓存",
            confirmText = "清空",
            cancelText = "取消",
            onConfirm = {
                showClearAllConfirm = false
                scope.launch {
                    val ok = engine.clearAllCache()
                    toast(if (ok) "已清空全部缓存（${formatCacheSize(totalBytes)}）" else "清空失败")
                    refreshTick++
                }
            },
            showActions = true,
        ) {
            EInkText(
                text = "确定清空全部书籍的章节与图片缓存？可释放 ${formatCacheSize(totalBytes)}，之后阅读需重新加载章节。",
                modifier = Modifier.padding(EInkSpacing.m),
            )
        }
    }
}

/** 字节数 → 人类可读大小（B / KB / MB / GB，一位小数）。 */
internal fun formatCacheSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(java.util.Locale.US, "%.1f GB", gb)
}
