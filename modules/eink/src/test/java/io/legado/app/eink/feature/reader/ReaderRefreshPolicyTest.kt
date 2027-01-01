package io.legado.app.eink.feature.reader

import io.legado.app.eink.designsystem.refresh.EInkRefreshIntent.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderRefreshPolicyTest {
    private val policy = ReaderRefreshPolicy()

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
        assertEquals(Overlay, policy.overlay(true))
        assertEquals(Overlay, policy.overlay(false))
    }
}
