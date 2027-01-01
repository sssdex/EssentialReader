# 纯墨水屏固定日间主题（v0.1.10-p1i2）

基于 `v0.1.10-p1i`，修复云端/本地备份恢复后墨水屏界面变成「夜间模式」的问题。

## 现象

使用原版 Legado WebDAV 账号执行云端恢复（`backup2027-01-01-PKB110.zip`）后，
书架/我的等全部 E-Ink 界面变为黑底白字，与夜间模式一致。

## 根因

- 备份中的完整模式设置包含 `themeMode = "2"`（宿主语义：`"1"`=日间，
  `"2"`=夜间，其它=跟随系统，见 `ThemeConfigStore.isNightTheme/initNightMode`）。
  云备份来自手机端，原手机开着夜间模式。
- 恢复流程把该值写入本机 `settings` DataStore；`App` 的 themeMode 订阅回调
  执行 `ThemeConfigStore.initNightMode()` → `AppCompatDelegate.MODE_NIGHT_YES`，
  系统 `uiMode` 翻为 night，E-Ink 宿主 `EInkHostActivity` 按系统深浅色下发
  `darkTheme=true`，整屏切到深色配色。
- 纯墨水屏版没有主题切换入口，因此恢复后无法自行切回日间。

## 修复

`app/src/main/java/io/legado/app/help/config/ThemeConfigStore.kt`：

- `isNightTheme`：`BuildConfig.EINK_ONLY` 时恒为 `false`；
- `initNightMode()`：`BuildConfig.EINK_ONLY` 时恒设
  `AppCompatDelegate.MODE_NIGHT_NO`；
- 完整模式（非 EINK_ONLY）行为不变，仍按 `themeMode` 1/2/其它跟随系统。

这样纯墨水屏版不论恢复的备份里 `themeMode` 是什么，都保持日间白底黑字；
应用运行中恢复备份触发 themeMode 流变化时也不会翻黑。

## 验证记录

- 真机 Leaf5：先手动把设备 DataStore `themeMode` 改为 `"1"` 后重启，界面恢复
  白底黑字（书架正常加载）。
- `:app:assembleAppCoreDebug --no-configuration-cache`：`BUILD SUCCESSFUL in
  6m 24s`。
- 真机 Leaf5（验证修复）：将设备 `settings.preferences_pb` 换回
  `themeMode="2"`（模拟云端备份恢复后的状态）并安装新包启动——书架页仍为
  白底黑字、书籍分组正常渲染，无 FATAL EXCEPTION。说明 EINK_ONLY 主题锁定
  生效，恢复备份不再把纯墨水屏界面切进夜间模式。

## 说明

- 若后续需要墨水屏夜间深色模式，应作为独立设置项显式提供（并和 `themeMode`
  区分），不再由完整模式备份的 `themeMode` 隐式驱动。
