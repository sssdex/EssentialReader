package io.legado.app.eink.bridge

import androidx.core.net.toUri
import io.legado.app.eink.contract.LocalBackupEngine
import io.legado.app.eink.contract.LocalBackupResult
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.Restore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/**
 * 本地备份与恢复端口实现。
 *
 * 备份：复用完整模式 [Backup.backupLocked]（mode = local）生成 zip 到应用
 * 私有导出目录，再把 zip 字节写入用户经 SAF `CreateDocument` 选定的文档
 * URI——避免部分墨水屏固件（如 Leaf5）禁止 SAF 目录树选择内部存储文件夹
 * 的限制。恢复：复用完整模式 [Restore.restore]（zip URI）。
 */
internal object LocalBackupEngineImpl : LocalBackupEngine {

    override suspend fun backupToUri(documentUri: String): LocalBackupResult =
        withContext(Dispatchers.IO) {
            runCatching {
                val exportDir = File(appCtx.cacheDir, "backup_export")
                if (exportDir.exists()) exportDir.deleteRecursively()
                exportDir.mkdirs()
                Backup.backupLocked(appCtx, exportDir.absolutePath, mode = "local")
                val zip = exportDir.listFiles()
                    ?.firstOrNull { it.isFile && it.name.endsWith(".zip", ignoreCase = true) }
                    ?: error("未生成备份文件")
                val out = appCtx.contentResolver.openOutputStream(documentUri.toUri())
                    ?: error("无法写入所选文件")
                out.use { os -> zip.inputStream().use { it.copyTo(os) } }
                zip.name
            }.fold(
                onSuccess = { LocalBackupResult.Success("备份完成：$it") },
                onFailure = { LocalBackupResult.Failed(it.localizedMessage ?: "备份失败") },
            )
        }

    override suspend fun restoreFromUri(uri: String): LocalBackupResult =
        withContext(Dispatchers.IO) {
            runCatching {
                Restore.restore(appCtx, uri.toUri())
            }.fold(
                onSuccess = { LocalBackupResult.Success("恢复完成") },
                onFailure = { LocalBackupResult.Failed(it.localizedMessage ?: "恢复失败") },
            )
        }
}
