package com.n4r.earpilot.ui

import com.n4r.earpilot.transport.BondedDeviceInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceListPresentationTest {
    @Test
    fun `remembered device stays in primary list even with a generic name`() {
        val device = bondedDevice(address = "AA:BB:CC:DD:EE:FF", name = "Bluetooth device")

        assertTrue(device.isLikelyHeadset(rememberedAddress = "aa:bb:cc:dd:ee:ff"))
    }

    @Test
    fun `headset names are promoted and unrelated devices stay collapsed`() {
        val earbuds = bondedDevice(address = "00:11:22:33:44:55", name = "realme Buds Air 5 Pro")
        val controller = bondedDevice(address = "11:22:33:44:55:66", name = "Xbox Wireless Controller")

        assertTrue(earbuds.isLikelyHeadset(rememberedAddress = null))
        assertFalse(controller.isLikelyHeadset(rememberedAddress = null))
    }

    private fun bondedDevice(address: String, name: String?) = BondedDeviceInfo(
        name = name,
        address = address,
        bondState = 12,
        type = 3,
    )
}
