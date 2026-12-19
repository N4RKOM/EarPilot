package com.n4r.earpilot.companion

import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.EqPreset
import com.n4r.earpilot.scenario.RestoreStep
import com.n4r.earpilot.scenario.ScenarioAction
import com.n4r.earpilot.scenario.ScenarioRestoreStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScenarioRepeatTest {
    private val anc = ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION)
    private val volume = ScenarioAction.SetMediaVolume(40)
    private val game = ScenarioAction.SetGameMode(true)

    @Test
    fun settingsAlreadySetAreNotSentAgain() {
        val current = mapOf<ScenarioAction, ScenarioAction?>(
            anc to anc,
            volume to ScenarioAction.SetMediaVolume(43), // the same volume step
            game to ScenarioAction.SetGameMode(false),
        )
        assertEquals(listOf(game), actionsToSend(listOf(anc, volume, game), current::get))
    }

    @Test
    fun everythingSetMeansNothingToSend() {
        assertTrue(actionsToSend(listOf(anc), { anc }).isEmpty())
    }

    @Test
    fun unknownValuesAndPlaybackAreSent() {
        val actions = listOf(anc, ScenarioAction.ResumePlayback)
        assertEquals(actions, actionsToSend(actions) { null })
    }

    @Test
    fun runningAgainKeepsTheValueFromBefore() {
        val earlier = listOf(RestoreStep(anc, ScenarioAction.SetAnc(AncMode.TRANSPARENCY)))
        assertEquals(earlier, restorePlan(listOf(anc), earlier) { anc })
    }

    @Test
    fun aChangedSettingRemembersItsCurrentValue() {
        val earlier = listOf(RestoreStep(anc, ScenarioAction.SetAnc(AncMode.TRANSPARENCY)))
        val plan = restorePlan(listOf(anc), earlier) { ScenarioAction.SetAnc(AncMode.OFF) }
        assertEquals(listOf(RestoreStep(anc, ScenarioAction.SetAnc(AncMode.OFF))), plan)
    }

    @Test
    fun aStepForAnotherValueIsNotReused() {
        val earlier = listOf(RestoreStep(ScenarioAction.SetAnc(AncMode.TRANSPARENCY), ScenarioAction.SetAnc(AncMode.OFF)))
        assertTrue(restorePlan(listOf(anc), earlier) { anc }.isEmpty())
    }

    @Test
    fun restorePlansSurviveEncoding() {
        val plans = mapOf(
            "a" to listOf(RestoreStep(anc, ScenarioAction.SetAnc(AncMode.TRANSPARENCY))),
            "b" to listOf(RestoreStep(ScenarioAction.SetEqPreset(EqPreset.entries.first()), ScenarioAction.SetEqPreset(EqPreset.entries.last()))),
        )
        assertEquals(plans, ScenarioRestoreStore.decode(ScenarioRestoreStore.encode(plans)))
    }
}
