package io.legado.app.eink.contract

import kotlinx.coroutines.flow.Flow

/**
 * 书源管理条目的展示模型（宿主 `book_sources_part` 视图同构的轻量投影）。
 *
 * 字段只含墨水屏书源管理界面的展示与操作所需：标识（[url]）、名称、
 * 分组原始串、启用位与排序键。分组为宿主原样存储的逗号分隔多分组串，
 * 模块按分隔符拆分后用于筛选面板与行内展示（拆分口径见
 * [BookSourceEngine] KDoc 的实现义务）。
 */
data class BookSourceEntryUiModel(
    /** 书源地址（宿主书源体系的唯一标识，也是全部写操作的回传键）。 */
    val url: String,
    /** 书源名称。 */
    val name: String,
    /** 分组原始串（逗号分隔多分组；null/空白 = 未分组）。 */
    val group: String?,
    /** 是否启用（搜索/正文可用性）。 */
    val enabled: Boolean,
    /** 是否配置了登录地址（「登录」入口与「需要登录」筛选的判定键）。 */
    val hasLoginUrl: Boolean,
    /** 手动排序号（置顶/置底与手动排序的比较键）。 */
    val customOrder: Int,
    /** 智能排序权重。 */
    val weight: Int,
    /** 最后更新时间（毫秒 epoch，「更新时间」排序用）。 */
    val lastUpdateTime: Long,
    /** 响应时间（毫秒，「响应时间」排序用；宿主默认 180000）。 */
    val respondTime: Long,
)

/** 批量检测中单类失败的数量（报错降噪：只给分类计数，不逐条展示原始报错）。 */
data class BookSourceCheckFailureCount(val label: String, val count: Int)

/** 书源批量检测的降噪状态投影。 */
data class BookSourceCheckUiState(
    val running: Boolean = false,
    val total: Int = 0,
    val completed: Int = 0,
    val currentSourceName: String = "",
    val succeeded: Int = 0,
    val failed: Int = 0,
    val cancelled: Int = 0,
    val failureSummary: List<BookSourceCheckFailureCount> = emptyList(),
)

/** 书源导入结果（URL / 文件 URI / JSON 文本）。 */
sealed interface BookSourceImportResult {
    data class Success(val total: Int, val added: Int, val updated: Int) : BookSourceImportResult
    data class Failed(val message: String) : BookSourceImportResult
}

/**
 * 书源管理端口——**可选**端口：未注册 = 宿主无书源管理能力，
 * 「我的 → 书源管理」入口不渲染，不参与 install 必填校验。
 *
 * 职责边界：模块书源管理屏保留浏览编排（搜索/筛选/排序/选择的纯函数
 * 组合与批量动作的分发）；宿主实现负责真实数据源（Room flow）、
 * 写操作（启停/排序/删除的级联语义）与登录界面承载：
 *
 * ```text
 * sourceEntries() ─► Room book_sources_part flow（模块 collect 全量，
 *                     自行筛选排序——列表口径单一，不把筛选下推 DAO）
 * setEnabled / moveToEdge / deleteSources ─► 宿主事务化写
 * loginStates() ─► 登录信息存在性快照（非 flow，模块在进入/回前台时拉取）
 * openSourceLogin(url) ─► 宿主登录界面（表单/WebView/验证码全由宿主承载）
 * ```
 *
 * 写操作与展示解耦：写完成后 Room flow 自动回流新列表，模块不做乐观
 * 更新（墨水屏按压反色已提供即时反馈，DB 回流的一轮刷新可接受）。
 */
interface BookSourceEngine {

    /**
     * 全部书源条目（含禁用），按宿主默认顺序（customOrder 升序）发射。
     *
     * 宿主实现义务：响应式 Flow（Room invalidation 驱动），写操作后
     * 自动重发新列表；条目不得过滤禁用源（筛选是模块侧职责）。
     */
    fun sourceEntries(): Flow<List<BookSourceEntryUiModel>>

