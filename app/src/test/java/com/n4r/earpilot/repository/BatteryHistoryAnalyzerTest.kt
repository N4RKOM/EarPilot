package com.n4r.earpilot.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryHistoryAnalyzerTest {
    @Test
    fun estimatesRemainingTimeFromLatestDischargeSession() {
        val points = listOf(
            point(hours = 0, level = 100),
            point(hours = 1, level = 90),
            point(hours = 2, level = 80),
        )

        val estimate = BatteryHistoryAnalyzer.estimate(points, nowMillis = 2 * HOUR)!!

        assertEquals(20, estimate.observedDrop)
        assertEquals(10.0, estimate.dischargePercentPerHour, 0.01)
        assertEquals(10, estimate.reportingStepPercent)
        // 80% may be anything up to 90% when it is first reported.
        assertEquals(8L * HOUR, estimate.remainingMinMillis)
        assertEquals(9L * HOUR, estimate.remainingMaxMillis)
    }

    @Test
    fun remainingTimeShrinksWithTimeSinceTheLastReportedLevel() {
        val points = listOf(
            point(hours = 0, level = 100),
            point(hours = 1, level = 90),
            point(hours = 2, level = 80),
        )

        val estimate = BatteryHistoryAnalyzer.estimate(points, nowMillis = 2 * HOUR + 30 * MINUTE)!!

        assertEquals(7L * HOUR + 30 * MINUTE, estimate.remainingMinMillis)
        assertEquals(8L * HOUR + 30 * MINUTE, estimate.remainingMaxMillis)
    }

    @Test
    fun fineGrainedLevelsGiveANarrowRange() {
        val points = (0..10).map { BatteryHistoryPoint(it * 6 * MINUTE, 80 - it, false) }

        val estimate = BatteryHistoryAnalyzer.estimate(points, nowMillis = 60 * MINUTE)!!

        assertEquals(1, estimate.reportingStepPercent)
        assertEquals(10.0, estimate.dischargePercentPerHour, 0.01)
        assertEquals(6L * MINUTE, estimate.remainingMaxMillis - estimate.remainingMinMillis)
    }

    @Test
    fun recentFasterDischargeOutweighsOlderSlowerUse() {
        // Two hours per 10% without ANC, then 30 minutes per 10% after switching it on.
        val points = listOf(
            point(hours = 0, level = 100),
            point(hours = 2, level = 90),
            point(hours = 4, level = 80),
            BatteryHistoryPoint(4 * HOUR + 30 * MINUTE, 70, false),
            point(hours = 5, level = 60),
        )

        val estimate = BatteryHistoryAnalyzer.estimate(points, nowMillis = 5 * HOUR)!!

        val plainAverage = 40.0 / 5.0
        assertTrue(estimate.dischargePercentPerHour > plainAverage * 1.5)
    }

    @Test
    fun ignoresDataBeforeAChargingCycle() {
        val points = listOf(
            point(hours = 0, level = 20),
            point(hours = 1, level = 80, charging = true),
            point(hours = 2, level = 80),
            point(hours = 3, level = 70),
        )

        val estimate = BatteryHistoryAnalyzer.estimate(points, nowMillis = 3 * HOUR)!!

        assertEquals(10, estimate.observedDrop)
        assertEquals(7L * HOUR, estimate.remainingMinMillis)
    }

    @Test
    fun staleHistoryOrAnOverdueStepGivesNoEstimate() {
        val points = listOf(point(hours = 0, level = 100), point(hours = 1, level = 80))

        assertNull(BatteryHistoryAnalyzer.estimate(points, nowMillis = 8 * HOUR))
        // At 20%/h the reported 80% (at most 90%) lasts 4.5 h; later the rate is outdated.
        assertTrue(BatteryHistoryAnalyzer.estimate(points, nowMillis = 5 * HOUR) != null)
        assertNull(BatteryHistoryAnalyzer.estimate(points, nowMillis = 5 * HOUR + 31 * MINUTE))
    }

    @Test
    fun waitsForEnoughObservedDischarge() {
        assertNull(
            BatteryHistoryAnalyzer.estimate(
                listOf(point(hours = 0, level = 80), point(hours = 2, level = 78)),
                nowMillis = 2 * HOUR,
            ),
        )
    }

    @Test
    fun doesNotEstimateWhileCharging() {
        val result = BatteryHistoryAnalyzer.estimate(
            listOf(point(hours = 0, level = 70), point(hours = 1, level = 60, charging = true)),
            nowMillis = HOUR,
        )

        assertNull(result)
    }

    @Test
    fun rejectsImplausiblyFastDrop() {
        val result = BatteryHistoryAnalyzer.estimate(
            listOf(
                BatteryHistoryPoint(0, 100, false),
                BatteryHistoryPoint(20L * MINUTE, 10, false),
            ),
            nowMillis = 20L * MINUTE,
        )

        assertNull(result)
        assertNull(BatteryHistoryAnalyzer.estimate(emptyList(), nowMillis = 0))
    }

    @Test
    fun headsetEstimateFollowsTheEarbudThatRunsOutFirst() {
        val left = estimateWithMid(hours = 3)
        val right = estimateWithMid(hours = 1)

        val headset = BatteryHistoryAnalyzer.headset(left, right)!!

        assertEquals(BatteryComponent.RIGHT, headset.limitingComponent)
        assertEquals(right, headset.estimate)
        assertTrue(headset.bothEarbudsKnown)
    }

    @Test
    fun headsetEstimateUsesTheOnlyKnownEarbud() {
        val left = estimateWithMid(hours = 2)

        val headset = BatteryHistoryAnalyzer.headset(left, null)!!

        assertEquals(BatteryComponent.LEFT, headset.limitingComponent)
        assertEquals(false, headset.bothEarbudsKnown)
        assertNull(BatteryHistoryAnalyzer.headset(null, null))
    }

    @Test
    fun earbudInTheCaseDoesNotLimitTheHeadset() {
        val fastRightInCase = listOf(point(hours = 0, level = 100), point(hours = 1, level = 80), point(hours = 2, level = 60))
        val slowLeftInEar = listOf(point(hours = 0, level = 100), point(hours = 1, level = 95), point(hours = 2, level = 90))

        val headset = BatteryHistoryAnalyzer.headset(
            EarbudRuntimeInput(slowLeftInEar),
            EarbudRuntimeInput(fastRightInCase, inUse = false),
            nowMillis = 2 * HOUR,
        )!!

        assertEquals(BatteryComponent.LEFT, headset.limitingComponent)
        assertEquals(false, headset.bothEarbudsKnown)
        assertNull(headset.rateBorrowedFrom)
    }

    @Test
    fun freshEarbudBorrowsTheRateOfTheEarbudPutBackIntoTheCase() {
        // Right ran down and went into the case; the fully charged left replaced it.
        val right = listOf(
            point(hours = 0, level = 30),
            point(hours = 1, level = 20),
            point(hours = 2, level = 10),
            BatteryHistoryPoint(2 * HOUR + 30 * MINUTE, 10, charging = true),
        )
        val left = listOf(BatteryHistoryPoint(2 * HOUR + 30 * MINUTE, 100, charging = false))

        val headset = BatteryHistoryAnalyzer.headset(
            EarbudRuntimeInput(left),
            EarbudRuntimeInput(right, inUse = false),
            nowMillis = 3 * HOUR,
        )!!

        assertEquals(BatteryComponent.LEFT, headset.limitingComponent)
        assertEquals(BatteryComponent.RIGHT, headset.rateBorrowedFrom)
        // 100% at 10%/h, half an hour already spent.
        assertEquals(9L * HOUR + 30 * MINUTE, headset.estimate.remainingMinMillis)
        assertEquals(9L * HOUR + 30 * MINUTE, headset.estimate.remainingMaxMillis)
    }

    @Test
    fun staleDischargeRateIsNotBorrowed() {
        val old = listOf(point(hours = 0, level = 30), point(hours = 1, level = 20), point(hours = 2, level = 10))

        assertNull(BatteryHistoryAnalyzer.recentDischargeRate(old, nowMillis = 9 * HOUR))
        assertEquals(10.0, BatteryHistoryAnalyzer.recentDischargeRate(old, nowMillis = 3 * HOUR)!!, 0.01)
    }

    @Test
    fun `case charges come from what the case lost while the earbuds charged`() {
        // Earbuds 10% -> 100% each (180 earbud percent) while the case went 100% -> 70%.
        val case = listOf(point(hours = 0, level = 100), point(hours = 2, level = 70))
        val left = listOf(point(hours = 0, level = 10), point(hours = 2, level = 100))
        val right = listOf(point(hours = 0, level = 10), point(hours = 2, level = 100))

        val estimate = BatteryHistoryAnalyzer.caseCharges(case, left, right)!!

        // 30 / 180 of the case per earbud percent: 33% for both earbuds, 70% left lasts 2.1 times.
        assertEquals(33, estimate.casePercentPerFullCharge)
        assertEquals(2.1, estimate.fullCharges, 0.01)
    }

    @Test
    fun `charging the case itself and too little data give no estimate`() {
        val left = listOf(point(hours = 0, level = 10), point(hours = 2, level = 100))
        // The case rises (on its own charger): no discharge run to measure.
        assertNull(
            BatteryHistoryAnalyzer.caseCharges(
                listOf(point(hours = 0, level = 60), point(hours = 2, level = 90)),
                left,
                emptyList(),
            ),
        )
        // A small top-up says too little about the case.
        assertNull(
            BatteryHistoryAnalyzer.caseCharges(
                listOf(point(hours = 0, level = 100), point(hours = 1, level = 90)),
                listOf(point(hours = 0, level = 80), point(hours = 1, level = 100)),
                emptyList(),
            ),
        )
    }

    private fun estimateWithMid(hours: Long) = BatteryRuntimeEstimate(
        remainingMinMillis = hours * HOUR - 10 * MINUTE,
        remainingMaxMillis = hours * HOUR + 10 * MINUTE,
        dischargePercentPerHour = 20.0,
        observedDrop = 20,
        observedDurationMillis = HOUR,
        reportingStepPercent = 10,
    )

    private fun point(hours: Int, level: Int, charging: Boolean = false) =
        BatteryHistoryPoint(hours * HOUR, level, charging)

    private companion object {
        const val MINUTE = 60L * 1_000L
        const val HOUR = 60L * MINUTE
    }
}
