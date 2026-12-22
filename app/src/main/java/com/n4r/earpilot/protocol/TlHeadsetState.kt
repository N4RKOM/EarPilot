package com.n4r.earpilot.protocol

data class BatteryState(val level: Int, val charging: Boolean)

data class WearState(
    val inBox: Boolean,
    val inEar: Boolean,
    val needsSafeVolumeReminder: Boolean,
) {
    /** In-ear wins over in-case: the sensors can briefly report both while inserting. */
    val placement: EarbudPlacement
        get() = when {
            inEar -> EarbudPlacement.IN_EAR
            inBox -> EarbudPlacement.IN_CASE
            else -> EarbudPlacement.OUT_OF_CASE
        }
}

enum class EarbudPlacement { IN_EAR, IN_CASE, OUT_OF_CASE }

/**
 * Some headsets (Air 5 Pro) report the charging flag only for the case, so an earbud in
 * the case is treated as sitting on its charger. [includeFull] also marks a full earbud,
 * which keeps its idle time in the case out of the discharge history; displays leave it
 * out so a full earbud does not show a charging badge.
 */
fun BatteryState.withCaseCharging(wear: WearState?, includeFull: Boolean = false): BatteryState =
    if (!charging && wear?.placement == EarbudPlacement.IN_CASE && (includeFull || level < 100)) {
        copy(charging = true)
    } else {
        this
    }

enum class EarFitResult {
    NOT_IDEAL,
    GOOD,
    TEST_FAILED,
    NOT_WORN,
    INTERRUPTED,
    UNKNOWN,
    ;

    companion object {
        fun fromRaw(value: Int): EarFitResult = when (value) {
            0 -> NOT_IDEAL
            1 -> GOOD
            2, 3 -> TEST_FAILED
            4 -> NOT_WORN
            5 -> INTERRUPTED
            else -> UNKNOWN
        }
    }
}

enum class EarFitTestIssue {
    NOT_WORN,
    TEST_FAILED,
    INTERRUPTED,
    TIMED_OUT,
}

enum class AncMode(val title: String, val rawValue: Int) {
    NOISE_CANCELLATION("Шумоподавление", 8),
    OFF("Выкл.", 1),
    TRANSPARENCY("Прозрачность", 2);

    companion object {
        fun fromRaw(rawValue: Int?): AncMode? = when (rawValue) {
            4, 8, 16, 32 -> NOISE_CANCELLATION
            else -> entries.firstOrNull { it.rawValue == rawValue }
        }
    }
}

enum class AncStrength(val title: String, val description: String, val rawValue: Int) {
    // Declared from weakest to strongest: the app lists them in this order.
    MILD("Слабое", "Для тихих мест", 4),
    MODERATE("Среднее", "Для улиц и торговых центров", 16),
    MAX("Максимальное", "Для очень шумных мест", 8),
    SMART("Умное", "Подстраивается под окружение", 32),
    ;

