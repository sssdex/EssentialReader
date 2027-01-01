package io.legado.app.eink.platform

import android.content.Context
import android.util.Log
import io.legado.app.eink.device.DeviceProfile
import io.legado.app.eink.device.RefreshBackendKind
import io.legado.app.eink.device.detectDeviceProfile
import io.legado.app.eink.designsystem.refresh.EInkRefreshController
import io.legado.app.eink.designsystem.refresh.EInkRefreshIntent
import java.io.File

/**
 * 归一化刷新档位：各厂商接口的命名/取值不同，策略层只认这四档。
 * - FAST：交互/输入/浮层覆盖，低闪快速
 * - PARTIAL：翻页局部刷新
 * - REGAL：内容稳定后的高质量灰阶刷新
 * - FULL：全量重绘/清残影/大范围导航
 */
enum class EInkRefreshMode {
    FAST,
    PARTIAL,
    FULL,
    REGAL,
}

/** 语义刷新意图 → 归一化档位（纯函数）。 */
internal fun EInkRefreshIntent.toRefreshMode(): EInkRefreshMode = when (this) {
    EInkRefreshIntent.Interactive,
    EInkRefreshIntent.TextInput,
    EInkRefreshIntent.Overlay -> EInkRefreshMode.FAST
    EInkRefreshIntent.PageTurn -> EInkRefreshMode.PARTIAL
    EInkRefreshIntent.ContentStable -> EInkRefreshMode.REGAL
    EInkRefreshIntent.Navigation,
    EInkRefreshIntent.FullRedraw,
    EInkRefreshIntent.ClearGhosting -> EInkRefreshMode.FULL
}

/** sysfs `/sys/class/eink/mode` 常见字符串取值。 */
internal fun EInkRefreshMode.sysfsToken(): String = name.lowercase()

/**
 * 通用 `eink` 系统服务的模式码。不同厂商具体编码不同，这里采用
 * FAST=0 / PARTIAL=1 / REGAL=2 / FULL=3 的保守约定；调用失败即闭锁降级。
 */
internal fun EInkRefreshMode.serviceModeCode(): Int = when (this) {
    EInkRefreshMode.FAST -> 0
    EInkRefreshMode.PARTIAL -> 1
    EInkRefreshMode.REGAL -> 2
    EInkRefreshMode.FULL -> 3
}

/** 硬件刷新后端：返回是否真正执行成功。实现不得抛异常。 */
fun interface EInkRefreshBackend {
    fun request(mode: EInkRefreshMode): Boolean
}

/** sysfs 模式节点后端：写入 fast/partial/full/regal 字符串。 */
internal class SysfsRefreshBackend(private val path: String) : EInkRefreshBackend {
    override fun request(mode: EInkRefreshMode): Boolean = try {
        File(path).writeText(mode.sysfsToken())
        true
    } catch (_: Throwable) {
        false
    }
}

/**
 * 通用 `eink` 系统服务后端：反射查找 setMode(String/int)、setRefreshMode(int)、
 * setEinkMode(int)、requestRefresh(int)。任一签名调用成功即返回 true；
 * 权限/签名不符返回 false（调用方据此静默降级，不重试不崩溃）。
 */
internal class EinkServiceRefreshBackend(private val service: Any) : EInkRefreshBackend {
    override fun request(mode: EInkRefreshMode): Boolean {
        val methods = try {
            service.javaClass.methods.toList()
        } catch (_: Throwable) {
            emptyList()
        }
        val setModeString = methods.firstOrNull {
            it.name == "setMode" && it.parameterTypes.contentEquals(arrayOf(String::class.java))
        }
        if (setModeString != null) {
            try {
                setModeString.invoke(service, mode.sysfsToken())
                return true
            } catch (_: Throwable) {
                // 尝试下一个签名
            }
        }
        val intNames = setOf("setMode", "setRefreshMode", "setEinkMode", "requestRefresh")
        val setModeInt = methods.firstOrNull {
            it.name in intNames && it.parameterTypes.contentEquals(arrayOf(java.lang.Integer.TYPE))
        }
        if (setModeInt != null) {
            try {
                setModeInt.invoke(service, mode.serviceModeCode())
                return true
            } catch (_: Throwable) {
                // 降级
            }
        }
        return false
    }
}

/**
 * 设备刷新控制器：实现设计系统 [EInkRefreshController]，按 [DeviceProfile]
 * 选择能力探测通过的硬件后端；任何后端失败都静默降级为 no-op（不依赖 root、
 * 不写无权限节点、不崩溃）。
 *
 * 厂商后端选择：
 * - 系统 `eink` 服务（EINK_SERVICE）：反射调用其刷新方法；
 * - sysfs `/sys/class/eink/mode` 可写（SYSFS_MODE）：写入档位字符串；
 * - 掌阅 EPDC：水波纹翻页沿用既有 [IReaderEpdcPageTurnEffect]（由 VM 翻页
 *   路径独立触发），这里不重复写未知命令；
 * - 无可用接口（如文石 Leaf5 只读节点）：NONE，安全空操作。
 */
class DeviceRefreshController(
    private val backend: EInkRefreshBackend?,
    val profile: DeviceProfile? = null,
) : EInkRefreshController {

    override fun requestRefresh(intent: EInkRefreshIntent) {
        val mode = intent.toRefreshMode()
        val ok = try {
            backend?.request(mode) == true
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            Log.d(TAG, "refresh ${intent.name}->${mode.name} skipped (backend=${profile?.refreshBackend ?: "none"})")
        }
    }

    companion object {
        private const val TAG = "EInkRefresh"

        /** 按设备能力创建控制器：探测失败也返回可用的 no-op 控制器。 */
        fun create(context: Context): DeviceRefreshController {
            val profile = runCatching { detectDeviceProfile(context) }.getOrNull()
            val backend: EInkRefreshBackend? = when (profile?.refreshBackend) {
                RefreshBackendKind.EINK_SERVICE -> profile?.einkServiceName?.let { name ->
                    runCatching { context.getSystemService(name) }.getOrNull()
                        ?.let { EinkServiceRefreshBackend(it) }
                }
                RefreshBackendKind.SYSFS_MODE -> profile?.sysEinkModePath?.let { path ->
                    if (runCatching { File(path).canWrite() }.getOrDefault(false)) {
                        SysfsRefreshBackend(path)
                    } else {
                        null
                    }
                }
                else -> null
            }
            Log.i(TAG, "device=${profile?.displayName} backend=${profile?.refreshBackend} path=${profile?.sysEinkModePath}")
            return DeviceRefreshController(backend, profile)
        }
    }
}
