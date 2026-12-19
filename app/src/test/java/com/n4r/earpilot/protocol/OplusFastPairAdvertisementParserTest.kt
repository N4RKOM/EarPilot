package com.n4r.earpilot.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OplusFastPairAdvertisementParserTest {
    @Test
    fun parsesAir5ProPacketUsingMelodyFieldOrder() {
        val packet = byteArrayOf(
            0x12, 0x1C, 0x06,
            0x3B, 0x00,
            0x01, 0x98.toByte(),
            0x02,
            0x00,
            0x11, 0x22, 0x33,
            0x07,
        )

        val parsed = requireNotNull(
            OplusFastPairAdvertisementParser.parse(
                OplusFastPairAdvertisement.REALME_COMPANY_ID,
                packet,
            ),
        )

        assertEquals("061C12", parsed.productId)
        assertEquals("realme Buds Air 5 Pro", parsed.modelName)
        assertEquals(2, parsed.deviceState)
        assertEquals(0, parsed.earbudsStatus)
        assertEquals(listOf(0x11, 0x22, 0x33), parsed.rawBatteryStatus)
        assertEquals(7, parsed.colorId)
        assertTrue(parsed.caseCoverClosed("realme Buds Air 5 Pro") == true)
    }

    @Test
    fun reportsOpenCaseOnlyWhenEarbudsStatusIsPresent() {
        val open = OplusFastPairAdvertisementParser.parse(
            OplusFastPairAdvertisement.OPLUS_COMPANY_ID,
            byteArrayOf(0x12, 0x1C, 0x06, 0x09, 0x00, 0x01, 0x98.toByte(), 0x01),
        )
        val absent = OplusFastPairAdvertisementParser.parse(
            OplusFastPairAdvertisement.REALME_COMPANY_ID,
            byteArrayOf(0x12, 0x1C, 0x06, 0x01, 0x00, 0x01, 0x98.toByte()),
        )

        val parsedOpen = requireNotNull(open)
        assertFalse(parsedOpen.caseCoverClosed("realme Buds Air 5 Pro") ?: true)
        assertNull(requireNotNull(absent).caseCoverClosed("realme Buds Air 5 Pro"))
        assertNull(parsedOpen.caseCoverClosed("OnePlus Buds"))
    }

    @Test
    fun rejectsUnknownCompanySignatureAndTruncatedOptionalFields() {
        val base = byteArrayOf(0x12, 0x1C, 0x06, 0x01, 0x00, 0x01, 0x98.toByte())
        assertNull(OplusFastPairAdvertisementParser.parse(0x1234, base))
        assertNull(
            OplusFastPairAdvertisementParser.parse(
                OplusFastPairAdvertisement.REALME_COMPANY_ID,
                base.copyOf().also { it[5] = 0x02 },
            ),
        )
        assertNull(
            OplusFastPairAdvertisementParser.parse(
                OplusFastPairAdvertisement.REALME_COMPANY_ID,
                byteArrayOf(0x12, 0x1C, 0x06, 0x11, 0x00, 0x01, 0x98.toByte(), 0x01),
            ),
        )
    }
}
