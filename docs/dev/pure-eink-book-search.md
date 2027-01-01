# 正文搜索（P1-G）

对应版本 `v0.1.8-p1g`，基于 `v0.1.7-p1f`。

## 端口与宿主实现

- 新增 `eink-lib/.../contract/BookSearchEngine.kt`：
  - `BookSearchResultUiModel`（chapterIndex / chapterTitle / resultText /
    queryIndexInResult / matchLength / queryIndexInChapter /
    resultCountWithinChapter / progressPercent）
  - `search(bookUrl, query, regex): Flow<List<BookSearchResultUiModel>>`
  - `saveHistory(bookUrl, query)`（默认无操作）
- `EInkEngineRegistry.install` 新增可选参数 `bookSearchEngine` 与 getter。
- 新增 `app/.../eink/bridge/BookSearchEngineImpl.kt`：复用完整模式
  `SearchContentRepository`（beginSearch + 逐章渐进 search，净化规则/简繁/
  正则超时保护与阅读页语义坐标一致），模型投影；搜索历史经仓储落库（失败
  静默）；空查询/书不存在返回空。
- `EInkBridge.install(...)` 传入 `BookSearchEngineImpl`。

## 模块页面与入口

- `EInkScreen.BookSearch(bookUrl)` 路由；`ReaderScreen` 的 `ReaderRoute` 新增
  `onOpenBookSearch: (String) -> Unit`，阅读页顶栏 `ReaderTopBar` 新增「搜索」
  图标（`eink_ic_search`，位于加书签与换源之间），点击先收起操作条再进入
  搜索页。
- 新增 `eink-lib/.../feature/booksearch/BookSearchScreen.kt`：
  - 顶栏返回 + 输入框（IME 搜索键触发）+「搜索」按钮；
  - 「正则：开/关」切换；
  - 状态行：未搜索提示 / 正在搜索（已找到 N 处）/ 共找到 N 处 / 未找到 /
    错误信息；
  - 结果列表（LazyColumn）：章节标题 + 进度百分比 + 结果片段（命中区间
    加粗 + 下划线，`buildSearchResultAnnotated` 越界自动收敛）；
  - 点击结果：`tocEngine.saveReadingProgress` 落库 → 当前阅读会话
    `readerEngine.jumpToPosition(chapterIndex, queryIndexInChapter)` → 返回阅读页
    （与目录跳转同链路，避免 pop 后恢复旧进度）。
- 纯函数 `buildSearchResultAnnotated` 单测：`BookSearchUiLogicTest`。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache` `BUILD SUCCESSFUL
  in 1m 40s`（含新增 `BookSearchUiLogicTest`）。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL`
  （构建耗时较长，超过 10 分钟超时后在后台完成，APK 更新时间 16:27）。
- 文石 Leaf5 真机：
  - 打开书籍进入阅读页并展开操作条：顶栏显示「加书签 / 搜索 / 换源 / 刷新 /
    缓存」5 个动作，无溢出；点击「搜索」进入「搜索正文」页。
  - 搜索页渲染：返回 + 标题「搜索正文」+ 输入框（提示「输入关键词」）+
    「搜索」按钮 +「正则：关」+ 状态「输入关键词后点击搜索」+ 空态
    「输入关键词开始搜索」；返回键回到阅读页，无 FATAL EXCEPTION。

## 未完成 / 未验证

- 真机未能通过 adb 注入文本（本机 `input text`/字母 keyevent 注入 Compose
  输入框不生效），因此「输入关键词 → 逐章结果 → 点击跳转」交互路径未在
  真机实际点击验证；宿主搜索复用完整模式 `SearchContentRepository`，模块侧
  仅做了保存/跳转编排与结果高亮纯函数单测。
- 搜索结果页的阅读位置跳转依赖会话存在（仅从阅读页进入搜索），未添加非
  会话场景（如详情页直接搜索）入口。
