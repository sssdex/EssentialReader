package io.legado.app.eink.feature.bookshelf

import androidx.compose.ui.unit.dp
import io.legado.app.eink.designsystem.theme.EInkSpacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 格宽公式：可用宽扣除左右内容边距（16dp × 2）与列间距（16dp × 列数-1）
 * 后均分。360dp 屏 3 列 = (360 - 32 - 32) / 3 ≈ 98.67dp。
 */
class BookshelfGridCellWidthTest {

    @Test
    fun `360dp 三列格宽约 98_67dp`() {
        assertEquals(98.67f, bookshelfGridCellWidth(360.dp, 3).value, 0.01f)
    }

    @Test
    fun `三行四列页几何保证三行完整落在可用高内`() {
        val availableHeight = 746.dp
        val titleHeight = 40.dp
        val geometry = bookshelfGridGeometry(
            availableWidth = 674.dp,
            availableHeight = availableHeight,
            columns = 4,
            titleHeight = titleHeight,
        )
        assertTrue(geometry.coverWidth <= geometry.cellWidth)
        val rowContentHeight = geometry.coverHeight + titleHeight + EInkSpacing.xs
        val rowsTotal = rowContentHeight * 3f + EInkSpacing.s * 2f + EInkSpacing.m * 2f
        assertTrue("三行总高 $rowsTotal 应不超过可用高 $availableHeight", rowsTotal <= availableHeight)
    }

    @Test
    fun `可用高未测量时回退自然封面比例`() {
        val geometry = bookshelfGridGeometry(
            availableWidth = 674.dp,
            availableHeight = 0.dp,
            columns = 4,
            titleHeight = 40.dp,
        )
        assertEquals(geometry.cellWidth, geometry.coverWidth)
        assertEquals(geometry.cellWidth * 90f / 66f, geometry.coverHeight)
    }

    @Test
    fun `列数小于 1 钳制为单列`() {
        assertEquals(328f, bookshelfGridCellWidth(360.dp, 0).value, 0.01f)
        assertEquals(328f, bookshelfGridCellWidth(360.dp, -1).value, 0.01f)
    }

    @Test
    fun `列数越多格宽越窄`() {
        val widths = (2..6).map { bookshelfGridCellWidth(600.dp, it).value }
        assertEquals(widths, widths.sortedDescending())
        assertTrue(widths.zipWithNext().all { (a, b) -> a > b })
    }
}
