package com.n4r.earpilot.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TlProtocolTest {
    @Test
    fun packetRoundTripAndOppoWrappingMatchCapturedFormat() {
        val packet = TlPacket(0x0404, 0x53, byteArrayOf(1, 1, 8))
        val decoded = TlPacket.deserialize(packet.serialize())!!
        assertEquals(0x0404, decoded.command)
        assertEquals(0x53, decoded.transferId)
        assertEquals(listOf(1, 1, 8), decoded.payload.map { it.toInt() })

        val wrapped = OppoV1Codec.wrapSingle(packet.serialize())
        val frame = OppoV1Codec.parse(wrapped)!!
        assertEquals(OppoV1Codec.SINGLE, frame.fragmentType)
        assertEquals(packet.serialize().toList(), frame.payload.toList())
    }

    @Test
    fun reducerDecodesCapturedBatteryWearAndAncNotifications() {
        val reducer = TlStateReducer()
        var state = TlHeadsetState()
        state = reducer.reduce(state, TlPacket(0x0204, 1, hex("01 03 01 46 02 46 03 00")))
        state = reducer.reduce(state, TlPacket(0x0204, 2, hex("02 03 01 03 02 03 03 04")))
        state = reducer.reduce(state, TlPacket(0x0204, 3, hex("03 01 01 08")))

        assertEquals(70, state.leftBattery?.level)
        assertEquals(70, state.rightBattery?.level)
        assertEquals(0, state.caseBattery?.level)
        assertFalse(state.leftBattery?.charging ?: true)
        assertTrue(state.leftWear?.inEar == true)
        assertTrue(state.rightWear?.inEar == true)
        assertEquals(false, state.caseCoverClosed)
        assertEquals(AncMode.NOISE_CANCELLATION, state.ancMode)
    }

    @Test
    fun reducerDecodesWearQueryWithoutTreatingOpenCaseAsUnavailable() {
        val state = TlStateReducer().reduce(
            TlHeadsetState(),
            TlPacket(0x8109, 30, hex("00 03 01 0D 02 03 03 04")),
        )

        assertEquals(false, state.leftWear?.inBox)
        assertEquals(false, state.leftWear?.inEar)
        assertEquals(true, state.leftWear?.needsSafeVolumeReminder)
        assertEquals(true, state.rightWear?.inEar)
        assertEquals(false, state.caseCoverClosed)
    }

    @Test
    fun reducerKeepsSmartStrengthWhenTheHeadsetReportsItsCurrentLevel() {
        val reducer = TlStateReducer()
        // Captured from Air 5 Pro after selecting Smart: the setting (32), then the level it
        // picked for the surroundings (action 4, Moderate).
        var state = reducer.reduce(TlHeadsetState(), TlPacket(0x0204, 1, hex("03 01 01 20")))
        state = reducer.reduce(state, TlPacket(0x0204, 2, hex("03 04 01 10")))

        assertEquals(AncStrength.SMART, state.ancStrength)
        assertEquals(AncStrength.MODERATE, state.ancSmartLevel)

        state = reducer.reduce(state, TlPacket(0x0204, 3, hex("03 01 01 08")))
        assertEquals(AncStrength.MAX, state.ancStrength)
        assertEquals(null, state.ancSmartLevel)
    }

    @Test
    fun reducerKeepsLastKnownCaseLevelWhenCaseBecomesUnavailable() {
        val reducer = TlStateReducer()
        var state = reducer.reduce(
            TlHeadsetState(),
            TlPacket(0x0204, 1, hex("01 03 01 46 02 46 03 23")),
        )
        state = reducer.reduce(
            state,
            TlPacket(0x0204, 2, hex("01 03 01 46 02 46 03 00")),
        )

        assertEquals(35, state.caseBattery?.level)
    }

    @Test
    fun reducerDecodesCapabilitiesFirmwareAndEqState() {
        val reducer = TlStateReducer()
        var state = TlHeadsetState()

        // Capability bits 0, 1, 8 and 10 are firmware, battery, ANC and EQ.
        state = reducer.reduce(state, TlPacket(0x8100, 4, byteArrayOf(0, 0x03, 0x05)))
        val versions = "1,2,L123,2,2,R123,3,2,C123".toByteArray()
        state = reducer.reduce(state, TlPacket(0x8105, 5, byteArrayOf(0, 3) + versions))
        state = reducer.reduce(state, TlPacket(0x810F, 6, byteArrayOf(0, 3)))

        assertTrue(state.capabilities?.firmwareVersions == true)
        assertTrue(state.capabilities?.battery == true)
        assertTrue(state.capabilities?.noiseControl == true)
        assertTrue(state.capabilities?.equalizer == true)
        assertEquals(listOf("L123", "R123", "C123"), state.firmwareVersions.map { it.value })
        assertEquals(EqPreset.CLEAR_BASS, state.eqPreset)

        state = reducer.reduce(state, TlPacket(0x0504, 7, byteArrayOf(1)))
        assertEquals(EqPreset.BASS_BOOST, state.eqPreset)
    }

    @Test
    fun reducerDecodesMultiBandDynamicBass() {
        val reducer = TlStateReducer()
        val state = reducer.reduce(
            TlHeadsetState(),
            TlPacket(0x812C, 22, hex("00 03 FB 05 01 01 FB 05 00 02 FB 05 FE 03")),
        )

        assertEquals(3, state.dynamicBassBands.size)
        assertEquals(listOf(1, 2, 3), state.dynamicBassBands.map { it.type })
        assertEquals(listOf(1, 0, -2), state.dynamicBassBands.map { it.currentValue })
        assertEquals(state.dynamicBassBands.first(), state.dynamicBass)
    }

    @Test
    fun truncatedMultiBandDynamicBassIsIgnored() {
        val reducer = TlStateReducer()
        val state = reducer.reduce(TlHeadsetState(), TlPacket(0x812C, 23, hex("00 03 FB 05 01 01")))

        assertTrue(state.dynamicBassBands.isEmpty())
    }

    @Test
    fun reducerDecodesDynamicBassAndExtendedCapabilities() {
        val reducer = TlStateReducer()
        val capabilityPayload = ByteArray(7)
        capabilityPayload[0] = 0
        capabilityPayload[1] = 0x08 // touch controls, bit 3
        capabilityPayload[5] = 0x40 // Dynamic Bass level, bit 38
        capabilityPayload[6] = 0x48 // Spatial Audio type bit 43 and use-time bit 46
        var state = reducer.reduce(TlHeadsetState(), TlPacket(0x8100, 20, capabilityPayload))
        state = reducer.reduce(state, TlPacket(0x8124, 21, hex("00 FB 05 01")))

        assertTrue(state.capabilities?.touchControls == true)
        assertTrue(state.capabilities?.dynamicBassLevel == true)
        assertTrue(state.capabilities?.spatialAudioModes == true)
        assertTrue(state.capabilities?.useTime == true)
        assertEquals(-5, state.dynamicBass?.minValue)
        assertEquals(5, state.dynamicBass?.maxValue)
        assertEquals(1, state.dynamicBass?.currentValue)
        assertEquals(null, state.dynamicBass?.type)
    }

    @Test
    fun reducerDecodesFindPersonalizationAndCustomEqCapabilities() {
        val payload = ByteArray(6)
        payload[0] = 0
        payload[1] = 0x30 // Wear status bit 4 and find earbuds bit 5
        payload[2] = 0x02 // Ear fit test, bit 9
        payload[3] = 0x48 // Native hearing profile bit 19 and batch notifications bit 22
        payload[4] = 0x04 // Personalized ANC calibration, bit 26
        payload[5] = 0x04 // Custom EQ, bit 34

        val state = TlStateReducer().reduce(TlHeadsetState(), TlPacket(0x8100, 26, payload))

        assertTrue(state.capabilities?.wearStatus == true)
        assertTrue(state.capabilities?.findEarbuds == true)
        assertTrue(state.capabilities?.earFitTest == true)
        assertTrue(state.capabilities?.nativeHearingProfile == true)
        assertTrue(state.capabilities?.personalizedNoiseCalibration == true)
        assertTrue(state.capabilities?.customEqualizer == true)
        assertTrue(state.capabilities?.notificationBatchRegistration == true)
    }

    @Test
    fun reducerDecodesSeparateLeftAndRightEarFitResults() {
        val initial = TlHeadsetState(earFitTestActive = true)
        val state = TlStateReducer().reduce(
            initial,
            TlPacket(0x0204, 28, hex("04 01 01 02 00")),
        )

        assertFalse(state.earFitTestActive)
        assertEquals(EarFitResult.GOOD, state.leftEarFitResult)
        assertEquals(EarFitResult.NOT_IDEAL, state.rightEarFitResult)
        assertEquals(null, state.earFitTestIssue)
    }

    @Test
    fun reducerReportsEarFitNotWornWithoutRawValues() {
        val state = TlStateReducer().reduce(
            TlHeadsetState(earFitTestActive = true),
            TlPacket(0x0204, 29, hex("04 01 04 02 04")),
        )

        assertEquals(EarFitResult.NOT_WORN, state.leftEarFitResult)
        assertEquals(EarFitResult.NOT_WORN, state.rightEarFitResult)
        assertEquals(EarFitTestIssue.NOT_WORN, state.earFitTestIssue)
    }

    @Test
    fun earFitReducerAcceptsReorderedEntriesAndClearsPreviousIssue() {
        val initial = TlHeadsetState(
            earFitTestActive = true,
            earFitTestIssue = EarFitTestIssue.TIMED_OUT,
        )
        val state = TlStateReducer().reduce(
            initial,
            TlPacket(0x0204, 30, hex("04 02 01 01 00")),
        )

        assertFalse(state.earFitTestActive)
        assertEquals(EarFitResult.NOT_IDEAL, state.leftEarFitResult)
        assertEquals(EarFitResult.GOOD, state.rightEarFitResult)
        assertEquals(null, state.earFitTestIssue)
    }

    @Test
    fun earFitReducerKeepsLastDuplicateDeviceEntry() {
        val state = TlStateReducer().reduce(
            TlHeadsetState(
                earFitTestActive = true,
                rightEarFitResult = EarFitResult.NOT_IDEAL,
            ),
            TlPacket(0x0204, 31, hex("04 01 00 01 01")),
        )

        assertEquals(EarFitResult.GOOD, state.leftEarFitResult)
        assertEquals(EarFitResult.NOT_IDEAL, state.rightEarFitResult)
    }

    @Test
    fun earFitReducerUsesStableIssuePriority() {
        val state = TlStateReducer().reduce(
            TlHeadsetState(earFitTestActive = true),
            TlPacket(0x0204, 32, hex("04 01 02 02 04")),
        )

        assertEquals(EarFitResult.TEST_FAILED, state.leftEarFitResult)
        assertEquals(EarFitResult.NOT_WORN, state.rightEarFitResult)
        assertEquals(EarFitTestIssue.NOT_WORN, state.earFitTestIssue)
    }

    @Test
    fun malformedOrUnknownEarFitEntriesDoNotStopActiveTest() {
        val initial = TlHeadsetState(
            earFitTestActive = true,
            leftEarFitResult = EarFitResult.GOOD,
        )
        val reducer = TlStateReducer()

        repeat(5) { size ->
            val payload = byteArrayOf(4, 1, 1, 2, 1).copyOf(size)
            val state = reducer.reduce(initial, TlPacket(0x0204, size, payload))
            assertTrue("payload size $size", state.earFitTestActive)
            assertEquals(EarFitResult.GOOD, state.leftEarFitResult)
        }

        val unknownDevices = reducer.reduce(initial, TlPacket(0x0204, 33, hex("04 07 01 08 01")))
        assertTrue(unknownDevices.earFitTestActive)
        assertEquals(initial.leftEarFitResult, unknownDevices.leftEarFitResult)
        assertEquals(initial.rightEarFitResult, unknownDevices.rightEarFitResult)
    }

    @Test
    fun reducerDecodesCustomEqualizerProfiles() {
        val name = "Мой EQ".toByteArray()
        val payload = byteArrayOf(0, 1, 1, -6, 6, 2, name.size.toByte()) + name +
            hex("06 3E 00 00 FA 00 FF E8 03 02 A0 0F 03 40 1F FE 80 3E 01")

        val state = TlStateReducer().reduce(TlHeadsetState(), TlPacket(0x8122, 27, payload))

        assertTrue(state.customEqQueried)
        assertEquals(1, state.customEqProfiles.size)
        val profile = state.customEqProfiles.single()
        assertTrue(profile.selected)
        assertEquals("Мой EQ", profile.name)
        assertEquals(listOf(62, 250, 1_000, 4_000, 8_000, 16_000), profile.frequencies)
        assertEquals(listOf(0, -1, 2, 3, -2, 1), profile.gains)
    }

    @Test
    fun customEqualizerEncoderMatchesOriginalLittleEndianFormat() {
        val profile = CustomEqProfile(
            selected = true,
            minValue = -6,
            maxValue = 6,
            eqId = 2,
            name = "EQ",
            frequencies = listOf(62, 16_000),
            gains = listOf(-1, 3),
        )

        val encoded = CustomEqCodec.encode(CustomEqAction.MODIFY, profile)

        assertEquals(
            hex("02 FA 06 02 02 45 51 02 3E 00 FF 80 3E 03").toList(),
            encoded.toList(),
        )
    }

    @Test
    fun reducerDecodesPersonalizedNoiseProfileAndResult() {
        val reducer = TlStateReducer()
        var state = reducer.reduce(TlHeadsetState(), TlPacket(0x811A, 28, hex("00 01")))
        state = reducer.reduce(
            state.copy(personalizedNoiseCalibrating = true),
            TlPacket(0x0204, 29, hex("0B 00")),
        )

        assertTrue(state.personalizedNoiseProfileExists == true)
        assertFalse(state.personalizedNoiseCalibrating)
        assertEquals(0, state.personalizedNoiseCalibrationResult)
    }

    @Test
    fun reducerDecodesUseTimeForBothEarbudsAndCase() {
        val state = TlStateReducer().reduce(
            TlHeadsetState(),
            TlPacket(0x8128, 30, hex("00 03 01 7B 00 00 00 02 C8 01 00 00 03 05 00 00 00")),
        )

        assertEquals(123, state.leftUseTimeMinutes)
        assertEquals(456, state.rightUseTimeMinutes)
        assertEquals(5, state.caseUseTimeMinutes)
    }

    @Test
    fun reducerDecodesTheColourTheHeadsetReports() {
        val reducer = TlStateReducer()
        val reported = reducer.reduce(TlHeadsetState(), TlPacket(0x810B, 40, hex("00 03")))
        assertEquals(3, reported.colorId)

        // A failed status, a short answer and "unknown colour" (0) keep what was known.
        assertEquals(3, reducer.reduce(reported, TlPacket(0x810B, 41, hex("01 05"))).colorId)
        assertEquals(3, reducer.reduce(reported, TlPacket(0x810B, 42, hex("00"))).colorId)
        assertEquals(3, reducer.reduce(reported, TlPacket(0x810B, 43, hex("00 00"))).colorId)
        assertEquals(null, reducer.reduce(TlHeadsetState(), TlPacket(0x810B, 44, hex("00 00"))).colorId)
    }

    @Test
    fun reducerDecodesNativeHardwareDiagnosticResult() {
        val reducer = TlStateReducer()
        val passed = reducer.reduce(TlHeadsetState(), TlPacket(0x812A, 31, hex("00 02 01 00 00 00")))
        val failed = reducer.reduce(passed, TlPacket(0x812A, 32, hex("00 08 0F 00 00 00")))

        assertTrue(passed.lastHardwareDiagnostic?.passed == true)
        assertEquals(8, failed.lastHardwareDiagnostic?.featureId)
        assertFalse(failed.lastHardwareDiagnostic?.passed ?: true)
    }

    @Test
    fun invalidDynamicBassRangeDoesNotReplaceState() {
        val original = TlHeadsetState(dynamicBass = DynamicBassState(-5, 5, 1))
        val state = TlStateReducer().reduce(original, TlPacket(0x8124, 22, hex("00 FB 05 06")))

        assertEquals(original.dynamicBass, state.dynamicBass)
    }

    @Test
    fun reducerDecodesDualConnectionDeviceList() {
        val payload = byteArrayOf(0, 2) +
            hex("F6 E5 D4 C3 B2 A1 08 02 01 05") + "Phone".toByteArray() +
            hex("66 55 44 33 22 11 09 00 00 06") + "Laptop".toByteArray()

        val state = TlStateReducer().reduce(TlHeadsetState(), TlPacket(0x8112, 23, payload))

        assertTrue(state.multiConnectQueried)
        assertEquals(2, state.multiConnectDevices.size)
        assertEquals("A1:B2:C3:D4:E5:F6", state.multiConnectDevices[0].address)
        assertEquals("Phone", state.multiConnectDevices[0].name)
        assertTrue(state.multiConnectDevices[0].connected)
        assertTrue(state.multiConnectDevices[0].isThisPhone)
        assertEquals("11:22:33:44:55:66", state.multiConnectDevices[1].address)
        assertEquals("Laptop", state.multiConnectDevices[1].name)
        assertFalse(state.multiConnectDevices[1].connected)
    }

    @Test
    fun reducerAcceptsEmptyDualConnectionList() {
        val state = TlStateReducer().reduce(TlHeadsetState(), TlPacket(0x8112, 24, hex("00 00")))

        assertTrue(state.multiConnectQueried)
        assertTrue(state.multiConnectDevices.isEmpty())
    }

    @Test
    fun reducerAppliesLiveDualConnectionNotification() {
        val payload = byteArrayOf(6, 1) +
            hex("06 05 04 03 02 01 09 02 00 06") + "Tablet".toByteArray()

        val state = TlStateReducer().reduce(TlHeadsetState(), TlPacket(0x0204, 24, payload))

        assertTrue(state.multiConnectQueried)
        assertEquals(1, state.multiConnectDevices.size)
        assertEquals("01:02:03:04:05:06", state.multiConnectDevices.single().address)
        assertEquals("Tablet", state.multiConnectDevices.single().name)
        assertTrue(state.multiConnectDevices.single().connected)
    }

    @Test
    fun reducerDecodesCapturedAir5ProDualConnectionResponse() {
        val payload = hex(
            "00 04 32 1B D9 9C 92 78 13 02 00 10 57 49 4E 2D 33 42 33 48 33 46 38 36 49 49 4C 00 " +
                "6C F1 7F 96 02 FC 16 02 01 13 4E 34 52 4D 4F 52 20 4D 69 20 31 31 20 55 6C 74 72 61 00 " +
                "71 9E 17 9B C1 20 07 00 00 04 4E 34 52 00 " +
                "77 30 88 BF BD 04 2A 00 00 27 41 37 31 20 D0 BF D0 BE D0 BB D1 8C D0 B7 D0 BE D0 B2 D0 B0 D1 82 D0 B5 D0 BB D1 8F 20 4E 75 72 64 61 75 6C 65 74 00",
        )

        val state = TlStateReducer().reduce(TlHeadsetState(), TlPacket(0x8112, 25, payload))

        assertEquals(4, state.multiConnectDevices.size)
        assertEquals("WIN-3B3H3F86IIL", state.multiConnectDevices[0].name)
        assertTrue(state.multiConnectDevices[0].connected)
        assertEquals("N4RMOR Mi 11 Ultra", state.multiConnectDevices[1].name)
        assertTrue(state.multiConnectDevices[1].isThisPhone)
        assertEquals("N4R", state.multiConnectDevices[2].name)
        assertEquals("A71 пользователя Nurdaulet", state.multiConnectDevices[3].name)
    }

    @Test
    fun parserKeepsCapturedCapabilityBytesBeyondDeclaredTlLengthLikeOriginalSdk() {
        val parsed = RawPacketParser().recognize(hex("00 81 01 05 00 00 BF 2F 5A 64 45 00"))
            as RecognizedPacket.RealmeTl

        assertEquals(0x8100, parsed.command)
        assertEquals(5, parsed.payloadLength)
        assertEquals(listOf(0, 0xBF, 0x2F, 0x5A, 0x64, 0x45, 0), parsed.payload.map { it.toInt() and 0xFF })
        assertTrue(parsed.detail?.contains("extra payload bytes=2") == true)

        val state = TlStateReducer().reduce(
            TlHeadsetState(),
            TlPacket(parsed.command, parsed.transferId, parsed.payload),
        )
        assertTrue(state.capabilities?.customEqualizer == true)
        assertTrue(state.capabilities?.dynamicBassLevel == true)
    }

    @Test
    fun tlFirmwareResponseIsNotMisclassifiedAsRace() {
        val firmware = "1,2,1.1.0.68".toByteArray()
        val bytes = byteArrayOf(0x05, 0x81.toByte(), 2, (firmware.size + 2).toByte(), 0, 0, 1) + firmware

        val parsed = RawPacketParser().recognize(bytes) as RecognizedPacket.RealmeTl

        assertEquals(0x8105, parsed.command)
        assertEquals(2, parsed.transferId)
    }

    @Test
    fun reducerDecodesTouchControlAssignments() {
        val payload = hex("00 03 01 01 02 01 02 01 03 06 01 01 04 08")
        val state = TlStateReducer().reduce(TlHeadsetState(), TlPacket(0x8108, 7, payload))

        assertEquals(3, state.touchAssignments.size)
        assertEquals("Левый", state.touchAssignments[0].sideLabel)
        assertEquals("Двойное касание", state.touchAssignments[0].gestureLabel)
        assertEquals("Воспроизведение / пауза", state.touchAssignments[0].functionLabel)
        assertEquals("Следующий трек", state.touchAssignments[1].functionLabel)
        assertEquals("Переключение режимов шумоподавления", state.touchAssignments[2].functionLabel)
        assertEquals(
            listOf(1, 1, 2, 6),
            state.touchAssignments[0].encodeWith(TouchFunction.NEXT_TRACK).map { it.toInt() and 0xFF },
        )
    }

    @Test
    fun reducerDecodesFeatureSwitchQueryResponse() {
        val payload = hex("00 05 04 01 06 00 0B 01 18 00 00 00")
        val state = TlStateReducer().reduce(TlHeadsetState(), TlPacket(0x810D, 8, payload))

        assertTrue(state.featureSwitches[FeatureSwitch.WEAR_DETECTION.id] == true)
        assertTrue(state.featureSwitches[FeatureSwitch.GAME_MODE.id] == false)
        assertTrue(state.featureSwitches[FeatureSwitch.PERSONALIZED_HEARING.id] == true)
        assertTrue(state.featureSwitches[FeatureSwitch.HI_RES_AUDIO.id] == false)
        assertFalse(state.featureSwitches.containsKey(0))
    }

    @Test
    fun featureSyncMergesOneEntryWithoutDroppingQueryState() {
        val reducer = TlStateReducer()
        val initial = TlHeadsetState(featureSwitches = mapOf(4 to true, 6 to false, 17 to true))
        val state = reducer.reduce(initial, TlPacket(0x0503, 9, hex("01 06 01")))

        assertEquals(mapOf(4 to true, 6 to true, 17 to true), state.featureSwitches)
        assertFalse(FeatureSwitch.AI_MIC_STATE.writable)
        assertEquals(16, FeatureSwitch.queryOrder.size)
    }

    @Test
    fun reducerDecodesNoiseStrengthAndGestureCycleResponses() {
        val reducer = TlStateReducer()
        var state = reducer.reduce(
            TlHeadsetState(),
            TlPacket(0x810C, 10, hex("00 01 01 20")),
        )

        assertEquals(AncMode.NOISE_CANCELLATION, state.ancMode)
        assertEquals(AncStrength.SMART, state.ancStrength)

        state = reducer.reduce(state, TlPacket(0x810C, 11, hex("00 02 01 0B")))
        assertEquals(1, state.ancCycleType)
        assertEquals(AncCycle.ALL, state.ancCycle)
    }

    @Test
    fun everyAncStrengthIsRecognizedAsNoiseCancellation() {
        AncStrength.entries.forEach { strength ->
            assertEquals(AncMode.NOISE_CANCELLATION, AncMode.fromRaw(strength.rawValue))
        }
        assertEquals(AncCycle.NOISE_CANCELLATION_TRANSPARENCY, AncCycle.fromRaw(10))
    }

    @Test
    fun unavailableNoiseQueryDoesNotOverwriteNewerNotification() {
        val reducer = TlStateReducer()
        val notified = reducer.reduce(
            TlHeadsetState(),
            TlPacket(0x0204, 12, hex("03 01 01 08")),
        )
        val queried = reducer.reduce(notified, TlPacket(0x810C, 13, hex("00 01 01 00")))

        assertEquals(AncStrength.MAX, queried.ancStrength)
        assertEquals(AncMode.NOISE_CANCELLATION, queried.ancMode)
    }

    @Test
    fun reducerCommandMatrixHandlesTruncatedPayloadsWithoutThrowing() {
        val commands = listOf(
            0x0204,
            0x0503,
            0x0504,
            0x8100,
            0x8105,
            0x8106,
            0x8108,
            0x8109,
            0x810C,
            0x810D,
            0x810F,
            0x8112,
            0x811A,
            0x8122,
            0x8124,
            0x8128,
            0x812A,
        )
        val reducer = TlStateReducer()

        commands.forEach { command ->
            repeat(13) { size ->
                val payload = ByteArray(size) { index -> (index * 17 + size).toByte() }
                val state = reducer.reduce(TlHeadsetState(), TlPacket(command, size, payload))
                assertTrue("command 0x${command.toString(16)}, payload size $size", state.protocolDetected)
            }
        }
    }

    @Test
    fun unknownCommandOnlyMarksProtocolAsDetected() {
        val initial = TlHeadsetState(
            leftBattery = BatteryState(level = 73, charging = false),
            eqPresetRawValue = EqPreset.BASS_BOOST.rawValue,
        )

        val state = TlStateReducer().reduce(initial, TlPacket(0x8EEE, 1, byteArrayOf(1, 2, 3)))

        assertEquals(initial.copy(protocolDetected = true), state)
    }

    private fun hex(value: String): ByteArray = value.split(' ').map { it.toInt(16).toByte() }.toByteArray()
}
