package com.n4r.earpilot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class UiPreferencesTest {
    @Test
    fun `unknown legacy tile mode keeps backward compatible hold behavior`() {
        assertEquals(true, legacyQuickTileHoldToSwitch("unsupported"))
        assertEquals(true, legacyQuickTileHoldToSwitch(null))
    }

    @Test
    fun `legacy tap cycle mode migrates to disabled hold switch`() {
        assertEquals(false, legacyQuickTileHoldToSwitch("TAP_TO_CYCLE"))
    }
}
