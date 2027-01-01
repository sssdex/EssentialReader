# 书架删除书籍、长按菜单与批量管理（v0.1.13-p1k）

基于 `v0.1.12-p2a`。

## 需求与入口

- 书架此前没有删除书籍功能；长按书籍只在组功能开启时弹出仅含「查看详情 /
  加入分组」的菜单；缺少批量管理。
- 本版：
  - 长按书籍**始终**弹出上下文菜单（不再受「分组展示」开关限制），菜单项：
    **查看详情 / 加入分组 / 多选管理 / 删除书籍**；
  - 顶栏「定制 / 刷新 / 搜索」动作栏新增 **管理** 图标（`eink_ic_manage`），
    点击进入多选管理模式；管理模式标题显示「已选 N 本」；
  - 管理中点击书籍切换选中（网格/列表书名前显示 `■`/`□`），点击分组条目忽略；
    底部换为管理操作条：`已选 N 本 / 全选（取消全选） / 分组 / 删除 / 完成`；
  - 切换 Tab 或退出管理自动清空选中；书架数据变化自动裁剪选中集合。

## 数据层

- `BookshelfEngine` 新增 `deleteBooks(bookUrls: Set<String>): List<String>`；
  `BookshelfEngineImpl` 复用完整模式 `DeleteBooksUseCase.execute(bookUrls,
  deleteOriginal = false)`：非本地书回调书源下架、本地书保留原文件、删除章节行，
  返回实际删除的 url。
- `BookshelfGroupEngine` 新增 `moveBooksToGroup(bookUrls: Set<String>, groupId: Long)`；
  `BookshelfGroupEngineImpl` 复用 `UpdateBooksGroupUseCase.replaceGroup`（一次批量
  替换分组；`groupId = 0` 表示移出所有分组）。
- 删除前二次确认（单本/批量同一弹框）；成功后 Toast「已删除 N 本」、清空选中，
  管理模式清空后自动退出。
- 批量「分组」弹框列出「未分组（移出所有分组）」与全部用户组，选择后批量移动并
  退出管理。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache`：`BUILD SUCCESSFUL in
  35s`。
- `:app:assembleAppCoreDebug --no-configuration-cache`：`BUILD SUCCESSFUL in
  6m 56s`（补 `withContext` 导入后）。
- 文石 Leaf5 真机（debug 包）：
  - 书架顶栏动作变为 `定制 / 刷新 / 管理 / 搜索` 四个图标；
  - 点击「管理」进入多选模式：标题「已选 0 本」，书籍书名前出现 `□ `，
    底部操作条显示 `已选 0 本 / 全选 / 分组 / 删除 / 完成`；
  - 点击一本网格书籍 → 标题变「已选 1 本」，底部同步更新；点「分组」弹出
    「移动到分组」弹框列出 `未分组（移出所有分组）/ 轻小说 / 名著 / 番茄 / 斗罗同人`；
  - 点「删除」弹出二次确认「删除书籍 / 确定从书架删除所选书籍？仅从书架移出，
    本地原文件保留。/ 取消 / 删除」，点取消返回管理；点「完成」退出管理恢复原底栏；
  - 长按书架书籍（非管理态）弹出上下文菜单：`查看详情 / 加入分组 / 多选管理 /
    删除书籍`（不再受分组展示开关限制）；
  - 全程无 FATAL EXCEPTION。

## 未完成 / 未验证

- 真机未实际执行删除确认（避免删除云备份恢复出的真实书籍），仅验证了删除
  弹框与勾选/批量分组弹框；删除落库逻辑复用完整模式 `DeleteBooksUseCase`
  （非本地书回调下架、本地书保留原文件、清理章节），批量移动复用
  `UpdateBooksGroupUseCase.replaceGroup`，模块单测与编译通过。
- 多选模式中组条目仍显示但不可进入/选中（点击忽略）；批量分组仅支持移动到
  单个分组/移出全部分组，不支持一次勾选多个分组。
