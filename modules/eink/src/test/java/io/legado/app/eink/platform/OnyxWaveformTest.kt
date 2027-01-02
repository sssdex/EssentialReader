package io.legado.app.eink.platform

import org.junit.Assert.*
import org.junit.Test

class OnyxWaveformTest {
    private val state = OnyxWaveform()

    @Test fun fullWinsUntilDrawThenNextCleanupWorks() {
        assertTrue(state.needsWrite(98))
        state.applied(98)
        assertTrue(state.transient)
        for (value in listOf(98, 1, 2, 6)) assertFalse(state.needsWrite(value))
        state.applied(2)
        assertFalse(state.transient)
        assertTrue(state.needsWrite(98))
    }

    @Test fun repeatedGuDoesNotWriteButNewViewDoes() {
        state.applied(2)
        repeat(100) { assertFalse(state.needsWrite(2)) }
        state.reset()
        assertTrue(state.needsWrite(2))
    }

    @Test fun fastAndRegalAreTemporaryAndCanBePromoted() {
        for (mode in listOf(1, 6)) {
            state.applied(mode)
            assertFalse(state.needsWrite(mode))
            assertTrue(state.transient)
            assertTrue(state.needsWrite(98))
            state.reset()
            assertFalse(state.transient)
        }
    }
}
