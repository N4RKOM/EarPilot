package com.n4r.earpilot.companion

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.n4r.earpilot.protocol.FeatureSwitch
import com.n4r.earpilot.repository.DiagnosticRepository
import com.n4r.earpilot.scenario.ScenarioAction
import com.n4r.earpilot.transport.ProtocolFamily
import kotlin.math.roundToInt

/** Why a scenario action did nothing; the headset protocol decides what it supports. */
internal class ScenarioActionUnsupported(action: ScenarioAction) :
    IllegalStateException("Scenario action $action is not supported by this headset")

/** Do Not Disturb can be changed only after the user allowed it in system settings. */
internal class ScenarioDndNotAllowed :
    IllegalStateException("Do Not Disturb access is not granted to the app")

internal fun hasDndAccess(context: Context): Boolean =
    context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

/** Sends one action; the caller holds the command lock and a ready connection. */
internal suspend fun applyScenarioAction(
    context: Context,
    repository: DiagnosticRepository,
    action: ScenarioAction,
) {
    val family = repository.protocolFamily.value
    when (action) {
        is ScenarioAction.SetAnc -> when (ancCommandTarget(family)) {
            AncCommandTarget.TL -> repository.setTlAncMode(action.mode).getOrThrow()
            AncCommandTarget.WM -> repository.setWmNoiseMode(action.mode.toWmNoiseMode()).getOrThrow()
            AncCommandTarget.UNSUPPORTED -> throw ScenarioActionUnsupported(action)
        }
        is ScenarioAction.SetGameMode -> when (family) {
            ProtocolFamily.TL_OPPO_V1 ->
                repository.setTlFeatureSwitch(FeatureSwitch.GAME_MODE, action.enabled).getOrThrow()
            ProtocolFamily.WM_SIMPLE_SPP -> repository.setWmGameMode(action.enabled).getOrThrow()
            ProtocolFamily.LD_AIROHA_RACE -> repository.setAirohaGameMode(action.enabled).getOrThrow()
            else -> throw ScenarioActionUnsupported(action)
        }
        is ScenarioAction.SetEqPreset -> when (family) {
            ProtocolFamily.TL_OPPO_V1 -> repository.setTlEqPreset(action.preset).getOrThrow()
            else -> throw ScenarioActionUnsupported(action)
        }
        is ScenarioAction.SetMediaVolume -> {
            val audio = context.getSystemService(AudioManager::class.java)
                ?: throw ScenarioActionUnsupported(action)
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = (max * action.percent.coerceIn(0, 100) / 100f).roundToInt()
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
        is ScenarioAction.SetAncStrength -> when (family) {
            ProtocolFamily.TL_OPPO_V1 -> repository.setTlAncStrength(action.strength).getOrThrow()
            else -> throw ScenarioActionUnsupported(action)
        }
        is ScenarioAction.SetFeature -> when (family) {
            ProtocolFamily.TL_OPPO_V1 -> repository.setTlFeatureSwitch(action.feature, action.enabled).getOrThrow()
            else -> throw ScenarioActionUnsupported(action)
        }
        is ScenarioAction.SetDoNotDisturb -> {
            val manager = context.getSystemService(NotificationManager::class.java)
                ?: throw ScenarioActionUnsupported(action)
            if (!manager.isNotificationPolicyAccessGranted) throw ScenarioDndNotAllowed()
            manager.setInterruptionFilter(
                if (action.on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL,
            )
        }
        ScenarioAction.ResumePlayback -> {
            val audio = context.getSystemService(AudioManager::class.java)
                ?: throw ScenarioActionUnsupported(action)
            if (!audio.isMusicActive) {
                val time = SystemClock.uptimeMillis()
                audio.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
                audio.dispatchMediaKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
            }
        }
    }
}

/**
 * The setting [action] changes, as it is now, or null when it is unknown (not read yet,
 * or not supported by these earbuds).
 */
internal fun currentScenarioValue(
    context: Context,
    repository: DiagnosticRepository,
    ancMode: com.n4r.earpilot.protocol.AncMode?,
    action: ScenarioAction,
): ScenarioAction? = when (action) {
    is ScenarioAction.SetAnc -> ancMode?.let(ScenarioAction::SetAnc)
    is ScenarioAction.SetGameMode -> when (repository.protocolFamily.value) {
        ProtocolFamily.TL_OPPO_V1 -> repository.tlState.value.featureSwitches[FeatureSwitch.GAME_MODE.id]
        ProtocolFamily.WM_SIMPLE_SPP -> repository.wmState.value.gameMode
        ProtocolFamily.LD_AIROHA_RACE -> repository.airohaState.value.gameMode
        else -> null
    }?.let(ScenarioAction::SetGameMode)
    is ScenarioAction.SetEqPreset -> repository.tlState.value.eqPreset
        ?.takeIf { repository.protocolFamily.value == ProtocolFamily.TL_OPPO_V1 }
        ?.let(ScenarioAction::SetEqPreset)
    is ScenarioAction.SetMediaVolume -> context.getSystemService(AudioManager::class.java)?.let { audio ->
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        ScenarioAction.SetMediaVolume((audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max).roundToInt())
    }
    // Known only while noise cancellation is on; otherwise the mode is put back instead.
    is ScenarioAction.SetAncStrength -> repository.tlState.value.ancStrength
        ?.takeIf { repository.protocolFamily.value == ProtocolFamily.TL_OPPO_V1 }
        ?.let(ScenarioAction::SetAncStrength)
    is ScenarioAction.SetFeature -> repository.tlState.value.featureSwitches[action.feature.id]
        ?.takeIf { repository.protocolFamily.value == ProtocolFamily.TL_OPPO_V1 }
        ?.let { ScenarioAction.SetFeature(action.feature, it) }
    is ScenarioAction.SetDoNotDisturb -> context.getSystemService(NotificationManager::class.java)
        ?.let { com.n4r.earpilot.scenario.isDndOn(it.currentInterruptionFilter) }
        ?.let(ScenarioAction::SetDoNotDisturb)
    // Starting playback is a moment; there is nothing to put back.
    ScenarioAction.ResumePlayback -> null
}

/** Volume steps are coarse, so a percentage only has to land on the same step. */
internal fun sameScenarioValue(current: ScenarioAction?, expected: ScenarioAction): Boolean = when {
    current is ScenarioAction.SetMediaVolume && expected is ScenarioAction.SetMediaVolume ->
        kotlin.math.abs(current.percent - expected.percent) <= VOLUME_TOLERANCE_PERCENT
    else -> current == expected
}

private const val VOLUME_TOLERANCE_PERCENT = 7

/**
 * The actions that would change something. A setting that already has the scenario's value
 * is skipped, so a scenario found running again (after a restart or a reconnection) does not
 * send it twice; an unknown value is sent.
 */
internal fun actionsToSend(
    actions: List<ScenarioAction>,
    current: (ScenarioAction) -> ScenarioAction?,
): List<ScenarioAction> = actions.filterNot { sameScenarioValue(current(it), it) }

/**
 * What the scenario will put back. A setting it changes now remembers its value from before;
 * a setting that already has the scenario's value keeps the step remembered when the
 * scenario ran earlier, if it set the same value.
 */
internal fun restorePlan(
    actions: List<ScenarioAction>,
    earlier: List<com.n4r.earpilot.scenario.RestoreStep>,
    current: (ScenarioAction) -> ScenarioAction?,
): List<com.n4r.earpilot.scenario.RestoreStep> = actions.mapNotNull { applied ->
    val now = current(applied) ?: return@mapNotNull null
    if (sameScenarioValue(now, applied)) {
        earlier.firstOrNull { it.applied == applied }
    } else {
        com.n4r.earpilot.scenario.RestoreStep(applied, now)
    }
}

/**
 * Wear and charge for scenarios. Placement counts only when both earbuds report one; the
 * charge ignores earbuds in the case (they are charging) and values kept from before the
 * connection.
 */
internal fun scenarioHeadsetSignals(snapshot: HeadsetCompanionSnapshot): com.n4r.earpilot.scenario.HeadsetSignals {
    if (!snapshot.connected) return com.n4r.earpilot.scenario.HeadsetSignals()
    val left = snapshot.leftPlacement
    val right = snapshot.rightPlacement
    val inEar = if (left != null && right != null) {
        listOf(left, right).count { it == com.n4r.earpilot.protocol.EarbudPlacement.IN_EAR }
    } else {
        null
    }
    val outside = listOf(left to snapshot.leftBattery, right to snapshot.rightBattery)
        .filter { (placement, battery) ->
            battery != null && !battery.charging && placement != com.n4r.earpilot.protocol.EarbudPlacement.IN_CASE
        }
        .mapNotNull { it.second?.level }
    val outOfCase = if (left != null && right != null) {
        listOf(left, right).count { it != com.n4r.earpilot.protocol.EarbudPlacement.IN_CASE }
    } else {
        null
    }
    return com.n4r.earpilot.scenario.HeadsetSignals(
        earbudsInEar = inEar,
        earbudBattery = outside.minOrNull(),
        earbudsOutOfCase = outOfCase,
    )
}
