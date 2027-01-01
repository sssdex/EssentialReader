# 书源补全与 WebDAV 云端恢复（P1-I）

对应版本 `v0.1.10-p1i`，基于 `v0.1.10-p1h2`。

## 书源端口扩展

`eink-lib/.../contract/BookSourceEngine.kt` 新增（全部带默认实现，旧宿主可编译）：

- 分组增删改：`addToGroup(urls, group)` / `removeFromGroup(urls, group)` /
  `renameGroup(oldName, newName)` / `deleteGroups(groups)`；
- 导出 / 上传：`exportSources(urls): String`（urls 空 = 全部）、
  `uploadSources(urls): BookSourceUploadResult`；
- 编辑：`BookSourceEditTab`（基础/搜索/发现/详情/目录/正文）、
  `BookSourceEditField(tab, path, label, value)`、`BookSourceEditSnapshot`、
  `BookSourceEditSaveResult`、`loadSourceForEdit(sourceUrl)`、
  `saveSourceEdit(snapshot)`；
- 调试：`BookSourceDebugTarget`、`BookSourceDebugEventKind`、
  `BookSourceDebugEventUi`、`BookSourceDebugPreset`、`debugPresets(sourceUrl)`、
  `debug(sourceUrl, target, query): Flow<BookSourceDebugEventUi>?`。

宿主实现 `app/.../eink/bridge/BookSourceEngineImpl.kt`：

- 分组操作对齐完整模式 `BookSourceViewModel.updateGroups / updateGroup /
  deleteGroups` 语义（`BookSourcePart.addGroup/removeGroup`、
  `repository.updateGroups`、`splitNotBlank(",")` + `TextUtils.join`、
  `updateSources`）；
- 导出复用 `GSON.toJson(selectSources(urls))`；上传复用
  `UploadRepository.upload("bookSource.json", json, "application/json")`
  （直链上传服务）；
- 编辑复用完整模式六组 `FIELD_SPECS` 字段（标签取宿主字符串资源），
  保存走 `BookSourceRepository` + `SourceHelp.deleteBookSource` +
  `SourceConfig.removeSource` + `SharedJsScope.remove` +
  `clearExploreKindsCache` + `concurrentRecordMap.remove` +
  `ContentProcessor.upReplaceRules`，校验名称/地址非空；
- 调试复用宿主 `Debug.startDebug(scope, bookSource, key)` 会话与事件流
  （Search/Explore/Info/Toc/Content key 规则同完整模式），取消收集时
  `session.cancel()` 并取消 scope；
- 登录：core 源集补 `SourceLoginActivity`（承载完整模式
  `SourceLoginRoute`/`SourceLoginViewModel`，零窗口过渡）并在
  `app/src/core/AndroidManifest.xml` 注册；core `ProductEngines.login` 接线
  启动该 Activity，`loginStates`/`hasLoginUrl`/`openSourceLogin` 随之生效。

## WebDAV 云端恢复

`EInkBridge.install` 不再在纯墨水屏（`EINK_ONLY`）下置空
`backupSyncEngine`，改为始终装配 `BackupSyncEngineImpl`——沿用完整模式
原版 WebDAV 配置（服务器地址/账号/密码/同步文件夹/设备名）与备份恢复
管线（`WebDavBackupUseCase`、`AppWebDav`、`Restore`、`Backup`），并在
「我的」页恢复「备份与恢复」入口（`WebDavSyncScreen`：五字段配置、
同步阅读进度开关、测试/备份/恢复）。

## 模块页面

- `BookSourceManageScreen.kt`（重写扩展）：
  - 顶部：导入 / 更多 / 选择；检测区新增关键词输入框（留空默认「我的」）
    与检测/停止按钮；
  - 行尾新增「操作」按钮，行内展示登录状态（已登录/未登录），行点击仍切换
    启停；
  - 单源操作面板：编辑、调试、登录/重新登录（配置了 loginUrl 才显示）、
    启停、加入分组、移出分组、置顶、置底、删除；
  - 更多面板：新建书源、分组管理、导出全部书源、上传全部书源、刷新登录
    状态；
  - 加入/移出分组弹框：已有分组列表（可滚动）+ 新建分组并加入；分组管理
    弹框：重命名/删除；重命名弹框预填旧名；删除分组/删除书源二次确认；
  - 选择模式底部两行批量条：启用/停用/置顶/置底/删除 +
    加入分组/移出分组/导出/上传；
  - 导出走 SAF `CreateDocument("application/json")` 写 `bookSources.json`；
    上传成功弹框展示地址并提供「复制链接」；
  - 登录状态在进入页面与 `Lifecycle.Event.ON_RESUME`（从登录界面返回）时
    重新拉取。
  - 纯函数抽到 `BookSourceUiLogic.kt` 并带单测 `BookSourceUiLogicTest`
    （分组拆分、关键词归一化、筛选排序、检测目标、登录/行副文案、类型）。
