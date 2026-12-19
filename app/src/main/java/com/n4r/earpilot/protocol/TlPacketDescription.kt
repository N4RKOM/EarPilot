package com.n4r.earpilot.protocol

/**
 * Read-only human-readable descriptions for TL packets shown in diagnostics.
 *
 * Keeping this separate from [RawPacketParser] prevents diagnostic text from
 * obscuring frame classification and makes the command table independently testable.
 */
internal object TlPacketDescription {
    private val responseDescriptions: Map<Int, (ByteArray) -> String> = mapOf(
        EQ_SYNC_COMMAND to { payload ->
            "equalizer sync preset=${payload.u8(0)}"
        },
        CAPABILITIES_RESPONSE_COMMAND to { payload ->
            "capabilities response status=${payload.u8(0)}"
        },
        FIRMWARE_RESPONSE_COMMAND to { payload ->
            "firmware response status=${payload.u8(0)}"
        },
        EQ_RESPONSE_COMMAND to { payload ->
            payload.detailOrFallback(
                minimumSize = 2,
                detail = {
                    "equalizer response status=${it.u8(0)} preset=${it.u8(1)}"
                },
                fallback = "equalizer response",
            )
        },
        TOUCH_RESPONSE_COMMAND to { payload ->
            payload.detailOrFallback(
                minimumSize = 2,
                detail = {
                    "touch controls response status=${it.u8(0)} entries=${it.u8(1)}"
                },
                fallback = "touch controls response",
            )
        },
        FEATURE_SWITCH_RESPONSE_COMMAND to { payload ->
            payload.detailOrFallback(
                minimumSize = 2,
                detail = {
                    "feature switches response status=${it.u8(0)} entries=${it.u8(1)}"
                },
                fallback = "feature switches response",
            )
        },
        NOISE_CONTROL_RESPONSE_COMMAND to { payload ->
            payload.detailOrFallback(
                minimumSize = 4,
                detail = {
                    "noise control response status=${it.u8(0)} action=${it.u8(1)} " +
                        "type=${it.u8(2)} value=${it.u8(3)}"
                },
                fallback = "noise control response",
            )
        },
        FEATURE_SWITCH_SYNC_COMMAND to { payload ->
            "feature switches sync entries=${payload.u8(0)}"
        },
        SET_FEATURE_SWITCH_RESPONSE_COMMAND to { payload ->
            "feature switch write response status=${payload.u8(0)}"
        },
        SET_NOISE_CONTROL_RESPONSE_COMMAND to { payload ->
            "noise control write response status=${payload.u8(0)}"
        },
        CUSTOM_EQ_RESPONSE_COMMAND to { payload ->
            payload.detailOrFallback(
                minimumSize = 2,
                detail = {
                    "custom equalizer response status=${it.u8(0)} profiles=${it.u8(1)}"
                },
                fallback = "custom equalizer response",
            )
        },
        PERSONALIZED_NOISE_EXIST_RESPONSE_COMMAND to { payload ->
            payload.detailOrFallback(
                minimumSize = 2,
                detail = {
                    "personalized noise profile status=${it.u8(0)} exists=${it.u8(1)}"
                },
                fallback = "personalized noise profile response",
            )
        },
        SET_FIND_RESPONSE_COMMAND to { payload ->
            "find earbuds response status=${payload.u8(0)}"
        },
        NOTIFICATION_CAPABILITIES_RESPONSE_COMMAND to { payload ->
            payload.detailOrFallback(
                minimumSize = 2,
                detail = {
                    "notification capabilities status=${it.u8(0)} count=${it.u8(1)}"
                },
                fallback = "notification capabilities response",
            )
        },
        REGISTER_NOTIFICATION_RESPONSE_COMMAND to { payload ->
            "register notification response status=${payload.u8(0)}"
        },
        SET_CUSTOM_EQ_RESPONSE_COMMAND to { payload ->
            "custom equalizer write response status=${payload.u8(0)}"
        },
        SET_PERSONALIZED_NOISE_RESPONSE_COMMAND to { payload ->
            "personalized noise action response status=${payload.u8(0)}"
        },
    )

    fun describe(command: Int, payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        return if (command == NOTIFICATION_COMMAND) {
            describeNotification(payload)
        } else {
            responseDescriptions[command]?.invoke(payload)
        }
    }

    private fun describeNotification(payload: ByteArray): String = when (payload.u8(0)) {
        EVENT_BATTERY -> "battery notification"
        EVENT_WEAR -> "earbud status notification"
        EVENT_NOISE_REDUCTION -> payload.detailOrFallback(
            minimumSize = 4,
            detail = {
                "noise reduction notification action=${it.u8(1)} type=${it.u8(2)} value=${it.u8(3)}"
            },
            fallback = "noise reduction notification",
        )
        EVENT_EAR_FIT -> payload.detailOrFallback(
            minimumSize = 5,
            detail = {
                "ear fit result left=${it.u8(2)} right=${it.u8(4)}"
            },
            fallback = "ear fit notification",
        )
        EVENT_PERSONALIZED_NOISE_RESULT -> payload.detailOrFallback(
            minimumSize = 2,
            detail = { "personalized noise result=${it.u8(1)}" },
            fallback = "personalized noise result",
        )
        else -> "notification event=${payload.u8(0)}"
    }

    private inline fun ByteArray.detailOrFallback(
        minimumSize: Int,
        detail: (ByteArray) -> String,
        fallback: String,
    ): String = if (size >= minimumSize) detail(this) else fallback

    private fun ByteArray.u8(index: Int): Int = this[index].toInt() and 0xFF

    private const val NOTIFICATION_COMMAND = 0x0204
    private const val FEATURE_SWITCH_SYNC_COMMAND = 0x0503
    private const val EQ_SYNC_COMMAND = 0x0504
    private const val CAPABILITIES_RESPONSE_COMMAND = 0x8100
    private const val FIRMWARE_RESPONSE_COMMAND = 0x8105
    private const val TOUCH_RESPONSE_COMMAND = 0x8108
    private const val NOISE_CONTROL_RESPONSE_COMMAND = 0x810C
    private const val FEATURE_SWITCH_RESPONSE_COMMAND = 0x810D
    private const val EQ_RESPONSE_COMMAND = 0x810F
    private const val PERSONALIZED_NOISE_EXIST_RESPONSE_COMMAND = 0x811A
    private const val CUSTOM_EQ_RESPONSE_COMMAND = 0x8122
    private const val NOTIFICATION_CAPABILITIES_RESPONSE_COMMAND = 0x8200
    private const val REGISTER_NOTIFICATION_RESPONSE_COMMAND = 0x8201
    private const val SET_FIND_RESPONSE_COMMAND = 0x8400
    private const val SET_FEATURE_SWITCH_RESPONSE_COMMAND = 0x8403
    private const val SET_NOISE_CONTROL_RESPONSE_COMMAND = 0x8404
    private const val SET_PERSONALIZED_NOISE_RESPONSE_COMMAND = 0x8412
    private const val SET_CUSTOM_EQ_RESPONSE_COMMAND = 0x8418

    private const val EVENT_BATTERY = 1
    private const val EVENT_WEAR = 2
    private const val EVENT_NOISE_REDUCTION = 3
    private const val EVENT_EAR_FIT = 4
    private const val EVENT_PERSONALIZED_NOISE_RESULT = 11
}
