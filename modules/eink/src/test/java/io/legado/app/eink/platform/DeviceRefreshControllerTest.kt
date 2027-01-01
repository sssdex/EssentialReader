package io.legado.app.eink.platform

import io.legado.app.eink.designsystem.refresh.EInkRefreshIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 刷新意图→档位映射、sysfs 写入与服务反射后端的纯 JVM 验证。 */
class DeviceRefreshControllerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `刷新意图映射到四档`() {
        assertEquals(EInkRefreshMode.FAST, EInkRefreshIntent.Interactive.toRefreshMode())
        assertEquals(EInkRefreshMode.FAST, EInkRefreshIntent.TextInput.toRefreshMode())
        assertEquals(EInkRefreshMode.FAST, EInkRefreshIntent.Overlay.toRefreshMode())
        assertEquals(EInkRefreshMode.PARTIAL, EInkRefreshIntent.PageTurn.toRefreshMode())
        assertEquals(EInkRefreshMode.REGAL, EInkRefreshIntent.ContentStable.toRefreshMode())
        assertEquals(EInkRefreshMode.FULL, EInkRefreshIntent.Navigation.toRefreshMode())
        assertEquals(EInkRefreshMode.FULL, EInkRefreshIntent.FullRedraw.toRefreshMode())
        assertEquals(EInkRefreshMode.FULL, EInkRefreshIntent.ClearGhosting.toRefreshMode())
    }

    @Test
    fun `档位字符串与模式码稳定`() {
        assertEquals("fast", EInkRefreshMode.FAST.sysfsToken())
        assertEquals("partial", EInkRefreshMode.PARTIAL.sysfsToken())
        assertEquals("full", EInkRefreshMode.FULL.sysfsToken())
        assertEquals("regal", EInkRefreshMode.REGAL.sysfsToken())
        assertEquals(0, EInkRefreshMode.FAST.serviceModeCode())
        assertEquals(1, EInkRefreshMode.PARTIAL.serviceModeCode())
        assertEquals(2, EInkRefreshMode.REGAL.serviceModeCode())
        assertEquals(3, EInkRefreshMode.FULL.serviceModeCode())
    }

    @Test
    fun `控制器把意图档位转交后端且空后端静默降级`() {
        val seen = mutableListOf<EInkRefreshMode>()
        val controller = DeviceRefreshController({ seen += it; true })
        controller.requestRefresh(EInkRefreshIntent.PageTurn)
        controller.requestRefresh(EInkRefreshIntent.FullRedraw)
        assertEquals(listOf(EInkRefreshMode.PARTIAL, EInkRefreshMode.FULL), seen)

        // 后端抛异常 / 返回 false / 无后端均不得崩溃
        val throwing = DeviceRefreshController({ throw IllegalStateException("boom") })
        throwing.requestRefresh(EInkRefreshIntent.FullRedraw)
        val failing = DeviceRefreshController({ false })
        failing.requestRefresh(EInkRefreshIntent.PageTurn)
        DeviceRefreshController(null).requestRefresh(EInkRefreshIntent.ClearGhosting)
    }

    @Test
    fun `文石模式码映射四档且不支持 Regal 时回落 GU`() {
        assertEquals(1, EInkRefreshMode.FAST.onyxModeCode(regalSupported = true))
        assertEquals(2, EInkRefreshMode.PARTIAL.onyxModeCode(regalSupported = true))
        assertEquals(98, EInkRefreshMode.FULL.onyxModeCode(regalSupported = true))
        assertEquals(6, EInkRefreshMode.REGAL.onyxModeCode(regalSupported = true))
        assertEquals(2, EInkRefreshMode.REGAL.onyxModeCode(regalSupported = false))
    }

    @Test
    fun `刷新档位覆盖偏好解析`() {
        assertEquals(null, parseRefreshModeOverride("auto"))
        assertEquals(null, parseRefreshModeOverride(null))
        assertEquals(EInkRefreshMode.FAST, parseRefreshModeOverride("fast"))
        assertEquals(EInkRefreshMode.PARTIAL, parseRefreshModeOverride("PARTIAL"))
        assertEquals(EInkRefreshMode.FULL, parseRefreshModeOverride(" full "))
        assertEquals(EInkRefreshMode.REGAL, parseRefreshModeOverride("regal"))
        assertEquals(null, parseRefreshModeOverride("bogus"))
    }

    @Test
    fun `sysfs 后端写入档位字符串且坏路径返回 false`() {
        val file = tempFolder.newFile("mode")
        val backend = SysfsRefreshBackend(file.absolutePath)
        assertTrue(backend.request(EInkRefreshMode.FULL))
        assertEquals("full", file.readText())
        assertTrue(backend.request(EInkRefreshMode.PARTIAL))
        assertEquals("partial", file.readText())
        assertFalse(SysfsRefreshBackend(tempFolder.root.resolve("missing/mode").absolutePath).request(EInkRefreshMode.FAST))
    }

    @Test
    fun `系统服务后端反射调用字符串或整型刷新方法`() {
        val stringCalls = mutableListOf<String>()
        class StringService {
            @Suppress("unused")
            fun setMode(mode: String) { stringCalls += mode }
        }
        assertTrue(EinkServiceRefreshBackend(StringService()).request(EInkRefreshMode.FAST))
        assertEquals(listOf("fast"), stringCalls)

        val intCalls = mutableListOf<Int>()
        class IntService {
            @Suppress("unused")
            fun setRefreshMode(mode: Int) { intCalls += mode }
        }
        assertTrue(EinkServiceRefreshBackend(IntService()).request(EInkRefreshMode.FULL))
        assertEquals(listOf(3), intCalls)

        // 没有匹配签名：返回 false，不抛异常
        assertFalse(EinkServiceRefreshBackend(object {}).request(EInkRefreshMode.PARTIAL))
    }
}
