package io.legado.app.eink.contract

/** 本地备份/恢复结果。 */
sealed interface LocalBackupResult {
    data class Success(val message: String) : LocalBackupResult
    data class Failed(val message: String) : LocalBackupResult
}

/**
 * 本地备份与恢复端口——**可选**端口：未注册 = 宿主无本地备份能力，
 * 「我的 → 本地备份与恢复」入口不渲染，不参与 install 必填校验。
 *
 * 宿主复用完整模式 `Backup` / `Restore` 链路（zip 备份文件，含书架、书源、
 * 净化规则、阅读进度、设置等）。
 */
interface LocalBackupEngine {

    /**
     * 备份到用户选定的文件（SAF CreateDocument 返回的文档 URI）。
     * 宿主先生成 zip 再写入该 URI；不使用目录树授权（部分固件限制树选择）。
     */
    suspend fun backupToUri(documentUri: String): LocalBackupResult

    /** 从备份文件 URI（OpenDocument 选择的 zip）恢复。 */
    suspend fun restoreFromUri(uri: String): LocalBackupResult
}
