package io.legado.app.eink.device

import android.content.Context
import android.os.Build
import io.legado.app.eink.platform.IReaderEpdcPageTurnEffect
import io.legado.app.eink.platform.OnyxSurfaceBridge
import io.legado.app.eink.platform.isIReaderBrand
import java.io.File

/** 当前设备可用的刷新后端（能力探测结果，决定 [io.legado.app.eink.platform.DeviceRefreshController] 走哪条路）。 */
enum class RefreshBackendKind {
    /**
     * 文石（Onyx Boox）固件原生接口：隐藏框架类 `android.onyx.ViewUpdateHelper`
     * 与 `View.setDefaultUpdateMode(int)`（无需 root / 厂商服务）。
     */
    ONYX,

    /** 系统 `eink` 服务可用，反射调用其刷新方法（无 root、失败静默降级）。 */
    EINK_SERVICE,

    /** `/sys/class/eink/mode` 类节点存在且可写。 */
    SYSFS_MODE,

    /** 无可用厂商接口：安全降级为无硬件动作。 */
    NONE,
}

/** 可注入的 Build 字段，便于 JVM 单测覆盖设备识别而不依赖真实 Build。 */
data class BuildFields(
    val manufacturer: String,
    val brand: String,
    val model: String,
    val device: String,
    val sdkInt: Int,
)

/** 能力探测结果（系统服务 / sysfs 节点 / 掌阅 EPDC 水波纹 / 文石框架接口）。 */
data class DeviceProbe(
    val serviceAvailable: Boolean = false,
    val serviceName: String? = null,
    val sysModePath: String? = null,
    val sysModeWritable: Boolean = false,
    val pageTurnEffectSupported: Boolean = false,
    val onyxViewUpdateHelperAvailable: Boolean = false,
    val onyxRegalSupported: Boolean = false,
)

/**
 * 墨水屏设备档案：机型标识 + 能力探测结果 + 选定的刷新后端。
 * 只描述事实，不做任何写节点动作；无接口设备返回 [RefreshBackendKind.NONE]。
 */
data class DeviceProfile(
    val manufacturer: String,
    val brand: String,
    val model: String,
    val device: String,
    val sdkInt: Int,
    val hasEinkSystemService: Boolean,
    val einkServiceName: String?,
    val sysEinkModePath: String?,
    val sysEinkModeWritable: Boolean,
    val isIReader: Boolean,
    val pageTurnEffectSupported: Boolean,
    val isOnyx: Boolean,
    val onyxRegalSupported: Boolean,
    val refreshBackend: RefreshBackendKind,
) {
    val displayName: String
        get() = listOf(manufacturer, model)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifBlank { device }

    companion object {
        val SYSFS_MODE_PATHS = listOf(
            "/sys/class/eink/mode",
            "/sys/class/eink/eink_mode",
            "/sys/devices/virtual/eink/mode",
            "/sys/devices/platform/soc/eink/mode",
        )

        fun resolve(build: BuildFields, probe: DeviceProbe): DeviceProfile {
            val onyxBrand = isOnyxBrand(build.manufacturer, build.brand)
            val backend = when {
                onyxBrand && probe.onyxViewUpdateHelperAvailable -> RefreshBackendKind.ONYX
                probe.serviceAvailable && probe.serviceName != null -> RefreshBackendKind.EINK_SERVICE
                probe.sysModePath != null && probe.sysModeWritable -> RefreshBackendKind.SYSFS_MODE
                else -> RefreshBackendKind.NONE
            }
            return DeviceProfile(
                manufacturer = build.manufacturer,
                brand = build.brand,
                model = build.model,
                device = build.device,
                sdkInt = build.sdkInt,
                hasEinkSystemService = probe.serviceAvailable,
                einkServiceName = probe.serviceName,
                sysEinkModePath = probe.sysModePath,
                sysEinkModeWritable = probe.sysModeWritable,
                isIReader = isIReaderBrand(build.manufacturer, build.brand),
                pageTurnEffectSupported = probe.pageTurnEffectSupported,
                isOnyx = onyxBrand,
                onyxRegalSupported = onyxBrand && probe.onyxRegalSupported,
                refreshBackend = backend,
            )
        }
    }
}

/** 文石品牌判定（MANUFACTURER=ONYX / BRAND=Onyx，部分机型带 BOOX 字样）。 */
internal fun isOnyxBrand(manufacturer: String, brand: String): Boolean {
    val names = setOf("onyx", "boox")
    return manufacturer.trim().lowercase() in names || brand.trim().lowercase() in names
}

/** 文石固件隐藏刷新类（boot classpath，仅文石固件存在）。 */
internal const val ONYX_VIEW_UPDATE_HELPER_CLASS = "android.onyx.ViewUpdateHelper"

/**
 * 探测文石隐藏刷新接口与 Regal 能力（只读，任何异常回落 false）。
 *
 * Android 13（Leaf5）把 `supportRegal()` 列入 hidden API 黑名单，直接反射会得到
 * `blocked, reflection, denied` 并误判为不支持；因此反射失败后先尝试进程级
 * hidden API 豁免，再失败则改走 [OnyxSurfaceBridge] 的 SurfaceFlinger 事务查询。
 */
private fun probeOnyx(): Pair<Boolean, Boolean> {
    val helper = runCatching { Class.forName(ONYX_VIEW_UPDATE_HELPER_CLASS) }.getOrNull()
        ?: return false to false
    var regal = runCatching {
        helper.getMethod("supportRegal").invoke(null) == true
    }.getOrDefault(false)
    if (!regal) {
        if (OnyxSurfaceBridge.ensureHiddenApiExemption()) {
            regal = OnyxSurfaceBridge.supportRegalViaReflection() == true
        }
        if (!regal) {
            regal = OnyxSurfaceBridge.supportRegalViaBinder()
        }
    }
    return true to regal
}

/** 探测系统 eink 服务名（部分厂商暴露 `eink`、`eink_service` 等）。 */
private val EINK_SERVICE_NAMES = listOf("eink", "eink_service")

/**
 * 读取当前设备信息与刷新能力。全程 try/catch：任何反射/文件权限异常都
 * 回落 NONE，不允许启动期崩溃。只做只读探测，不写 sysfs、不依赖 root。
 */
fun detectDeviceProfile(context: Context): DeviceProfile {
    val serviceName = EINK_SERVICE_NAMES.firstOrNull { name ->
        runCatching { context.getSystemService(name) != null }.getOrDefault(false)
    }
    val modePath = DeviceProfile.SYSFS_MODE_PATHS.firstOrNull { path ->
        runCatching { File(path).exists() }.getOrDefault(false)
    }
    val modeWritable = modePath?.let { path ->
        runCatching { File(path).canWrite() }.getOrDefault(false)
    } ?: false
    val pageTurnSupported = runCatching { IReaderEpdcPageTurnEffect.supported }.getOrDefault(false)
    val (onyxHelper, onyxRegal) = runCatching { probeOnyx() }.getOrDefault(false to false)
    val probe = DeviceProbe(
        serviceAvailable = serviceName != null,
        serviceName = serviceName,
        sysModePath = modePath,
        sysModeWritable = modeWritable,
        pageTurnEffectSupported = pageTurnSupported,
        onyxViewUpdateHelperAvailable = onyxHelper,
        onyxRegalSupported = onyxRegal,
    )
    val build = BuildFields(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        brand = Build.BRAND.orEmpty(),
        model = Build.MODEL.orEmpty(),
        device = Build.DEVICE.orEmpty(),
        sdkInt = Build.VERSION.SDK_INT,
    )
    return DeviceProfile.resolve(build, probe)
}
