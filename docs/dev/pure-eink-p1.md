# appCore 纯墨水屏体验补强（P1-B 第一批）

对应版本 `v0.1.1-p1b1`，基于 `v0.1.0-p0`（`eink-lib` 起始提交 `13403ef`）。

## 本批改动

### 1. 方角与线宽（不引入阴影/动画）

- `eink-designsystem/theme/EInkShapes.kt`：`small/medium/large/capsule` 全部改为
  `RoundedCornerShape(0.dp)`，纯墨水屏界面统一直角，避免抗锯齿圆角产生灰边与残影。
- `eink-designsystem/content/EInkDivider.kt`：默认分隔线宽 `1.dp → 2.dp`。
- `eink-designsystem/navigation/EInkPageArrows.kt`：翻页箭头外框由 `CircleShape`
  改为 `RectangleShape`。
- `feature/reader/selection/ReaderSelectionOverlay.kt`：选区灰带圆角 `2.dp → 0.dp`。

### 2. 封面灰阶抖动与图片去色

- 新增 `feature/common/EInkGrayDither.kt`：
  - 纯像素函数 `ditherToEInkGray(pixels, width, height)`：亮度公式转灰后做
    Floyd–Steinberg 误差扩散，输出严格落在 16 级（0/17/34/…/255），alpha 原样保留；
    非法尺寸回退原数组。
  - `ditherCoverBytes(bytes, maxDimension=1280)`：解码字节 → 长边限幅降采样 →
    像素抖动 → PNG 重编码；任何解码/压缩失败返回 null，由调用方回退原始字节。
  - `EInkGrayscaleColorFilter`：Compose 去色 ColorMatrix（保留 alpha），
    全站 `EInkAsyncImage` / `EInkBookCover` 同步与异步绘制路径统一应用。
- `EInkCoverLoader.kt`：http(s) 封面抓取后先走 `ditherCoverBytes`。
- `EInkCoverPrefetch.kt`：命中宿主缓存字节的预取路径同样做抖动，保证预取写入
  内存缓存的位图与显示路径一致（同 memoryCacheKey 同步命中）。

### 3. 翻页键长按连翻（可配置、带加速）

- `PageTurnKeyEvent.kt` 新增 `LongPressRepeatPolicy(enabled=true, startRepeat=2,
  accelerateAfter=6)` 与 `shouldRepeat(repeatCount)`：
  - `repeatCount < startRepeat` 不翻（首次按下仍立即翻）；
  - `startRepeat ≤ repeatCount < accelerateAfter` 每 2 次重复翻一页（较慢间隔）；
  - `repeatCount ≥ accelerateAfter` 每次重复都翻（间隔减半，加速）；
  - `enabled=false` 时退回仅首按翻页，重复事件仍消费。
- 自定义键、标准翻页键（PageUp/Down、方向键）、音量键三类输入共用该策略。

### 4. 左右大触控区与防误触阈值

- `ReaderTapZones.kt` 新增 `ReaderTapZonePolicy(largeSideZones=true,
  sideZoneFraction=0.20f, edgeGuardFraction=0.02f)` 与 `resolveTap(...)`：
  - 屏幕最外侧 2% 的左右/上下边缘带为防误触保护区，点按返回 null（阅读页忽略）；
  - 左 20% 全高条带 → 上一页，右 20% 全高条带 → 下一页；
  - 中间区域仍走原九宫格 `actionAt`（中心菜单、上下中格翻页）；
  - 量测未就绪仍回落中心菜单。
- `ReaderScreen.kt` 点击分发由 `actionAt` 改为 `resolveTap`，null 时忽略本次点按。
  九宫格编辑页与 `actionAt` 原行为保持不变。

### 5. 排版确认后才重排

- `ReaderViewModel.kt` 增加待确认会话：
  - `beginStyleSession()` / `commitStyleSession()` / `cancelStyleSession()`；
  - 会话内所有 `applyStyleChange` 只更新 `pendingStyle` 与 UiState（弹框显示草稿），
    **不调用 `engine.applyStyle`，不安排重排**；`setChineseConverterType` 同样先记
    `pendingConverterType`；
  - `commitStyleSession()` 一次性写引擎样式（及简繁档位），仅在此刻按需触发一次
    `scheduleRelayout()`；取消则恢复引擎原样式与 UiState；
  - `loadFontOptions()` 在会话中被字体设置页外部改样式后，将 `pendingStyle` 同步为
    引擎当前样式，避免用旧草稿覆盖字体页的修改。
- `ReaderTypographyDialog.kt` 顶部操作区新增“应用”按钮（`onApply`）；
  × / 系统返回 / 点弹框外视为取消。
- `ReaderMarginDialog.kt` 改用 `EInkDialog` 底部动作区：`应用` / `取消`。
- `ReaderScreen.kt` 在弹框打开期间 `beginStyleSession`，关闭后 `cancelStyleSession`
  （提交时已置非活跃，幂等）；Route 卸载时取消遗留会话。

