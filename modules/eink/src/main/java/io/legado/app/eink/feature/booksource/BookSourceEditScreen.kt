package io.legado.app.eink.feature.booksource

import android.widget.Toast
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.legado.app.eink.contract.BookSourceEditSaveResult
import io.legado.app.eink.contract.BookSourceEditSnapshot
import io.legado.app.eink.contract.BookSourceEditTab
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkListItem
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.control.EInkTextField
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.launch

/**
 * 书源编辑页（入口：书源管理 → 单源「编辑」/ 更多「新建书源」）。
 *
 * 复用宿主 [io.legado.app.eink.contract.BookSourceEngine.loadSourceForEdit] /
 * `saveSourceEdit`（完整模式六组字段与 BookSource 数据层、清理旧缓存与落库
 * 语义全在宿主侧）；本页只负责 e-ink 表单展示与字段编辑。页签切换不丢草稿，
 * 保存结果经 Toast 提示后回上一级。
 */
@Composable
fun BookSourceEditRoute(
    sourceUrl: String?,
    onBack: () -> Unit,
    onSaved: (String) -> Unit = { onBack() },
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
                EInkText("当前宿主不支持编辑书源")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshot by remember(sourceUrl) { mutableStateOf<BookSourceEditSnapshot?>(null) }
    var values by remember(sourceUrl) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var tab by remember(sourceUrl) { mutableStateOf(BookSourceEditTab.Base) }
    var enabled by remember(sourceUrl) { mutableStateOf(true) }
    var enabledExplore by remember(sourceUrl) { mutableStateOf(true) }
    var enabledCookieJar by remember(sourceUrl) { mutableStateOf(true) }
    var eventListener by remember(sourceUrl) { mutableStateOf(false) }
    var customButton by remember(sourceUrl) { mutableStateOf(false) }
    var bookSourceType by remember(sourceUrl) { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(engine, sourceUrl) {
        runCatching { engine.loadSourceForEdit(sourceUrl) }
            .onSuccess { snap ->
                snapshot = snap
                values = snap.fields.associate { it.path to it.value }
                enabled = snap.enabled
                enabledExplore = snap.enabledExplore
                enabledCookieJar = snap.enabledCookieJar
                eventListener = snap.eventListener
                customButton = snap.customButton
                bookSourceType = snap.bookSourceType
            }
            .onFailure { loadError = it.localizedMessage ?: "加载书源失败" }
    }

    fun save() {
        val snap = snapshot ?: return
        if (saving) return
        saving = true
        error = null
        scope.launch {
            val result = engine.saveSourceEdit(
                snap.copy(
                    fields = snap.fields.map { it.copy(value = values[it.path].orEmpty()) },
                    enabled = enabled,
                    enabledExplore = enabledExplore,
                    enabledCookieJar = enabledCookieJar,
                    eventListener = eventListener,
                    customButton = customButton,
                    bookSourceType = bookSourceType,
                )
            )
            saving = false
            when (result) {
                is BookSourceEditSaveResult.Success -> {
                    Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
                    onSaved(result.sourceUrl)
                }
                is BookSourceEditSaveResult.Failed -> error = result.message
            }
        }
    }

    val snap = snapshot
    val tabFields = remember(snap, tab) {
        snap?.fields?.filter { it.tab == tab }.orEmpty()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(
            title = if (sourceUrl == null) "新建书源" else "编辑书源",
            onBack = onBack,
            actions = {
                EInkButton(
                    text = if (saving) "保存中" else "保存",
                    onClick = { save() },
                    enabled = snap != null && !saving,
                    bordered = false,
                    height = null,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            },
        )
        EInkHorizontalDivider()

        if (snap == null) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                EInkText(
                    text = loadError ?: "正在加载…",
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                BookSourceEditTab.entries.forEach { entry ->
                    EInkButton(
                        text = entry.title,
                        onClick = { tab = entry },
                        selected = tab == entry,
                        bordered = true,
                        height = 32.dp,
                        contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                        style = EInkTheme.typography.bodyMedium,
                    )
                }
            }
            EInkHorizontalDivider()
            error?.let { message ->
                EInkText(
                    text = message,
                    color = EInkTheme.colorScheme.error,
                    style = EInkTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs),
                )
            }

            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (tab == BookSourceEditTab.Base) {
                    item(key = "__flags") {
                        Column(modifier = Modifier.padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs)) {
                                FlagButton("启用", enabled, Modifier.weight(1f)) { enabled = !enabled }
                                FlagButton("启用发现", enabledExplore, Modifier.weight(1f)) { enabledExplore = !enabledExplore }
                                FlagButton("CookieJar", enabledCookieJar, Modifier.weight(1f)) {
                                    enabledCookieJar = !enabledCookieJar
                                }
                            }
                            Spacer(modifier = Modifier.height(EInkSpacing.xs))
                            Row(horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs)) {
                                FlagButton("事件监听", eventListener, Modifier.weight(1f)) {
                                    eventListener = !eventListener
                                }
                                FlagButton("自定义按钮", customButton, Modifier.weight(1f)) {
                                    customButton = !customButton
                                }
                            }
                        }
                        EInkHorizontalDivider()
                    }
                    item(key = "__type") {
                        EInkListItem(
                            headline = "书源类型",
                            supportingText = bookSourceTypeLabel(bookSourceType),
                            onClick = { bookSourceType = nextBookSourceType(bookSourceType) },
                            onClickLabel = "切换书源类型",
                        )
                        EInkHorizontalDivider()
                    }
                }
                items(tabFields, key = { it.path }) { field ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = EInkSpacing.m, vertical = EInkSpacing.xs),
                    ) {
                        EInkText(
                            text = field.label,
                            style = EInkTheme.typography.titleMedium,
                            modifier = Modifier.padding(bottom = EInkSpacing.xxs),
                        )
                        EInkTextField(
                            value = values[field.path].orEmpty(),
                            onValueChange = { values = values + (field.path to it) },
                            modifier = Modifier.fillMaxWidth(),
                            hint = field.path,
                            singleLine = false,
                        )
                    }
                    EInkHorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun FlagButton(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    EInkButton(
        text = if (checked) "$label 开" else "$label 关",
        onClick = onClick,
        selected = checked,
        bordered = true,
        modifier = modifier,
        height = 34.dp,
        contentPadding = PaddingValues(horizontal = EInkSpacing.xxs),
        style = EInkTheme.typography.bodyMedium,
    )
}
