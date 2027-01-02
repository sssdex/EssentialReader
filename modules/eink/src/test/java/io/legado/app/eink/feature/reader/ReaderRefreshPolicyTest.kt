package io.legado.app.eink.feature.reader

import io.legado.app.eink.designsystem.refresh.EInkRefreshIntent.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderRefreshPolicyTest {
    private val policy = ReaderRefreshPolicy()

    @Test fun onlySmallDecorationsSkipImageCleanup() {
        assertEquals(false, needsImageCleanup(90f, 48f, 36f))
        assertEquals(true, needsImageCleanup(520f, 48f, 36f))
        assertEquals(true, needsImageCleanup(88f, 240f, 36f))
        assertEquals(true, needsImageCleanup(88f, 48f, 0f))
    }

    @Test fun wideReviewStripsDoNotForceCleanupOnAdjacentPages() {
        val svg = "data:image/svg+xml;base64,AA=="
        val action = "openReview('/get_para_review','墨阅','神评')"
        val strip = needsImageCleanup(1188f, 165f, 55f, svg, action)
        assertEquals(false, strip)
        assertEquals(true, needsImageCleanup(1188f, 165f, 55f, svg, null))
        assertEquals(true, needsImageCleanup(1188f, 165f, 55f, "cover.jpg", action))
        assertEquals(true, needsImageCleanup(1188f, 499f, 55f, svg, action))
        assertEquals(true, needsImageCleanup(1188f, 165f, 36f, svg, action))
        assertEquals(true, needsImageCleanup(520f, 165f, 55f, svg, action))
        assertEquals(true, needsImageCleanup(1188f, 165f, 0f, svg, action))

        // Leaf5 从第 4 页翻到第 16 页。含横幅的页仍计入每 6 页的清残影间隔。
        val redraws = (5..16).filter { page ->
            val hasImage = page in listOf(6, 11, 14, 15) && strip
            policy.page(0, page, hasImage, 6) == FullRedraw
        }
        assertEquals(listOf(10, 16), redraws)
    }

    @Test fun duplicateCallbacksDoNotAdvanceCleanup() {
        assertEquals(PageTurn, policy.page(0, 0, false, 2))
        repeat(10) { assertNull(policy.page(0, 0, false, 2)) }
        assertEquals(FullRedraw, policy.page(0, 1, false, 2))
        assertEquals(PageTurn, policy.page(0, 0, false, 2))
    }

    @Test fun chapterAndImageChangesSurviveWithPeriodicCleanupOff() {
        assertEquals(PageTurn, policy.page(1, 7, false, 0))
        assertEquals(FullRedraw, policy.page(2, 0, false, 0))
        assertEquals(FullRedraw, policy.page(2, 0, true, 0))
        assertNull(policy.page(2, 0, true, 0))
        assertEquals(FullRedraw, policy.page(1, 7, false, 0))
    }

    @Test fun noSyntheticDismissOnEntry() {
        assertNull(policy.overlay(false))
        assertEquals(Overlay, policy.overlay(true))
        assertNull(policy.overlay(true))
        assertEquals(Overlay, policy.overlay(false))
    }
}
