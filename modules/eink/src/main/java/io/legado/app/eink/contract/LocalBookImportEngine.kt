package io.legado.app.eink.contract

/** 本地书籍导入结果：成功本数（含更新已有同名书）/ 失败文件数与文件名。 */
data class LocalBookImportResult(
    val total: Int,
    val imported: Int,
    val failed: Int,
    val failedFiles: List<String> = emptyList(),
)

/**
 * 本地书籍导入端口——**可选**端口：未注册 = 宿主无本地导入能力，
 * 「我的 → 导入本地书籍」入口不渲染，不参与 install 必填校验。
 *
 * 职责边界：模块只做入口与结果展示；宿主负责解析文件/文件夹（SAF 树）、
 * 校验格式、写入书架（房间表与持久化 URI 授权），导入后书架 Room flow
 * 自动回流刷新。
 */
interface LocalBookImportEngine {

    /** 导入选中的书籍文件 URI（可多个；支持 TXT/EPUB/UMD/PDF/MOBI/AZW3/MD 与压缩包）。 */
    suspend fun importFiles(uris: List<String>): LocalBookImportResult

    /** 递归扫描并导入 SAF 目录树（OpenDocumentTree 返回的 tree URI）下的全部书籍文件。 */
    suspend fun importFolderTree(treeUri: String): LocalBookImportResult
}
