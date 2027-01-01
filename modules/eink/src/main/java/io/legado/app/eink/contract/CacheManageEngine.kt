package io.legado.app.eink.contract

/** 单本书的章节缓存统计。 */
data class BookCacheUiModel(
    val bookUrl: String,
    val name: String,
    val cachedChapters: Int,
    val totalChapters: Int,
    val sizeBytes: Long,
)

/**
 * 缓存管理端口——**可选**端口：未注册 = 宿主无缓存管理能力，
 * 「我的 → 缓存管理」入口不渲染，不参与 install 必填校验。
 *
 * 宿主实现复用完整模式的缓存扫描（章节正文缓存 file 判定）与清理仓储；
 * 模块只做统计展示与清理动作编排。
 */
interface CacheManageEngine {

    /** 扫描书架在线书籍的缓存统计（按占用空间降序）；无缓存的书也返回（0 字节）。 */
    suspend fun loadBookCaches(): List<BookCacheUiModel>

    /** 清理单本书的章节/图片缓存。 */
    suspend fun clearBookCache(bookUrl: String): Boolean

    /** 清理全部书籍缓存。 */
    suspend fun clearAllCache(): Boolean
}