    companion object {
        fun fromRaw(rawValue: Int?): AncStrength? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

enum class AncCycle(val title: String, val rawValue: Int) {
    ALL("Шумоподавление · Прозрачность · Выкл.", 11),
    TRANSPARENCY_OFF("Прозрачность · Выкл.", 3),
    NOISE_CANCELLATION_TRANSPARENCY("Шумоподавление · Прозрачность", 10),
    NOISE_CANCELLATION_OFF("Шумоподавление · Выкл.", 9),
    ;

    companion object {
        fun fromRaw(rawValue: Int?): AncCycle? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

/** Stock presets exposed by realme Buds Air 5 Pro in the original application. */
enum class EqPreset(val title: String, val rawValue: Int) {
    NATURE_BALANCE("Естественный баланс", 0),
    BASS_BOOST("Усиление баса", 1),
    CLEAR_VOCALS("Чистый вокал", 2),
    CLEAR_BASS("Чистый бас", 3);

    companion object {
        fun fromRaw(rawValue: Int?): EqPreset? = entries.firstOrNull { it.rawValue == rawValue }
    }
}

data class DynamicBassState(
    val minValue: Int,
    val maxValue: Int,
    val currentValue: Int,
    val type: Int? = null,
) {
    val valid: Boolean get() = minValue <= currentValue && currentValue <= maxValue
}

data class CustomEqProfile(
    val selected: Boolean,
    val minValue: Int,
    val maxValue: Int,
    val eqId: Int,
    val name: String,
    val frequencies: List<Int>,
    val gains: List<Int>,
) {
    val valid: Boolean
        get() = name.isNotBlank() &&
            frequencies.isNotEmpty() &&
            frequencies.size == gains.size &&
            gains.all { it in minValue..maxValue }

    companion object {
        val DEFAULT_FREQUENCIES = listOf(62, 250, 1_000, 4_000, 8_000, 16_000)
        const val DEFAULT_MIN = -6
        const val DEFAULT_MAX = 6
    }
}

enum class PersonalizedNoiseAction(val rawValue: Int) {
    START_TEST(1),
    APPLY_EXISTING(2),
    CANCEL_TEST(3),
}

data class MultiConnectDevice(
    val address: String,
    val name: String,
    val connectionState: Int,
    val isThisPhone: Boolean,
) {
    val connected: Boolean get() = connectionState == STATE_CONNECTED
    val connecting: Boolean get() = connectionState == STATE_CONNECTING
    val stateLabel: String
        get() = when (connectionState) {
            STATE_CONNECTED -> "Подключено"
            STATE_CONNECTING -> "Подключение"
            else -> "Отключено"
        }

    companion object {
        const val STATE_DISCONNECTED = 0
        const val STATE_CONNECTING = 1
        const val STATE_CONNECTED = 2
    }
}

enum class MultiConnectAction(val title: String, val rawValue: Int) {
    DISCONNECT("Отключить", 0),
    CONNECT("Подключить", 1),
    FORGET("Забыть", 2),
}

/** Values used by the original app's spatializer type model. */
enum class SpatialAudioMode(val title: String, val description: String, val rawValue: Int) {
    FIXED("Фиксированный", "Сохраняет виртуальное звуковое поле неподвижным", 1),
    HEAD_TRACKING("Отслеживание головы", "Перемещает звуковое поле вслед за движением головы", 2),
}

data class TlCapabilities(val enabledBits: Set<Int>) {
    val firmwareVersions: Boolean get() = BIT_FIRMWARE in enabledBits
    val battery: Boolean get() = BIT_BATTERY in enabledBits
    val noiseControl: Boolean get() = BIT_NOISE_CONTROL in enabledBits
    val equalizer: Boolean get() = BIT_EQUALIZER in enabledBits
    val touchControls: Boolean get() = BIT_TOUCH_CONTROLS in enabledBits
    val wearStatus: Boolean get() = BIT_WEAR_STATUS in enabledBits
    val featureSwitches: Boolean get() = BIT_FEATURE_SWITCHES in enabledBits
    val dynamicBassLevel: Boolean get() = BIT_DYNAMIC_BASS_LEVEL in enabledBits
    val multiBandDynamicBass: Boolean get() = BIT_MULTI_BAND_DYNAMIC_BASS in enabledBits
    val supportsDynamicBassRead: Boolean get() = dynamicBassLevel || multiBandDynamicBass
    val spatialAudioModes: Boolean get() = BIT_SPATIAL_AUDIO_MODES in enabledBits
    val findEarbuds: Boolean get() = BIT_FIND_EARBUDS in enabledBits
    val earFitTest: Boolean get() = BIT_EAR_FIT_TEST in enabledBits
    val nativeHearingProfile: Boolean get() = BIT_NATIVE_HEARING_PROFILE in enabledBits
    val personalizedNoiseCalibration: Boolean get() = BIT_PERSONALIZED_NOISE in enabledBits
    val customEqualizer: Boolean get() = BIT_CUSTOM_EQUALIZER in enabledBits
    val notificationBatchRegistration: Boolean
        get() = BIT_NOTIFICATION_BATCH_REGISTRATION in enabledBits
    val useTime: Boolean get() = BIT_USE_TIME in enabledBits

    private companion object {
        const val BIT_FIRMWARE = 0
        const val BIT_BATTERY = 1
        const val BIT_NOISE_CONTROL = 8
        const val BIT_EQUALIZER = 10
        const val BIT_TOUCH_CONTROLS = 3
        const val BIT_WEAR_STATUS = 4
        const val BIT_FEATURE_SWITCHES = 7
        const val BIT_DYNAMIC_BASS_LEVEL = 38
        const val BIT_MULTI_BAND_DYNAMIC_BASS = 54
        const val BIT_SPATIAL_AUDIO_MODES = 43
        const val BIT_FIND_EARBUDS = 5
        const val BIT_EAR_FIT_TEST = 9
        const val BIT_NATIVE_HEARING_PROFILE = 19
        const val BIT_PERSONALIZED_NOISE = 26
        const val BIT_CUSTOM_EQUALIZER = 34
        const val BIT_NOTIFICATION_BATCH_REGISTRATION = 22
        const val BIT_USE_TIME = 46
    }
}

data class FirmwareVersion(
    val deviceType: Int,
    val versionType: Int,
    val value: String,
)

data class HardwareDiagnosticResult(
    val featureId: Int,
    val value: Int,
    /** Grows with every received result, so a repeated identical result is still recognised as new. */
    val serial: Long = 0,
) {
    val passed: Boolean get() = featureId in 13..14 || value != 15
}

data class TlHeadsetState(
    val protocolDetected: Boolean = false,
    /** True after the volatile controls have been restored for the current SPP session. */
    val sessionSynchronized: Boolean = false,
    val leftBattery: BatteryState? = null,
    val rightBattery: BatteryState? = null,
    val caseBattery: BatteryState? = null,
    val leftWear: WearState? = null,
    val rightWear: WearState? = null,
    val caseCoverClosed: Boolean? = null,
    val leftUseTimeMinutes: Int? = null,
    val rightUseTimeMinutes: Int? = null,
    val caseUseTimeMinutes: Int? = null,
    /** Colour variant the headset reports about itself (command 0x010B); selects the matching pictures. */
    val colorId: Int? = null,
    val lastHardwareDiagnostic: HardwareDiagnosticResult? = null,
    val extendedDiagnostics: ExtendedDiagnosticState = ExtendedDiagnosticState(),
    val ancAction: Int? = null,
    val ancType: Int? = null,
    val ancRawValue: Int? = null,
    /** The level Smart strength currently applies, as the headset reports it. */
    val ancSmartLevelRawValue: Int? = null,
    val ancCycleType: Int? = null,
    val ancCycleRawValue: Int? = null,
    val eqPresetRawValue: Int? = null,
    val capabilities: TlCapabilities? = null,
    val firmwareVersions: List<FirmwareVersion> = emptyList(),
    val touchAssignments: List<TouchAssignment> = emptyList(),
    val featureSwitches: Map<Int, Boolean> = emptyMap(),
    val dynamicBass: DynamicBassState? = null,
    /** Multi-band Dynamic Bass (e.g. low/mid/high on Buds Air 8 Pro), ordered by band type. */
    val dynamicBassBands: List<DynamicBassState> = emptyList(),
    /** Write-only protocol setting: this is only the mode acknowledged in this app session. */
    val acknowledgedSpatialAudioMode: SpatialAudioMode? = null,
    val multiConnectDevices: List<MultiConnectDevice> = emptyList(),
    val multiConnectQueried: Boolean = false,
    val customEqProfiles: List<CustomEqProfile> = emptyList(),
    val customEqQueried: Boolean = false,
    val findModeActive: Boolean = false,
    val earFitTestActive: Boolean = false,
    val leftEarFitResult: EarFitResult? = null,
    val rightEarFitResult: EarFitResult? = null,
    val earFitTestIssue: EarFitTestIssue? = null,
    val personalizedNoiseProfileExists: Boolean? = null,
    val personalizedNoiseCalibrating: Boolean = false,
    val personalizedNoiseCalibrationResult: Int? = null,
) {
    val ancMode: AncMode? get() = AncMode.fromRaw(ancRawValue)
    val ancStrength: AncStrength? get() = AncStrength.fromRaw(ancRawValue)

    /** The fixed level Smart strength is applying right now; null unless Smart is on. */
    val ancSmartLevel: AncStrength?
        get() = if (ancStrength == AncStrength.SMART) {
            AncStrength.fromRaw(ancSmartLevelRawValue)?.takeIf { it != AncStrength.SMART }
        } else null
    val ancCycle: AncCycle? get() = AncCycle.fromRaw(ancCycleRawValue)
    val eqPreset: EqPreset? get() = EqPreset.fromRaw(eqPresetRawValue)

    /** Earbud levels with charging inferred from placement, for display. */
    /**
     * The case drops the link as soon as its lid closes, so "closed" is never reported. When the
     * link is gone and both earbuds were last seen in the case, the lid is assumed closed.
     */
    val caseLidClosedWhenDisconnected: Boolean?
        get() = true.takeIf { leftWear?.inBox == true && rightWear?.inBox == true }

    val leftBatteryShown: BatteryState? get() = leftBattery?.withCaseCharging(leftWear)
    val rightBatteryShown: BatteryState? get() = rightBattery?.withCaseCharging(rightWear)
}

/** Pure decoder for the verified TL notifications and query responses. */
class TlStateReducer {
    private val commandReducers: Map<Int, (TlHeadsetState, ByteArray) -> TlHeadsetState> = mapOf(
        NOTIFICATION_COMMAND to TlNotificationReducer::reduce,
        BATTERY_RESPONSE_COMMAND to ::reduceBatteryResponse,
        WEAR_RESPONSE_COMMAND to ::reduceWearResponse,
        NOISE_CONTROL_RESPONSE_COMMAND to ::reduceNoiseControlResponse,
        CAPABILITIES_RESPONSE_COMMAND to ::reduceCapabilities,
        FIRMWARE_RESPONSE_COMMAND to ::reduceFirmwareVersions,
        FEATURE_SWITCH_RESPONSE_COMMAND to ::reduceFeatureSwitchResponse,
        EQ_RESPONSE_COMMAND to ::reduceEqResponse,
        TOUCH_RESPONSE_COMMAND to ::reduceTouchAssignments,
        DYNAMIC_BASS_RESPONSE_COMMAND to ::reduceDynamicBass,
        MULTI_DYNAMIC_BASS_RESPONSE_COMMAND to ::reduceMultiDynamicBass,
        MULTI_CONNECT_RESPONSE_COMMAND to ::reduceMultiConnect,
        CUSTOM_EQ_RESPONSE_COMMAND to ::reduceCustomEqualizers,
        PERSONALIZED_NOISE_EXIST_RESPONSE_COMMAND to ::reducePersonalizedNoiseExist,
        USE_TIME_RESPONSE_COMMAND to ::reduceUseTime,
        COLOR_ID_RESPONSE_COMMAND to ::reduceColorId,
        HARDWARE_DIAGNOSTIC_RESPONSE_COMMAND to ::reduceHardwareDiagnostic,
        EXTENDED_DIAGNOSTIC_RESPONSE_COMMAND to ::reduceExtendedDiagnostics,
        EQ_SYNC_COMMAND to ::reduceEqSync,
        FEATURE_SWITCH_SYNC_COMMAND to ::reduceFeatureSwitches,
    )

    fun reduce(current: TlHeadsetState, packet: TlPacket): TlHeadsetState {
        val detected = current.copy(protocolDetected = true)
        return commandReducers[packet.command]?.invoke(detected, packet.payload) ?: detected
    }

    private fun reduceExtendedDiagnostics(
        current: TlHeadsetState,
        payload: ByteArray,
    ): TlHeadsetState = current.copy(
        extendedDiagnostics = TlExtendedDiagnosticCodec.reduce(
            current.extendedDiagnostics,
            payload,
        ),
    )

    private fun reduceBatteryResponse(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        return TlNotificationReducer.applyBatteries(current, payload, offset = 1)
    }

    private fun reduceWearResponse(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        return TlNotificationReducer.applyWear(current, payload, offset = 1)
    }

    private fun reduceNoiseControlResponse(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 4 || payload[0].u8() != 0) return current
        val action = payload[1].u8()
        val type = payload[2].u8()
        val value = payload[3].u8()
        return when (action) {
            NOISE_ACTION_CURRENT -> if (value == NOISE_VALUE_UNAVAILABLE) {
                // Air 5 Pro can return zero while a more recent notification already
                // contains the actual mode/strength. Zero is not a selectable mode.
                current.copy(ancAction = action, ancType = type)
            } else {
                current.copy(ancAction = action, ancType = type, ancRawValue = value)
            }
            NOISE_ACTION_CYCLE -> current.copy(
                ancCycleType = type,
                ancCycleRawValue = value,
            )
            else -> current
        }
    }

    private fun reduceCapabilities(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.isEmpty() || payload[0].u8() != 0) return current
        val enabled = buildSet {
            payload.drop(1).forEachIndexed { byteIndex, value ->
                repeat(8) { bitIndex ->
                    if (value.u8() and (1 shl bitIndex) != 0) add(byteIndex * 8 + bitIndex)
                }
            }
        }
        return current.copy(capabilities = TlCapabilities(enabled))
    }

    private fun reduceFirmwareVersions(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 3 || payload[0].u8() != 0) return current
        val count = payload[1].u8()
        val fields = payload.copyOfRange(2, payload.size)
            .toString(Charsets.UTF_8)
            .trimEnd('\u0000')
            .split(',')
        if (count == 0 || fields.size != count * FIRMWARE_FIELDS_PER_ENTRY) return current
        val versions = fields.chunked(FIRMWARE_FIELDS_PER_ENTRY).mapNotNull { entry ->
            val deviceType = entry[0].toIntOrNull() ?: return@mapNotNull null
            val versionType = entry[1].toIntOrNull() ?: return@mapNotNull null
            FirmwareVersion(deviceType, versionType, entry[2])
        }
        return if (versions.size == count) current.copy(firmwareVersions = versions) else current
    }

    private fun reduceEqResponse(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        return current.copy(eqPresetRawValue = payload[1].u8())
    }

    private fun reduceEqSync(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        val preset = payload.firstOrNull()?.u8() ?: return current
        return current.copy(eqPresetRawValue = preset)
    }

    private fun reduceTouchAssignments(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        val count = payload[1].u8()
        if (count == 0 || payload.size < 2 + count * TOUCH_ENTRY_SIZE) return current
        val assignments = List(count) { index ->
            val offset = 2 + index * TOUCH_ENTRY_SIZE
            TouchAssignment(
                deviceType = payload[offset].u8(),
                button = payload[offset + 1].u8(),
                action = payload[offset + 2].u8(),
                function = payload[offset + 3].u8(),
            )
        }
        return current.copy(touchAssignments = assignments)
    }

    private fun reduceDynamicBass(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 4 || payload[0].u8() != 0) return current
        val bass = DynamicBassState(
            // The original parser passes Java bytes directly to int setters.
            // Bass values are signed: Air 5 Pro reports FB 05 01 as -5..+5, current +1.
            minValue = payload[1].toInt(),
            maxValue = payload[2].toInt(),
            currentValue = payload[3].toInt(),
            type = payload.getOrNull(4)?.toInt(),
        )
        return if (bass.valid) {
            current.copy(dynamicBass = bass, dynamicBassBands = emptyList())
        } else {
            current
        }
    }

