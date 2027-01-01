# 发现页与订阅源 RSS（P1-J）

对应版本 `v0.1.11-p1j`，基于 `v0.1.10-p1i2`。

## 端口与宿主实现

- 新增 `contract/ExploreEngine.kt`：
  - `ExploreSourceUiModel(url, name, group)`、`ExploreKindUiModel(title, url)`、
    `ExploreBookUiModel(bookUrl, name, author, kind, intro, coverUrl, origin, originName)`；
  - `sources(): Flow<List<ExploreSourceUiModel>>`（启用发现且有 `exploreUrl` 的书源）、
    `kinds(sourceUrl)`、`explore(sourceUrl, kindUrl, page)`。
- 新增 `contract/RssEngine.kt`：
  - `RssSourceUiModel(url, name, group)`、`RssSortUiModel(title, url)`、
    `RssArticleUiModel(origin, sort, title, link, pubDate, description, image)`、
    `RssArticlesPage(articles, hasMore)`；
  - `sources()`（启用订阅源）、`sorts(sourceUrl)`、`articles(sourceUrl, sortTitle, sortUrl, page)`、
    `articleContent(sourceUrl, article)`（HTML 转纯文本）。
- 新增 `app/.../eink/bridge/ExploreRssEngines.kt`：
  - `ExploreEngineImpl`：`BookSourceRepository.flowExploreSources/getBookSource` +
    `BookSource.exploreKinds()` + `WebBook.exploreBookAwait` 映射；
  - `RssEngineImpl`：`RssRepository.getEnabledSources` +
    `RssSource.sortUrls()` + `Rss.getArticlesAwait` + `Rss.getContentAwait`
    （`HtmlCompat.fromHtml` 转文本并收敛空行）。
- `EInkEngineRegistry.install` 新增可选参数 `exploreEngine` / `rssEngine` 与 getter；
  `EInkBridge.install` 装配两个实现。

## 模块页面

- 新增 `feature/explore/ExploreScreen.kt`（路由 `EInkScreen.Explore`，入口「我的 → 发现页」）：
  - 顶栏「书源」弹框切换启用发现的源（滚动列表）；
  - 分类 chips 横向滚动；状态行显示当前书源/状态/条数；
  - 书籍列表（书名 + 作者 · 分类），点击跳转 `EInkScreen.BookDetail`；
  - 底部「上一页 / #页 / 下一页」分页。
- 新增 `feature/rss/RssScreen.kt`（路由 `EInkScreen.Rss`，入口「我的 → 订阅源」）：
  - 顶栏「订阅源」弹框切换启用订阅源；分类/排序 chips；分页文章列表
    （标题 + 日期 · 摘要）；
  - 点击文章进入页内正文页（标题/日期/纯文本正文，返回回列表）；
  - 底部「上一页 / #页 / 下一页」分页。
- `EInkScreen` / `EInkApp` / `HomeRoute` / `MineScreen` 接线；入口由端口
  `exploreEngine != null` / `rssEngine != null` 门控。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache` `BUILD SUCCESSFUL in
  1m 27s`。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL in
  9m 39s`（修正 `RssSource.sortUrls` 导入后）。
- 文石 Leaf5 真机（debug 包，主题锁定修复后的日间界面）：
  - 「我的」页出现「发现页」「订阅源」两个入口（位于书源管理之后）；
  - 发现页：默认选中首个发现书源「含遇見(加发现页)」，显示分类 chips
    （玄幻/武侠/都市/历史/科幻/悬疑/言情/完本），加载失败时显示
    `加载失败：Error: 書籍詳情解析失敗…`（该源站规则/服务问题，非界面异常）；
  - 通过右上「书源」选择器切到「番茄小说」→ 显示
    `当前书源：番茄小说 · 第 1 页 · 16 本`，分类 chips 为榜单/穿越/系统/都市等，
    列出 16 本书（书名 + 作者 · 分类）与「上一页 / #1 / 下一页」；
  - 订阅源页：默认显示 `当前：方寸 · 第 1 页 · 2 篇`，分类 chips
    寻书/找源/工具/夸克热搜，列出文章；点击文章进入「订阅文章」页，
    显示标题「星云推书」、日期/摘要与「正文为空」（该订阅源 `ruleContent`
    未配置/正文规则为空，属数据情况），返回正常；全程无 FATAL EXCEPTION。

## 未完成 / 未验证

- 发现页/订阅源依赖网络与第三方源站，仅验证了上述两个源；书籍点击进入详情页
  的链路复用既有 `BookDetail` 路由，未逐本点击；订阅源分类含 JS 的源可能加载
  较慢或失败（错误会在状态行展示）。
- 订阅源导入/编辑/收藏、文章已读标记未纳入本版（沿用完整模式或云备份导入的
  订阅源）。
