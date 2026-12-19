package com.n4r.earpilot.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class BluetoothProfileConnectionTrackerTest {
    @Test
    fun `connected address replaces case-insensitive duplicate`() {
        assertEquals(
            setOf("11:22:33:44:55:66", "AA:BB:CC:DD:EE:FF"),
            updatedAudioAddresses(
                current = setOf("11:22:33:44:55:66", "aa:bb:cc:dd:ee:ff"),
                address = "AA:BB:CC:DD:EE:FF",
                connected = true,
            ),
        )
    }

    @Test
    fun `disconnected address is removed case-insensitively`() {
        assertEquals(
            setOf("11:22:33:44:55:66"),
            updatedAudioAddresses(
                current = setOf("11:22:33:44:55:66", "aa:bb:cc:dd:ee:ff"),
                address = "AA:BB:CC:DD:EE:FF",
                connected = false,
            ),
        )
    }
}