    /** Payload: status, count, then `count` records of min, max, current, type (signed bytes). */
    private fun reduceMultiDynamicBass(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        val count = payload[1].u8()
        if (count <= 0 || payload.size < 2 + count * DYNAMIC_BASS_RECORD_SIZE) return current
        val bands = (0 until count).map { index ->
            val offset = 2 + index * DYNAMIC_BASS_RECORD_SIZE
            DynamicBassState(
                minValue = payload[offset].toInt(),
                maxValue = payload[offset + 1].toInt(),
                currentValue = payload[offset + 2].toInt(),
                type = payload[offset + 3].toInt(),
            )
        }
        if (bands.any { !it.valid }) return current
        return current.copy(dynamicBass = bands.first(), dynamicBassBands = bands)
    }

    private fun reduceMultiConnect(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        return applyMultiConnectEntries(current, payload, countOffset = 1)
    }

    private fun reduceCustomEqualizers(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        val count = payload[1].u8()
        val profiles = ArrayList<CustomEqProfile>(count)
        var offset = 2
        repeat(count) {
            if (offset + CUSTOM_EQ_FIXED_PREFIX_SIZE > payload.size) return current
            val selected = payload[offset++].u8() != 0
            val minValue = payload[offset++].toInt()
            val maxValue = payload[offset++].toInt()
            val eqId = payload[offset++].u8()
            val nameLength = payload[offset++].u8()
            if (offset + nameLength + 1 > payload.size) return current
            val name = payload.copyOfRange(offset, offset + nameLength).toString(Charsets.UTF_8)
            offset += nameLength
            val bandCount = payload[offset++].u8()
            if (bandCount == 0 || offset + bandCount * CUSTOM_EQ_BAND_SIZE > payload.size) return current
            val frequencies = ArrayList<Int>(bandCount)
            val gains = ArrayList<Int>(bandCount)
            repeat(bandCount) {
                frequencies += payload[offset].u8() or (payload[offset + 1].u8() shl 8)
                gains += payload[offset + 2].toInt()
                offset += CUSTOM_EQ_BAND_SIZE
            }
            val profile = CustomEqProfile(selected, minValue, maxValue, eqId, name, frequencies, gains)
            if (!profile.valid) return current
            profiles += profile
        }
        return current.copy(customEqProfiles = profiles, customEqQueried = true)
    }

