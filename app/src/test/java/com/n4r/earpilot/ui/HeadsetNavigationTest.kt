package com.n4r.earpilot.ui

import com.n4r.earpilot.protocol.FirmwareVersion
import com.n4r.earpilot.protocol.TlHeadsetState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeadsetNavigationTest {
    @Test
    fun `tools skip unsupported and advanced-only pages`() {
        assertEquals(
            listOf(Page.FIND_EARBUDS, Page.SCENARIOS, Page.BATTERY_HISTORY),
            headsetToolPages(showEarFit = false, advancedMode = false),
        )
        assertEquals(
            listOf(Page.FIND_EARBUDS, Page.SCENARIOS, Page.BATTERY_HISTORY, Page.EAR_FIT_TEST, Page.AUDIO_TEST),
            headsetToolPages(showEarFit = true, advancedMode = true),
        )
    }

    @Test
    fun `headset settings list every settings page`() {
        assertEquals(
            listOf(Page.TOUCH, Page.CONNECTIONS, Page.FEATURES, Page.DEVICE_INFO),
            headsetSettingsPages(),
        )
    }

    @Test
    fun `firmware summary is the lowest earbud firmware`() {
        fun state(vararg versions: FirmwareVersion) = TlHeadsetState(firmwareVersions = versions.toList())

        assertEquals("1.2.3", headsetFirmwareSummary(state(FirmwareVersion(1, 2, "1.2.3"), FirmwareVersion(2, 2, "1.2.3"), FirmwareVersion(1, 1, "9"))))
        // Earbuds disagree: the lower one counts, as in the original app.
        assertEquals("1.2.3", headsetFirmwareSummary(state(FirmwareVersion(2, 2, "1.2.4"), FirmwareVersion(1, 2, "1.2.3"))))
        assertNull(headsetFirmwareSummary(state(FirmwareVersion(1, 1, "9"))))
    }
}