    /**
     * 登录状态快照：key = 书源地址，value = 是否已保存登录信息
     * （宿主 CacheManager `userInfo_<key>` 的存在性口径）。
     *
     * 只需覆盖配置了登录地址的书源（其余条目模块按「不可登录」处理）。
     * 登录信息存储不是 Room 表、无失效通知——模块在进入页面与从登录
     * 界面返回（ON_RESUME）时重新拉取合并。
     */
    suspend fun loginStates(): Map<String, Boolean>

    /**
     * 批量启用/禁用书源（纯 DB 位更新，可逆）。
     *
     * 宿主实现义务：事务化批量更新；不存在的 url 静默跳过。
     */
    suspend fun setEnabled(urls: List<String>, enabled: Boolean)

    /**
     * 批量启用/禁用书源的「发现页」（enabledExplore 位，纯 DB 位更新，
     * 可逆；影响完整模式发现页的数据源集合）。
     *
     * 宿主实现义务：事务化批量更新；不存在的 url 静默跳过。
     */
    suspend fun setExploreEnabled(urls: List<String>, enabled: Boolean)

    /**
     * 批量置顶/置底：按当前 manual 序取边界偏移重排 customOrder
     * （对齐宿主「置顶所选/置底所选」语义：选中项作为整块移到
     * 全表最前/最后，块内保持原相对顺序）。
     *
     * 宿主实现义务：序号越界（±99999）或出现重复序号时按宿主既有
     * 逻辑全表重排；不存在的 url 静默跳过。
     */
    suspend fun moveToEdge(urls: List<String>, toTop: Boolean)

    /**
     * 批量删除书源。
     *
     * 宿主实现义务：对齐宿主删除语义——事务内级联删除源变量缓存与
     * 选中源配置，**不可恢复**；模块侧必须经用户确认后调用。
     */
    suspend fun deleteSources(urls: List<String>)

    /**
     * 打开宿主的书源登录界面（表单模式 / WebView 模式 / 验证码流程
     * 全部由宿主 UI 承载，模块不感知）。
     *
     * 登录完成后用户返回，模块经 ON_RESUME 重拉 [loginStates] 刷新
     * 「已登录」状态。返回 false = 宿主无登录界面能力（模块提示），
     * true = 已发起（宿主界面覆盖在本界面之上）。
     */
    fun openSourceLogin(sourceKey: String): Boolean

    /**
     * 导入书源：输入可以是 http(s) 地址、content/file URI、或直接粘贴的 JSON
     * 文本；宿主负责解析（含远端 URL 清单递归拉取）与落库（存在则覆盖）。
     * 默认实现返回失败，旧宿主无需改动即可编译。
     */
    suspend fun importSources(input: String): BookSourceImportResult =
        BookSourceImportResult.Failed("当前宿主不支持书源导入")

    /** 批量检测状态流；默认 null = 宿主不提供检测能力（入口隐藏检测动作）。 */
    fun checkState(): Flow<BookSourceCheckUiState>? = null

    /** 发起批量检测（宿主侧服务：可继续后台运行，模块只读状态并可请求停止）。 */
    fun startCheck(urls: List<String>, keyword: String = "我的") {}

    /** 请求停止正在进行的批量检测。 */
    fun stopCheck() {}

    // ---- 分组增删改（对齐宿主分组操作语义，写入后 Room flow 自动回流）----

    /** 将书源批量加入分组（逗号分隔多分组，去重）。 */
    suspend fun addToGroup(urls: List<String>, group: String) {}

    /** 将书源批量移出分组。 */
    suspend fun removeFromGroup(urls: List<String>, group: String) {}

    /** 重命名分组：oldName 全部替换为 newName（newName 空白等价删除该分组标记）。 */
    suspend fun renameGroup(oldName: String, newName: String) {}

    /** 批量删除分组（从所有书源的分组串中移除）。 */
    suspend fun deleteGroups(groups: List<String>) {}

