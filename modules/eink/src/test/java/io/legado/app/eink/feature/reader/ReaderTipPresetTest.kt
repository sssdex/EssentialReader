package io.legado.app.eink.feature.reader

import io.legado.app.eink.contract.ReaderTextStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderTipPresetTest {
    @Test
    fun presetsPreserveCustomTemplatesAndAreIdempotent() {
        val original = ReaderTextStyle(headerLeftTemplate = "custom", landscapeSpread = true)
        ReaderTipPreset.entries.forEach { preset ->
            val result = preset.applyTo(original)
            assertEquals(result, preset.applyTo(result))
            assertEquals("custom", result.headerLeftTemplate)
            assertEquals(true, result.landscapeSpread)
            assertEquals(if (preset == ReaderTipPreset.DETAIL) 1 else 2, result.headerMode)
        }
        assertEquals(6, ReaderTipPreset.SIMPLE.applyTo(original).footerMiddleContent)
        assertEquals(5, ReaderTipPreset.PROGRESS.applyTo(original).footerRightContent)
        assertEquals(9, ReaderTipPreset.DETAIL.applyTo(original).headerRightContent)
    }
}
