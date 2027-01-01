package io.legado.app.eink.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 左右大触控区与防误触边缘阈值：左右 20% 条带直接上一页/下一页，
 * 最外侧 2% 无论配置如何都忽略，中间区域仍走九宫格，关闭大触控区回退九宫格。
 */
class ReaderTapZoneLargeSidesTest {

    private val w = 400f
    private val h = 800f

    @Test
    fun `左右大触控区分别上一页与下一页`() {
        val grid = ReaderTapZoneGrid() // 默认除中心外全为下一页
        assertEquals(ReaderTapZoneAction.PREVIOUS_PAGE, grid.resolveTap(40f, 400f, w, h))
        assertEquals(ReaderTapZoneAction.NEXT_PAGE, grid.resolveTap(360f, 400f, w, h))
        assertEquals(ReaderTapZoneAction.NEXT_PAGE, grid.resolveTap(300f, 100f, w, h))
    }

    @Test
    fun `最外侧边缘保护带忽略点按`() {
        val grid = ReaderTapZoneGrid()
        assertNull(grid.resolveTap(2f, 400f, w, h))
        assertNull(grid.resolveTap(398f, 400f, w, h))
        assertNull(grid.resolveTap(200f, 5f, w, h))
        assertNull(grid.resolveTap(200f, 795f, w, h))
        assertEquals(ReaderTapZoneAction.PREVIOUS_PAGE, grid.resolveTap(20f, 400f, w, h))
    }

    @Test
    fun `中央区域仍按九宫格分发菜单与翻页`() {
        val grid = ReaderTapZoneGrid()
        assertEquals(ReaderTapZoneAction.MENU, grid.resolveTap(200f, 400f, w, h))
        assertEquals(ReaderTapZoneAction.NEXT_PAGE, grid.resolveTap(200f, 100f, w, h))
        assertEquals(ReaderTapZoneAction.NEXT_PAGE, grid.resolveTap(200f, 700f, w, h))
    }

    @Test
    fun `关闭大触控区后完全回退九宫格`() {
        val grid = ReaderTapZoneGrid()
        val off = ReaderTapZonePolicy(largeSideZones = false)
        assertEquals(ReaderTapZoneAction.NEXT_PAGE, grid.resolveTap(40f, 400f, w, h, off))
        assertEquals(ReaderTapZoneAction.NEXT_PAGE, grid.resolveTap(360f, 400f, w, h, off))
    }

    @Test
    fun `量测未就绪回落中心菜单`() {
        assertEquals(
            ReaderTapZoneAction.MENU,
            ReaderTapZoneGrid().resolveTap(10f, 10f, 0f, 0f),
        )
    }
}