- 新增 `BookSourceEditScreen.kt`（路由 `EInkScreen.BookSourceEdit(sourceUrl?)`）：
  六页签横向切换（不丢草稿），基础页含启用/启用发现/CookieJar/事件监听/
  自定义按钮开关与书源类型循环，其余页签按字段标签 + 输入框展示；顶栏
  保存，保存失败页内显示错误，成功 Toast 并返回。
- 新增 `BookSourceDebugScreen.kt`（路由 `EInkScreen.BookSourceDebug(sourceUrl)`）：
  目标页签（搜索/发现/详情/目录/正文）、查询框、示例预设 chips、开始/停止、
  清空、状态与日志计数、实时事件列表（最多 500 条，自动滚到底部）。
- `EInkScreen.kt` / `EInkApp.kt`：新增路由并在书源管理页传入
  `onOpenEdit` / `onOpenDebug`。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache`：`BUILD
  SUCCESSFUL`（含新增 `BookSourceUiLogicTest` 6 个用例）。
- `:app:assembleAppCoreDebug --no-configuration-cache`：`BUILD SUCCESSFUL in
  6m 29s`。
- 文石 Leaf5 真机（debug 包）：
  - 「我的」页出现「备份与恢复」入口；页面显示已配置的 WebDAV 服务器地址/
    账号/密码（已设置）/同步文件夹/设备名，点「测试服务」出现
    「WebDAV 服务可用」；
  - 点「恢复」→ 确认层显示 `设备：PKB110 日期：2027-01-01 文件：
    backup2027-01-01-PKB110.zip` → 确认后日志显示恢复 `bookshelf.json`
    89 本、`bookSource.json` 181 个、`replaceRule.json` 30 条，无崩溃；
  - 书源管理页加载恢复后的书源：`共 182 个 · 启用 182 个`（含本地夹具），
    分组 chips 正常；
  - 单源操作面板显示编辑/调试/登录（配置登录地址的源）/启停/加入分组/
    移出分组/置顶/置底/删除；
  - 编辑页加载 6 页签，切到「搜索」页签显示搜索规则字段，点保存 Toast
    「已保存」并返回列表；「新建书源」空保存显示「书名和地址不能为空」；
  - 调试页默认查询取源 `checkKeyWord`，示例含「我的/系统/玄幻/武侠/…」，
    点开始后收到 22 条日志（结束状态「调试失败」），无崩溃；
  - 分组：夹具书源加入已有分组「QQ阅读」→ 行副文案变为
    `已启用 · QQ阅读`；移出后恢复 `已启用`；分组管理弹框列出全部分组与
    重命名/删除按钮，重命名弹框预填旧名 `H`；
  - 导出全部：系统 CreateDocument 默认 `Download/bookSources.json`，保存后
    设备生成 2,830,550 字节 JSON（解析为 182 个书源）；
  - 上传全部：显示「书源上传成功」弹框与下载地址、复制链接按钮；
  - 检测：选中夹具书源点「检测书源」（关键词留空走默认「我的」），状态
    显示 `上次检测：成功 1 失败 0 取消 0`，行副文案更新为
    `已启用 · 搜索链接规则为空`；
  - 登录入口：点击配置了 `loginUrl` 的「含遇見(加发现页)」→ 启动
    `SourceLoginActivity` 并渲染宿主完整模式登录表单，返回后回到书源管理
    且无崩溃。

## 未完成 / 未验证

- 本机 adb 无法向 Compose 输入框注入文字：自定义检测关键词、分组新名称、
  新建分组、登录表单提交等**需要键入**的路径未在真机逐项点击验证
  （逻辑复用宿主 `SplitNotBlank`/检测服务/登录 ViewModel，模块侧仅做状态
  与表单接线）。
- 「删除分组」二次确认未对用户真实分组执行（避免破坏恢复出的云备份分组），
  仅验证了弹框与实现逻辑；重命名确认使用同名（no-op）路径。
- 上传测试使用直链上传服务默认通道，已将恢复出的书源包上传到其临时地址
  （随机路径，未写入仓库/文档）；如介意可忽略该地址。
- WebDAV 测试账号配置由测试侧写入设备 DataStore（未进入仓库/文档/版本库）；
  恢复后的书源与书架数据属于账号私有数据，同样未进入仓库。
- 未点击「备份」（避免覆盖云端备份）；`backupSyncEngine` 恢复后，启动时
  的云端新备份自动检查按宿主原逻辑工作（未单独构造新备份触发弹层验证）。
