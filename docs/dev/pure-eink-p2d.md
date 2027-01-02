# 纯墨水屏 v0.1.16-p2d · 详情页、分页、评论与本地导入

基线为 sssdex/EssentialReader 的 pure-eink 与 eink/lib 分支 v0.1.15-p2c。保留上游 GPL-3.0 与原有署名。

## 底栏与翻页

- 底栏四图标取消均分铺满，恢复紧凑相邻排列（`EInkOperationBar` 不再传 `distributeTabs`）。
- 翻页箭头全局统一为上/下方向（`EInkPageArrows` 默认 `vertical = true`）：书架、发现、订阅源、我的、详情页与各列表一致；左右50%触控/翻页键行为不变。

## 书架分页

- 网格固定 3 行 × 当前列数（4 列 = 12 项）一页，`EInkGridPagerState` 新增 `fixedPageItemCount`，不再依赖完整行实测。
- 书架内容区高度通过 `onSizeChanged` 上报，由 `bookshelfGridGeometry` 按 3 行反推最大封面高度（自然宽高比不足时等比收窄居中），保证 3 行完整落在视口内；封面显示与预取共用同一几何值。
- 下一页/上一页由底部箭头点击驱动；仍保留按键/滑动手势兼容。

## 发现页书源记忆

- `ExploreEngine` 新增 `selectedSourceUrl` / `selectSource(url)`；宿主实现存入独立 SharedPreferences（`eink_explore`）。
- 发现页切入时恢复上次书源；书源被禁用或列表变化时才回退首个源；切换书源立即持久化，切 Tab 不再切回默认源。

## 书籍详情页（原版 Legado 信息架构 + 墨水屏灰度适配）

- 契约 `BookDetailUiModel` 扩展：字数、分类标签、用户分组、总章数/阅读进度、是否自定义封面；新增 `BookDetailEngine.applyCover / coverCandidates / refreshDetail` 与 `BookCoverOptionUiModel`。
- 宿主实现：
  - 刷新详情：清 `infoHtml` 后重拉 `getBookInfoAwait` 并落库。
  - 切换封面：默认占位封面（`DefaultCoverPath`，映射为 null 走文字占位） / 书源封面（清自定义封面） / 在线候选封面（读取搜索缓存按封面 URL 去重；弹层可再搜一轮，最多 32 个启用源、单源 8s、并发 6，结果写入搜索缓存）。
  - 封面显示统一经 `displayCoverUrlForEink`：`DefaultCoverPath` 转 null，书架映射同步复用。
  - 简介经 `cleanIntroForEink` 剥离 `<usehtml>/<useweb>/<md>` 包装并清 HTML 标签。
- 详情页 UI 重写（全部使用 `:modules:eink` 墨水屏设计系统，直角/无阴影/无渐变/无彩色）：
  - 顶栏返回 + 刷新；内容页为禁止自由滑动的整页分页列（上下箭头/手势翻页）。
  - 头部：封面居左（可点击打开切换封面，下方提示“点击封面切换”），右侧书名、作者、书源（下划线可点换源）、字数/章节数、分组与分类标签（白底黑框直角小标签）。
  - 阅读摘要：当前进度、当前章节、最新章节；阅读/加书架/目录/换源仍保留底部操作栏，窄屏时目录/换源落回摘要区按钮行。
  - 简介区：正文 18sp/26 行高。
  - 切换封面弹层：每条候选带封面缩略图、来源标签、当前标识；点击即应用并回流书架。

## 评论（段评气泡）

- 放开纯墨水屏构建对段评的屏蔽（不再由 `EINK_ONLY` 强制排除）：
  - `EInkBridge.supportsReviewBubbles = true`，`showReviewBubbles` 使用宿主阅读设置同键（可关闭）。
  - `LegacyReaderPaginationStyleFactory.excludeActionImages = !showReviewBubbles`。
  - `ReaderPageSnapshotMapper` `interactiveLinks = true`（图片 action 进入页快照槽位）。
- `ReaderEngineImpl.dispatchImageAction`：复用完整模式 `clickImg` 路径，用 `SourceLoginJsExtensions(activity, source, BookType.text, browserHeightPercent=...)` + `runScriptWithContext { source.evalJS(action) { java/book/chapter/result } }`；`showCmt` / `openReview` 在改版分支调用 `java.showBrowser` 弹宿主 WebView 评论页。
- 段评气泡图片（`data:image/svg+xml` 或网络 SVG）走现有 `BookHelp.saveImage` / `ImageProvider` 缓存与绘制链路。

## 本地书籍导入

