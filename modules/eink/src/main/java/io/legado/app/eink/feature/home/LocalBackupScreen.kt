package io.legado.app.eink.feature.home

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.legado.app.eink.contract.EInkEngineRegistry
import io.legado.app.eink.contract.LocalBackupResult
import io.legado.app.eink.designsystem.content.EInkText
import io.legado.app.eink.designsystem.control.EInkButton
import io.legado.app.eink.designsystem.navigation.EInkTopBar
import io.legado.app.eink.designsystem.theme.EInkSpacing
import io.legado.app.eink.designsystem.theme.EInkTheme
import kotlinx.coroutines.launch

/**
 * 本地备份与恢复页（入口：「我的 → 本地备份与恢复」，宿主注册
 * LocalBackupEngine 才显示）。
 * 备份：选择文件夹（SAF 目录树）写 zip 备份；恢复：选择备份 zip 文件恢复。
 */
@Composable
fun LocalBackupRoute(onBack: () -> Unit) {
    val engine = EInkEngineRegistry.localBackupEngine
    if (engine == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(EInkTheme.colorScheme.background),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EInkText("当前宿主不支持本地备份")
                Spacer(modifier = Modifier.height(EInkSpacing.m))
                EInkButton(text = "返回", onClick = onBack)
            }
        }
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun runTask(block: suspend () -> LocalBackupResult) {
        if (busy) return
        busy = true
        scope.launch {
            val result = runCatching { block() }.getOrElse {
                LocalBackupResult.Failed(it.localizedMessage ?: "操作失败")
            }
            val text = when (result) {
                is LocalBackupResult.Success -> result.message
                is LocalBackupResult.Failed -> "失败：${result.message}"
            }
            message = text
            busy = false
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }

    val saveFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            runTask { engine.backupToUri(uri.toString()) }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runTask { engine.restoreFromUri(uri.toString()) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(EInkTheme.colorScheme.background),
    ) {
        EInkTopBar(title = "本地备份与恢复", onBack = onBack, actions = {})
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(EInkSpacing.m),
        ) {
            EInkText(
                text = "备份",
                style = EInkTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            EInkText(
                text = "将书架、书源、替换净化、阅读进度与设置等导出为 zip 备份文件。点击按钮选择保存位置。",
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.s))
            EInkButton(
                text = "选择保存位置并备份",
                onClick = { saveFilePicker.launch("backup.zip") },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                height = 44.dp,
            )

            Spacer(modifier = Modifier.height(EInkSpacing.xl))
            EInkText(
                text = "恢复",
                style = EInkTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.xs))
            EInkText(
                text = "从本地备份文件（.zip）恢复数据；同名数据会被备份内容覆盖，请谨慎操作。",
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(EInkSpacing.s))
            EInkButton(
                text = "选择备份文件并恢复",
                onClick = { filePicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                height = 44.dp,
            )

            Spacer(modifier = Modifier.height(EInkSpacing.m))
            EInkText(
                text = when {
                    busy -> "正在处理，请稍候…"
                    message != null -> message!!
                    else -> "尚未执行操作"
                },
                style = EInkTheme.typography.bodyMedium,
                color = EInkTheme.colorScheme.onSurface,
            )
        }
    }
}
