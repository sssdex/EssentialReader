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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.eink.contract.BookSourceCheckUiState
import io.legado.app.eink.contract.BookSourceEngine
import io.legado.app.eink.contract.BookSourceEntryUiModel
import io.legado.app.eink.contract.BookSourceImportResult
import io.legado.app.eink.contract.BookSourceUploadResult
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.designsystem.content.EInkHorizontalDivider
import io.legado.app.eink.designsystem.content.EInkListItem
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.content.einkVerticalScroll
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
 * 启停/置顶/置底/删除/加入或移出分组/导出/上传；导入（URL / 文件 / JSON）；
 * 批量检测（可自定义关键词、可停止；失败按类别聚合计数）；单源操作面板
 * （编辑 / 调试 / 登录入口 / 分组 / 排序 / 删除）；分组管理（重命名/删除）
 * 与新建分组；导出（SAF CreateDocument）与直链上传；登录状态在进入页面与
 * 从登录界面返回（ON_RESUME）时刷新。
 *
 * 数据全部经宿主 BookSourceEngine 端口（Room flow + 事务化写 + 完整模式
 * BookSource 数据层 / Debug 会话 / 登录链路）。
 */
@Composable
fun BookSourceManageRoute(
    onBack: () -> Unit,
    onOpenEdit: (String?) -> Unit = {},
    onOpenDebug: (String) -> Unit = {},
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
                EInkText("当前宿主不支持书源管理")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val sources by remember(engine) { engine.sourceEntries() }.collectAsStateWithLifecycle(initialValue = emptyList())
    val checkFlow = remember(engine) { engine.checkState() }
    val checkState by (checkFlow ?: remember { flowOf(null) })
        .collectAsStateWithLifecycle(initialValue = null)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var groupFilter by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var checkKeyword by remember { mutableStateOf("") }
    var loginStates by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var showImport by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf<SourceDialog?>(null) }
    var newGroupText by remember(dialog) { mutableStateOf("") }
    var renameText by remember(dialog) {
        mutableStateOf((dialog as? SourceDialog.RenameGroup)?.oldName.orEmpty())
    }
    var uploadBusy by remember { mutableStateOf(false) }
    var uploadStatus by remember { mutableStateOf<String?>(null) }
    var uploadResultUrl by remember { mutableStateOf<String?>(null) }
    var pendingExportUrls by remember { mutableStateOf<List<String>>(emptyList()) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    fun refreshLoginStates() {
        scope.launch {
            loginStates = runCatching { engine.loginStates() }.getOrDefault(emptyMap())
        }
    }

    LaunchedEffect(engine) { refreshLoginStates() }
    DisposableEffect(lifecycleOwner, engine) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshLoginStates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val urls = pendingExportUrls
        pendingExportUrls = emptyList()
        if (uri != null) {
            scope.launch {
                runCatching {
                    val json = engine.exportSources(urls)
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: error("无法写入所选文件")
                    out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }.onSuccess {
                    toast("导出完成")
                }.onFailure {
                    toast("导出失败：${it.localizedMessage ?: "未知错误"}")
                }
            }
        }
    }

    fun beginExport(urls: List<String>) {
        pendingExportUrls = urls
        exportLauncher.launch("bookSources.json")
    }

    fun startUpload(urls: List<String>) {
        if (uploadBusy) return
        uploadBusy = true
        uploadStatus = "正在上传书源…"
        scope.launch {
            when (val result = engine.uploadSources(urls)) {
                is BookSourceUploadResult.Success -> {
                    uploadBusy = false
                    uploadStatus = null
                    uploadResultUrl = result.url
                }
                is BookSourceUploadResult.Failed -> {
                    uploadBusy = false
                    uploadStatus = "上传失败：${result.message}"
                    toast("上传失败：${result.message}")
                }
            }
        }
    }

    fun applyGroupAssign(urls: List<String>, add: Boolean, group: String) {
        val name = group.trim()
        if (name.isEmpty()) return
        scope.launch {
            if (add) engine.addToGroup(urls, name) else engine.removeFromGroup(urls, name)
            toast(if (add) "已加入分组「$name」" else "已移出分组「$name」")
        }
    }

    val groups = remember(sources) { allSourceGroups(sources) }
    val grouped = remember(sources, groupFilter) { filterBookSources(sources, "", groupFilter) }
    val visible = remember(grouped, query) { matchSourceQuery(grouped, query) }
    val enabledCount = remember(sources) { sources.count { it.enabled } }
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
                TopAction("导入") {
                    importInput = ""
                    showImport = true
                }
                TopAction("更多") { dialog = SourceDialog.More }
                TopAction(if (selecting) "完成" else "选择") {
                    selecting = !selecting
                    if (!selecting) selected = emptySet()
                }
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
            uploadStatus?.let { status ->
                EInkText(
                    text = status,
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
            }
            checkState?.let { state ->
                CheckSummary(state)
            }
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                EInkTextField(
                    value = checkKeyword,
                    onValueChange = { checkKeyword = it },
                    modifier = Modifier.weight(1f),
                    hint = "检测关键词（留空默认 ${DEFAULT_CHECK_KEYWORD}）",
                )
                EInkButton(
                    text = if (checkBusy) "停止检测" else "检测书源",
                    onClick = {
                        if (checkBusy) {
                            engine.stopCheck()
                        } else {
                            val urls = chooseCheckTargets(visible, selected, selecting)
                            if (urls.isEmpty()) {
                                toast("没有可检测的书源")
                            } else {
                                engine.startCheck(urls, effectiveCheckKeyword(checkKeyword))
                            }
                        }
                    },
                    bordered = true,
                    height = 36.dp,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                )
            }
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
                        loggedIn = loginStates[src.url] == true,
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
                        onMoreClick = { dialog = SourceDialog.Actions(src.url) },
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
                    dialog = SourceDialog.DeleteSourcesConfirm(selectedUrls)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = EInkSpacing.s, vertical = EInkSpacing.xs),
                horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                BatchButton("加入分组", selectedUrls.isNotEmpty(), Modifier.weight(1f)) {
                    dialog = SourceDialog.GroupAssign(selectedUrls, add = true)
                }
                BatchButton("移出分组", selectedUrls.isNotEmpty(), Modifier.weight(1f)) {
                    dialog = SourceDialog.GroupAssign(selectedUrls, add = false)
                }
                BatchButton("导出", selectedUrls.isNotEmpty() && !uploadBusy, Modifier.weight(1f)) {
                    beginExport(selectedUrls)
                }
                BatchButton("上传", selectedUrls.isNotEmpty() && !uploadBusy, Modifier.weight(1f)) {
                    startUpload(selectedUrls)
                }
            }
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

    when (val d = dialog) {
        null -> Unit
        is SourceDialog.More -> EInkDialog(
            onDismiss = { dialog = null },
            title = "更多操作",
            showActions = false,
            onClose = { dialog = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs)) {
                DialogActionButton("新建书源", Modifier.fillMaxWidth()) {
                    dialog = null
                    onOpenEdit(null)
                }
                DialogActionButton("分组管理", Modifier.fillMaxWidth()) {
                    dialog = SourceDialog.GroupManager
                }
                DialogActionButton("导出全部书源", Modifier.fillMaxWidth()) {
                    dialog = null
                    beginExport(emptyList())
                }
                DialogActionButton("上传全部书源", Modifier.fillMaxWidth(), enabled = !uploadBusy) {
                    dialog = null
                    startUpload(emptyList())
                }
                DialogActionButton("刷新登录状态", Modifier.fillMaxWidth()) {
                    dialog = null
                    refreshLoginStates()
                    toast("登录状态已刷新")
                }
            }
        }

        is SourceDialog.Actions -> {
            val src = sources.firstOrNull { it.url == d.url }
            val loggedIn = src != null && loginStates[src.url] == true
            EInkDialog(
                onDismiss = { dialog = null },
                title = src?.name ?: "书源操作",
                showActions = false,
                onClose = { dialog = null },
            ) {
                if (src == null) {
                    EInkText("书源已不存在", color = EInkTheme.colorScheme.onSurfaceVariant)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs)) {
                        EInkText(
                            text = src.url,
                            style = EInkTheme.typography.bodyMedium,
                            color = EInkTheme.colorScheme.onSurfaceVariant,
                        )
                        EInkText(
                            text = "分组：${splitSourceGroups(src.group).joinToString("/").ifEmpty { "未分组" }}" +
                                " · ${sourceLoginStatus(src.hasLoginUrl, loggedIn)}",
                            style = EInkTheme.typography.bodyMedium,
                            color = EInkTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                        ) {
                            DialogActionButton("编辑", Modifier.weight(1f)) {
                                dialog = null
                                onOpenEdit(src.url)
                            }
                            DialogActionButton("调试", Modifier.weight(1f)) {
                                dialog = null
                                onOpenDebug(src.url)
                            }
                            if (src.hasLoginUrl) {
                                DialogActionButton(
                                    if (loggedIn) "重新登录" else "登录",
                                    Modifier.weight(1f),
                                ) {
                                    if (!engine.openSourceLogin(src.url)) {
                                        toast("当前宿主不支持登录")
                                    }
                                    dialog = null
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                        ) {
                            DialogActionButton(
                                if (src.enabled) "停用" else "启用",
                                Modifier.weight(1f),
                            ) {
                                dialog = null
                                scope.launch { engine.setEnabled(listOf(src.url), !src.enabled) }
                            }
                            DialogActionButton("加入分组", Modifier.weight(1f)) {
                                dialog = SourceDialog.GroupAssign(listOf(src.url), add = true)
                            }
                            DialogActionButton("移出分组", Modifier.weight(1f)) {
                                dialog = SourceDialog.GroupAssign(listOf(src.url), add = false)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                        ) {
                            DialogActionButton("置顶", Modifier.weight(1f)) {
                                dialog = null
                                scope.launch { engine.moveToEdge(listOf(src.url), true) }
                            }
                            DialogActionButton("置底", Modifier.weight(1f)) {
                                dialog = null
                                scope.launch { engine.moveToEdge(listOf(src.url), false) }
                            }
                            DialogActionButton("删除", Modifier.weight(1f)) {
                                dialog = SourceDialog.DeleteSourcesConfirm(listOf(src.url))
                            }
                        }
                    }
                }
            }
        }

        is SourceDialog.GroupAssign -> EInkDialog(
            onDismiss = { dialog = null },
            title = if (d.add) "加入分组" else "移出分组",
            showActions = false,
            onClose = { dialog = null },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .einkVerticalScroll(),
                verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                EInkText(
                    text = if (d.urls.size > 1) "对选中的 ${d.urls.size} 个书源：" else "选择分组：",
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
                if (groups.isEmpty()) {
                    EInkText(
                        text = "暂无分组",
                        style = EInkTheme.typography.bodyMedium,
                        color = EInkTheme.colorScheme.onSurfaceVariant,
                    )
                }
                groups.forEach { group ->
                    DialogActionButton(group, Modifier.fillMaxWidth()) {
                        applyGroupAssign(d.urls, d.add, group)
                        dialog = null
                    }
                }
                if (d.add) {
                    Spacer(modifier = Modifier.height(EInkSpacing.xs))
                    EInkText("新建分组并加入", style = EInkTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                    ) {
                        EInkTextField(
                            value = newGroupText,
                            onValueChange = { newGroupText = it },
                            modifier = Modifier.weight(1f),
                            hint = "分组名称",
                        )
                        EInkButton(
                            text = "确定",
                            onClick = {
                                applyGroupAssign(d.urls, add = true, group = newGroupText)
                                dialog = null
                            },
                            enabled = newGroupText.isNotBlank(),
                            bordered = true,
                            height = 36.dp,
                            contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                        )
                    }
                }
            }
        }

        is SourceDialog.GroupManager -> EInkDialog(
            onDismiss = { dialog = null },
            title = "分组管理",
            showActions = false,
            onClose = { dialog = null },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .einkVerticalScroll(),
                verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
            ) {
                if (groups.isEmpty()) {
                    EInkText(
                        text = "暂无分组",
                        style = EInkTheme.typography.bodyMedium,
                        color = EInkTheme.colorScheme.onSurfaceVariant,
                    )
                }
                groups.forEach { group ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(EInkSpacing.xs),
                    ) {
                        EInkText(
                            text = group,
                            style = EInkTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        EInkButton(
                            text = "重命名",
                            onClick = { dialog = SourceDialog.RenameGroup(group) },
                            bordered = true,
                            height = 32.dp,
                            contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                        )
                        EInkButton(
                            text = "删除",
                            onClick = { dialog = SourceDialog.DeleteGroupConfirm(group) },
                            bordered = true,
                            height = 32.dp,
                            contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                        )
                    }
                    EInkHorizontalDivider()
                }
            }
        }

        is SourceDialog.RenameGroup -> EInkDialog(
            onDismiss = { dialog = SourceDialog.GroupManager },
            title = "重命名分组",
            confirmText = "保存",
            cancelText = "取消",
            onConfirm = {
                val newName = renameText.trim()
                if (newName.isEmpty()) {
                    toast("分组名称不能为空")
                } else {
                    scope.launch {
                        engine.renameGroup(d.oldName, newName)
                        toast("已重命名为「$newName」")
                    }
                    dialog = SourceDialog.GroupManager
                }
            },
            showActions = true,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs)) {
                EInkText(
                    text = "原分组：${d.oldName}",
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
                EInkTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    modifier = Modifier.fillMaxWidth(),
                    hint = "新分组名称",
                )
            }
        }

        is SourceDialog.DeleteGroupConfirm -> EInkDialog(
            onDismiss = { dialog = SourceDialog.GroupManager },
            title = "删除分组",
            confirmText = "删除",
            cancelText = "取消",
            onConfirm = {
                scope.launch {
                    engine.deleteGroups(listOf(d.name))
                    toast("已删除分组「${d.name}」")
                }
                dialog = SourceDialog.GroupManager
            },
            showActions = true,
        ) {
            EInkText("确定删除分组「${d.name}」？书源不会被删除，只会从该分组移出。")
        }

        is SourceDialog.DeleteSourcesConfirm -> EInkDialog(
            onDismiss = { dialog = null },
            title = "删除书源",
            confirmText = "删除",
            cancelText = "取消",
            onConfirm = {
                dialog = null
                val urls = d.urls
                selected = selected - urls.toSet()
                if (selected.isEmpty()) selecting = false
                scope.launch {
                    engine.deleteSources(urls)
                    toast("已删除 ${urls.size} 个书源")
                }
            },
            showActions = true,
        ) {
            EInkText("确定删除选中的 ${d.urls.size} 个书源？此操作不可恢复。")
        }
    }

    uploadResultUrl?.let { url ->
        EInkDialog(
            onDismiss = { uploadResultUrl = null },
            title = "书源上传成功",
            showActions = false,
            onClose = { uploadResultUrl = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(EInkSpacing.xs)) {
                EInkText(
                    text = "下载/导入地址：",
                    style = EInkTheme.typography.bodyMedium,
                    color = EInkTheme.colorScheme.onSurfaceVariant,
                )
                EInkText(text = url, style = EInkTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(EInkSpacing.xs))
                EInkButton(
                    text = "复制链接",
                    onClick = {
                        clipboard.setText(AnnotatedString(url))
                        toast("已复制链接")
                    },
                    modifier = Modifier.fillMaxWidth(),
                    bordered = true,
                    height = 40.dp,
                )
            }
        }
    }
}

