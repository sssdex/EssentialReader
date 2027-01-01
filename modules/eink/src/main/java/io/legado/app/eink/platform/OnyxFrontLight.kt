package io.legado.app.eink.platform

import android.content.Context
import android.util.Log
import java.io.File

/**
 * 文石（Onyx Boox）前光控制。
 *
 * Leaf5 上 `/sys/class/backlight/onyx_bl_br/brightness`（暖光）与
 * `onyx_bl_ct/brightness`（冷光）为 world-writable（0666），无需 root 即可
 * 直接读写；优先走 sysfs，节点不可用时回退反射
 * `android.onyx.hardware.DeviceController`（Android 13 hidden API 通常会被
 * 拦截，故仅作兜底）。所有操作失败返回 false / 0，不崩溃。
 */
internal object OnyxFrontLight {
    private const val TAG = "EInkRefresh"
    private const val WARM_NODE = "/sys/class/backlight/onyx_bl_br/brightness"
    private const val WARM_MAX = "/sys/class/backlight/onyx_bl_br/max_brightness"
    private const val COLD_NODE = "/sys/class/backlight/onyx_bl_ct/brightness"
    private const val COLD_MAX = "/sys/class/backlight/onyx_bl_ct/max_brightness"
    private const val CONTROLLER = "android.onyx.hardware.DeviceController"

    private fun writable(path: String): Boolean = runCatching {
        val f = File(path)
        f.exists() && f.canWrite()
    }.getOrDefault(false)

    private fun readInt(path: String, fallback: Int): Int = runCatching {
        File(path).readText().trim().toInt()
    }.getOrDefault(fallback)

    private fun writeInt(path: String, value: Int): Boolean = runCatching {
        File(path).writeText(value.toString())
        true
    }.onFailure {
        Log.d(TAG, "onyx frontlight write fail: ${it.message}")
    }.getOrDefault(false)

    fun available(): Boolean = writable(WARM_NODE) || writable(COLD_NODE) ||
        controllerMethod("getFrontLightConfigValue", Context::class.java) != null

    // ---- 暖光 ----
    fun currentWarm(context: Context): Int =
        if (writable(WARM_NODE)) readInt(WARM_NODE, 0) else currentFallback(context)

    fun maxWarm(): Int = readInt(WARM_MAX, 32).takeIf { it > 0 } ?: 32

    fun setWarm(context: Context, value: Int): Boolean {
        if (!writable(WARM_NODE)) return setFallback(context, value)
        return writeInt(WARM_NODE, value.coerceIn(0, maxWarm()))
    }

    // ---- 冷光 ----
    fun currentCold(context: Context): Int =
        if (writable(COLD_NODE)) readInt(COLD_NODE, 0) else currentFallback(context)

    fun maxCold(): Int = readInt(COLD_MAX, 32).takeIf { it > 0 } ?: 32

    fun setCold(context: Context, value: Int): Boolean {
        if (!writable(COLD_NODE)) return setFallback(context, value)
        return writeInt(COLD_NODE, value.coerceIn(0, maxCold()))
    }

    // ---- DeviceController 兜底（hidden API 不可用时静默失败）----
    private fun controllerMethod(name: String, vararg params: Class<*>): java.lang.reflect.Method? =
        runCatching {
            Class.forName(CONTROLLER).getMethod(name, *params)
        }.getOrNull()

    private fun currentFallback(context: Context): Int = runCatching {
        (controllerMethod("getFrontLightConfigValue", Context::class.java)
            ?.invoke(null, context) as? Number)?.toInt()
    }.getOrNull() ?: 0

    private fun setFallback(context: Context, value: Int): Boolean = runCatching {
        val setter = controllerMethod(
            "setFrontLightConfigValue",
            Context::class.java,
            Integer.TYPE,
        ) ?: return false
        setter.invoke(null, context, value.coerceAtLeast(0))
        true
    }.getOrDefault(false)
}
