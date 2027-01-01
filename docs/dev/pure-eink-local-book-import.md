# 本地书籍导入（P1-F）

对应版本 `v0.1.7-p1f`，基于 `v0.1.6-p1e`。

## 端口与宿主实现

- 新增 `eink-lib/.../contract/LocalBookImportEngine.kt`：
  - `LocalBookImportResult(total, imported, failed, failedFiles)`
  - `importFiles(uris: List<String>)`、`importFolderTree(treeUri: String)`
- `EInkEngineRegistry.install` 新增可选参数 `localBookImportEngine` 与同名
  getter（未注册入口不渲染）。
- 新增 `app/.../eink/bridge/LocalBookImportEngineImpl.kt`：
  - 多文件：逐 URI 持久化读权限（`takePersistablePermissionSafely`）后调用
    `LocalBook.importFiles(uri)`，复用完整模式导入链路（TXT/EPUB/UMD/PDF/
    MOBI/AZW3/MD 与压缩包；同名更新、失效记录重绑、分章解析）；
  - 文件夹：`DocumentFile.fromTreeUri` 递归收集受支持扩展名文件（含
    zip/cbz/rar/7z）再逐个导入；
  - 每个文件独立容错，失败计入 `failedFiles`，空选择返回 0。
- `EInkBridge.install(...)` 传入 `LocalBookImportEngineImpl`。

## 页面

新增 `eink-lib/.../feature/home/LocalBookImportScreen.kt`（入口「我的 → 导入
本地书籍」，路由 `EInkScreen.LocalBookImport`）：

- 顶栏返回 + 说明文案（支持格式）；
- 「选择书籍文件（可多选）」：`OpenMultipleDocuments`，按展示文件名过滤
  受支持扩展名（`isSupportedLocalBookFile`），全部不支持时提示「未选择支持
  的书籍文件」；
- 「选择文件夹并导入全部」：`OpenDocumentTree` 交宿主递归导入；
- 导入中禁用两个按钮并显示「正在导入，请稍候…」；完成后页内显示
  「上次导入：成功 N 本[，失败 M 本]」与失败文件名，同时 Toast 摘要；
- 纯函数 `isSupportedLocalBookFile` / `localBookImportSummary` 单测：
  `LocalBookImportUiLogicTest`。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache` `BUILD SUCCESSFUL
  in 1m`（含新增 `LocalBookImportUiLogicTest`）。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL in
  8m 8s`（208 tasks：17 executed / 191 up-to-date）。
- 文石 Leaf5 真机：
  - 「我的」页出现「导入本地书籍」（副标题「TXT / EPUB 等本地文件加入书架」）；
    页面显示说明、两个按钮与「尚未导入文件」。
  - 向 `/sdcard/Download` 推送 UTF-8 测试文件 `eink-local-demo.txt`（两章中文
    正文）；点「选择书籍文件（可多选）」进入系统 DocumentsUI（下载目录），
    点选该文件返回后页面显示「上次导入：成功 1 本」。
  - 返回并切到书架：出现书名为 `eink-local-demo` 的新书（位于书架首位）；
    点开进入阅读页，正文正确渲染（含首段标题与正文），无 FATAL EXCEPTION。
    截图 `work/screenshots/local-book-reader.png`。
  - 测试文件两处「第X章」未被默认 TXT 目录规则拆成独立章节（阅读页显示
    「第1章(1)」且 1/1 页包含全部正文）——导入与阅读链路正常，目录规则行为
    沿用宿主默认配置。

## 未完成 / 未验证

- 「选择文件夹并导入全部」（OpenDocumentTree 递归导入）未在真机实际执行，
  仅编译通过（逻辑同 `LocalBook.importFiles` + DocumentFile 遍历）。
- EPUB/PDF/MOBI/压缩包等非 TXT 文件未在真机导入验证（宿主既有解析链路）。
- 测试后 Leaf5 书架留有测试书 `eink-local-demo`（可手动删除）。
