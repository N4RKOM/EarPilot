package com.n4r.earpilot.ui

import com.n4r.earpilot.protocol.BatteryState
import com.n4r.earpilot.protocol.CustomEqProfile
import com.n4r.earpilot.protocol.EarFitResult
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.protocol.TlCapabilities
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.WearState
import com.n4r.earpilot.transport.BondedDeviceInfo
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadsetUiPresentationTest {
    @Test
    fun `overview restores cached case battery when live zero means unavailable`() {
        val cached = BatteryState(level = 28, charging = false)

        assertEquals(cached, displayCaseBattery(BatteryState(0, false), cached))
        assertEquals(BatteryState(42, false), displayCaseBattery(BatteryState(42, false), cached))
    }

    @Test
    fun `overview selects protocol-specific content before TL state`() {
        val detected = TlHeadsetState(protocolDetected = true)

        assertEquals(
            HeadsetOverviewContent.WM,
            headsetOverviewPresentation(true, ProtocolFamily.WM_SIMPLE_SPP, detected).content,
        )
        assertEquals(
            HeadsetOverviewContent.AIROHA,
            headsetOverviewPresentation(true, ProtocolFamily.LD_AIROHA_RACE, detected).content,
        )
        assertEquals(
            HeadsetOverviewContent.TL,
            headsetOverviewPresentation(true, ProtocolFamily.TL_OPPO_V1, detected).content,
        )
    }

    @Test
    fun `overview stays inactive until connection and protocol are ready`() {
        val detected = TlHeadsetState(protocolDetected = true)

        assertEquals(
            HeadsetOverviewContent.INACTIVE,
            headsetOverviewPresentation(false, ProtocolFamily.TL_OPPO_V1, detected).content,
        )
        assertEquals(
            HeadsetOverviewContent.INACTIVE,
            headsetOverviewPresentation(true, ProtocolFamily.TL_OPPO_V1, TlHeadsetState()).content,
        )
    }

    @Test
    fun `overview shows the loading card while restoring a known headset`() {
        val cached = TlHeadsetState(capabilities = TlCapabilities(setOf(1, 8)))

        assertEquals(
            HeadsetOverviewContent.LOADING,
            headsetOverviewPresentation(false, ProtocolFamily.TL_OPPO_V1, cached, restoring = true).content,
        )
        // Connected, protocol not confirmed yet: still loading rather than the setup card.
        assertEquals(
            HeadsetOverviewContent.LOADING,
            headsetOverviewPresentation(true, ProtocolFamily.TL_OPPO_V1, cached, restoring = true).content,
        )
    }

    @Test
    fun `overview shows the settings only once they are loaded`() {
        val detected = TlHeadsetState(protocolDetected = true)

        assertEquals(
            HeadsetOverviewContent.LOADING,
            headsetOverviewPresentation(true, ProtocolFamily.TL_OPPO_V1, detected, settingsLoaded = false).content,
        )
        assertEquals(
            HeadsetOverviewContent.TL,
            headsetOverviewPresentation(true, ProtocolFamily.TL_OPPO_V1, detected, settingsLoaded = true).content,
        )
    }

    @Test
    fun `overview shows the connection card when not restoring or never set up`() {
        val cached = TlHeadsetState(capabilities = TlCapabilities(setOf(1, 8)))

        assertEquals(
            HeadsetOverviewContent.INACTIVE,
            headsetOverviewPresentation(false, ProtocolFamily.TL_OPPO_V1, cached, restoring = false).content,
        )
        assertEquals(
            HeadsetOverviewContent.INACTIVE,
            headsetOverviewPresentation(false, ProtocolFamily.UNKNOWN, cached, restoring = true).content,
        )
    }

    @Test
    fun `overview capabilities expose battery noise and sound sections`() {
        val presentation = headsetOverviewPresentation(
            ready = true,
            family = ProtocolFamily.TL_OPPO_V1,
            state = TlHeadsetState(
                protocolDetected = true,
                capabilities = TlCapabilities(setOf(1, 8, 10, 34)),
            ),
        )

        assertTrue(presentation.showBattery)
        assertTrue(presentation.showAncCycle)
        assertTrue(presentation.showEqualizer)
        assertTrue(presentation.showCustomEqualizer)
        assertTrue(presentation.showSoundSelections)
        assertTrue(presentation.showSoundSettings)
    }

    @Test
    fun `multi-band capability exposes dynamic bass before switch data arrives`() {
        val state = TlHeadsetState(protocolDetected = true, capabilities = TlCapabilities(setOf(54)))

        assertTrue(headsetOverviewPresentation(true, ProtocolFamily.TL_OPPO_V1, state).showDynamicBass)
    }

    @Test
    fun `overview falls back to observed values when capabilities are incomplete`() {
        val presentation = headsetOverviewPresentation(
            ready = true,
            family = ProtocolFamily.TL_OPPO_V1,
            state = TlHeadsetState(
                protocolDetected = true,
                leftBattery = BatteryState(level = 80, charging = false),
                ancCycleRawValue = 11,
                eqPresetRawValue = 1,
                featureSwitches = mapOf(
                    FeatureSwitch.DYNAMIC_BASS.id to true,
                    FeatureSwitch.SPATIAL_AUDIO.id to false,
                    FeatureSwitch.HI_RES_AUDIO.id to true,
                    FeatureSwitch.PERSONALIZED_HEARING.id to false,
                ),
            ),
        )

        assertTrue(presentation.showBattery)
        assertTrue(presentation.showAncCycle)
        assertTrue(presentation.showEqualizer)
        assertTrue(presentation.showDynamicBass)
        assertTrue(presentation.showSpatialAudio)
        assertTrue(presentation.showHiResAudio)
        assertTrue(presentation.showPersonalHearing)
    }

    @Test
    fun `detail presentation keeps overview-only switches out of features card`() {
        val presentation = headsetPagePresentation(
            TlHeadsetState(
                featureSwitches = mapOf(
                    FeatureSwitch.DUAL_CONNECTION.id to true,
                    FeatureSwitch.DYNAMIC_BASS.id to true,
                    FeatureSwitch.GAME_MODE.id to false,
                ),
            ),
        )

        assertTrue(presentation.showDualConnection)
        assertEquals(listOf(FeatureSwitch.GAME_MODE), presentation.visibleFeatures.map { it.first })
        assertFalse(presentation.visibleFeatures.any { it.first == FeatureSwitch.DYNAMIC_BASS })
    }

    @Test
    fun `find earbuds policy and stop labels cover every state`() {
        assertEquals(
            SeparateFindAvailability.DISCONNECTED,
            separateFindAvailability(
                ready = false,
                audioRouteAvailable = true,
                wearDetectionKnown = true,
            ),
        )
        assertEquals(
            SeparateFindAvailability.AUDIO_ROUTE_MISSING,
            separateFindAvailability(
                ready = true,
                audioRouteAvailable = false,
                wearDetectionKnown = true,
            ),
        )
        assertEquals(
            SeparateFindAvailability.WEAR_DETECTION_UNKNOWN,
            separateFindAvailability(
                ready = true,
                audioRouteAvailable = true,
                wearDetectionKnown = false,
            ),
        )
        assertEquals(
            SeparateFindAvailability.AVAILABLE,
            separateFindAvailability(
                ready = true,
                audioRouteAvailable = true,
                wearDetectionKnown = true,
            ),
        )
        assertEquals(
            HardwareFindAvailability.DISCONNECTED,
            hardwareFindAvailability(ready = false, supported = true, wearingDetected = false),
        )
        assertEquals(
            HardwareFindAvailability.UNSUPPORTED,
            hardwareFindAvailability(ready = true, supported = false, wearingDetected = false),
        )
        assertEquals(
            HardwareFindAvailability.IN_EAR,
            hardwareFindAvailability(ready = true, supported = true, wearingDetected = true),
        )
        assertEquals(
            HardwareFindAvailability.AVAILABLE,
            hardwareFindAvailability(ready = true, supported = true, wearingDetected = false),
        )
        assertTrue(shouldStopHardwareFind(active = true, wearingDetected = true))
        assertFalse(shouldStopHardwareFind(active = true, wearingDetected = false))
        assertFalse(shouldStopHardwareFind(active = false, wearingDetected = true))
    }

    @Test
    fun `ear fit presentation separates progress success warning and errors`() {
        assertEquals(
            EarFitResultPresentation(
                tone = EarFitResultTone.NEUTRAL,
                icon = EarFitStatusIcon.PROGRESS,
            ),
            earFitResultPresentation(EarFitResult.GOOD, testing = true),
        )
        assertEquals(EarFitResultTone.SUCCESS, earFitResultPresentation(EarFitResult.GOOD, false).tone)
        assertEquals(EarFitStatusIcon.SUCCESS, earFitResultPresentation(EarFitResult.GOOD, false).icon)
        assertEquals(EarFitResultTone.WARNING, earFitResultPresentation(EarFitResult.NOT_IDEAL, false).tone)
        assertEquals(EarFitResultTone.ERROR, earFitResultPresentation(EarFitResult.TEST_FAILED, false).tone)
        assertEquals(EarFitStatusIcon.NONE, earFitResultPresentation(null, false).icon)
    }

    @Test
    fun `native diagnostic result keeps measurements distinct from pass fail status`() {
        assertEquals(
            NativeDiagnosticResultPresentation(measuredValue = 42, passed = false, reportedCode = 42),
            nativeDiagnosticResultPresentation(featureId = 13, value = 42, passed = false),
        )
        assertEquals(
            NativeDiagnosticResultPresentation(measuredValue = null, passed = true),
            nativeDiagnosticResultPresentation(featureId = 1, value = 0, passed = true),
        )
        assertEquals(
            NativeDiagnosticResultPresentation(measuredValue = null, passed = false, reportedCode = 15),
            nativeDiagnosticResultPresentation(featureId = 1, value = 15, passed = false),
        )
    }

    @Test
    fun `hearing UI policy only enables valid start and complete result`() {
        assertTrue(nativeHearingStartEnabled(busy = false, connected = true, supported = true))
        assertFalse(nativeHearingStartEnabled(busy = true, connected = true, supported = true))
        assertFalse(nativeHearingStartEnabled(busy = false, connected = false, supported = true))
        assertFalse(nativeHearingStartEnabled(busy = false, connected = true, supported = false))
        assertTrue(showHearingResult(active = false, thresholdCount = 12))
        assertFalse(showHearingResult(active = true, thresholdCount = 12))
    }

    @Test
    fun `custom equalizer policy gates creation and fills the first free profile number`() {
        assertTrue(customEqCreateEnabled(busy = false, queried = true, profileCount = 2))
        assertFalse(customEqCreateEnabled(busy = true, queried = true, profileCount = 2))
        assertFalse(customEqCreateEnabled(busy = false, queried = false, profileCount = 2))
        assertFalse(customEqCreateEnabled(busy = false, queried = true, profileCount = 3))

        assertEquals(1, customEqNextProfileIndex(emptyList()))
        val profileOne = newCustomEqProfile("Custom 1")
        val profileThree = profileOne.copy(name = "Custom 3")
        assertEquals(2, customEqNextProfileIndex(listOf(profileOne, profileThree)))

        val profileTwo = newCustomEqProfile("Custom 2")
        assertEquals("Custom 2", profileTwo.name)
        assertTrue(profileTwo.selected)
        assertEquals(CustomEqProfile.DEFAULT_FREQUENCIES, profileTwo.frequencies)
        assertTrue(profileTwo.gains.all { it == 0 })
    }

    @Test
    fun `ear fit page policy separates availability wear guard and repeat action`() {
        val worn = WearState(inBox = false, inEar = true, needsSafeVolumeReminder = false)
        val notWorn = worn.copy(inEar = false)

        assertEquals(
            EarFitPageAvailability.DISCONNECTED,
            earFitPagePresentation(false, true, worn, worn, null, null).availability,
        )
        assertEquals(
            EarFitPageAvailability.UNSUPPORTED,
            earFitPagePresentation(true, false, worn, worn, null, null).availability,
        )

        val blocked = earFitPagePresentation(
            ready = true,
            supported = true,
            leftWear = notWorn,
            rightWear = worn,
            leftResult = EarFitResult.GOOD,
            rightResult = null,
        )
        assertEquals(EarFitPageAvailability.AVAILABLE, blocked.availability)
        assertTrue(blocked.explicitlyNotWorn)
        assertTrue(blocked.retry)

        val unknownWear = earFitPagePresentation(true, true, null, null, null, null)
        assertFalse(unknownWear.explicitlyNotWorn)
        assertFalse(unknownWear.retry)
    }

    @Test
    fun `devices presentation keeps selection reconnect and status rules explicit`() {
        val device = BondedDeviceInfo(
            name = "realme Buds Air 5 Pro",
            address = "AA:BB:CC:DD:EE:FF",
            bondState = 0,
            type = 0,
        )
        val disconnected = devicesPagePresentation(
            devices = listOf(device),
            rememberedAddress = "aa:bb:cc:dd:ee:ff",
            state = TransportState.Disconnected,
        )
        assertEquals(device, disconnected.rememberedDevice)
        assertEquals(RememberedDeviceAction.RECONNECT, disconnected.rememberedDeviceAction)
        assertTrue(disconnected.reconnectEnabled)
        assertTrue(disconnected.pairedSelectionEnabled)
        assertEquals(DevicesConnectionStatus.NONE, disconnected.connectionStatus)

        val reconnecting = devicesPagePresentation(
            devices = listOf(device),
            rememberedAddress = device.address,
            state = TransportState.Reconnecting(device.address, attempt = 2, delaySeconds = 5),
        )
        assertEquals(RememberedDeviceAction.RECONNECT, reconnecting.rememberedDeviceAction)
        assertTrue(reconnecting.reconnectEnabled)
        assertFalse(reconnecting.pairedSelectionEnabled)
        assertEquals(DevicesConnectionStatus.RECONNECTING, reconnecting.connectionStatus)

        val bluetoothOff = devicesPagePresentation(
            devices = listOf(device),
            rememberedAddress = device.address,
            state = TransportState.BluetoothOff(device.address),
        )
        assertEquals(RememberedDeviceAction.NONE, bluetoothOff.rememberedDeviceAction)
        assertFalse(bluetoothOff.reconnectEnabled)
        assertFalse(bluetoothOff.pairedSelectionEnabled)
        assertEquals(DevicesConnectionStatus.BLUETOOTH_OFF, bluetoothOff.connectionStatus)

        val ready = devicesPagePresentation(
            devices = listOf(device),
            rememberedAddress = device.address,
            state = TransportState.Ready(device.address),
        )
        assertEquals(RememberedDeviceAction.OPEN_CONTROLS, ready.rememberedDeviceAction)
        assertFalse(ready.reconnectEnabled)
        assertTrue(ready.pairedSelectionEnabled)
        assertEquals(
            PairedDeviceSelectionAction.OPEN_CONTROLS,
            pairedDeviceSelectionAction(TransportState.Ready(device.address), device.address.lowercase()),
        )
        assertEquals(
            PairedDeviceSelectionAction.CONNECT,
            pairedDeviceSelectionAction(TransportState.Ready(device.address), "11:22:33:44:55:66"),
        )
    }
}