    // ---- 导出 / 上传 ----

    /** 导出书源为 JSON 文本；urls 为空 = 全部。默认返回空数组。 */
    suspend fun exportSources(urls: List<String> = emptyList()): String = "[]"

    /** 上传书源（直链上传服务）；urls 为空 = 全部。 */
    suspend fun uploadSources(urls: List<String> = emptyList()): BookSourceUploadResult =
        BookSourceUploadResult.Failed("当前宿主不支持上传书源")

    // ---- 编辑（复用宿主 BookSource 数据层与字段分组）----

    /** 读取书源编辑快照；sourceUrl=null 表示新建书源。 */
    suspend fun loadSourceForEdit(sourceUrl: String?): BookSourceEditSnapshot =
        BookSourceEditSnapshot(originalUrl = sourceUrl, fields = emptyList())

    /** 保存书源编辑结果（校验名称/地址，失效旧缓存并落库）。 */
    suspend fun saveSourceEdit(snapshot: BookSourceEditSnapshot): BookSourceEditSaveResult =
        BookSourceEditSaveResult.Failed("当前宿主不支持编辑书源")

    // ---- 调试 ----

    /** 调试页预设条目（搜索关键词 / 系统 / 发现分类）。 */
    suspend fun debugPresets(sourceUrl: String): List<BookSourceDebugPreset> = emptyList()

    /** 启动一次书源调试，返回事件流；取消收集即停止会话。null = 宿主不支持。 */
    fun debug(
        sourceUrl: String,
        target: BookSourceDebugTarget,
        query: String,
    ): Flow<BookSourceDebugEventUi>? = null
}


/** 书源编辑字段页签（与宿主完整模式六组规则字段一一对应）。 */
enum class BookSourceEditTab(val title: String) {
    Base("基础"),
    Search("搜索"),
    Explore("发现"),
    Info("详情"),
    Toc("目录"),
    Content("正文"),
}

/** 书源编辑单字段（path 为宿主 BookSource JSON 路径，如 ruleSearch.name）。 */
data class BookSourceEditField(
    val tab: BookSourceEditTab,
    val path: String,
    val label: String,
    val value: String,
)

/** 书源编辑表单快照（新建书源时 originalUrl=null、fields 为全部空值）。 */
data class BookSourceEditSnapshot(
    val originalUrl: String?,
    val fields: List<BookSourceEditField>,
    val enabled: Boolean = true,
    val enabledExplore: Boolean = true,
    val enabledCookieJar: Boolean = true,
    val eventListener: Boolean = false,
    val customButton: Boolean = false,
    val bookSourceType: Int = 0,
)

/** 书源编辑保存结果。 */
sealed interface BookSourceEditSaveResult {
    data class Success(val sourceUrl: String) : BookSourceEditSaveResult
    data class Failed(val message: String) : BookSourceEditSaveResult
}

/** 书源直链上传结果。 */
sealed interface BookSourceUploadResult {
    data class Success(val url: String) : BookSourceUploadResult
    data class Failed(val message: String) : BookSourceUploadResult
}

/** 书源调试目标（对应宿主 Debug 会话 key 前缀）。 */
enum class BookSourceDebugTarget(val title: String) {
    Search("搜索"),
    Explore("发现"),
    Info("详情"),
    Toc("目录"),
    Content("正文"),
}

/** 书源调试事件类型（镜像宿主 Debug.EventKind）。 */
enum class BookSourceDebugEventKind {
    Message, SearchSource, InfoSource, TocSource, ContentSource, Error, Completed
}

/** 调试日志条目。 */
data class BookSourceDebugEventUi(
    val kind: BookSourceDebugEventKind,
    val message: String,
    val elapsedMillis: Long,
)

/** 调试预设（宿主完整模式调试页示例条目：搜索关键词 / 系统 / 发现分类）。 */
data class BookSourceDebugPreset(
    val title: String,
    val target: BookSourceDebugTarget,
    val value: String,
)
