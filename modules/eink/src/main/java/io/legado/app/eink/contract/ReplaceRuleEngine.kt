package io.legado.app.eink.contract

import kotlinx.coroutines.flow.Flow

/**
 * 替换净化规则展示模型（宿主 `replace_rules` 表的轻量投影）。
 *
 * [pattern] / [replacement] 为宿主原样存储的匹配串与替换串；[isRegex] = true 时
 * [pattern] 为正则表达式。排序按宿主 `sortOrder` 升序。
 */
data class ReplaceRuleEntryUiModel(
    val id: Long,
    val name: String,
    val group: String?,
    val pattern: String,
    val replacement: String,
    val scope: String?,
    val scopeTitle: Boolean,
    val scopeContent: Boolean,
    val excludeScope: String?,
    val enabled: Boolean,
    val isRegex: Boolean,
    val order: Int,
)

/** 新建/编辑净化规则的草稿（[id] = null 表示新建）。 */
data class ReplaceRuleDraft(
    val id: Long? = null,
    val name: String = "",
    val group: String = "",
    val pattern: String = "",
    val replacement: String = "",
    val scope: String = "",
    val scopeTitle: Boolean = false,
    val scopeContent: Boolean = true,
    val excludeScope: String = "",
    val enabled: Boolean = true,
    val isRegex: Boolean = true,
)

/** 净化规则导入结果（JSON 文本 / 文件 URI / http(s) 地址）。 */
sealed interface ReplaceRuleImportResult {
    data class Success(val total: Int, val added: Int, val updated: Int) : ReplaceRuleImportResult
    data class Failed(val message: String) : ReplaceRuleImportResult
}

/**
 * 替换净化端口——**可选**端口：未注册 = 宿主无净化规则能力，
 * 「我的 → 替换净化」入口不渲染，不参与 install 必填校验。
 *
 * 职责边界：模块仅做展示与编辑编排（搜索/选择/草稿弹框），宿主实现负责
 * Room flow、校验、写库与净化缓存失效（宿主 `ReplaceRuleRepository` 的
 * 写入路径在落库后调用 `ContentProcessor.upReplaceRules()`，阅读侧下一次
 * 装载/刷新章节即按新规则生效）。
 *
 * 写操作完成由 Room flow 回流刷新列表，模块不做乐观更新（同书源管理）。
 */
interface ReplaceRuleEngine {

    /** 全部规则（含停用），按宿主排序（`sortOrder` 升序）发射。 */
    fun ruleEntries(): Flow<List<ReplaceRuleEntryUiModel>>

    /** 批量启用/停用规则。 */
    suspend fun setEnabled(ids: List<Long>, enabled: Boolean)

    /** 批量置顶/置底（块内保持原相对顺序）。 */
    suspend fun moveToEdge(ids: List<Long>, toTop: Boolean)

    /** 批量删除规则（不可恢复，模块须经用户确认后调用）。 */
    suspend fun delete(ids: List<Long>)

    /**
     * 保存草稿（新建或按 [ReplaceRuleDraft.id] 更新）。
     *
     * @return null = 保存成功（已落库并刷新阅读净化缓存）；
     *   非 null = 校验失败原因（匹配内容为空 / 正则非法 / 标题正文均未勾选）。
     */
    suspend fun save(draft: ReplaceRuleDraft): String?

    /**
     * 导入规则：支持直接粘贴的 JSON（数组或单对象）、`content://` 文件 URI、
     * http(s) 链接文本；同 id 覆盖、新 id 新增。默认实现返回失败。
     */
    suspend fun importRules(text: String): ReplaceRuleImportResult =
        ReplaceRuleImportResult.Failed("当前宿主不支持净化规则导入")

    /** 导出为宿主同格式 JSON 文本；[ids] = null 导出全部规则。 */
    suspend fun exportRules(ids: List<Long>? = null): String = "[]"
}
