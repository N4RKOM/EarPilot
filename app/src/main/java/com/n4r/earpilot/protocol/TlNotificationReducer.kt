package com.n4r.earpilot.protocol

/** Pure reducer for asynchronous TL notification payloads. */
internal object TlNotificationReducer {
    private const val NOISE_ACTION_SMART_LEVEL = 4

    private val eventReducers: Map<Int, (TlHeadsetState, ByteArray) -> TlHeadsetState> = mapOf(
        EVENT_BATTERY to { current, payload -> applyBatteries(current, payload, offset = 1) },
        EVENT_WEAR to { current, payload -> applyWear(current, payload, offset = 1) },
        EVENT_NOISE_REDUCTION to ::applyNoiseReduction,
        EVENT_EAR_FIT to ::applyEarFitResult,
        EVENT_MULTI_CONNECT to { current, payload ->
            applyMultiConnectEntries(current, payload, countOffset = 1)
        },
        EVENT_PERSONALIZED_NOISE_RESULT to ::applyPersonalizedNoiseResult,
    )

    private val earFitIssuesByPriority = linkedMapOf(
        EarFitResult.NOT_WORN to EarFitTestIssue.NOT_WORN,
        EarFitResult.TEST_FAILED to EarFitTestIssue.TEST_FAILED,
        EarFitResult.INTERRUPTED to EarFitTestIssue.INTERRUPTED,
    )

    fun reduce(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        val event = payload.firstOrNull()?.u8() ?: return current
        return eventReducers[event]?.invoke(current, payload) ?: current
    }

    fun applyBatteries(
        current: TlHeadsetState,
        payload: ByteArray,
        offset: Int,
    ): TlHeadsetState {
        val entries = parseTlPairs(payload, offset) ?: return current
        var left = current.leftBattery
        var right = current.rightBattery
        var case = current.caseBattery
        entries.forEach { (type, raw) ->
            val state = BatteryState(level = raw and 0x7F, charging = raw and 0x80 != 0)
            when (type) {
                DEVICE_LEFT -> left = state
                DEVICE_RIGHT -> right = state
                DEVICE_CASE -> {
                    // Air 5 Pro uses zero when the case becomes unreachable
                    // after the earbuds are removed. Preserve the last actual
                    // level instead of replacing it with an unavailable value.
                    case = if (
                        state.level == 0 &&
                        !state.charging &&
                        case?.level?.let { it > 0 } == true
                    ) {
                        case
                    } else {
                        state
                    }
                }
            }
        }
        return current.copy(leftBattery = left, rightBattery = right, caseBattery = case)
    }

    fun applyWear(
        current: TlHeadsetState,
        payload: ByteArray,
        offset: Int,
    ): TlHeadsetState {
        val entries = parseTlPairs(payload, offset) ?: return current
        var left = current.leftWear
        var right = current.rightWear
        var caseCoverClosed = current.caseCoverClosed
        entries.forEach { (type, flags) ->
            when (type) {
                DEVICE_LEFT -> left = flags.toWearState()
                DEVICE_RIGHT -> right = flags.toWearState()
                DEVICE_CASE -> caseCoverClosed = flags and FLAG_CASE_COVER_OPEN == 0
            }
        }
        return current.copy(
            leftWear = left,
            rightWear = right,
            caseCoverClosed = caseCoverClosed,
        )
    }

    private fun Int.toWearState() = WearState(
        inBox = this and FLAG_OUTSIDE_BOX == 0,
        inEar = this and FLAG_IN_EAR != 0,
        needsSafeVolumeReminder = this and FLAG_SAFE_VOLUME_REMINDER != 0,
    )

    private fun applyNoiseReduction(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 4) return current
        // With Smart strength on, the headset also reports the level it picked for the
        // surroundings. That is not the setting, so it must not replace the strength.
        if (payload[1].u8() == NOISE_ACTION_SMART_LEVEL) {
            return current.copy(ancSmartLevelRawValue = payload[3].u8())
        }
        return current.copy(
            ancAction = payload[1].u8(),
            ancType = payload[2].u8(),
            ancRawValue = payload[3].u8(),
        )
    }

    private fun applyEarFitResult(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < EAR_FIT_PAYLOAD_SIZE) return current
        val resultsByDevice = EAR_FIT_ENTRY_OFFSETS.associate { offset ->
            payload[offset].u8() to EarFitResult.fromRaw(payload[offset + 1].u8())
        }
        val left = resultsByDevice[DEVICE_LEFT] ?: current.leftEarFitResult
        val right = resultsByDevice[DEVICE_RIGHT] ?: current.rightEarFitResult
        if (left == current.leftEarFitResult && right == current.rightEarFitResult) return current

        val results = setOfNotNull(left, right)
        val issue = earFitIssuesByPriority.entries
            .firstOrNull { (result) -> result in results }
            ?.value
        return current.copy(
            earFitTestActive = false,
            leftEarFitResult = left,
            rightEarFitResult = right,
            earFitTestIssue = issue,
        )
    }

    private fun applyPersonalizedNoiseResult(
        current: TlHeadsetState,
        payload: ByteArray,
    ): TlHeadsetState {
        val result = payload.getOrNull(1)?.u8() ?: return current
        return current.copy(
            personalizedNoiseCalibrating = false,
            personalizedNoiseCalibrationResult = result,
            personalizedNoiseProfileExists = if (result == 0) true else current.personalizedNoiseProfileExists,
        )
    }

    private fun Byte.u8(): Int = toInt() and 0xFF

    private const val EVENT_BATTERY = 1
    private const val EVENT_WEAR = 2
    private const val EVENT_NOISE_REDUCTION = 3
    private const val EVENT_EAR_FIT = 4
    private const val EVENT_MULTI_CONNECT = 6
    private const val EVENT_PERSONALIZED_NOISE_RESULT = 11

    private const val DEVICE_LEFT = 1
    private const val DEVICE_RIGHT = 2
    private const val DEVICE_CASE = 3

    private const val FLAG_OUTSIDE_BOX = 0x01
    private const val FLAG_IN_EAR = 0x02
    private const val FLAG_CASE_COVER_OPEN = 0x04
    private const val FLAG_SAFE_VOLUME_REMINDER = 0x08

    private const val EAR_FIT_PAYLOAD_SIZE = 5
    private val EAR_FIT_ENTRY_OFFSETS = listOf(1, 3)
}

internal fun parseTlPairs(payload: ByteArray, offset: Int): List<Pair<Int, Int>>? {
    val count = payload.getOrNull(offset)?.toInt()?.and(0xFF) ?: return null
    val firstEntry = offset + 1
    if (payload.size < firstEntry + count * 2) return null
    return List(count) { index ->
        val entryOffset = firstEntry + index * 2
        (payload[entryOffset].toInt() and 0xFF) to (payload[entryOffset + 1].toInt() and 0xFF)
    }
}
