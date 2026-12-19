package com.n4r.earpilot.scenario

import com.n4r.earpilot.protocol.AncMode
import com.n4r.earpilot.protocol.AncStrength
import com.n4r.earpilot.protocol.FeatureSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime

class ScenarioEvaluatorTest {
    private val now = LocalDateTime.of(2026, 12, 7, 12, 0) // Monday
    private val home = Scenario(
        id = "home",
        name = "Home",
        trigger = ScenarioTrigger.WifiConnected(listOf("Home")),
        actions = listOf(ScenarioAction.SetAnc(AncMode.TRANSPARENCY)),
    )
    private val outside = Scenario(
        id = "outside",
        name = "Outside",
        trigger = ScenarioTrigger.WifiDisconnected(listOf("Home")),
        actions = listOf(ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION)),
    )
    private val office = GeoArea(55.75, 37.62, radiusMeters = 200)
    private val enterOffice = Scenario(
        id = "office",
        name = "Office",
        trigger = ScenarioTrigger.EnterArea(office),
        actions = listOf(ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION)),
    )

    private fun ScenarioEvaluator.ids(list: List<Scenario>, env: ScenarioEnvironment, at: LocalDateTime = now) =
        update(list, env, at).fired.map { it.id }

    @Test
    fun wifiConnectFiresOnceOnChange() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(home, outside)
        assertEquals(listOf("outside"), evaluator.ids(list, ScenarioEnvironment(ssid = "", headsetReady = true)))
        assertEquals(listOf("home"), evaluator.ids(list, ScenarioEnvironment(ssid = "\"Home\"".let(::normalizeSsid), headsetReady = true)))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(ssid = "Home", headsetReady = true)))
        assertEquals(listOf("outside"), evaluator.ids(list, ScenarioEnvironment(ssid = "", headsetReady = true)))
    }

    @Test
    fun connectWaitsForUnknownWifi() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(home, outside)
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(ssid = null, headsetReady = true)))
        // The first reading after connection decides; it is not treated as a change.
        assertEquals(listOf("home"), evaluator.ids(list, ScenarioEnvironment(ssid = "home", headsetReady = true)))
    }

    @Test
    fun wifiNameHiddenForAMomentStillCountsAsAChange() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(home)
        fun env(ssid: String?) = ScenarioEnvironment(ssid = ssid, headsetReady = true)
        assertEquals(emptyList<String>(), evaluator.ids(list, env("")))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(null)))
        assertEquals(listOf("home"), evaluator.ids(list, env("Home")))
        // The same network hidden and shown again is not a new connection.
        assertEquals(emptyList<String>(), evaluator.ids(list, env(null)))
        assertEquals(emptyList<String>(), evaluator.ids(list, env("Home")))
    }

    @Test
    fun refusedInTheCaseRunsAgainOnceTakenOut() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(outside.copy(actions = outside.actions + ScenarioAction.SetMediaVolume(40)))
        fun env(out: Int, ssid: String = "") =
            ScenarioEnvironment(ssid = ssid, headsetReady = true, headset = HeadsetSignals(earbudsOutOfCase = out))
        assertEquals(listOf("outside"), evaluator.ids(list, env(0)))
        evaluator.waitForEarbuds(listOf("outside"), setOf("anc"), earbudsOut = 0)
        assertEquals(emptyList<String>(), evaluator.ids(list, env(0)))
        val update = evaluator.update(list, env(1), now)
        assertEquals(setOf("outside"), update.retried)
        assertEquals(outside.actions, update.fired.single().actions)
        assertEquals(emptyList<String>(), evaluator.ids(list, env(2)))
    }

    @Test
    fun refusedScenarioIsDroppedWhenItsConditionEnds() {
        val evaluator = ScenarioEvaluator()
        fun env(out: Int, ssid: String) =
            ScenarioEnvironment(ssid = ssid, headsetReady = true, headset = HeadsetSignals(earbudsOutOfCase = out))
        val list = listOf(outside)
        assertEquals(listOf("outside"), evaluator.ids(list, env(0, "")))
        evaluator.waitForEarbuds(listOf("outside"), setOf("anc"), earbudsOut = 0)
        assertEquals(emptyList<String>(), evaluator.ids(list, env(0, "Home")))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(2, "Home")))
    }

    @Test
    fun applyOnConnectOffIgnoresTheCurrentState() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(home.copy(applyOnConnect = false))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(ssid = "Home", headsetReady = true)))
    }

    @Test
    fun nothingFiresWithoutHeadsetAndConnectCatchesUp() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(home)
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(ssid = "", headsetReady = false)))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(ssid = "Home", headsetReady = false)))
        assertEquals(listOf("home"), evaluator.ids(list, ScenarioEnvironment(ssid = "Home", headsetReady = true)))
    }

    @Test
    fun headsetConnectedFiresOnEveryConnection() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(home.copy(id = "c", trigger = ScenarioTrigger.HeadsetConnected))
        assertEquals(listOf("c"), evaluator.ids(list, ScenarioEnvironment(headsetReady = true)))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(headsetReady = true)))
        evaluator.ids(list, ScenarioEnvironment(headsetReady = false))
        assertEquals(listOf("c"), evaluator.ids(list, ScenarioEnvironment(headsetReady = true)))
    }

    @Test
    fun areaUsesHysteresisAtTheBorder() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(enterOffice)
        val far = GeoPoint(55.76, 37.62) // ~1.1 km north
        val border = GeoPoint(55.75 + 0.0021, 37.62) // ~234 m, inside the exit margin
        val inside = GeoPoint(55.7501, 37.62)
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(location = far, headsetReady = true)))
        assertEquals(listOf("office"), evaluator.ids(list, ScenarioEnvironment(location = inside, headsetReady = true)))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(location = border, headsetReady = true)))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(location = inside, headsetReady = true)))
        evaluator.ids(list, ScenarioEnvironment(location = far, headsetReady = true))
        assertEquals(listOf("office"), evaluator.ids(list, ScenarioEnvironment(location = inside, headsetReady = true)))
    }

    @Test
    fun disabledAndOutOfWindowScenariosDoNotFire() {
        val evaluator = ScenarioEvaluator()
        val evening = TimeWindow(18 * 60, 23 * 60)
        val list = listOf(home.copy(timeWindow = evening), outside.copy(enabled = false))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(ssid = "Home", headsetReady = true)))
    }

    @Test
    fun timeWindowAcrossMidnight() {
        val night = TimeWindow(22 * 60, 6 * 60, days = setOf(DayOfWeek.MONDAY))
        assertTrue(night.contains(LocalDateTime.of(2026, 12, 7, 23, 0)))
        assertTrue(night.contains(LocalDateTime.of(2026, 12, 8, 5, 59)))
        assertFalse(night.contains(LocalDateTime.of(2026, 12, 8, 23, 0)))
        assertFalse(night.contains(LocalDateTime.of(2026, 12, 7, 12, 0)))
    }

    @Test
    fun higherScenarioWinsForTheSameSetting() {
        val merged = mergedActions(
            listOf(
                home.copy(actions = listOf(ScenarioAction.SetAnc(AncMode.TRANSPARENCY), ScenarioAction.SetMediaVolume(30))),
                outside.copy(actions = listOf(ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION), ScenarioAction.SetGameMode(true))),
            ),
        )
        assertEquals(
            listOf(
                ScenarioAction.SetAnc(AncMode.TRANSPARENCY),
                ScenarioAction.SetMediaVolume(30),
                ScenarioAction.SetGameMode(true),
            ),
            merged,
        )
    }

    @Test
    fun strengthAndAnotherModeAreDecidedByPriority() {
        val strength = home.copy(actions = listOf(ScenarioAction.SetAncStrength(AncStrength.MILD)))
        val off = outside.copy(actions = listOf(ScenarioAction.SetAnc(AncMode.OFF)))
        assertEquals(listOf(ScenarioAction.SetAncStrength(AncStrength.MILD)), mergedActions(listOf(strength, off)))
        assertEquals(listOf(ScenarioAction.SetAnc(AncMode.OFF)), mergedActions(listOf(off, strength)))
        // With noise cancellation itself both are kept, the mode first.
        val nc = outside.copy(actions = listOf(ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION)))
        assertEquals(
            listOf(ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION), ScenarioAction.SetAncStrength(AncStrength.MILD)),
            mergedActions(listOf(strength, nc)),
        )
    }

    @Test
    fun severalNetworksCountAsOnePlace() {
        val evaluator = ScenarioEvaluator()
        val networks = listOf("Home", "Home_5G")
        val list = listOf(
            home.copy(trigger = ScenarioTrigger.WifiConnected(networks)),
            outside.copy(trigger = ScenarioTrigger.WifiDisconnected(networks)),
        )
        assertEquals(listOf("outside"), evaluator.ids(list, ScenarioEnvironment(ssid = "Cafe", headsetReady = true)))
        assertEquals(listOf("home"), evaluator.ids(list, ScenarioEnvironment(ssid = "home_5g", headsetReady = true)))
        // Roaming between the listed networks is neither a new connection nor leaving.
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(ssid = "Home", headsetReady = true)))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(ssid = "Home_5G", headsetReady = true)))
        assertEquals(listOf("outside"), evaluator.ids(list, ScenarioEnvironment(ssid = "", headsetReady = true)))
    }

    @Test
    fun ssidListIsCleaned() {
        assertEquals(listOf("Home", "Office"), cleanSsids(listOf(" \"Home\" ", "", "home", "Office")))
    }

    @Test
    fun bluetoothDeviceConnectAndDisconnect() {
        val evaluator = ScenarioEvaluator()
        val car = BluetoothTarget("AA:BB:CC:DD:EE:FF", "Car")
        val list = listOf(
            home.copy(id = "car", trigger = ScenarioTrigger.BluetoothConnected(listOf(car))),
            home.copy(id = "left", trigger = ScenarioTrigger.BluetoothDisconnected(listOf(car)), applyOnConnect = false),
        )
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(headsetReady = true)))
        assertEquals(emptyList<String>(), evaluator.ids(list, ScenarioEnvironment(headsetReady = true, bluetooth = emptySet())))
        assertEquals(listOf("car"), evaluator.ids(list, ScenarioEnvironment(headsetReady = true, bluetooth = setOf(car.address))))
        assertEquals(listOf("left"), evaluator.ids(list, ScenarioEnvironment(headsetReady = true, bluetooth = setOf("11:22:33:44:55:66"))))
    }

    @Test
    fun revertReportsEndOnceAfterTheScenarioRan() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(home.copy(revertOnEnd = true), outside.copy(id = "plain"))
        val now = this.now
        evaluator.update(list, ScenarioEnvironment(ssid = "", headsetReady = true), now)
        val atHome = evaluator.update(list, ScenarioEnvironment(ssid = "Home", headsetReady = true), now)
        assertEquals(listOf("home"), atHome.fired.map { it.id })
        val left = evaluator.update(list, ScenarioEnvironment(ssid = "", headsetReady = true), now)
        assertEquals(listOf("home"), left.ended.map { it.id })
        assertEquals(listOf("plain"), left.fired.map { it.id })
        assertEquals(emptyList<String>(), evaluator.update(list, ScenarioEnvironment(ssid = "", headsetReady = true), now).ended.map { it.id })
    }

    @Test
    fun revertIsForgottenWhenTheHeadsetDisconnects() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(home.copy(revertOnEnd = true))
        evaluator.update(list, ScenarioEnvironment(ssid = "Home", headsetReady = true), now)
        evaluator.update(list, ScenarioEnvironment(ssid = "Home", headsetReady = false), now)
        // Reconnecting elsewhere: nothing to put back from the previous session.
        val update = evaluator.update(list, ScenarioEnvironment(ssid = "Cafe", headsetReady = true), now)
        assertEquals(emptyList<String>(), update.ended.map { it.id })
    }

    private fun phoneScenario(id: String, trigger: ScenarioTrigger) = home.copy(id = id, trigger = trigger)

    @Test
    fun atTimeFiresOnceWhenTheMinutePasses() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(phoneScenario("night", ScenarioTrigger.AtTime(23 * 60)))
        val ready = ScenarioEnvironment(headsetReady = true)
        val evening = now.withHour(22).withMinute(58)
        assertEquals(emptyList<String>(), evaluator.ids(list, ready, evening))
        assertEquals(emptyList<String>(), evaluator.ids(list, ready, evening.plusMinutes(1)))
        assertEquals(listOf("night"), evaluator.ids(list, ready, evening.plusMinutes(2)))
        assertEquals(emptyList<String>(), evaluator.ids(list, ready, evening.plusMinutes(3)))
    }

    @Test
    fun atTimeDoesNotReplayOnTheFirstCheckOrWhenTooLate() {
        val list = listOf(phoneScenario("night", ScenarioTrigger.AtTime(23 * 60)))
        val ready = ScenarioEnvironment(headsetReady = true)
        val first = ScenarioEvaluator()
        assertEquals(emptyList<String>(), first.ids(list, ready, now.withHour(23).withMinute(1)))
        val late = ScenarioEvaluator()
        late.ids(list, ready, now.withHour(22).withMinute(50))
        assertEquals(emptyList<String>(), late.ids(list, ready, now.withHour(23).withMinute(20)))
    }

    @Test
    fun atTimeRespectsDaysAndConnection() {
        val ready = ScenarioEnvironment(headsetReady = true)
        val weekend = listOf(
            phoneScenario("w", ScenarioTrigger.AtTime(12 * 60 + 1, setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))),
        )
        val evaluator = ScenarioEvaluator()
        evaluator.ids(weekend, ready, now)
        assertEquals(emptyList<String>(), evaluator.ids(weekend, ready, now.plusMinutes(1)))
        // Not connected at that minute: skipped, and not caught up on connect.
        val daily = listOf(phoneScenario("d", ScenarioTrigger.AtTime(12 * 60 + 1)))
        val offline = ScenarioEvaluator()
        offline.ids(daily, ScenarioEnvironment(headsetReady = false), now)
        assertEquals(emptyList<String>(), offline.ids(daily, ScenarioEnvironment(headsetReady = false), now.plusMinutes(1)))
        assertEquals(emptyList<String>(), offline.ids(daily, ready, now.plusMinutes(2)))
    }

    @Test
    fun earbudsWornFiresOnPlacementChange() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(
            phoneScenario("in", ScenarioTrigger.EarbudsWorn(WearCondition.BOTH_IN_EAR)).copy(applyOnConnect = false),
            phoneScenario("out", ScenarioTrigger.EarbudsWorn(WearCondition.NONE_IN_EAR)).copy(applyOnConnect = false),
        )
        fun env(count: Int?) = ScenarioEnvironment(headsetReady = true, headset = HeadsetSignals(earbudsInEar = count))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(null)))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(2)))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(1)))
        assertEquals(listOf("out"), evaluator.ids(list, env(0)))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(1)))
        assertEquals(listOf("in"), evaluator.ids(list, env(2)))
    }

    @Test
    fun batteryBelowUsesHysteresis() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(phoneScenario("low", ScenarioTrigger.BatteryBelow(20)).copy(applyOnConnect = false))
        fun env(level: Int) = ScenarioEnvironment(headsetReady = true, headset = HeadsetSignals(earbudBattery = level))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(60)))
        assertEquals(listOf("low"), evaluator.ids(list, env(19)))
        // Back to 21-24 % is noise, not a recharge.
        assertEquals(emptyList<String>(), evaluator.ids(list, env(22)))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(18)))
        assertEquals(emptyList<String>(), evaluator.ids(list, env(25)))
        assertEquals(listOf("low"), evaluator.ids(list, env(19)))
    }

    @Test
    fun dndAndCallFollowChanges() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(
            phoneScenario("dnd", ScenarioTrigger.DoNotDisturb(on = true)),
            phoneScenario("call", ScenarioTrigger.PhoneCall(started = true)),
            phoneScenario("hangup", ScenarioTrigger.PhoneCall(started = false)),
        )
        fun env(dnd: Boolean, call: Boolean) = ScenarioEnvironment(headsetReady = true, dndOn = dnd, callActive = call)
        // Connecting with no call: "call ended" is a moment and must not fire.
        assertEquals(emptyList<String>(), evaluator.ids(list, env(dnd = false, call = false)))
        assertEquals(listOf("dnd"), evaluator.ids(list, env(dnd = true, call = false)))
        assertEquals(listOf("call"), evaluator.ids(list, env(dnd = true, call = true)))
        assertEquals(listOf("hangup"), evaluator.ids(list, env(dnd = true, call = false)))
    }

    @Test
    fun callRevertsWhenItEnds() {
        val evaluator = ScenarioEvaluator()
        val list = listOf(phoneScenario("call", ScenarioTrigger.PhoneCall(started = true)).copy(revertOnEnd = true))
        evaluator.update(list, ScenarioEnvironment(headsetReady = true, callActive = false), now)
        val start = evaluator.update(list, ScenarioEnvironment(headsetReady = true, callActive = true), now)
        assertEquals(listOf("call"), start.fired.map { it.id })
        val end = evaluator.update(list, ScenarioEnvironment(headsetReady = true, callActive = false), now)
        assertEquals(listOf("call"), end.ended.map { it.id })
    }

    @Test
    fun allConditionsMustHoldAndTheLastOneToArriveFires() {
        val evaluator = ScenarioEvaluator()
        val office = home.copy(
            id = "office",
            trigger = ScenarioTrigger.WifiConnected(listOf("Office")),
            conditions = listOf(ScenarioTrigger.EarbudsWorn(WearCondition.BOTH_IN_EAR)),
            applyOnConnect = false,
        )
        fun env(ssid: String, inEar: Int) =
            ScenarioEnvironment(ssid = ssid, headsetReady = true, headset = HeadsetSignals(earbudsInEar = inEar))
        evaluator.ids(listOf(office), env("", 0))
        assertEquals(emptyList<String>(), evaluator.ids(listOf(office), env("Office", 0)))
        // The Wi-Fi is already there; putting the earbuds in completes the condition.
        assertEquals(listOf("office"), evaluator.ids(listOf(office), env("Office", 2)))
        assertEquals(emptyList<String>(), evaluator.ids(listOf(office), env("Office", 2)))
    }

    @Test
    fun timeWindowOpeningIsAChangeToo() {
        val evaluator = ScenarioEvaluator()
        val work = home.copy(
            id = "work",
            trigger = ScenarioTrigger.WifiConnected(listOf("Office")),
            timeWindow = TimeWindow(9 * 60, 18 * 60),
            applyOnConnect = false,
            revertOnEnd = true,
        )
        val office = ScenarioEnvironment(ssid = "Office", headsetReady = true)
        evaluator.ids(listOf(work), ScenarioEnvironment(ssid = "", headsetReady = true), now.withHour(8).withMinute(50))
        assertEquals(emptyList<String>(), evaluator.ids(listOf(work), office, now.withHour(8).withMinute(55)))
        assertEquals(listOf("work"), evaluator.ids(listOf(work), office.copy(clockTick = 1), now.withHour(9)))
        val evening = evaluator.update(listOf(work), office.copy(clockTick = 2), now.withHour(18))
        assertEquals(listOf("work"), evening.ended.map { it.id })
    }

    @Test
    fun delayIgnoresShortDropsAndWaitsBeforeRestoring() {
        val evaluator = ScenarioEvaluator()
        val street = outside.copy(delayMinutes = 3, revertOnEnd = true, applyOnConnect = false)
        val list = listOf(street)
        val atHome = ScenarioEnvironment(ssid = "Home", headsetReady = true)
        val away = ScenarioEnvironment(ssid = "", headsetReady = true)
        val t = now
        evaluator.ids(list, atHome, t)
        // A one-minute drop changes nothing.
        assertEquals(emptyList<String>(), evaluator.ids(list, away, t.plusMinutes(1)))
        assertEquals(emptyList<String>(), evaluator.ids(list, atHome, t.plusMinutes(2)))
        // A real departure runs after three minutes away.
        assertEquals(emptyList<String>(), evaluator.ids(list, away, t.plusMinutes(3)))
        assertEquals(emptyList<String>(), evaluator.ids(list, away.copy(clockTick = 1), t.plusMinutes(5)))
        assertEquals(listOf("outside"), evaluator.ids(list, away.copy(clockTick = 2), t.plusMinutes(6)))
        // Coming home ends it only after the same delay.
        assertEquals(emptyList<String>(), evaluator.update(list, atHome, t.plusMinutes(7)).ended.map { it.id })
        assertEquals(listOf("outside"), evaluator.update(list, atHome.copy(clockTick = 3), t.plusMinutes(10)).ended.map { it.id })
    }

    @Test
    fun codecKeepsConditionsDelayAndNewActions() {
        val scenario = home.copy(
            conditions = listOf(ScenarioTrigger.PhoneCall(started = false), ScenarioTrigger.BatteryBelow(30)),
            delayMinutes = 5,
            actions = listOf(
                ScenarioAction.SetAnc(AncMode.NOISE_CANCELLATION),
                ScenarioAction.SetAncStrength(AncStrength.SMART),
                ScenarioAction.SetFeature(FeatureSwitch.SPATIAL_AUDIO, true),
                ScenarioAction.SetDoNotDisturb(true),
                ScenarioAction.ResumePlayback,
            ),
        )
        assertEquals(listOf(scenario), ScenarioCodec.decode(ScenarioCodec.encode(listOf(scenario))))
    }
}
