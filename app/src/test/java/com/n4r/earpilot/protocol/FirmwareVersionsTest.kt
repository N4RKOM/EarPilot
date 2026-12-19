package com.n4r.earpilot.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirmwareVersionsTest {
    // As reported by realme Buds Air 5 Pro: hardware "111", two firmware entries per part.
    private val airFivePro = listOf(
        FirmwareVersion(1, 1, "111"),
        FirmwareVersion(1, 2, "1.1.0.68"),
        FirmwareVersion(1, 3, "1.1.0.68"),
        FirmwareVersion(3, 1, "111"),
        FirmwareVersion(3, 2, "026"),
        FirmwareVersion(3, 3, "026"),
    )

    @Test
    fun `parts get named firmware and hardware versions`() {
        assertEquals(
            listOf(
                ComponentVersions(deviceType = 1, firmware = "1.1.0.68", hardware = "111", vendor = null),
                ComponentVersions(deviceType = 3, firmware = "0.2.6", hardware = "111", vendor = null),
            ),
            airFivePro.byComponent(),
        )
    }

    @Test
    fun `bare digit firmware is dotted like the original app, dotted values are kept`() {
        assertEquals("0.2.6", dottedVersion("026"))
        assertEquals("1.2.3", dottedVersion("123"))
        assertEquals("0.4.5", dottedVersion("45"))
        assertEquals("0.0.7", dottedVersion("7"))
        assertEquals("1.1.0.68", FirmwareVersion(1, 2, "1.1.0.68").displayValue)
        // Hardware versions are shown as reported.
        assertEquals("111", FirmwareVersion(1, 1, "111").displayValue)
    }

    @Test
    fun `versions compare numerically per segment`() {
        assertTrue(compareVersions("1.10.0", "1.9.9") > 0)
        assertTrue(compareVersions("1.1.0.68", "1.1.0.68") == 0)
        assertTrue(compareVersions("1.1", "1.1.1") < 0)
    }

    @Test
    fun `headset firmware is the lowest earbud firmware and ignores the case`() {
        val versions = airFivePro + FirmwareVersion(2, 2, "1.1.0.70")
        assertEquals("1.1.0.68", versions.headsetFirmware())
        assertNull(listOf(FirmwareVersion(3, 2, "026")).headsetFirmware())
    }
}
