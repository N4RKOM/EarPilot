package com.n4r.earpilot.transport

import com.n4r.earpilot.protocol.OplusFastPairAdvertisement
import org.junit.Assert.assertEquals
import org.junit.Test

class FastPairScannerPolicyTest {
    @Test
    fun replacesRepeatedAddressAndKeepsKnownAir5ProFirst() {
        val unknown = result("AA:00", "123456", -30, 1)
        val air5Weak = result("BB:00", "061C12", -80, 2)
        val air5Fresh = result("BB:00", "061C12", -60, 3)

        val merged = mergeFastPairScanResult(
            mergeFastPairScanResult(listOf(unknown), air5Weak),
            air5Fresh,
        )

        assertEquals(listOf("BB:00", "AA:00"), merged.map(FastPairScanResult::address))
        assertEquals(-60, merged.first().rssi)
        assertEquals(2, merged.size)
    }

    private fun result(address: String, productId: String, rssi: Int, timestamp: Long) =
        FastPairScanResult(
            address = address,
            advertisedName = null,
            rssi = rssi,
            advertisement = OplusFastPairAdvertisement(
                companyId = OplusFastPairAdvertisement.REALME_COMPANY_ID,
                productId = productId,
                deviceState = null,
                earbudsStatus = null,
                rawBatteryStatus = null,
                colorId = null,
            ),
            timestampNanos = timestamp,
        )
}
