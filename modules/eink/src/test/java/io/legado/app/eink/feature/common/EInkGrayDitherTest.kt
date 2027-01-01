package io.legado.app.eink.feature.common

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 16 级灰阶 Floyd–Steinberg 抖动纯像素算法：输出必须严格落在 16 级灰度、
 * 保持 alpha、黑白不漂移，中灰均匀块要扩散成明暗交替而不是整块同一灰阶。
 */
class EInkGrayDitherTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int) =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun `黑白保持不变`() {
        val input = intArrayOf(
            argb(255, 0, 0, 0), argb(255, 255, 255, 255),
            argb(255, 0, 0, 0), argb(255, 255, 255, 255),
        )
        val out = ditherToEInkGray(input, 2, 2)
        assertArrayEquals(input, out)
    }

    @Test
    fun `输出仅 16 级灰阶且 alpha 保留`() {
        val w = 7
        val h = 5
        val rnd = java.util.Random(42)
        val input = IntArray(w * h) {
            val a = rnd.nextInt(256)
            val r = rnd.nextInt(256)
            val g = rnd.nextInt(256)
            val b = rnd.nextInt(256)
            argb(a, r, g, b)
        }
        val out = ditherToEInkGray(input, w, h)
        for (i in out.indices) {
            val p = out[i]
            assertEquals("alpha 应保留", (input[i] ushr 24) and 0xFF, (p ushr 24) and 0xFF)
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            assertEquals("R/G 相等", r, g)
            assertEquals("G/B 相等", g, b)
            assertEquals("必须是 17 的倍数", 0, r % 17)
        }
    }

    @Test
    fun `均匀中灰经误差扩散产生明暗变化`() {
        val w = 16
        val h = 16
        val input = IntArray(w * h) { argb(255, 128, 128, 128) }
        val out = ditherToEInkGray(input, w, h)
        val distinct = out.map { it and 0xFF }.toSet()
        assertTrue("中灰应被抖动成多个灰阶: $distinct", distinct.size >= 2)
        val avg = out.sumOf { it and 0xFF }.toDouble() / out.size
        assertTrue("平均亮度不应大幅偏离 128，实际 $avg", avg in 110.0..146.0)
    }

    @Test
    fun `非法尺寸回退原数组`() {
        val input = intArrayOf(1, 2, 3)
        assertSame(input, ditherToEInkGray(input, 0, 2))
        assertSame(input, ditherToEInkGray(input, 2, 2))
    }
}
