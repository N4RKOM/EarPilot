package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.TlCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TlCapabilitiesCacheCodecTest {
    @Test
    fun `capability cache round trips deterministically`() {
        val capabilities = TlCapabilities(setOf(46, 0, 8, 34))

        val encoded = TlCapabilitiesCacheCodec.encode(capabilities)

        assertEquals("1|0,8,34,46", encoded)
        assertEquals(capabilities, TlCapabilitiesCacheCodec.decode(encoded))
    }

    @Test
    fun `empty capability map remains a valid confirmed response`() {
        assertEquals(
            TlCapabilities(emptySet()),
            TlCapabilitiesCacheCodec.decode(TlCapabilitiesCacheCodec.encode(TlCapabilities(emptySet()))),
        )
    }

    @Test
    fun `unknown or malformed cache versions are rejected`() {
        assertNull(TlCapabilitiesCacheCodec.decode("2|0,8"))
        assertNull(TlCapabilitiesCacheCodec.decode("1|8,invalid"))
        assertNull(TlCapabilitiesCacheCodec.decode("1|8,8"))
    }
}
