package io.legado.app.eink.feature.reader

import android.app.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * 排版设置弹框的待确认会话：会话内调参只更新草稿（UiState），不写引擎、
 * 不触发背景重排；「应用」一次性提交并只写一次引擎；取消恢复原值。
 */
class ReaderViewModelStyleSessionTest {

    private val engine = RecordingEngine()
    private val settings = FakeGlobalSettings()

    @Before
    fun setUp() {
        injectReaderEngines(engine, settings)
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        injectReaderEngines(null, null)
    }

    @Test
    fun `会话内调参只更新草稿不写引擎，应用后才提交`() {
        val vm = ReaderViewModel(Application())
        val before = engine.currentStyle().headerSize

        vm.beginStyleSession()
        vm.setHeaderSize(25)

        assertEquals("会话内引擎样式不得变化", before, engine.currentStyle().headerSize)
        assertEquals("草稿应即时反映在 UiState 供弹框显示", 25, vm.uiState.value.style.headerSize)
        assertEquals("会话内不得向引擎提交", 0, engine.appliedStyles.size)

        vm.commitStyleSession()
        assertEquals(25, engine.currentStyle().headerSize)
        assertEquals(1, engine.appliedStyles.size)
    }

    @Test
    fun `取消会话恢复引擎原样式与 UiState`() {
        val vm = ReaderViewModel(Application())
        val before = engine.currentStyle().headerSize

        vm.beginStyleSession()
        vm.setHeaderSize(26)
        vm.cancelStyleSession()

        assertEquals(before, engine.currentStyle().headerSize)
        assertEquals(before, vm.uiState.value.style.headerSize)
        assertEquals(0, engine.appliedStyles.size)

        // 取消后恢复实时写入路径
        vm.setHeaderSize(24)
        assertEquals(24, engine.currentStyle().headerSize)
        assertEquals(1, engine.appliedStyles.size)
    }
}
