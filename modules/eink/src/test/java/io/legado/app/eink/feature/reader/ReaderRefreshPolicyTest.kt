package io.legado.app.eink.feature.reader

import io.legado.app.eink.contract.ReaderChapterReviewCard
import io.legado.app.eink.contract.ReaderImageSlot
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

    @Test fun nativeCardsKeepChapterAndIntervalCleanupButSkipImageCleanup() {
        fun slot(native: Boolean) = ReaderImageSlot(
            0f, 1188f, 0f, 499f, 499f, true, { _, _ -> error("不能加载位图") },
            nativeReview = if (native) ReaderChapterReviewCard("本章说") else null,
        )
        val card = slot(true)
        assertEquals(false, card.needsCleanup(55f))
        assertEquals(true, listOf(card, slot(false)).any { it.needsCleanup(55f) })
        assertEquals(PageTurn, policy.page(0, 3, card.needsCleanup(55f), 2))
        assertEquals(FullRedraw, policy.page(0, 4, false, 2))
        assertEquals(FullRedraw, policy.page(1, 0, false, 2))
    }

    @Test fun previewRowsRespectSlotAndSourceLimits() {
        assertEquals(3, chapterPreviewRows(1188f, 499f, 2.75f, 8))
        assertEquals(1, chapterPreviewRows(1188f, 444f, 2.75f, 1))
        assertEquals(2, chapterPreviewRows(540f, 300f, 3f, 3))
        assertEquals(0, chapterPreviewRows(640f, 90f, 3f, 3))
        assertEquals(0, chapterPreviewRows(0f, 499f, 2f, 3))
        assertEquals(0, chapterPreviewRows(1188f, 499f, 2.75f, 0))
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
