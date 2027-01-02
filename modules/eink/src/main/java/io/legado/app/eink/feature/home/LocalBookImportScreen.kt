package io.legado.app.eink.feature.home

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.contract.LocalBookImportResult
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.launch

/**
 * 本地书籍导入页（入口：「我的 → 导入本地书籍」，宿主注册
 * LocalBookImportEngine 才显示）。
 *
 * 两个入口：多选文件（SAF OpenMultipleDocuments，按扩展名过滤）与选择
 * 文件夹递归导入（OpenDocumentTree）；导入成功后书架 Room flow 自动刷新，
 * 返回书架即可看到新书。导入结果（成功/失败本数与失败文件名）在页内展示。
 */
@Composable
fun LocalBookImportRoute(onBack: () -> Unit) {
    val engine = EInkEngineRegistry.localBookImportEngine
    if (engine == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EInkTheme.colorScheme.background),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持本地导入")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<LocalBookImportResult?>(null) }

    fun runImport(block: suspend () -> LocalBookImportResult) {
        if (busy) return
        busy = true
        scope.launch {
            val outcome = runCatching { block() }.getOrElse { error ->
                LocalBookImportResult(
                    total = 0,
                    imported = 0,
                    failed = 1,
                    failedFiles = listOf(error.message ?: "导入失败"),
                )
            }
            result = outcome
            busy = false
            Toast.makeText(context, localBookImportSummary(outcome), Toast.LENGTH_SHORT).show()
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            val supported = uris.filter { uri ->
                val name = queryDisplayName(context, uri) ?: uri.lastPathSegment.orEmpty()
                isSupportedLocalBookFile(name)
            }
            if (supported.isEmpty()) {
                Toast.makeText(context, "未选择支持的书籍文件", Toast.LENGTH_SHORT).show()
            } else {
                runImport { engine.importFiles(supported.map { it.toString() }) }
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runImport { engine.importFolderTree(uri.toString()) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(
            title = "导入本地书籍",
            onBack = onBack,
            actions = {},
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(EInkSpacing.m),
        ) {
            EInkText(
                text = "支持 TXT、EPUB、UMD、PDF、MOBI、AZW3、MD、FB2、HTML、DOCX 等格式（以及含书籍的 zip/cbz/rar/7z 压缩包）。导入后书籍会出现在书架，可直接阅读。",
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.m))
            EInkButton(
                text = "选择书籍文件（可多选）",
                onClick = {
                    filePicker.launch(
                        arrayOf(
                            "text/plain", "text/markdown", "text/html", "application/xhtml+xml",
                            "application/x-fictionbook+xml", "application/epub+zip", "application/pdf",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/x-mobipocket-ebook", "application/vnd.amazon.ebook",
                            "application/zip", "application/x-rar-compressed",
                            "application/x-7z-compressed", "application/octet-stream",
                        )
                    )
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                height = 44.dp,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.s))
            EInkButton(
                text = "选择文件夹并导入全部",
                onClick = { folderPicker.launch(null) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                height = 44.dp,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.m))
            EInkText(
                text = when {
                    busy -> "正在导入，请稍候…"
                    result != null -> buildImportResultText(result!!)
                    else -> "尚未导入文件"
                },
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurface,
            )
        }
    }
}

private fun buildImportResultText(result: LocalBookImportResult): String = buildString {
    append("上次导入：")
    append(localBookImportSummary(result))
    if (result.failedFiles.isNotEmpty()) {
        append("\n失败文件：")
        append(result.failedFiles.joinToString("、"))
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver
        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}.getOrNull()

/** 支持的本地书籍/压缩包扩展名（与宿主导入链路 `AppPattern.bookFileRegex` 口径一致并含压缩包）。 */
internal val SUPPORTED_LOCAL_BOOK_REGEX = Regex(
    ".*\\.(txt|epub|umd|pdf|mobi|azw3|azw|md|markdown|fb2|html|htm|xhtml|docx|zip|cbz|rar|7z)$",
    RegexOption.IGNORE_CASE,
)

internal fun isSupportedLocalBookFile(name: String): Boolean =
    SUPPORTED_LOCAL_BOOK_REGEX.matches(name.trim())

internal fun localBookImportSummary(result: LocalBookImportResult): String = buildString {
    append("成功 ${result.imported} 本")
    if (result.failed > 0) append("，失败 ${result.failed} 本")
}
