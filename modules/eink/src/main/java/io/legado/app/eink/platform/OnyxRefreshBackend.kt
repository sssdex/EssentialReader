package io.legado.app.eink.platform

import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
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

    private val wave = OnyxWaveform()
    private var pending: RestoreAfterDraw? = null
    private var original: Int? = null

    override fun request(mode: EInkRefreshMode): Boolean {
        val view = viewProvider() ?: return false
        val code = mode.onyxModeCode(regalSupported)
        if (Looper.myLooper() == Looper.getMainLooper()) return applyMode(view, code)
        return view.post {
            if (viewProvider() === view && view.isAttachedToWindow) applyMode(view, code)
        }
    }

    private fun write(view: View, code: Int): Boolean {
        val setter = setDefaultUpdateMode ?: return false
        return runCatching {
            setter.invoke(view, code)
            Log.d(TAG, "onyx setDefaultUpdateMode=$code ok")
            true
        }.getOrDefault(false)
    }

    private fun applyMode(view: View, code: Int): Boolean {
        if (!view.isAttachedToWindow) return false
        if (!wave.needsWrite(code)) return true
        if (code == OnyxModeCodes.REGAL) ensureRegalEnabled()
        if (original == null) {
            original = runCatching {
                View::class.java.getMethod("getDefaultUpdateMode").invoke(view) as Int
            }.getOrNull()?.takeIf { it >= 0 && it != OnyxModeCodes.FULL_GC } ?: OnyxModeCodes.PARTIAL_GU
        }
        if (!write(view, code)) {
            val refresher = refreshScreen ?: return false
            return runCatching {
                refresher.invoke(null, view, code)
                Log.d(TAG, "onyx refreshScreen=$code ok")
                true
            }.getOrDefault(false)
        }
        wave.applied(code)
        if (wave.transient) {
            pending?.cancel()
            pending = RestoreAfterDraw(view).also { it.arm() }
        }
        // Compose already dirties the changed page or overlay. Only a clean-up
        // request must work without a content change.
        if (code == OnyxModeCodes.FULL_GC) view.invalidate()
        return true
    }

    /** A default mode is sticky on Leaf5. Restore GU after the frame has been submitted.
     * The watchdog covers a hidden window or a coalesced state change with no draw. */
    private inner class RestoreAfterDraw(val view: View) : ViewTreeObserver.OnDrawListener, Runnable {
        val observer = view.viewTreeObserver
        private var posted = false
        fun arm() {
            if (observer.isAlive) observer.addOnDrawListener(this)
            view.postDelayed(this, 350L)
        }
        override fun onDraw() {
            if (!posted) {
                posted = true
                view.post(this)
            }
        }
        fun cancel() {
            view.removeCallbacks(this)
            if (observer.isAlive) observer.removeOnDrawListener(this)
        }
        override fun run() {
            if (pending !== this) return
            pending = null
            cancel()
            if (viewProvider() !== view || !wave.transient) return
            if (write(view, OnyxModeCodes.PARTIAL_GU)) wave.applied(OnyxModeCodes.PARTIAL_GU)
            else wave.reset()
        }
    }

    fun release(view: View) {
        pending?.cancel()
        pending = null
        original?.let { if (wave.code != it) write(view, it) }
        original = null
        wave.reset()
    }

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

/** View-scoped, main thread only. A pending full refresh wins over the same frame's overlay. */
internal class OnyxWaveform {
    var code: Int? = null
        private set
    val transient get() = code != null && code != OnyxModeCodes.PARTIAL_GU

    fun needsWrite(next: Int): Boolean = code != next && code != OnyxModeCodes.FULL_GC &&
        !(transient && next == OnyxModeCodes.PARTIAL_GU)

    fun applied(next: Int) { code = next }
    fun reset() { code = null }
}
