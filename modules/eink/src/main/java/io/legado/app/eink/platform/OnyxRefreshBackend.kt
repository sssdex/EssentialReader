package io.legado.app.eink.platform

import android.os.Looper
import android.util.Log
import android.view.View
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 文石（Onyx Boox）固件原生刷新模式码（取自 Leaf5 / Android 13 framework.jar
 * 中 `android.onyx.ViewUpdateHelper` 的 `UI_*` 常量）。
 */
internal object OnyxModeCodes {
    /** 快速单色波形（UI_DU_MODE）：浮层/输入/交互反馈。 */
    const val FAST_DU = 1

    /** 快速灰阶波形（UI_GU_MODE）：整页翻页局部刷新。 */
    const val PARTIAL_GU = 2

    /** 高质量灰阶 Regal 波形（UI_REGAL_MODE）：内容稳定后的刷新。 */
    const val REGAL = 6

    /** 全屏 GC 清残影刷新（UI_GC_MODE）：整屏重绘 / 清残影 / 章节切换。 */
    const val FULL_GC = 98
}

/**
 * 归一化刷新档位 → 文石模式码（纯函数）。设备不支持 Regal 时 REGAL 回落 GU。
 */
internal fun EInkRefreshMode.onyxModeCode(regalSupported: Boolean): Int = when (this) {
    EInkRefreshMode.FAST -> OnyxModeCodes.FAST_DU
    EInkRefreshMode.PARTIAL -> OnyxModeCodes.PARTIAL_GU
    EInkRefreshMode.REGAL -> if (regalSupported) OnyxModeCodes.REGAL else OnyxModeCodes.PARTIAL_GU
    EInkRefreshMode.FULL -> OnyxModeCodes.FULL_GC
}

/**
 * 文石固件原生刷新后端：不依赖 root / 厂商服务，通过反射调用文石定制框架
 * 的 `View.setDefaultUpdateMode(int)`（随下一次 invalidate 的绘制以该波形
 * 提交），不可用时回退 `android.onyx.ViewUpdateHelper.refreshScreen(View, int)`。
 * 仅在 [io.legado.app.eink.device.DeviceProfile.refreshBackend] = ONYX
 * （品牌命中且框架类可加载）时由 [DeviceRefreshController.create] 装配。
 *
 * 任何反射/权限/线程异常一律捕获返回 false（控制器记日志后静默降级），
 * 不重试、不崩溃。主线程外调用经 `View.post` 派发到主线程。
 */
internal class OnyxRefreshBackend(
    private val viewProvider: () -> View?,
    private val regalSupported: Boolean = false,
) : EInkRefreshBackend {

    private val setDefaultUpdateMode: Method? = runCatching {
        View::class.java.getMethod("setDefaultUpdateMode", Integer.TYPE)
    }.getOrNull()

    private val refreshScreen: Method? = runCatching {
        Class.forName("android.onyx.ViewUpdateHelper")
            .getMethod("refreshScreen", View::class.java, Integer.TYPE)
    }.getOrNull()

    private val regalEnabled = AtomicBoolean(false)

    override fun request(mode: EInkRefreshMode): Boolean {
        val view = runCatching { viewProvider() }.getOrNull() ?: return false
        val code = mode.onyxModeCode(regalSupported)
        return runCatching {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                applyMode(view, code)
            } else {
                view.post { applyMode(view, code) }
                true
            }
        }.getOrDefault(false)
    }

    private fun applyMode(view: View, code: Int): Boolean {
        if (code == OnyxModeCodes.REGAL) {
            ensureRegalEnabled()
        }
        val setter = setDefaultUpdateMode
        if (setter != null) {
            val ok = runCatching {
                setter.invoke(view, code)
                view.postInvalidate()
                true
            }.getOrDefault(false)
            if (ok) {
                Log.d(TAG, "onyx setDefaultUpdateMode=$code ok")
                return true
            }
        }
        val refresher = refreshScreen ?: return false
        val ok = runCatching {
            refresher.invoke(null, view, code)
            true
        }.getOrDefault(false)
        Log.d(TAG, "onyx refreshScreen=$code ok=$ok")
        return ok
    }

    /** 首次进入 Regal 档位时向固件打开 Regal 波形（与 NeoReader 的做法一致）。 */
    private fun ensureRegalEnabled() {
        if (!regalSupported || !regalEnabled.compareAndSet(false, true)) return
        val ok = OnyxSurfaceBridge.enableRegalViaReflection(true) ||
            OnyxSurfaceBridge.enableRegalViaBinder(true)
        if (!ok) regalEnabled.set(false)
        Log.d(TAG, "onyx enableRegal=$ok")
    }

    companion object {
        private const val TAG = "EInkRefresh"
    }
}
