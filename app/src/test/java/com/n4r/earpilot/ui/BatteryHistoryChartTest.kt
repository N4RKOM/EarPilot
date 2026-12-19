package com.n4r.earpilot.ui

import com.n4r.earpilot.repository.BatteryHistoryPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryHistoryChartTest {
    @Test
    fun `a silence longer than the gap splits the line`() {
        val points = listOf(point(0, 90), point(30, 80), point(60, 70), point(300, 60), point(330, 50))

        val segments = historySegments(points)

        assertEquals(listOf(3, 2), segments.map { it.size })
    }

    @Test
    fun `charging lasts until the next point and merges consecutive points`() {
        val points = listOf(
            point(0, 40),
            point(10, 40, charging = true),
            point(40, 70, charging = true),
            point(70, 90),
        )

        assertEquals(
            listOf(ChargingSpan(10 * MINUTE, 70 * MINUTE)),
            chargingSpans(points, windowEndMillis = 120 * MINUTE),
        )
    }

    @Test
    fun `charging without a later point is trusted only for the gap`() {
        val points = listOf(point(0, 40, charging = true))

        assertEquals(
            listOf(ChargingSpan(0, HISTORY_GAP_MILLIS)),
            chargingSpans(points, windowEndMillis = 10 * HISTORY_GAP_MILLIS),
        )
        // Still charging right now: the span ends at the edge of the chart.
        assertEquals(
            listOf(ChargingSpan(0, 20 * MINUTE)),
            chargingSpans(points, windowEndMillis = 20 * MINUTE),
        )
    }

    @Test
    fun `a higher level after a disconnection counts as charging in the case`() {
        // Lid closed at 10%: no data until the case opens again at 80%.
        val points = listOf(point(0, 20), point(30, 10), point(300, 80), point(330, 70))

        assertEquals(
            listOf(ChargingSpan(30 * MINUTE, 300 * MINUTE)),
            chargingSpans(points, windowEndMillis = 400 * MINUTE),
        )
    }

    @Test
    fun `charging on both sides of a gap spans the whole gap`() {
        // Put into the case at 100%, charged flag recorded on both connections.
        val points = listOf(point(0, 100, charging = true), point(300, 100, charging = true), point(320, 100))

        assertEquals(
            listOf(ChargingSpan(0, 320 * MINUTE)),
            chargingSpans(points, windowEndMillis = 400 * MINUTE),
        )
    }

    @Test
    fun `an unchanged level after a gap is not charging`() {
        val points = listOf(point(0, 60), point(300, 60))

        assertEquals(emptyList<ChargingSpan>(), chargingSpans(points, windowEndMillis = 400 * MINUTE))
    }

    @Test
    fun `nearest point is chosen by time`() {
        val points = listOf(point(0, 90), point(60, 80), point(120, 70))

        assertEquals(1, nearestPointIndex(points, 70 * MINUTE))
        assertEquals(2, nearestPointIndex(points, 500 * MINUTE))
        assertNull(nearestPointIndex(emptyList(), 0))
    }

    private fun point(minutes: Int, level: Int, charging: Boolean = false) =
        BatteryHistoryPoint(minutes * MINUTE, level, charging)

    private companion object {
        const val MINUTE = 60_000L
    }
}