    private fun reducePersonalizedNoiseExist(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        return current.copy(personalizedNoiseProfileExists = payload[1].u8() == 1)
    }

    private fun reduceFeatureSwitches(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        val entries = parseTlPairs(payload, 0) ?: return current
        return mergeFeatureSwitches(current, entries)
    }

    /** Status byte, then one colour byte; 0 means the headset does not know its colour. */
    private fun reduceColorId(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        val colorId = payload[1].u8()
        return if (colorId > 0) current.copy(colorId = colorId) else current
    }

    private fun reduceUseTime(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 2 || payload[0].u8() != 0) return current
        val count = payload[1].u8()
        if (payload.size < 2 + count * 5) return current
        var left = current.leftUseTimeMinutes
        var right = current.rightUseTimeMinutes
        var case = current.caseUseTimeMinutes
        repeat(count) { index ->
            val offset = 2 + index * 5
            val minutes = littleEndianInt(payload, offset + 1)
            when (payload[offset].u8()) {
                DEVICE_LEFT -> left = minutes
                DEVICE_RIGHT -> right = minutes
                DEVICE_CASE -> case = minutes
            }
        }
        return current.copy(
            leftUseTimeMinutes = left,
            rightUseTimeMinutes = right,
            caseUseTimeMinutes = case,
        )
    }

    private fun reduceHardwareDiagnostic(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.size < 6 || payload[0].u8() != 0) return current
        return current.copy(
            lastHardwareDiagnostic = HardwareDiagnosticResult(
                featureId = payload[1].u8(),
                value = littleEndianInt(payload, 2),
                serial = (current.lastHardwareDiagnostic?.serial ?: 0L) + 1,
            ),
        )
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int =
        bytes[offset].u8() or
            (bytes[offset + 1].u8() shl 8) or
            (bytes[offset + 2].u8() shl 16) or
            (bytes[offset + 3].u8() shl 24)

    private fun reduceFeatureSwitchResponse(current: TlHeadsetState, payload: ByteArray): TlHeadsetState {
        if (payload.isEmpty() || payload[0].u8() != 0) return current
        val entries = parseTlPairs(payload, 1) ?: return current
        return mergeFeatureSwitches(current, entries)
    }

    private fun mergeFeatureSwitches(
        current: TlHeadsetState,
        entries: List<Pair<Int, Int>>,
    ): TlHeadsetState {
        val updated = current.featureSwitches.toMutableMap()
        // Some firmware keeps the declared count and pads unsupported requested
        // features with 00 00 pairs. ID 0 is a placeholder, not a feature.
        entries.forEach { (id, rawValue) ->
            if (id != 0) updated[id] = rawValue != 0
        }
        return current.copy(featureSwitches = updated)
    }

    private fun Byte.u8() = toInt() and 0xFF

    private companion object {
        const val NOTIFICATION_COMMAND = 0x0204
        const val FEATURE_SWITCH_SYNC_COMMAND = 0x0503
        const val EQ_SYNC_COMMAND = 0x0504
        const val CAPABILITIES_RESPONSE_COMMAND = 0x8100
        const val FIRMWARE_RESPONSE_COMMAND = 0x8105
        const val BATTERY_RESPONSE_COMMAND = 0x8106
        const val WEAR_RESPONSE_COMMAND = 0x8109
        const val NOISE_CONTROL_RESPONSE_COMMAND = 0x810C
        const val FEATURE_SWITCH_RESPONSE_COMMAND = 0x810D
        const val EQ_RESPONSE_COMMAND = 0x810F
        const val TOUCH_RESPONSE_COMMAND = 0x8108
        const val DYNAMIC_BASS_RESPONSE_COMMAND = 0x8124
        const val MULTI_DYNAMIC_BASS_RESPONSE_COMMAND = 0x812C
        private const val DYNAMIC_BASS_RECORD_SIZE = 4
        const val MULTI_CONNECT_RESPONSE_COMMAND = 0x8112
        const val PERSONALIZED_NOISE_EXIST_RESPONSE_COMMAND = 0x811A
        const val CUSTOM_EQ_RESPONSE_COMMAND = 0x8122
        const val USE_TIME_RESPONSE_COMMAND = 0x8128
        const val COLOR_ID_RESPONSE_COMMAND = 0x810B
        const val HARDWARE_DIAGNOSTIC_RESPONSE_COMMAND = 0x812A
        const val EXTENDED_DIAGNOSTIC_RESPONSE_COMMAND = TlExtendedDiagnosticCodec.RESPONSE_COMMAND
        const val FIRMWARE_FIELDS_PER_ENTRY = 3
        const val TOUCH_ENTRY_SIZE = 4
        const val CUSTOM_EQ_FIXED_PREFIX_SIZE = 5
        const val CUSTOM_EQ_BAND_SIZE = 3
        const val NOISE_ACTION_CURRENT = 1
        const val NOISE_ACTION_CYCLE = 2
        const val NOISE_VALUE_UNAVAILABLE = 0
        const val DEVICE_LEFT = 1
        const val DEVICE_RIGHT = 2
        const val DEVICE_CASE = 3
    }
}

