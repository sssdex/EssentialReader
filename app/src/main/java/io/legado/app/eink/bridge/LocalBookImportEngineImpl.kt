package io.legado.app.eink.bridge

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import io.legado.app.eink.contract.LocalBookImportEngine
import io.legado.app.eink.contract.LocalBookImportResult
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.takePersistablePermissionSafely
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/**
 * 本地书籍导入端口实现。
 *
 * 单文件/多文件：逐 URI 调用 [LocalBook.importFiles]（支持 txt/epub/umd/pdf/
 * mobi/azw3/md 与压缩包；已有同名书更新、失效记录重绑与分章解析全部复用
 * 完整模式导入链路），先持久化读权限以便重启后仍可打开。
 * 文件夹：SAF 树递归收集受支持扩展名的文件再批量导入；空/全失败等异常
 * 按文件归属计入 failedFiles，不向上抛。
 */
internal object LocalBookImportEngineImpl : LocalBookImportEngine {

    private val supportedRegex = Regex(
        ".*\\.(txt|epub|umd|pdf|mobi|azw3|azw|md|markdown|zip|cbz|rar|7z)$",
        RegexOption.IGNORE_CASE,
    )

    override suspend fun importFiles(uris: List<String>): LocalBookImportResult =
        withContext(Dispatchers.IO) {
            val parsed = uris.mapNotNull { runCatching { it.toUri() }.getOrNull() }
            importAll(parsed)
        }

    override suspend fun importFolderTree(treeUri: String): LocalBookImportResult =
        withContext(Dispatchers.IO) {
            val uri = runCatching { treeUri.toUri() }.getOrNull()
                ?: return@withContext LocalBookImportResult(0, 0, 1, listOf(treeUri))
            runCatching {
                appCtx.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            val root = runCatching { DocumentFile.fromTreeUri(appCtx, uri) }.getOrNull()
                ?: return@withContext LocalBookImportResult(0, 0, 1, listOf(treeUri))
            val files = mutableListOf<Uri>()
            collectBookFiles(root, files)
            importAll(files)
        }

    private fun collectBookFiles(dir: DocumentFile, out: MutableList<Uri>) {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            val name = child.name ?: continue
            if (child.isDirectory) {
                collectBookFiles(child, out)
            } else if (supportedRegex.matches(name)) {
                out.add(child.uri)
            }
        }
    }

    private fun importAll(uris: List<Uri>): LocalBookImportResult {
        if (uris.isEmpty()) return LocalBookImportResult(0, 0, 0)
        var imported = 0
        val failed = mutableListOf<String>()
        for (uri in uris) {
            runCatching { uri.takePersistablePermissionSafely(appCtx) }
            val name = displayName(uri) ?: uri.lastPathSegment ?: uri.toString()
            runCatching { LocalBook.importFiles(uri) }
                .onSuccess { books -> imported += books.size }
                .onFailure { failed += name }
        }
        return LocalBookImportResult(
            total = imported + failed.size,
            imported = imported,
            failed = failed.size,
            failedFiles = failed,
        )
    }

    private fun displayName(uri: Uri): String? = runCatching {
        appCtx.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()
}
