# 文石 Leaf5 原生刷新适配与刷新设置（P1-D）

对应版本 `v0.1.5-p1d`，基于 `v0.1.4-p1a`。

## 目标

文石 Leaf5 真机原生适配（调用文石固件隐藏刷新接口控制刷新波形），同时
其它机型保持按能力回退（系统 `eink` 服务 / sysfs 节点 / 无操作），不因
本批改动崩溃或功能回退。

## 设备探测与后端选择

`eink-lib/.../device/DeviceProfile.kt`：

- `RefreshBackendKind` 新增 `ONYX`。
- `DeviceProbe` 新增 `onyxViewUpdateHelperAvailable` / `onyxRegalSupported`。
- `DeviceProfile` 新增 `isOnyx` / `onyxRegalSupported`。
- 探测：`isOnyxBrand(manufacturer, brand)`（`ONYX` / `Onyx` / `BOOX`，忽略大小写）
  且 `Class.forName("android.onyx.ViewUpdateHelper")` 可加载；再反射
  `supportRegal()` 读 Regal 能力（失败回落 false）。
- 后端优先级：`ONYX`（品牌命中 + 框架类存在）> `EINK_SERVICE`（可获取系统
  `eink`/`eink_service` 服务）> `SYSFS_MODE`（`/sys/class/eink/mode` 等节点
  可写）> `NONE`（安全空操作）。非文石品牌即使同名字段也不会走 `ONYX`。

## 文石原生刷新后端

新增 `eink-lib/.../platform/OnyxRefreshBackend.kt`（反射自 Leaf5 固件
`framework.jar` 中 `android.onyx.ViewUpdateHelper` 与 `View` 隐藏方法）：

- 模式码：`FAST → 1`（UI_DU_MODE）、`PARTIAL → 2`（UI_GU_MODE）、
  `FULL → 98`（UI_GC_MODE）、`REGAL → 6`（UI_REGAL_MODE，设备不支持
  Regal 时回落 2）。
- 执行路径：优先 `View.setDefaultUpdateMode(code)` + `View.postInvalidate()`
  （下一次绘制按该波形提交），失败回退
  `ViewUpdateHelper.refreshScreen(View, code)`。
- 目标视图：组合根 `LocalView`（`EInkHostActivity` 的 `EInkRoot` 经
  `DeviceRefreshController.attachTargetView/detachTargetView` 绑定）。
- 任何反射/权限/线程异常捕获后返回 false，控制器记日志静默降级；主线程外
  经 `View.post` 派发到主线程。

`DeviceRefreshController.kt`：

- `create(context)` 在 `ONYX` 后端时装配 `OnyxRefreshBackend`。
- `requestRefresh(intent)` 读取 `GlobalSettings`：`refreshControlEnabled=false`
  时静默跳过；`refreshModeOverride` 非 `auto` 时覆盖语义档位；日志
  `refresh <Intent>-><Mode> ok|skipped (backend=...)`。

## 刷新设置页与偏好

- `GlobalSettings` 新增（带默认实现，旧宿主兼容）：
  - `refreshControlEnabled: Boolean`（默认 true）——自动刷新编排总开关；
  - `fullRefreshPageInterval: Int`（默认 6，0 = 关闭周期性全刷）；
  - `refreshModeOverride: String`（默认 `auto`；`fast`/`partial`/`full`/`regal`）。
- `app/.../bridge/EInkBridge.kt`：三键落入 `eink_preferences`
  （`einkRefreshControlEnabled` / `einkFullRefreshPageInterval` /
  `einkRefreshModeOverride`）。
- 新增 `eink-lib/.../feature/home/RefreshSettingsScreen.kt`（入口
  「我的 → 刷新设置」，路由 `EInkScreen.RefreshSettings`）：
  - 设备信息：机型、刷新后端（文石原生 / 系统 eink 服务 / sysfs 节点 /
    无硬件接口）、Regal 支持；
  - 刷新策略：自动刷新编排开关、全刷间隔循环（每 4/6/10/20 页或关闭）、
    刷新档位覆盖循环（自动 / 快速 / 局部 / 全刷 / Regal）；
  - 手动操作：「立即全刷（清残影）」。
- `ReaderScreen.kt`：翻页全刷间隔改读 `GlobalSettings.fullRefreshPageInterval`
  （0 关闭；章末页 / 章节切换 / 含图片页仍恒全刷）。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache` `BUILD SUCCESSFUL
  in 1m 50s`；新增用例：
  - `DeviceProfileTest`：文石品牌 + 框架类 → ONYX；非文石品牌不选 ONYX；
    文石品牌无框架类回落 sysfs。
  - `DeviceRefreshControllerTest`：文石模式码映射与 Regal 回落 GU；刷新档位
    覆盖偏好解析。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL in
  6m 23s`（208 tasks：20 executed / 188 up-to-date），无新增编译告警。
- 文石 Leaf5（`ea917f3`）安装 debug APK 后：
  - 冷启动 `TotalTime: 3872ms`；logcat `EInkRefresh: device=ONYX Leaf5
    backend=ONYX path=null onyxRegal=false`（Leaf5 上 `supportRegal()` 返回
    false，REGAL 档回落 GU）。
  - 打开书籍 → 阅读页翻页：每次翻页日志
    `onyx setDefaultUpdateMode=2 ok` + `refresh PageTurn->PARTIAL ok
    (backend=ONYX)`；连续 6 页后触发 `onyx setDefaultUpdateMode=98 ok` +
    `refresh FullRedraw->FULL ok (backend=ONYX)`。
  - 「我的 → 刷新设置」页面 UI dump：设备 `ONYX Leaf5`、刷新后端
    `文石原生（Onyx EPD）`、Regal `未检测到`、自动刷新编排 `开`、全刷间隔
    `每 6 页`、刷新档位 `自动`、按钮 `立即全刷（清残影）`。
  - 点击「立即全刷（清残影）」：`onyx setDefaultUpdateMode=98 ok` +
    `refresh ClearGhosting->FULL ok (backend=ONYX)`；全程无 FATAL EXCEPTION。
  - 截图：`work/screenshots/refresh-settings-leaf5.png`。

## 未验证 / 注意

- 真机仅通过 logcat 确认反射调用与模式码下发成功，未对「翻页残影/全刷
  闪烁」做截图级视觉量化对比。
- 其它品牌机型（系统 `eink` 服务 / sysfs 可写节点）未做本批真机回归，沿用
  既有单测与降级路径。
- Leaf5 未检测到 Regal（`supportRegal()=false`），《刷新档位》选 Regal 时
  实际使用 GU（2）。
