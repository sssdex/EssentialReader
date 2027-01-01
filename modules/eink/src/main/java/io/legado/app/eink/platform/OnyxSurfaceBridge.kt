package io.legado.app.eink.platform

import android.os.IBinder
import android.os.Parcel
import android.util.Log
import java.lang.reflect.Method

/**
 * 文石 SurfaceFlinger 事务桥（无 root）。
 *
 * Leaf5（Android 13）把 `android.onyx.ViewUpdateHelper` 的 `supportRegal()` /
 * `enableRegal(boolean)` 列入 framework hidden API 黑名单，普通反射会被直接
 * 拒绝（logcat: `Accessing hidden method ... (blocked, reflection, denied)`）。
 * 这里提供两条不受黑名单影响的路径：
 * 1. 申请进程级 hidden API 豁免（`VMRuntime.setHiddenApiExemptions`，只豁免
 *    `Landroid/onyx/` 与 `Landroid/os/ServiceManager;` 前缀）后再反射；
 * 2. 直接向 SurfaceFlinger 发送与 `ViewUpdateHelper` 相同的
 *    `android.ui.ISurfaceComposer` 事务码（SUPPORT_REGAL / ENABLE_REGAL）。
 *
 * 所有调用失败一律返回 false / null，不抛异常。
 */
internal object OnyxSurfaceBridge {
    private const val TAG = "EInkRefresh"
    internal const val SF_SERVICE = "SurfaceFlinger"
    internal const val SF_TOKEN = "android.ui.ISurfaceComposer"
    internal const val CODE_SUPPORT_REGAL = 16711708
    internal const val CODE_ENABLE_REGAL = 16711722
    private val EXEMPT_PREFIXES = arrayOf("Landroid/onyx/", "Landroid/os/ServiceManager;")

    @Volatile
    private var exemptionAttempted = false

    @Volatile
    private var exemptionGranted = false

    /** 尝试申请 hidden API 豁免（每进程只试一次），成功返回 true。 */
    fun ensureHiddenApiExemption(): Boolean {
        if (exemptionAttempted) return exemptionGranted
        synchronized(this) {
            if (!exemptionAttempted) {
                exemptionGranted = runCatching {
                    val forName = Class::class.java.getDeclaredMethod("forName", String::class.java)
                    val getDeclaredMethod = Class::class.java.getDeclaredMethod(
                        "getDeclaredMethod", String::class.java, arrayOf<Class<*>>().javaClass
                    )
                    val vmRuntimeClass = forName.invoke(null, "dalvik.system.VMRuntime") as Class<*>
                    val getRuntime = getDeclaredMethod.invoke(vmRuntimeClass, "getRuntime", null) as Method
                    val stringArrayClass =
                        java.lang.reflect.Array.newInstance(String::class.java, 0).javaClass
                    val setHiddenApiExemptions = getDeclaredMethod.invoke(
                        vmRuntimeClass, "setHiddenApiExemptions", arrayOf<Class<*>>(stringArrayClass)
                    ) as Method
                    val vmRuntime = getRuntime.invoke(null)
                    setHiddenApiExemptions.invoke(vmRuntime, EXEMPT_PREFIXES)
                    true
                }.getOrDefault(false)
                exemptionAttempted = true
                Log.d(TAG, "onyx hiddenApiExemption=$exemptionGranted")
            }
        }
        return exemptionGranted
    }

    /** 反射调用 `ViewUpdateHelper.supportRegal()`，失败返回 null。 */
    fun supportRegalViaReflection(): Boolean? = runCatching {
        val helper = Class.forName("android.onyx.ViewUpdateHelper")
        helper.getMethod("supportRegal").invoke(null) as? Boolean
    }.getOrNull()

    /** 反射调用 `ViewUpdateHelper.enableRegal(boolean)`。 */
    fun enableRegalViaReflection(enabled: Boolean): Boolean = runCatching {
        val helper = Class.forName("android.onyx.ViewUpdateHelper")
        helper.getMethod("enableRegal", java.lang.Boolean.TYPE).invoke(null, enabled)
        true
    }.getOrDefault(false)

    /** 直接向 SurfaceFlinger 查询 Regal 支持（SUPPORT_REGAL 事务）。 */
    fun supportRegalViaBinder(): Boolean = runCatching {
        val sf = surfaceFlinger() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SF_TOKEN)
            if (!sf.transact(CODE_SUPPORT_REGAL, data, reply, 0)) return false
            reply.readInt() > 0
        } finally {
            data.recycle()
            reply.recycle()
        }
    }.getOrDefault(false)

    /** 直接向 SurfaceFlinger 开关 Regal（ENABLE_REGAL 事务）。 */
    fun enableRegalViaBinder(enabled: Boolean): Boolean = runCatching {
        val sf = surfaceFlinger() ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SF_TOKEN)
            data.writeInt(if (enabled) 1 else 0)
            sf.transact(CODE_ENABLE_REGAL, data, reply, 0)
            true
        } finally {
            data.recycle()
            reply.recycle()
        }
    }.getOrDefault(false)

    private fun surfaceFlinger(): IBinder? = runCatching {
        Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, SF_SERVICE) as? IBinder
    }.getOrNull()
}
