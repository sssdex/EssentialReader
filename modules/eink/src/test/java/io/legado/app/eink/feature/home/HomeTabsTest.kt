package io.legado.app.eink.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTabsTest {
    @Test
    fun followsEngineCapabilitiesWithoutChangingDestinations() {
        assertEquals(listOf(0, 1, 2, 3), HomeTabs.available(true, true))
        assertEquals(listOf(0, 2, 3), HomeTabs.available(false, true))
        assertEquals(listOf(0, 1, 3), HomeTabs.available(true, false))
        assertEquals(listOf(0, 3), HomeTabs.available(false, false))
    }
}
