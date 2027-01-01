package io.legado.app.eink.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设备档案解析：后端优先级、掌阅识别与显示名回落。 */
class DeviceProfileTest {

    private val onyx = BuildFields(
        manufacturer = "ONYX",
        brand = "Onyx",
        model = "Leaf5",
        device = "Leaf5",
        sdkInt = 33,
    )

    @Test
    fun `系统 eink 服务可用时优先选用服务后端`() {
        val p = DeviceProfile.resolve(
            onyx,
            DeviceProbe(
                serviceAvailable = true,
                serviceName = "eink",
                sysModePath = "/sys/class/eink/mode",
                sysModeWritable = true,
            ),
        )
        assertEquals(RefreshBackendKind.EINK_SERVICE, p.refreshBackend)
        assertEquals("eink", p.einkServiceName)
        assertEquals("ONYX Leaf5", p.displayName)
        assertFalse(p.isIReader)
    }

    @Test
    fun `服务不可用但 sysfs 节点可写时选用节点后端`() {
        val p = DeviceProfile.resolve(
            onyx,
            DeviceProbe(
                serviceAvailable = false,
                sysModePath = "/sys/class/eink/mode",
                sysModeWritable = true,
            ),
        )
        assertEquals(RefreshBackendKind.SYSFS_MODE, p.refreshBackend)
        assertTrue(p.sysEinkModeWritable)
    }

    @Test
    fun `服务与可写节点都不可用时降级为 NONE`() {
        assertEquals(
            RefreshBackendKind.NONE,
            DeviceProfile.resolve(
                onyx,
                DeviceProbe(
                    serviceAvailable = false,
                    sysModePath = "/sys/class/eink/mode",
                    sysModeWritable = false,
                ),
            ).refreshBackend,
        )
        assertEquals(
            RefreshBackendKind.NONE,
            DeviceProfile.resolve(onyx, DeviceProbe()).refreshBackend,
        )
    }

    @Test
    fun `掌阅品牌命中且支持水波纹标记`() {
        val p = DeviceProfile.resolve(
            BuildFields("iReader", "iReader", "Ocean5", "ocean", 34),
            DeviceProbe(pageTurnEffectSupported = true),
        )
        assertTrue(p.isIReader)
        assertTrue(p.pageTurnEffectSupported)
        assertEquals(RefreshBackendKind.NONE, p.refreshBackend)
    }

    @Test
    fun `文石品牌且框架刷新类可加载时优先选用 ONYX 后端`() {
        val p = DeviceProfile.resolve(
            onyx,
            DeviceProbe(
                serviceAvailable = true,
                serviceName = "eink",
                onyxViewUpdateHelperAvailable = true,
                onyxRegalSupported = true,
            ),
        )
        assertEquals(RefreshBackendKind.ONYX, p.refreshBackend)
        assertTrue(p.isOnyx)
        assertTrue(p.onyxRegalSupported)
    }

    @Test
    fun `非文石品牌即使探测到文石框架类也不走 ONYX`() {
        val p = DeviceProfile.resolve(
            BuildFields("Xiaomi", "Xiaomi", "Mi 11", "mi11", 33),
            DeviceProbe(onyxViewUpdateHelperAvailable = true, onyxRegalSupported = true),
        )
        assertEquals(RefreshBackendKind.NONE, p.refreshBackend)
        assertFalse(p.isOnyx)
        assertFalse(p.onyxRegalSupported)
    }

    @Test
    fun `文石品牌缺少框架类时回落通用后端`() {
        val p = DeviceProfile.resolve(
            onyx,
            DeviceProbe(sysModePath = "/sys/class/eink/mode", sysModeWritable = true),
        )
        assertEquals(RefreshBackendKind.SYSFS_MODE, p.refreshBackend)
        assertTrue(p.isOnyx)
        assertFalse(p.onyxRegalSupported)
    }

    @Test
    fun `显示名在厂型号都为空时回落 device`() {
        val p = DeviceProfile.resolve(
            BuildFields("", "", "", "generic", 33),
            DeviceProbe(),
        )
        assertEquals("generic", p.displayName)
    }
}
