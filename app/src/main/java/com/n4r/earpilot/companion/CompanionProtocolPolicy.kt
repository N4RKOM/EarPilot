package com.n4r.earpilot.companion

import com.n4r.earpilot.protocol.AirohaHeadsetState
import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.AncCycle
import com.n4r.earpilot.protocol.BatteryState
import com.n4r.earpilot.protocol.EarbudPlacement
import com.n4r.earpilot.protocol.TlHeadsetState
import com.n4r.earpilot.protocol.WmHeadsetState
import com.n4r.earpilot.protocol.WmNoiseMode
import com.n4r.earpilot.transport.ProtocolFamily
import com.n4r.earpilot.transport.TransportMode

internal data class CompanionProtocolSnapshot(
    val left: CompanionBattery? = null,
    val right: CompanionBattery? = null,
    val case: CompanionBattery? = null,
    val ancMode: AncMode? = null,
    val ancCycle: AncCycle? = null,
    val leftPlacement: EarbudPlacement? = null,
    val rightPlacement: EarbudPlacement? = null,
    val caseLidClosed: Boolean? = null,
    val caseLidClosedWhenDisconnected: Boolean? = null,
)

internal fun companionProtocolSnapshot(
    family: ProtocolFamily,
    tl: TlHeadsetState,
    wm: WmHeadsetState,
    airoha: AirohaHeadsetState,
): CompanionProtocolSnapshot = when (family) {
    ProtocolFamily.WM_SIMPLE_SPP -> CompanionProtocolSnapshot(
        left = wm.leftBattery?.let { CompanionBattery(it, wm.leftCharging) },
        right = wm.rightBattery?.let { CompanionBattery(it, wm.rightCharging) },
        case = wm.caseBattery?.let { CompanionBattery(it, wm.caseCharging) },
        ancMode = wm.noiseMode.toAncMode(),
        ancCycle = wmAncCycle(wm.ancCycleMask),
    )
    ProtocolFamily.LD_AIROHA_RACE -> {
        val left = if (airoha.agentIsRight == true) airoha.partnerBattery else airoha.agentBattery
        val right = if (airoha.agentIsRight == true) airoha.agentBattery else airoha.partnerBattery
        CompanionProtocolSnapshot(
            left = left?.let { CompanionBattery(it, false) },
            right = right?.let { CompanionBattery(it, false) },
        )
    }
    else -> CompanionProtocolSnapshot(
        left = tl.leftBatteryShown.toCompanionBattery(),
        right = tl.rightBatteryShown.toCompanionBattery(),
        case = tl.caseBattery.toCompanionBattery(),
        ancMode = tl.ancMode,
        ancCycle = tl.ancCycle,
        leftPlacement = tl.leftWear?.placement,
        rightPlacement = tl.rightWear?.placement,
        caseLidClosed = tl.caseCoverClosed,
        caseLidClosedWhenDisconnected = tl.caseLidClosedWhenDisconnected,
    )
}

internal fun wmAncCycle(mask: Int?): AncCycle? = when (mask?.and(0x07)) {
    0x07 -> AncCycle.ALL
    0x06 -> AncCycle.NOISE_CANCELLATION_TRANSPARENCY
    0x05 -> AncCycle.NOISE_CANCELLATION_OFF
    0x03 -> AncCycle.TRANSPARENCY_OFF
    else -> null
}

internal enum class BatteryRefreshAction {
    NONE,
    REQUEST_TL_BATTERY,
    REQUEST_WM_SETTINGS,
    REQUEST_AIROHA_OVERVIEW,
}

internal fun batteryRefreshAction(
    family: ProtocolFamily,
    tlDetected: Boolean,
    wmAuthenticated: Boolean,
    mode: TransportMode,
): BatteryRefreshAction = when (family) {
    ProtocolFamily.TL_OPPO_V1 -> if (tlDetected) {
        BatteryRefreshAction.REQUEST_TL_BATTERY
    } else {
        BatteryRefreshAction.NONE
    }
    ProtocolFamily.WM_SIMPLE_SPP -> if (wmAuthenticated) {
        BatteryRefreshAction.REQUEST_WM_SETTINGS
    } else {
        BatteryRefreshAction.NONE
    }
    ProtocolFamily.LD_AIROHA_RACE -> if (mode == TransportMode.AIROHA_SPP) {
        BatteryRefreshAction.REQUEST_AIROHA_OVERVIEW
    } else {
        BatteryRefreshAction.NONE
    }
    else -> BatteryRefreshAction.NONE
}

internal enum class AncCommandTarget {
    TL,
    WM,
    UNSUPPORTED,
}

internal fun ancCommandTarget(family: ProtocolFamily): AncCommandTarget = when (family) {
    ProtocolFamily.TL_OPPO_V1 -> AncCommandTarget.TL
    ProtocolFamily.WM_SIMPLE_SPP -> AncCommandTarget.WM
    else -> AncCommandTarget.UNSUPPORTED
}

internal fun AncMode.toWmNoiseMode(): WmNoiseMode = when (this) {
    AncMode.NOISE_CANCELLATION -> WmNoiseMode.NOISE_CANCELLATION
    AncMode.OFF -> WmNoiseMode.OFF
    AncMode.TRANSPARENCY -> WmNoiseMode.TRANSPARENCY
}

private fun WmNoiseMode?.toAncMode(): AncMode? = when (this) {
    WmNoiseMode.NOISE_CANCELLATION -> AncMode.NOISE_CANCELLATION
    WmNoiseMode.OFF -> AncMode.OFF
    WmNoiseMode.TRANSPARENCY -> AncMode.TRANSPARENCY
    else -> null
}

private fun BatteryState?.toCompanionBattery(): CompanionBattery? =
    this?.let { CompanionBattery(level, charging) }
