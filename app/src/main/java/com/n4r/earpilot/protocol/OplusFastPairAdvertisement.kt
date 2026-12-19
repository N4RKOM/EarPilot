package com.n4r.earpilot.protocol

data class OplusFastPairAdvertisement(
    val companyId: Int,
    val productId: String,
    val deviceState: Int?,
    val earbudsStatus: Int?,
    val rawBatteryStatus: List<Int>?,
    val colorId: Int?,
) {
    val modelName: String?
        get() = when (productId) {
            REALME_BUDS_AIR_5_PRO_PRODUCT_ID -> "realme Buds Air 5 Pro"
            else -> null
        }

    fun caseCoverClosed(deviceName: String?): Boolean? {
        if (deviceName?.contains("OnePlus", ignoreCase = true) == true) return null
        return earbudsStatus?.let { status -> status and EARBUDS_CASE_OPEN_MASK == 0 }
    }

    companion object {
        const val REALME_COMPANY_ID = 0x079A
        const val OPLUS_COMPANY_ID = 0x072F
        const val REALME_BUDS_AIR_5_PRO_PRODUCT_ID = "061C12"
        private const val EARBUDS_CASE_OPEN_MASK = 0x01
    }
}

object OplusFastPairAdvertisementParser {
    private const val FAST_PAIR_SIGNATURE = 0x9801
    private const val FLAG_FAST_PAIR = 0x01
    private const val FLAG_DEVICE_STATE = 0x02
    private const val FLAG_RESERVED_BLOCK = 0x04
    private const val FLAG_EARBUDS_STATUS = 0x08
    private const val FLAG_BATTERY_STATUS = 0x10
    private const val FLAG_COLOR = 0x20

    fun parse(companyId: Int, data: ByteArray): OplusFastPairAdvertisement? {
        if (
            companyId != OplusFastPairAdvertisement.REALME_COMPANY_ID &&
            companyId != OplusFastPairAdvertisement.OPLUS_COMPANY_ID
        ) {
            return null
        }
        if (data.size < 7) return null

        val flags = data.readLittleEndian(offset = 3, length = 2) ?: return null
        if (flags and FLAG_FAST_PAIR == 0) return null
        if (data.readLittleEndian(offset = 5, length = 2) != FAST_PAIR_SIGNATURE) return null

        var offset = 7
        val deviceState = if (flags and FLAG_DEVICE_STATE != 0) {
            data.readLittleEndian(offset++, 1) ?: return null
        } else {
            null
        }
        if (flags and FLAG_RESERVED_BLOCK != 0) {
            if (offset + 6 > data.size) return null
            offset += 6
        }
        val earbudsStatus = if (flags and FLAG_EARBUDS_STATUS != 0) {
            data.readLittleEndian(offset++, 1) ?: return null
        } else {
            null
        }
        val rawBatteryStatus = if (flags and FLAG_BATTERY_STATUS != 0) {
            if (offset + 3 > data.size) return null
            data.copyOfRange(offset, offset + 3)
                .map { byte -> byte.toInt() and 0xFF }
                .also { offset += 3 }
        } else {
            null
        }
        val colorId = if (flags and FLAG_COLOR != 0) {
            data.readLittleEndian(offset, 1) ?: return null
        } else {
            null
        }
        val productId = data.readLittleEndian(offset = 0, length = 3)
            ?.toString(16)
            ?.uppercase()
            ?.padStart(6, '0')
            ?: return null

        return OplusFastPairAdvertisement(
            companyId = companyId,
            productId = productId,
            deviceState = deviceState,
            earbudsStatus = earbudsStatus,
            rawBatteryStatus = rawBatteryStatus,
            colorId = colorId,
        )
    }

    private fun ByteArray.readLittleEndian(offset: Int, length: Int): Int? {
        if (length !in 1..4 || offset < 0 || offset + length > size) return null
        var value = 0
        repeat(length) { index ->
            value = value or ((this[offset + index].toInt() and 0xFF) shl (index * 8))
        }
        return value
    }
}
