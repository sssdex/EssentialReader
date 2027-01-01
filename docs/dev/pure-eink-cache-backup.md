# 缓存管理与本地备份/恢复（P1-H）

对应版本 `v0.1.9-p1h`，基于 `v0.1.8-p1g`。

## 端口与宿主实现

### 缓存管理 `CacheManageEngine`

- `contract/CacheManageEngine.kt`：`BookCacheUiModel(bookUrl, name,
  cachedChapters, totalChapters, sizeBytes)`；`loadBookCaches()`、
  `clearBookCache(bookUrl)`、`clearAllCache()`。
- `app/.../bridge/CacheManageEngineImpl.kt`：
  - 统计：书架非本地书逐本调用 `BookCacheManageRepository.chapterCacheInventory`
    （缓存章节判定与完整模式同口径），目录体积取 `BookHelp.cachePath/<bookFolder>`
    递归大小；按占用降序；
  - 清理：复用 `BookCacheCleanupRepository`（`BookHelp.clearCache(book)` /
    `clearCache()`）。
- `EInkEngineRegistry` 新增可选参数/`cacheManageEngine` getter；`EInkBridge`
  装配实现。

### 本地备份与恢复 `LocalBackupEngine`

- `contract/LocalBackupEngine.kt`：`LocalBackupResult`（Success/Failed）；
  `backupToUri(documentUri)`、`restoreFromUri(uri)`。
- `app/.../bridge/LocalBackupEngineImpl.kt`：
  - 备份：`Backup.backupLocked(appCtx, cacheDir/backup_export, mode = "local")`
    生成 zip → 将 zip 字节写入用户经 SAF `CreateDocument` 选定的文档 URI
    （适配 Leaf5 固件禁止 SAF 目录树选择内部存储文件夹的限制）；
  - 恢复：`Restore.restore(appCtx, uri)`。

## 模块页面

- 新增 `feature/home/CacheManageScreen.kt`（路由 `EInkScreen.CacheManage`，
  入口「我的 → 缓存管理」）：
  - 概览：「已缓存 N 本 · 共 M 章 · 占用 X」；「清空全部缓存」（0 字节时禁用，
    二次确认）；
  - 列表行：书名 + 「已缓存 a/b 章 · 大小」+「清理」按钮（0 缓存时禁用）；
    刷新按钮重新扫描；纯函数 `formatCacheSize`（B/KB/MB/GB）带单测。
- 新增 `feature/home/LocalBackupScreen.kt`（路由 `EInkScreen.LocalBackup`，
  入口「我的 → 本地备份与恢复」）：
  - 备份区：「选择保存位置并备份」→ `CreateDocument("application/zip")`
    建议文件名 `backup.zip`，结果行显示「备份完成：<文件名>」或失败原因；
  - 恢复区：「选择备份文件并恢复」→ `OpenDocument` 选 zip，结果行显示
    「恢复完成」或失败原因。
- `MineScreen.kt` / `HomeRoute.kt` / `EInkApp.kt` / `EInkScreen.kt` 接线；
  `test/.../feature/home/CacheManageUiLogicTest.kt` 覆盖体积格式化。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache` `BUILD SUCCESSFUL
  in 1m 20s`（修正缓存大小负数断言后，最终改动复跑）。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL in
  9m 4s`（208 tasks：18 executed / 190 up-to-date）。期间修复
  `CacheManageEngineImpl` 在非 suspend 序列上调用挂起函数的问题（改为 for 循环）。
- 文石 Leaf5 真机：
  - 「我的」页出现「缓存管理」「本地备份与恢复」两个入口。
  - 缓存管理页：显示「已缓存 1 本 · 共 2 章 · 占用 50.8 KB」；列表行
    「调试夹具：长章节 / 已缓存 2/2 章 · 50.8 KB / 清理」；点「清理」后刷新为
    「已缓存 0 本 · 共 0 章 · 占用 0 B」「已缓存 0/2 章 · 0 B」。
  - 本地备份与恢复页：显示备份/恢复两区与按钮；点「选择保存位置并备份」→
    系统 CreateDocument 保存框（默认 Download / backup.zip）→ 保存后页面显示
    「备份完成：backup.zip」，`/sdcard/Download/backup.zip` 生成（10513 字节）；
    点「选择备份文件并恢复」→ 文件选择器选中 backup.zip → 页面显示「恢复完成」；
    全程无 FATAL EXCEPTION。
  - 说明：最初用 OpenDocumentTree 选择文件夹时，Leaf5 固件的 DocumentsUI 提示
    「无法使用此文件夹：为保护您的隐私，请选择其他文件夹」且禁止确认内部存储
    目录（Download 亦被拒），故改为 CreateDocument 单文件保存方案。

## 未完成 / 未验证

- 清空全部缓存的确认弹框与"清理"后的 Toast 未逐项截图验证（单本清理已验证）。
- 恢复备份后的数据一致性（书架/设置还原结果）未逐项比对；仅验证 `Restore.restore`
  无异常完成。
- 缓存统计对大量章节的扫描耗时未评估（按需加载页内执行）。
