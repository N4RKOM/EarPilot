package com.n4r.earpilot.transport

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolRoutingPolicyTest {
    @Test
    fun `unknown device never receives protocol command without explicit confirmation`() {
        assertFalse(ProtocolRoutingPolicy.canSend(ProtocolFamily.UNKNOWN, ProtocolFamily.TL_OPPO_V1))
        assertFalse(ProtocolRoutingPolicy.canSend(ProtocolFamily.UNKNOWN, ProtocolFamily.WM_SIMPLE_SPP))
    }

    @Test
    fun `explicit confirmation only unlocks unknown family target`() {
        assertTrue(ProtocolRoutingPolicy.canSend(ProtocolFamily.UNKNOWN, ProtocolFamily.TL_OPPO_V1, true))
        assertFalse(ProtocolRoutingPolicy.canSend(ProtocolFamily.WM_SIMPLE_SPP, ProtocolFamily.TL_OPPO_V1, true))
        assertTrue(ProtocolRoutingPolicy.canSend(ProtocolFamily.WM_SIMPLE_SPP, ProtocolFamily.WM_SIMPLE_SPP))
    }
}
