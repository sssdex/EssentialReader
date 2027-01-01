# Leaf5 Regal 支持检测修复（v0.1.10-p1h2）

基于 `v0.1.9-p1h`，修复「刷新设置」页在文石 Leaf5 上显示
「Regal 支持：未检测到」的问题。

## 根因

- 应用 `targetSdk = 37`，Leaf5 为 Android 13（API 33）。
- `android.onyx.ViewUpdateHelper.supportRegal()` 在 framework hidden API
  黑名单（`blocked`）中；真机 logcat 明确记录：

  ```
  W zusa.eink.debug: Accessing hidden method
    Landroid/onyx/ViewUpdateHelper;->supportRegal()Z
    (blocked, reflection, denied)
  ```

  同一条日志里 `ViewUpdateHelper.refreshScreen(Landroid/view/View;I)V` 也被
  denied，只有公开可见的 `View.setDefaultUpdateMode(int)` 可用。
- `probeOnyx()` 原先仅 `runCatching { helper.getMethod("supportRegal").invoke(null) }`
  ，异常被吞掉后回落 `false`，于是 `onyxRegalSupported=false`，页面显示
  「未检测到」。

## 真机实际能力

用 shell `app_process`（不受应用 hidden API 策略约束）在 Leaf5 上直接探测：

```
class=class android.onyx.ViewUpdateHelper loader=java.lang.BootClassLoader@...
supportRegal=true
setDefaultUpdateMode=public void android.view.View.setDefaultUpdateMode(int)
```

说明 Leaf5 固件/硬件**支持 Regal**，此前的「未检测到」是应用侧误判，而非设备
不支持。

## 修复

新增 `eink-lib/.../platform/OnyxSurfaceBridge.kt`（不依赖 root）：

1. **hidden API 豁免**：`ensureHiddenApiExemption()` 用 `VMRuntime.setHiddenApiExemptions`
   只豁免 `Landroid/onyx/` 与 `Landroid/os/ServiceManager;` 前缀；成功后即可反射
   调用 `ViewUpdateHelper` 的 `supportRegal()` / `enableRegal(boolean)` /
   `refreshScreen(View,int)`。
2. **SurfaceFlinger 直连事务（豁免失败时兜底）**：通过反射
   `android.os.ServiceManager.getService("SurfaceFlinger")` 取 binder，再以
   `android.ui.ISurfaceComposer` 事务码直接调用与 `ViewUpdateHelper` 相同的
   原生接口：
   - `SUPPORT_REGAL = 16711708`（reply 首个 int > 0 表示支持）；
   - `ENABLE_REGAL = 16711722`（data 写入 0/1 开关 Regal 波形）。

`DeviceProfile.probeOnyx()` 改为：反射 `supportRegal()` 失败 → 尝试豁免后
再反射 → 仍失败则走 `OnyxSurfaceBridge.supportRegalViaBinder()`。

`OnyxRefreshBackend` 首次进入 Regal 档位（`UI_REGAL_MODE = 6`）时懒调用一次
`enableRegal(true)`（反射优先、失败走 binder，与 NeoReader 的
`RegalRefreshProvider.applyRegalUpdate()` 先 `enableRegal()` 再设
`UpdateMode.REGAL` 的顺序一致），失败会重置标志下次重试。

## 验证记录

- `:modules:eink:testDebugUnitTest --no-configuration-cache` `BUILD SUCCESSFUL
  in 20s`。
- `:app:assembleAppCoreDebug --no-configuration-cache` `BUILD SUCCESSFUL in
  3m 32s`。
- 文石 Leaf5 真机（debug 包 `io.legato.kazusa.eink.debug`）：
  - 启动日志：
    ```
    W ... Accessing hidden method Landroid/onyx/ViewUpdateHelper;->supportRegal()Z (blocked, reflection, denied)
    D EInkRefresh: onyx hiddenApiExemption=false
    W ... Accessing hidden method Landroid/os/ServiceManager;->getService(Ljava/lang/String;)Landroid/os/IBinder; (unsupported, reflection, allowed)
    I EInkRefresh: device=ONYX Leaf5 backend=ONYX path=null onyxRegal=true
    ```
    说明 `VMRuntime` 豁免在 Android 13 上无效，但 SurfaceFlinger 事务兜底路径
    成功把 `supportRegal` 判为支持。
  - 「我的 → 刷新设置」页显示：设备 `ONYX Leaf5`、刷新后端
    `文石原生（Onyx EPD）`、Regal 支持 `支持`（截图
    `work/screenshots/refresh-settings-regal.png`）。
  - 刷新档位切到 `Regal` → 点「立即全刷（清残影）」日志：
    ```
    D EInkRefresh: onyx enableRegal=true
    D EInkRefresh: onyx setDefaultUpdateMode=6 ok
    D EInkRefresh: refresh ClearGhosting->REGAL ok (backend=ONYX)
    ```
  - 切回 `自动` / `全刷间隔 每 6 页` 后打开书架夹具书：阅读页与章节切换
    正常（`Overlay->FAST`、`FullRedraw->FULL` 均 `ok (backend=ONYX)`），
    无 FATAL EXCEPTION。

## 未完成 / 未验证

- `ServiceManager.getService` 在日志中为 `unsupported, reflection, allowed`
  （debug 包）。unsigned release（非 debuggable）包上该反射是否仍被放行未验证；
  若被拒，`supportRegal` 会回落 `false`（不影响刷新，只是 Regal 档位回落 GU）。
  需在后续 release 真机安装验证时确认。
- `VMRuntime.setHiddenApiExemptions` 路径在 Android 13 返回失败（`hiddenApiExemption=false`），
  保留作为低版本系统兜底，实际 Leaf5 走 binder 事务。
