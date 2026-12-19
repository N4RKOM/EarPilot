package com.n4r.earpilot.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BluetoothAudioOutputSelectionTest {
    private data class Output(val name: String, val address: String?)

    private val speaker = Output("speaker", "11:22:33:44:55:66")
    private val headset = Output("headset", "AA:BB:CC:DD:EE:FF")

    @Test
    fun picksRememberedHeadsetEvenWhenAnotherOutputIsListedFirst() {
        assertEquals(headset, select(listOf(speaker, headset), "aa:bb:cc:dd:ee:ff"))
    }

    @Test
    fun refusesOtherBluetoothOutputsWhenRememberedHeadsetIsMissing() {
        assertNull(select(listOf(speaker), "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun matchesAnonymizedAddressByVisibleSuffix() {
        val anonymized = Output("headset", "XX:XX:XX:XX:EE:FF")
        assertEquals(anonymized, select(listOf(speaker, anonymized), "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun withoutAddressesUsesOnlyASingleUnambiguousOutput() {
        val unknown = Output("unknown", null)
        assertEquals(unknown, select(listOf(unknown), "AA:BB:CC:DD:EE:FF"))
        assertNull(select(listOf(unknown, Output("other", "")), "AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun withoutRememberedHeadsetKeepsFirstOutput() {
        assertEquals(speaker, select(listOf(speaker, headset), null))
    }

    private fun select(outputs: List<Output>, preferred: String?): Output? =
        selectBluetoothAudioOutput(outputs, preferred, Output::address)
}
