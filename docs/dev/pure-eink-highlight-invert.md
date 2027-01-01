# 高亮反色选项

对应版本 `v0.1.3-p1b2`，基于 `v0.1.2-p1c`。

## 行为

「阅读页 → 其它设置 → 高亮反色」开关（默认关，E-Ink 自有偏好）。开启后：

- 宿主映射器把高亮背景色按亮度换算为灰度后**再取反**（`toEInkGrayArgb(invert=true)`，
  保留 alpha），高亮带变为深色底；
- 每个高亮装饰 run 标记 `highlightInverted = true`；
- 模块画布在同页文字绘制完成后，对这些 run 的区间 `clipRect`，用
  `style.backgroundColorArgb`（纸面背景色）重画该行文字——形成“深底白字”的反色高亮；
  跨多个文本 chunk 的高亮 run 同样成立；
- 切换开关会写偏好 + 乐观更新 UiState + `scheduleRelayout()` 一次，使页快照按新选项
  重新生成。

普通模式（关闭）行为与原版完全一致：灰度底 + 正常文字色；下划线/删除线/荧光半高带
不受影响（仍走 `underlineColorArgb`）。

## 改动文件

- `eink-lib/.../contract/GlobalSettings.kt`：新增带默认降级实现的 `highlightInvert`
- `eink-lib/.../contract/ReaderPageSnapshot.kt`：`ReaderDecorationRun.highlightInverted: Boolean = false`
- `app/.../eink/bridge/EInkBridge.kt`：`KEY_HIGHLIGHT_INVERT` 偏好落盘（`eink_preferences`）
- `app/.../eink/bridge/ReaderPageSnapshotMapper.kt`：
  - `toEInkGrayArgb(invert: Boolean = false)`；
  - `map(..., highlightInvert)` / `mapWithSpecs(..., highlightInvert)` 透传；
  - 高亮灰度反色、装饰 run 合并键包含 `highlightInverted`、run 下发该标记
- `app/.../eink/bridge/ReaderChapterPager.kt`：映射时读取 `globalSettings.highlightInvert`
- `eink-lib/.../feature/reader/ReaderPageSnapshotPainter.kt`：反色块上的文字裁剪重绘
- `eink-lib/.../feature/reader/ReaderViewModel.kt`：`ReaderUiState.highlightInvert`、`toggleHighlightInvert()`
- `eink-lib/.../feature/reader/ReaderMenus.kt` / `ReaderScreen.kt`：其它设置面板加入“高亮反色”开关
- `app/src/test/.../ReaderPageSnapshotMapperTest.kt`：新增反色映射与 run 标记用例

## 验证记录

- `:modules:eink:testDebugUnitTest :modules:eink-designsystem:testDebugUnitTest`
  `BUILD SUCCESSFUL in 1m 30s`。
- 宿主 `:app:compileAppCoreDebugKotlin` 编译通过。
- 宿主单测 `ReaderPageSnapshotMapperTest` 在环境内无法执行：Robolectric 运行时需从
  Maven 拉取 `android-all-instrumented`，本机网络 `SocketException` 导致
  `MavenArtifactFetcher` classMethod 失败（非代码失败）；待网络可用或离线缓存后重跑。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL in 3m 0s`（208 tasks：14 executed / 194 up-to-date）；APK：arm64-v8a 87,288,887 字节、armeabi-v7a 86,828,709 字节、universal 93,860,136 字节。
- 文石 Leaf5：安装后冷启动 `TotalTime: 3646ms`；阅读页 → 设置面板展开显示「其它设置」，其中「隐藏状态栏 / 显示书源信息 / 高亮反色 / 下拉添加书签 / 点击区域设置」行齐全，「高亮反色」默认“关”；无 FATAL EXCEPTION。真机未构造带高亮标记的正文页做反色视觉截图（需长按选区并落库标记）。
