# P2：前光控制与性能/省电现状（v0.1.12-p2a）

对应版本 `v0.1.12-p2a`，基于 `v0.1.11-p1j`。

## 前光（文石 Onyx）

- 新增 `eink-lib/.../platform/OnyxFrontLight.kt`：
  - 优先 sysfs：`/sys/class/backlight/onyx_bl_br/brightness`（暖光）与
    `onyx_bl_ct/brightness`（冷光），读 `max_brightness`；写入前检查
    `canWrite()`；
  - 回退反射 `android.onyx.hardware.DeviceController`
    （`getFrontLightConfigValue` / `setFrontLightConfigValue`）；
  - 失败全部静默返回 false/0，不崩溃。
- `RefreshSettingsScreen` 新增「前光」区：
  - 接口可用时：暖光/冷光两行，各显示 `当前值 / 最大值` + `关闭` / `-step` / `+step`
    （step = max/4）；
  - 不可用且为文石设备时：显示「前光亮度（系统设置）→ 打开系统显示设置」，
    跳转 `Settings.ACTION_DISPLAY_SETTINGS`。
- Leaf5 实测限制（Android 13）：
  - sysfs 节点虽为 `-rw-rw-rw-`，应用 uid 访问仍被 SELinux 拒绝：
    `run-as … ls /sys/class/backlight/onyx_bl_br/` → `Permission denied`；
  - 反射 `DeviceController->getFrontLightConfigValue` 被 hidden API 黑名单拦截：
    logcat `Accessing hidden method ... (blocked, reflection, denied)`；
  - 因此 Leaf5 上该页显示系统显示设置兜底入口；具备可写节点的文石机型/root
    环境可直接使用暖光/冷光调节。

## 省电 / 性能 / UI（现状与本版范围）

- 已具备的省电与性能机制：
  - 文石原生刷新编排：交互 DU、翻页 GU、内容稳定 Regal、全刷 GC，避免整页
    频繁全刷造成残影与刷新耗电；全刷间隔可调（4/6/10/20/关）；
  - 纯 E-Ink Compose 界面：无动画过渡（immediate replacement）、零阴影、
    直角高对比、静态分页（列表/我的页按页切换，减少连续滚动重绘）；
  - `baselineprofile` 插件与生成目录（`app/src/appRelease|appNoR8/generated/`
    `baselineProfiles/baseline-prof.txt`）沿用宿主，用于启动与滚动预热；
  - 应用 `appCoreRelease` arm64 约 14.65 MiB（P1-A 体积目标内）。
- 本版未实现（后续 backlog）：
  - 横屏双页排版、页脚/页眉自定义预设的快捷切换 UI；
  - 独立的省电模式开关（如低刷新档位/超时自动清后台）与新 Baseline Profile
    重新生成；
  - 参考微信读书 / 起点读书的视觉重设计（大字号留白、章节卡片、前光快捷
    浮层等）需单独拆包分析与设计评审；
  - 完整模式备份里继承的排版参数仅按 E-Ink 现有映射呈现。
- 收尾项状态：
  - 「完整模式」入口：core `EInkMainActivity.supportsFullMode=false`，宿主传
    `exitToFullMode=null`，`MineScreen` 该行不渲染（已无入口）；
  - P1-A 源集迁移瘦身：未执行（仍在 `app` 内复用完整模式数据层）；
  - unsigned release 真机安装：未重新验证（沿用 v0.1.4 构建记录）；
  - Robolectric 宿主单测：依赖网络拉取 android-all，未补跑。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache`：`BUILD SUCCESSFUL`。
- `:app:assembleAppCoreDebug --no-configuration-cache`：`BUILD SUCCESSFUL in
  3m 40s`（前光 sysfs 版）；加系统设置兜底入口后增量构建 `BUILD SUCCESSFUL in
  43s`。
- Leaf5 真机：刷新设置页显示「前光 → 前光亮度（系统设置）→ 打开系统显示
  设置」，点击后前台切到 `com.android.settings/.Settings$DisplaySettingsActivity`，
  返回正常；无 FATAL EXCEPTION。sysfs  jailed / hidden API 拦截证据：
  `run-as … cat /sys/class/backlight/onyx_bl_br/brightness` → `Permission denied`；
  logcat `Accessing hidden method Landroid/onyx/hardware/DeviceController;-
  >getFrontLightConfigValue(...)I (blocked, reflection, denied)`。
