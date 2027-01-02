package io.legado.app.eink.app

import io.legado.app.eink.contract.ReaderFontArea
import io.legado.app.eink.contract.ReviewRequest

/**
 * E-Ink 屏幕路由定义。
 *
 * 遵循 E-Ink Design System 规范 §13: 页面切换采用 immediate replacement，
 * 使用 sealed interface + when 分支实现离散状态导航（无动画过渡）。
 */
sealed interface EInkScreen {

    /** 首页（书架/我的 双 Tab，顶部搜索框 + 底部通用操作栏） */
    data object Home : EInkScreen

    data object Search : EInkScreen

    /**
     * 书籍详情。
     *
     * @param fromReader 是否自阅读页进入：点"阅读"仅弹出详情（复用下方既有
     * 阅读页，详情不留在返回栈）；否则点"阅读"新进阅读页（详情保留在栈中，
     * 返回阅读页时可回到详情）
     */
    data class BookDetail(
        val name: String,
        val author: String,
        val bookUrl: String,
        val fromReader: Boolean = false,
    ) : EInkScreen

    /**
     * 目录。
     *
     * @param fromReader 是否自阅读页进入：选章后复用下方既有阅读页（仅弹出目录）；
     * 否则选章后替换栈顶进入阅读页（返回回到目录的上一级，如详情页）
     */
    data class Toc(val bookUrl: String, val fromReader: Boolean = false) : EInkScreen

    /** 阅读器（复用 View 版 ReadBook/ChapterProvider 渲染引擎） */
    data class Reader(val bookUrl: String) : EInkScreen

    /**
     * 原生段评/章评页（替代书源评论 WebView）：由宿主在书源 JS 调
     * `java.showBrowser` 打开墨阅/光遇评论页时发起，压在阅读页之上，
     * 返回即回原阅读位置。
     */
    data class Review(val request: ReviewRequest) : EInkScreen

    /**
     * 正文搜索（入口：阅读页顶栏「搜索」）：在当前书的全部章节中搜索关键词
     * （支持正则），逐章渐进展示命中；点结果跳转到对应章节与位置并返回阅读页。
     */
    data class BookSearch(val bookUrl: String) : EInkScreen

    /** 换源（跨书源搜索并切换当前书籍来源） */
    data class ChangeSource(val bookUrl: String) : EInkScreen

    /** 排版样式调试（逐级展示 EInkTheme.typography） */
    data object ThemeDebug : EInkScreen

    /** 组件预览（Design System Gallery，规范 §72：不依赖产品界面的组件验证面） */
    data object ComponentGallery : EInkScreen

    /**
     * 字体设置（并入原「字体大小」设置：顶部示例文字双预览字号与字体 +
     * 字号拖动条，底部字体文件分页列表；入口在「我的」页与阅读器字体
     * 配置弹层）。
     *
     * 两入口写径与生效流程不同，按 [fromReader] 路由分流（对齐完整模式
     * 两条字体流程）：
     * - 自阅读页进入：阅读字体，按 [area] 分流写入（正文：系统预设三档 +
     *   字体文件；标题 / 页眉 / 页脚：跟随正文 + 字体文件），
     *   点选应用后即返回阅读页（对齐原浮层点选即关的路径）；
     * - 「我的」进入：应用界面字体（完整模式「外观 → 字体」同流程同键），
     *   选完停留本页，界面字体经设置流实时生效，底栏可清除回落默认。
     */
    data class FontSettings(
        val fromReader: Boolean = false,
        val area: ReaderFontArea = ReaderFontArea.BODY,
    ) : EInkScreen

    /**
     * 备份与恢复（入口：「我的 → 备份与恢复」，引擎能力位
     * [io.legado.app.eink.contract.BackupSyncEngine.supportsWebDavManagement]
     * 开启才渲染入口）：WebDAV 五字段配置（与完整模式同一存储）+
     * 同步阅读进度开关（依赖配置生效，自「我的」迁入）+ 测试/备份/恢复
     * 手动闭环；恢复交互为恢复云端最新一份（确认层后执行）。
     */
    data object WebDavSync : EInkScreen