- 批量导入：`LocalBook.importFilesWithReport(uris, onImportError)` 复用分块事务骨架（每 200 本一次书表失效），E-Ink 导入引擎一次性提交并逐文件回报失败，不再逐 URI 串行触发书架重查。
- 扩展常见格式：新增 FB2（`Fb2File`，按 `body > section` 分章，可选读取 title/author）、HTML/HTM/XHTML（`HtmlFile`，按 h1-h6 分章）、DOCX（`DocxFile`，解析 `word/document.xml` 段落并按 Heading/Title 样式分章）；同步 `AppPattern.bookFileRegex`、E-Ink 过滤正则、文件选择器 MIME 与类型名称。

## 坏缓存自愈与整书刷新

- 缓存校验扩展：`isInvalidCachedChapterBody` 识别缓存中的错误/占位文案（参数错误、获取/加载正文失败、章节是图片/暂时不支持显示图片/请先看小说章节等）；`BookHelp.getContent` 命中此类内容按未命中处理（用户手改缓存除外），`BookContent` 不再把此类提示写入正文缓存。
- 书架刷新目录（`BookshelfEngineImpl.refreshBookToc`）：刷新成功后调用 `BookHelp.clearInvalidChapterCache(book)` 清理坏占位缓存，预下载队列随即重下当前窗口。
- 书内刷新改为“刷新本书”（`ReaderEngine.refreshBook`）：清本书缓存 → 重拉详情/目录 → 重载当前章；旧宿主默认退回 `refreshCurrentChapter`。

## 验证

### 自动化

- `:modules:eink:testDebugUnitTest`：112 个测试类、658 项通过与跳过 0（含新增 `EInkGridPagerStateTest` 固定页项用例、`BookshelfGridCellWidthTest` 三行四列几何用例、`LocalBookImportUiLogicTest` 新格式用例）。
- `:modules:eink-designsystem:testDebugUnitTest`：11 个测试类、72 项通过。
- 宿主定向回归（`io.legado.app.eink.*` + 指定 Reader/Search 类 + 新增 `SimpleLocalBookFormatsTest`）：30 个测试类、254 项通过，零失败跳过（含 `SourceLoadingTest` 扩充的坏缓存提示用例、`BookDetailHelpersTest` 封面哨兵/简介清洗用例、FB2/HTML/DOCX 解析用例）。
- 构建 `:app:assembleAppCoreDebug` 成功：arm64 Debug APK **82,194,235 B**（versionName `0.1.16-p2d_debug`，签名 SHA-1 `fe1a0d64…` 与此前 Leaf5 已装调试版一致）。

### Leaf5 真机（2026-01-02 11:00–11:37）

- 冷启动 `am start -W`：TotalTime 3576–3599 ms，无 FATAL；书源/安装后需 `pm enable io.legato.kazusa.eink.debug`（系统会把覆盖安装后的 debug 包置 disabled，既有已知限制）。
- 书架：首屏 3 行 × 4 列共 12 项完整落在视口（最后一行标题完整可见）；点击右下下箭头翻到下一页（12 项整体切换），上箭头返回首页；底部四栏图标紧凑居左，右下箭头为上/下方向。
- 发现页：选择“番茄小说”后切到书架再切回发现，仍为番茄小说（第 1 页 16 本），未再自动切回默认源。
- 书籍详情：长按《没钱修什么仙？》→ 查看详情；封面居左可点，右侧书名/作者/书源/字数（共 950 章）/分类标签（仙侠修真），下方阅读进度、当前/最新章节与清洗后的简介；底栏 返回/阅读/移出/目录/换源 + 上/下箭头。
- 切换封面：点封面弹出“切换封面”（默认封面、书源封面 2 个候选 + 搜索在线封面）；选默认封面后当前标记切换为“当前”，再次打开选书源封面恢复；关闭返回详情。
- 评论：墨阅《有仙则名》第 1 章的段评数量气泡（60/40/9/16/55…）正常排版显示；点击气泡后宿主弹出 WebView 段评页（显示“段评 已加载 22 / 共 60 条”及真实评论与图片）。
- 光遇聚合《斗罗：时之执政》：源返回“您今日免登录访问次数已达上限(10次)! 继续阅读请登录后刷新页面。”——属书源登录/免登录额度限制（非应用错误）。该提示已纳入坏缓存识别，登录或次数重置后点“刷新”（整书刷新）即可重下。
- 本地导入：向 Download 推 sample.txt / sample.fb2 / sample.html，经“我的 → 导入本地书籍 → 选择书籍文件（可多选）”多选导入，显示“成功 3 本”；返回书架出现 3 本新书，打开《FB2测试书》显示第一章与正文；DOCX 解析由单测覆盖。
- 未复测/其他：光遇聚合评论因上述源侧登录限制未能在真机点开（与墨阅共用同一 `dispatchImageAction` / `showBrowser` 链路）；真实耗电对照、屏幕旋转/横屏双页未复测；当前书源在线封面搜索在测试书源下未返回候选。