internal fun applyMultiConnectEntries(
    current: TlHeadsetState,
    payload: ByteArray,
    countOffset: Int,
): TlHeadsetState {
    val count = payload.getOrNull(countOffset)?.toInt()?.and(0xFF) ?: return current
    val devices = ArrayList<MultiConnectDevice>(count)
    var offset = countOffset + 1
    repeat(count) {
        if (offset + MULTI_CONNECT_FIXED_SIZE > payload.size) return current
        val address = payload.copyOfRange(offset, offset + 6)
            .reversed()
            .joinToString(":") { "%02X".format(it.toInt() and 0xFF) }
        val recordLength = payload[offset + 6].toInt() and 0xFF
        val nextOffset = offset + 7 + recordLength
        val nameLength = payload[offset + 9].toInt() and 0xFF
        val nameStart = offset + 10
        val nameEnd = nameStart + nameLength
        if (recordLength < 3 || nameEnd > nextOffset || nextOffset > payload.size) return current
        devices += MultiConnectDevice(
            address = address,
            name = payload.copyOfRange(nameStart, nameEnd)
                .toString(Charsets.UTF_8)
                .trimEnd('\u0000'),
            connectionState = payload[offset + 7].toInt() and 0xFF,
            isThisPhone = payload[offset + 8].toInt() and 0xFF == 1,
        )
        offset = nextOffset
    }
    return current.copy(multiConnectDevices = devices, multiConnectQueried = true)
}

private const val MULTI_CONNECT_FIXED_SIZE = 10