    /**
     * 翻页设置（入口：「我的 → 翻页设置」）：三项翻页输入统一设置面
     * ——音量键翻页/鼠标滚轮翻页开关 + 自定义翻页按键捕获式录入；
     * 预览条与生产判定同源（事件时实时读设置），滚轮与自定义键在
     * eink 模式与音量键同套全局语义（阅读页 + 各分页列表）。
     */
    data object PagingSettings : EInkScreen

    /** 书源管理（入口：「我的 → 书源管理」；宿主注册 BookSourceEngine 才渲染入口）。 */
    data object BookSource : EInkScreen

    /**
     * 高亮规则管理（入口：更多排版设置 → 正文 → 高级 →「高亮规则」；宿主
     * 提供规则数据端口 [io.legado.app.eink.contract.ReaderEngine.highlightRules]
     * 时才有入口）。规则列表（启停、排序）、编辑、预设与导入导出都在本页
     * 内完成，与完整模式同一份数据；自阅读页进入，改动落库后宿主即重排，
     * 返回阅读页看到的就是新效果。
     */
    data object HighlightRules : EInkScreen

    /**
     * 刷新设置（入口：「我的 → 刷新设置」）：当前设备刷新档案（机型 /
     * 后端 / Regal 能力）、自动刷新编排开关、翻页全刷间隔、刷新档位覆盖
     * 与一键全刷。文石机型走原生 Onyx 接口，其它机型按能力回退系统服务 /
     * sysfs 节点 / 无操作。
     */
    data object RefreshSettings : EInkScreen

    /**
     * 替换净化（入口：「我的 → 替换净化」；宿主注册 ReplaceRuleEngine 才
     * 渲染入口）：净化规则列表（搜索/启停/编辑/新建/导入/导出/批量操作）。
     * 规则与完整模式同一份 `replace_rules` 表，落库后宿主即刷新阅读净化
     * 缓存，返回阅读页/重开书籍后按新规则净化正文与标题。
     */
    data object ReplaceRules : EInkScreen

    /**
     * 导入本地书籍（入口：「我的 → 导入本地书籍」；宿主注册
     * LocalBookImportEngine 才渲染入口）：多选书籍文件或选择文件夹批量
     * 导入 TXT/EPUB/UMD/PDF/MOBI/AZW3/MD 等本地书到书架。
     */
    data object LocalBookImport : EInkScreen

    /**
     * 缓存管理（入口：「我的 → 缓存管理」；宿主注册 CacheManageEngine 才渲染）：
     * 各书章节缓存统计（已缓存章数/占用空间）与单本/全部清理。
     */
    data object CacheManage : EInkScreen

    /**
     * 本地备份与恢复（入口：「我的 → 本地备份与恢复」；宿主注册
     * LocalBackupEngine 才渲染）：导出备份 zip 到 SAF 文件夹、从备份文件恢复。
     */
    data object LocalBackup : EInkScreen

    /**
     * 书源编辑（入口：书源管理 → 单源「编辑」/ 更多「新建书源」）：复用宿主
     * 完整模式六组规则字段与 BookSource 数据层；sourceUrl=null 表示新建。
     */
    data class BookSourceEdit(val sourceUrl: String?) : EInkScreen

    /** 书源调试（入口：书源管理 → 单源「操作」→「调试」）：复用宿主 Debug 会话实时日志。 */
    data class BookSourceDebug(val sourceUrl: String) : EInkScreen

    /** 发现页（入口：「我的 → 发现页」；宿主注册 ExploreEngine 才渲染）。 */
    data object Explore : EInkScreen

    /** 订阅源 RSS（入口：「我的 → 订阅源」；宿主注册 RssEngine 才渲染）。 */
    data object Rss : EInkScreen
}
