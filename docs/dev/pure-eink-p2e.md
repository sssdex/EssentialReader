# 纯墨水屏 v0.1.16-p2e · 原生墨水屏段评页（墨阅 / 光遇）

基线为 sssdex/EssentialReader 的 `pure-eink` 与 `eink/lib` 分支 `v0.1.16-p2d`。保留上游 GPL-3.0 与原有署名。

## 目标与结果

v0.1.16-p2d 的段评仍由书源 JS 调 `java.showBrowser` 弹宿主 WebView 页面（半屏 BottomSheet、遮罩、网页 CSS 过渡动画、触摸滚动不可靠），在墨水屏上体验与动画都不合适。本版把墨阅与光遇聚合的评论页重构为纯墨水屏原生 Compose 页面，直接请求两端 JSON 评论接口，不再打开 WebView。

- 新增 `contract/ReviewEngine.kt`：`ReviewRequest`、`ReviewCommentUiModel`、`ReviewReplyUiModel`、`ReviewTabUiModel`、`ReviewLoadResult`、`ReviewReplyLoadResult` 与可选端口 `ReviewEngine`（`pendingOpen` / `recognize` / `open` / `enqueue` / `loadReview` / `loadReplies`）。
- `EInkEngineRegistry.install` 新增可选 `reviewEngine` 参数；`EInkBridge.install()` 注册 `ReviewEngineImpl`。
- `EInkScreen.Review(request)`：在 EInkApp 根层监听 `ReviewEngine.pendingOpen` 后入导航栈，压在阅读页上方，返回即回原阅读位置；无需重启或跳出阅读会话。
- 新增 `feature/review/ReviewScreen.kt` + `ReviewViewModel.kt`（纯 `:modules:eink` 设计系统组件）：
  - 顶栏标题 + 返回 + 刷新；底栏返回/刷新/上下翻页箭头（`EInkOperationBar` + `EInkPageArrows`）；无任何 Compose 动画、无 ripple、无阴影、直角灰阶。
  - 段评页显示“原文段落”引用卡；状态行显示来源（墨阅/番茄）与 `已加载 X / 共 Y 条`。
  - 评论列表按变高分页（`EInkFlowPagerState`，上下箭头/滑动/音量键整页翻页，`userScrollEnabled=false`）；底部“加载更多”按游标分页并去重。
  - 每条评论显示作者、作者/VIP 徽标、神评、楼层、时间、正文（超长截断时提供“查看全文”弹框，支持滚动阅读）、配图数量提示、赞数；“回复 N”按需加载楼中楼（`para_reply` / `reply` / `chapter/replies` 等），支持“加载更多回复/收起回复/重试”。
  - 光遇 `/get_review` 渲染“章节互动”四页签：`本章说 / 作家说 / 本书评论 / 讨论圈`（`EInkTabs` 切换，各自独立分页/空态/错误重试）；墨阅本章说复用同一页面（无多页签）。
  - 段评/书评加载失败显示可重试错误态；空列表按当前页签显示对应空态。

## 宿主实现（ReviewEngineImpl）

### 识别与拦截

- `recognizeReviewUrl(url)` / `parseReviewUrl(url)`：
  - 墨阅：`moyue.app` 的 `/get_para_review`（段评）、`/static/para_review.html`（`mode=chapter` 或 `tag=本章说` → 本章说，否则段评）、`/get_review`；接口 origin 固定 `https://moyue.app`。
  - 光遇聚合：`/get_para_review`（段评）与 `/get_review`（章节互动），从 URL 取 `book_id/item_id/source/para/author_user_id/item_version/ssionid` 等参数，origin 取 URL 的 scheme+host。
  - 登录、付费等其它 URL 返回 null，仍走原 WebView 路径。
- `ReaderEngineImpl.dispatchImageAction`：先从图片 click JS 动作里提取 `showCmt('...')` / `openReview('...')` 的首个 URL（`extractReviewActionUrl`），命中评论页直接 `EInkBridge.openReviewUrl(url)` 入队并返回，不再执行书源 JS——避免光遇首次加载整页评论 HTML 与初始化 toast，也避免离线时卡在 ajax。
- 兜底拦截：`SourceLoginJsExtensions.showBrowser` 在 `noTransition=true`（墨水屏阅读路径）时先尝试 `EInkBridge.openReviewUrl(url)`；识别失败才继续弹 WebView。

### 接口映射