private sealed interface SourceDialog {
    data object More : SourceDialog
    data class Actions(val url: String) : SourceDialog
    data class GroupAssign(val urls: List<String>, val add: Boolean) : SourceDialog
    data object GroupManager : SourceDialog
    data class RenameGroup(val oldName: String) : SourceDialog
    data class DeleteGroupConfirm(val name: String) : SourceDialog
    data class DeleteSourcesConfirm(val urls: List<String>) : SourceDialog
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
    loggedIn: Boolean,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    EInkListItem(
        headline = if (selecting) (if (checked) "■ " else "□ ") + src.name else src.name,
        supportingText = sourceSupportLine(src, loggedIn),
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
                EInkButton(
                    text = "操作",
                    onClick = onMoreClick,
                    onClickLabel = "打开${src.name}操作面板",
                    bordered = true,
                    height = 30.dp,
                    contentPadding = PaddingValues(horizontal = EInkSpacing.s),
                    style = EInkTheme.typography.bodyMedium,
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
private fun DialogActionButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    EInkButton(
        text = label,
        onClick = onClick,
        enabled = enabled,
        bordered = true,
        modifier = modifier,
        height = 38.dp,
        contentPadding = PaddingValues(horizontal = EInkSpacing.s),
        style = EInkTheme.typography.bodyMedium,
    )
}
