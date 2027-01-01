# 替换净化规则管理（P1-E）

对应版本 `v0.1.6-p1e`，基于 `v0.1.5-p1d`。

## 契约与宿主实现

- 新增 `eink-lib/.../contract/ReplaceRuleEngine.kt`：
  - `ReplaceRuleEntryUiModel`（id / name / group / pattern / replacement /
    scope / scopeTitle / scopeContent / excludeScope / enabled / isRegex / order）
  - `ReplaceRuleDraft`（新建/编辑草稿，id = null 新建）
  - `ReplaceRuleImportResult`（Success(total, added, updated) / Failed(message)）
  - 方法：`ruleEntries()`、`setEnabled`、`moveToEdge`、`delete`、`save`、
    `importRules`（默认返回失败，旧宿主兼容）、`exportRules`（默认 "[]"）。
- `EInkEngineRegistry.install` 新增可选参数 `replaceRuleEngine: ReplaceRuleEngine? = null`
  与 `replaceRuleEngine` getter（未注册入口不渲染）。
- 新增 `app/.../eink/bridge/ReplaceRuleEngineImpl.kt`：
  - 读：`appDb.replaceRuleDao.flowAll()` 映射投影；
  - 写：复用 `ReplaceRuleRepository`（启停/置顶置底/删除），其内部落库后调用
    `ContentProcessor.upReplaceRules()` 并发出 `ruleChanges`，阅读侧下一次
    装载/刷新章节即按新规则净化；
  - `save`：校验匹配内容非空、正则合法性（`ReplaceRule.isValid()`）、标题/
    正文至少勾选一项；新建取 `getNextOrder()`；保存走 repository.insert（REPLACE）；
  - `importRules`：支持 JSON 数组/单对象（`ReplaceAnalyzer`，兼容旧字段格式）、
    `content://`/`file://` URI、http(s) 链接（支持 `#requestWithoutUA`）；
    同 id 覆盖、新 id 新增，单次批量 insert 只触发一次净化缓存刷新；
  - `exportRules`：`GSON.toJson` 导出全部或所选 id。
- `app/.../eink/bridge/EInkBridge.kt`：`install(...)` 传入 `ReplaceRuleEngineImpl`。

## 模块页面

新增 `eink-lib/.../feature/replacerule/ReplaceRuleManageScreen.kt`：

- 入口：「我的 → 替换净化」（`EInkEngineRegistry.replaceRuleEngine != null`
  才渲染），路由 `EInkScreen.ReplaceRules`。
- 顶栏：返回 / 新建 / 导入 / 选择·完成。
- 概览：「共 N 条 · 启用 M 条（· 已选 X）」，非选择态带「导出全部」（SAF
  `CreateDocument` 写入 JSON 文件）。
- 搜索框：名称 / 匹配串 / 替换串 / 作用范围 / 分组，忽略大小写。
- 列表行：标题（名称，空则匹配串截断，再空占位）、摘要（启停 · 正则/普通 ·
  分组 · 作用范围，换行后「匹配 → 替换」，空替换显示「（删除）」）；点按行
  即启停（Room flow 回流刷新）；「编辑」按钮打开编辑弹框。
- 编辑/新建弹框：名称、分组、匹配内容、替换为、作用范围、排除范围、
  正则开关、作用于标题、作用于正文、启用开关；顶部显示校验错误。
- 导入弹框：多行 JSON/URL 输入 + 「从文件选择…」（OpenDocument）。
- 选择模式批量操作：启用 / 停用 / 置顶 / 置底（第一行）+ 导出所选 / 删除
  （第二行，删除二次确认）。
- 纯函数 `replaceRuleHeadline` / `replaceRuleSummary` / `replaceRuleMatchesQuery`
  带单测 `ReplaceRuleUiLogicTest`。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache` `BUILD SUCCESSFUL
  in 55s`（含新增 `ReplaceRuleUiLogicTest`）。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL in
  7m 12s`（208 tasks：17 executed / 191 up-to-date）。
- 文石 Leaf5 真机：
  - 「我的」页出现「替换净化」（副标题「内容替换与正则净化规则」）；进入页面
    空态显示「共 0 条 · 启用 0 条」「暂无净化规则，点右上角“新建”或“导入”」。
  - 「新建净化规则」弹框渲染完整字段（名称/分组/匹配内容/替换为/作用范围/
    排除范围/使用正则/作用于标题/作用于正文/启用规则/保存/取消）；空匹配点击
    保存后弹框顶部显示「匹配内容不能为空」（engine.save 校验链路生效）。
  - 通过数据库预置规则（id 1700000000001，名称 `EINKTEST`，普通匹配
    `天地玄黄` → `EINK_OK`）后重开应用：列表显示「共 1 条 · 启用 1 条」与
    「已启用 · 普通 · 调试 / 天地玄黄 → EINK_OK」；点按行切换为「已停用」，
    拉取数据库（含 WAL）确认 `isEnabled=0`；再点恢复启用。
  - 阅读夹具「调试夹具：长章节」第一章：正文显示 `EINK_OK，宇宙洪荒；日月盈昃，
    辰宿列张。`（原「天地玄黄」被替换），确认净化规则在墨水屏阅读页生效；
    截图 `work/screenshots/replace-rule-ch1.png`。
  - 选择模式：进入后底部出现两行批量按钮（启用/停用/置顶/置底、导出所选/删除），
    选行显示「已选 1」；点删除出现二次确认「确定删除选中的 1 条净化规则？
    此操作不可恢复。」；确认后列表回到空态，数据库 `replace_rules` 计数 0。
  - 全程无 FATAL EXCEPTION。

## 未完成 / 未验证

- 真机未通过 adb 注入文本完成「新建/导入/编辑」的键盘录入路径（本机
  `input text` / 字母 keyevent 注入 Compose 输入框不生效，属调试设备输入
  通道限制）；保存成功路径、导入（JSON/URL/文件）、导出（SAF 写文件）、
  搜索框过滤未在真机逐项点击验证，仅有单元测试（搜索纯函数）与编译通过。
- 编辑弹框内规则保存成功后的阅读重排需重开书籍/刷新章节生效（`ruleChanges`
  事件未接入墨水屏阅读页实时重载）。
