package com.n4r.earpilot.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.n4r.earpilot.R
import com.n4r.earpilot.viewmodel.MainViewModel

/**
 * Onboarding step that chooses the headset from the paired devices and the Fast Pair scan. Picking one
 * connects it and remembers it, which moves onboarding on by itself.
 */
@Composable
internal fun OnboardingHeadsetStep(
    vm: MainViewModel,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onRequestFastPairPermissions: () -> Unit,
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val devices by vm.devices.collectAsStateWithLifecycle()
    val fastPairDevices by vm.fastPairDevices.collectAsStateWithLifecycle()
    val fastPairScanning by vm.fastPairScanning.collectAsStateWithLifecycle()
    val fastPairScanFailure by vm.fastPairScanFailure.collectAsStateWithLifecycle()
    val rememberedAddress by vm.rememberedDeviceAddress.collectAsStateWithLifecycle()

    fun openPicker() {
        if (vm.repository.hasFastPairPermissions()) {
            vm.refreshDevices()
            vm.startFastPairScan()
            showPicker = true
        } else {
            onRequestFastPairPermissions()
        }
    }

    OnboardingPage(
        step = STEP_HEADSET,
        onBack = onBack,
        icon = Symbols.Headphones,
        title = stringResource(R.string.onboarding_headset_title),
        subtitle = stringResource(R.string.devices_first_setup_detail),
        buttonText = stringResource(R.string.devices_first_setup_action),
        buttonTag = "onboarding_choose_headset",
        onButton = ::openPicker,
        secondaryText = stringResource(R.string.onboarding_headset_later),
        secondaryTag = "onboarding_headset_later",
        onSecondary = onSkip,
    )
    PairedDevicesSheet(
        visible = showPicker,
        devices = devices,
        fastPairDevices = fastPairDevices,
        fastPairScanning = fastPairScanning,
        fastPairScanFailure = fastPairScanFailure,
        rememberedAddress = rememberedAddress,
        selectionEnabled = true,
        onDismiss = {
            vm.stopFastPairScan()
            showPicker = false
        },
        onConnect = { address ->
            vm.stopFastPairScan()
            showPicker = false
            vm.connect(address)
        },
    )
    DisposableEffect(vm) {
        onDispose(vm::stopFastPairScan)
    }
}