| 平台/场景 | 列表接口 | 回复接口 |
| --- | --- | --- |
| 墨阅段评 | `/api/v1/review/para_page` + `/para_text`（原文引用） | `/api/v1/review/para_reply` |
| 墨阅本章说 | `/api/v1/review/chapter`（`page_info.next` 分页） | `/api/v1/review/reply` |
| 光遇番茄段评 | `/api/fanqie/comment/paragraph/list`（cursor + `para_index`） | `/api/fanqie/comment/paragraph/replies` |
| 光遇其它源段评 | `/para_review`（page 分页） | `/para_review`（page 分页） |
| 光遇章节互动·本章说 | `/api/fanqie/comment/chapter/list`（`next_offset` 五项游标） | `/api/fanqie/comment/chapter/replies` |
| 光遇章节互动·作家说 | `/api/fanqie/comment/author/topics` | 暂不支持（空） |
| 光遇章节互动·本书评论 | `/api/fanqie/comment/book/list`（cursor） | `/api/fanqie/comment/book/replies` |
| 光遇章节互动·讨论圈 | `/api/fanqie/comment/forum/hot`（五项游标） | `/api/fanqie/comment/forum/recommend/comments` |

- 光遇列表接口偶发首次返回空 `data`（刷新即恢复，网页端也有重试）；`fetchDataRetry` 在首屏空列表且 `has_more` 仍为真时自动重试最多 2 次（间隔 300ms）。
- 数据解析兼容番茄嵌套结构（`comment.common.content/user_info.base_info/stat`）、扁平结构（通用 `/para_review` 的 `comment_id/content/like_count/user`）与起点风格大写字段（`Content/UserName/AgreeAmount/CreateTime` 等）；时间戳秒/毫秒自动归一；帖子/主题正文中的 HTML 或 `{"skeleton":...}` / `{"materials":...}` JSON 经 `normalizeReviewContent` 提取纯文本；配图只计数展示提示，不下载图片；音频评论忽略。
- HTTP 使用 OkHttp，带移动端 UA/Accept 请求头，20s 读超时；结果解析在 IO 线程，回到 `viewModelScope` 更新状态。

### WebView 回退路径去动画（保留给未适配书源）

- `SourceLoginJsExtensions` 新增 `noTransition` 参数与 `forcedEInkCommentBrowserConfig`：强制全屏 `STATE_EXPANDED`、去掉 `heightPercentage/peekHeight/maxHeight`、无遮罩、不可拖动、直角、保留底部翻页控制条。
- `BottomWebViewDialog`：`noTransition` 时在 `onStart` 之前把窗口动画设为 0，注入全局禁止 CSS animation/transition 与平滑滚动样式，关闭 overScroll。
- 宿主新增 `ForcedFullscreenBrowserConfigTest` 覆盖去动画配置键。

## 验证

### 自动化

- `:modules:eink:testDebugUnitTest` 全量通过（见最终提交记录）。
- `:app:testAppCoreDebugUnitTest --tests ReviewEngineImplTest --tests ForcedFullscreenBrowserConfigTest` 通过：`ReviewEngineImplTest` 11 项（URL 识别、动作 URL 提取、两端评论/回复/帖子解析、文本归一、时间格式化）。
- 真实接口探测（临时测试，不入库）：墨阅段评（《有仙则名》para=1：114 条/首屏 21 条/cursor=2）、墨阅本章说（76 条/10 条/更多）、光遇番茄段评（39 条/20 条/cursor=20）、光遇通用段评（219 条/20 条/第 2 页）、光遇章节互动（本章说 3 条、本书评论 23869 条/20 条、讨论圈 10 条）均解析成功。

### Leaf5 真机（2026-01-02 12:35–13:20）

- 安装 `0.1.16-p2e_debug` 覆盖安装，冷启动 3.55s 无 FATAL。
- 墨阅《有仙则名》第 1 章：点段评气泡直接进入原生“段评”页（无 WebView/无 BottomSheet 动画）：显示原文段落“造包！”、来源“墨阅”、`已加载 22 / 共 109 条`；评论作者/神评/楼层/时间/赞/“回复 29”正常；点“回复 29”加载楼中楼（作者/时间/赞）；点下箭头整页翻页；返回阅读页位置不变。
- 墨阅本章说（第 1 章末“本章说 76 条评论”）：原生“本章说”页显示 `已加载 10 / 共 76 条`、评论与回复按钮正常。
- 光遇《待我拼好身体，旧日重临人间》（番茄）第 4 章：
  - 点段落气泡进入原生“段评”页：原文段落、来源“番茄”、`已加载 20 / 共 39 条`、作者徽标/回复正常；展开回复成功；翻到底部点“加载更多”后变为 `已加载 37 / 共 39 条`。
  - 章末点“本章说”进入原生“章节互动”页：四页签正常；本章说 3 条；本书评论评分/正文/`已加载 20 / 共 23869 条`；讨论圈首屏曾偶发空，刷新即出 10 条，已加自动重试；作家说当前源无内容显示“暂无作家说”。
  - 讨论圈长帖显示“查看全文”按钮，点开 `EInkDialog` 全文弹框可读完整正文并关闭。
- 未验证/限制：评论配图与音频不内嵌（仅显示“［配图 N 张］”）；不支持点赞/发表评论/回复（只读）；光遇 `/para_review` 非番茄路径仅接口探测未真机逐步验证；作家说主题回复暂不加载；光遇讨论圈仅默认最热流，未做最热/最新/作者/推荐子页签。
