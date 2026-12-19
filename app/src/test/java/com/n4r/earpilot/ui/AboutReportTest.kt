package com.n4r.earpilot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AboutReportTest {
    private val base = AboutReport(
        appName = "EarPilot",
        versionName = "13.4.2",
        versionCode = 30,
        buildType = "debug",
        androidRelease = "16",
        sdkInt = 36,
        phoneManufacturer = "Xiaomi",
        phoneModel = "2304FPN6DG",
    )

    @Test
    fun `report lists the app, android, phone and connected headset`() {
        val report = base.copy(
            headsetName = "realme Buds Air 5 Pro",
            headsetFirmware = "1.2.6",
            protocol = "TL / OPPOv1",
        ).format()

        assertEquals(
            """
            EarPilot 13.4.2 (30, debug)
            Android 16 (API 36)
            Phone: Xiaomi 2304FPN6DG
            Headset: realme Buds Air 5 Pro
            Firmware: 1.2.6
            Protocol: TL / OPPOv1
            """.trimIndent(),
            report,
        )
    }

    @Test
    fun `missing headset lines are left out and the brand is not repeated`() {
        val report = base.copy(phoneManufacturer = "samsung", phoneModel = "SM-S921B", headsetName = " ").format()
        assertEquals("EarPilot 13.4.2 (30, debug)\nAndroid 16 (API 36)\nPhone: Samsung SM-S921B", report)

        val branded = base.copy(phoneManufacturer = "Google", phoneModel = "Google Pixel 9").format()
        assertEquals("Phone: Google Pixel 9", branded.lines().last())
    }
}