### 6. 设备识别与刷新控制器

- 新增 `device/DeviceProfile.kt`：
  - `BuildFields` + `DeviceProbe` → `DeviceProfile`（厂商/型号/SDK、是否掌阅、
    水波纹能力、是否检测到系统 `eink` 服务、sysfs 模式节点及可写性、选定后端）；
  - 后端优先级：`EINK_SERVICE`（`eink`/`eink_service` 系统服务）>
    `SYSFS_MODE`（`/sys/class/eink/mode` 等可写节点）> `NONE`；
  - `detectDeviceProfile(context)` 全程容错，只读探测，不依赖 root。
- 新增 `platform/DeviceRefreshController.kt`：
  - `EInkRefreshIntent → EInkRefreshMode(FAST/PARTIAL/FULL/REGAL)` 映射；
  - `SysfsRefreshBackend`：向节点写 `fast/partial/full/regal`，失败返回 false；
  - `EinkServiceRefreshBackend`：反射查找 `setMode(String)` / `setMode|setRefreshMode|
    setEinkMode|requestRefresh(Int)`，无匹配或权限失败返回 false；
  - `DeviceRefreshController` 实现 `EInkRefreshController`，后端缺失/异常一律静默
    no-op，不崩溃、不重试。
- `EInkHostActivity.kt` 创建 `DeviceRefreshController` 并通过
  `LocalEInkRefreshController` 下发到整棵 Compose 树。
- `ReaderScreen.kt` 接入刷新编排：
  - 每 6 页翻页触发一次 `FullRedraw` 清残影；
  - 章节切换、章末页、含图片页触发 `FullRedraw`；
  - 其他页变触发 `PageTurn`；操作条/弹框/面板显隐触发 `Overlay`；
  - 文石 Leaf5 探测结果当前为 `NONE`（无 `eink` 服务、node 不可写），实际为空操作。

## 验证记录

- 单测与配置校验：`gradlew.bat :modules:eink:testDebugUnitTest :modules:eink-designsystem:testDebugUnitTest verifyConfigArchitecture --continue --no-configuration-cache --console=plain` 返回 `BUILD SUCCESSFUL in 32s`（全量 eink/设计系统单测 + 配置架构校验）。本批新增用例：
  - `EInkGrayDitherTest`（黑白不变、16 级灰阶与 alpha、均匀中灰误差扩散、非法尺寸回退）
  - `PageTurnKeyEventTest`（加入长按连翻：start/加速阈值、关闭后仅首按、可配置边界）
  - `ReaderTapZoneLargeSidesTest`（左右大触控区、2% 误触保护带、九宫格回落、量测未就绪）
  - `ReaderViewModelStyleSessionTest`（会话内不写引擎不提交、应用一次性提交、取消恢复）
  - `DeviceProfileTest` / `DeviceRefreshControllerTest`（后端优先级、档位映射、sysfs 写入与坏路径、服务反射三态）
- `:app:assembleAppCoreDebug --no-configuration-cache` 返回 `BUILD SUCCESSFUL in 6m 3s`（208 tasks：17 executed / 191 up-to-date）。产物：arm64-v8a 86,140,104 字节、armeabi-v7a 85,679,926 字节、universal 92,711,353 字节（debug 未 R8，仍为 84–93 MB 级，不能代表 release 体积；P0 为 84.3/83.9/90.9 MB）。
- 文石 Leaf5（`ea917f3`）安装后 `pm enable io.legato.kazusa.eink.debug`，冷启动 `EInkMainActivity` 返回 `Status: ok / LaunchState: COLD / TotalTime: 3651`；`logcat` 显示 `EInkRefresh: device=ONYX Leaf5 backend=NONE path=null`，阅读页翻页/浮层日志 `refresh PageTurn->PARTIAL skipped`、`refresh Overlay->FAST skipped`；调试夹具 `long-chapter-v1` 打开阅读页显示 `1/22 2.3%`，页面绘制正常、无 FATAL EXCEPTION。
- 排版/边距弹框的“应用”按钮与无重排草稿行为经 `ReaderViewModelStyleSessionTest` 覆盖；真机 GUI 点击路径未截图验证（Onyx 触控坐标缩放导致自动化点击落点偏差）。

## 未完成 / 未验证

- 文石 Leaf5 上刷新控制器后端为 `NONE`，硬件刷新波形/残影改善未验证；其它厂商
  （掌阅/汉王/可写 sysfs 机型）的真实刷新效果未验证。
- 高亮“反色”选项、书源管理页、P1-A 模块裁剪与 P2 省电/双页/页脚预设尚未包含在本版本。
- 排版会话跨越字体设置页返回时草稿会按引擎当前样式重置（不覆盖外部字体页改动）。
