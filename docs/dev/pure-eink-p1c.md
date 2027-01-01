# 书源管理页（P1-C）

对应版本 `v0.1.2-p1c`，基于 `v0.1.1-p1b1`。

## 改动

### 1. 契约扩展 `BookSourceEngine.kt`

新增模块侧投影与可选方法（带默认实现，旧宿主无需改动即可编译）：

- `BookSourceImportResult`：`Success(total, added, updated)` / `Failed(message)`
- `BookSourceCheckFailureCount(label, count)`
- `BookSourceCheckUiState(running, total, completed, currentSourceName, succeeded,
  failed, cancelled, failureSummary)`
- `suspend fun importSources(input: String): BookSourceImportResult`
  （默认返回“当前宿主不支持书源导入”）
- `fun checkState(): Flow<BookSourceCheckUiState>?`（默认 null = 宿主无检测能力）
- `fun startCheck(urls: List<String>, keyword: String = "我的")`
- `fun stopCheck()`

### 2. 宿主实现 `BookSourceEngineImpl.kt`

- `importSources`：与完整模式书源导入同源——支持 http(s) 地址（含
  `#requestWithoutUA`）、URI（`content://` / `file://`，经 `appCtx` 解析流）
  与直接粘贴的 JSON 文本；复用 `parseBookSourceImport`（数组/单对象/
  `sourceUrls` 远程清单递归拉取）→ 规范化检查 `bookSourceUrl` 非空 →
  `SourceHelp.insertBookSource`（Room `INSERT OR REPLACE`）→
  `ContentProcessor.upReplaceRules()`。返回总数/新增/覆盖计数；解析或网络
  异常转 `Failed(本地化消息)`。
- `checkState`：注入 `BookSourceCheckGateway`，把 `BookSourceCheckState`
  映射为模块 UI 状态；失败项按 `BookSourceCheckFailure` 分类聚合计数
  （检测失败/书源缺失/结果保存失败/未完成），不把逐条原始异常下发（报错降噪）。
- `startCheck` / `stopCheck`：`BookSourceCheckService.start/stop`（宿主
  Foreground Service，与完整模式批量检测同一服务、同一进度状态）。
- 其余既有方法（启停/发现页/置顶置底/删除/登录）沿用原事务化路径。

### 3. 模块页面 `feature/booksource/BookSourceManageScreen.kt`

- 入口：「我的 → 书源管理」，仅 `EInkEngineRegistry.bookSourceEngine != null`
  时渲染；`EInkScreen.BookSource` 新路由，`HomeRoute`/`MineScreen` 透传
  `onOpenBookSource`。
- 顶栏：标题 + 返回 +「导入」+「选择/完成」。
- 概览：总数/启用数/已选数；检测状态行（进行中进度与当前源名；完成后
  成功/失败/取消计数；失败分类聚合摘要）。
- 搜索：名称或地址包含匹配（忽略大小写）。
- 分组筛选：横向滚动芯片（全部 + 各书源分组），多分组串按中英文逗号拆分去重。
- 列表：`EInkListItem` 行显示名称、启用状态、分组、可登录标记；普通态点按
  行即切换启用/停用（Room flow 回流刷新）；选择模式点按勾选。
- 选择模式底部操作：启用 / 停用 / 置顶 / 置底 / 删除（删除二次确认）。
- 导入弹框：多行输入 JSON 或 URL 文本「导入」；「从文件选择…」走
  `ActivityResultContracts.OpenDocument` 选文件后按 URI 导入；结果 Toast
  报告总数/新增/覆盖或失败原因。
- 检测：「检测书源」对所选（选择模式有勾选时）或当前筛选结果发起批量检测；
  运行中按钮切换为「停止检测」。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache` `BUILD SUCCESSFUL in 43s`（含新增书源页编译与全量现有单测）。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL in 4m 2s`（208 tasks：17 executed / 191 up-to-date）；APK：arm64-v8a 87,288,159 字节、armeabi-v7a 86,827,981 字节、universal 93,859,408 字节（debug 未裁剪）。
- 文石 Leaf5 真机：「我的」页出现“书源管理”入口（副标题“导入、启停、分组与批量检测书源”）；进入页面显示“共 1 个 · 启用 0 个”、检测书源/搜索/分组芯片/列表；点按调试书源行后变为“启用 1 个 / 已启用 / 停用”，Room flow 回流刷新正常；无 FATAL EXCEPTION。
- 导入（URL/文件/JSON）与批量检测（宿主 BookSourceCheckService）路径已实现并编译通过，真机未做真实网络导入/检测验证。

## 未完成

- 检测关键词固定为“我的”（未做关键词输入框）；已登录状态/登录入口未接入页面；
  书源分组编辑（加入/移出分组）未做；书源排序/导出未做。
