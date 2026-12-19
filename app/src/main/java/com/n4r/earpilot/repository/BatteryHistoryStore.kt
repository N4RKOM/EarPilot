package com.n4r.earpilot.repository

import kotlin.math.roundToInt
import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import com.n4r.earpilot.protocol.BatteryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.pow
import kotlin.math.roundToLong

enum class BatteryComponent {
    LEFT,
    CASE,
    RIGHT,
}

data class BatteryHistoryPoint(
    val timestampMillis: Long,
    val level: Int,
    val charging: Boolean,
)

data class BatteryHistorySnapshot(
    val deviceAddress: String? = null,
    val left: List<BatteryHistoryPoint> = emptyList(),
    val case: List<BatteryHistoryPoint> = emptyList(),
    val right: List<BatteryHistoryPoint> = emptyList(),
) {
    val isEmpty: Boolean get() = left.isEmpty() && case.isEmpty() && right.isEmpty()

    fun points(component: BatteryComponent): List<BatteryHistoryPoint> = when (component) {
        BatteryComponent.LEFT -> left
        BatteryComponent.CASE -> case
        BatteryComponent.RIGHT -> right
    }
}

/**
 * Remaining runtime counted from "now". Earbuds that report charge in coarse steps
 * (Air 5 Pro uses 10%) cannot say where inside the step the battery is, so the result
 * is a range rather than a single misleadingly precise value.
 */
data class BatteryRuntimeEstimate(
    val remainingMinMillis: Long,
    val remainingMaxMillis: Long,
    /** Recency-weighted discharge rate. */
    val dischargePercentPerHour: Double,
    val observedDrop: Int,
    val observedDurationMillis: Long,
    val reportingStepPercent: Int,
) {
    val remainingMidMillis: Long get() = (remainingMinMillis + remainingMaxMillis) / 2
}

/** History of one earbud for the headset-level estimate. */
data class EarbudRuntimeInput(
    val points: List<BatteryHistoryPoint>,
    /**
     * False while the earbud sits in the case. Air 5 Pro does not report charging for
     * earbuds, so the placement sensor is the only reliable sign that it is not in use.
     */
    val inUse: Boolean = true,
)

/** The earbud expected to run out first, used as the headset-level estimate. */
data class HeadsetRuntimeEstimate(
    val limitingComponent: BatteryComponent,
    val estimate: BatteryRuntimeEstimate,
    /** False when only one earbud is in use or has enough data. */
    val bothEarbudsKnown: Boolean,
    /** Set when the estimate uses the other earbud's discharge rate from the same session. */
    val rateBorrowedFrom: BatteryComponent? = null,
)

/** Pure conservative estimate based only on the latest uninterrupted discharge segment. */
/** How many full charges of both earbuds the case still holds, measured from history. */
data class CaseChargeEstimate(
    val fullCharges: Double,
    /** Case percent spent on one full charge of both earbuds (200 earbud percent). */
    val casePercentPerFullCharge: Int,
)

object BatteryHistoryAnalyzer {
    fun estimate(points: List<BatteryHistoryPoint>, nowMillis: Long): BatteryRuntimeEstimate? {
        val ordered = orderedPoints(points)
        val latest = ordered.lastOrNull() ?: return null
        if (latest.charging) return null
        // Without fresh samples the earbuds may be in the case or switched off.
        if (nowMillis - latest.timestampMillis > MAX_ESTIMATE_GAP_MILLIS) return null

        val segment = latestDischargeSegment(ordered)
        val ticks = levelChanges(segment)
        if (ticks.size < 2) return null
        val first = ticks.first()
        val lastTick = ticks.last()
        val drop = first.level - lastTick.level
        val duration = lastTick.timestampMillis - first.timestampMillis
        if (duration < MIN_ESTIMATE_DURATION_MILLIS || drop < MIN_ESTIMATE_DROP) return null

        val rate = weightedRate(ticks)
        if (rate !in MIN_REASONABLE_RATE..MAX_REASONABLE_RATE) return null

        return remainingAt(
            level = lastTick.level,
            levelReportedAt = lastTick.timestampMillis,
            rate = rate,
            step = reportingStep(ordered),
            nowMillis = nowMillis,
            observedDrop = drop,
            observedDuration = duration,
        )
    }

    /**
     * The headset stops being usable when the first earbud in use runs out. An earbud in
     * the case is ignored; an earbud in use without enough history of its own borrows the
     * other earbud's rate from the same session, since a pair drains at a similar pace.
     */
    fun headset(
        left: EarbudRuntimeInput,
        right: EarbudRuntimeInput,
        nowMillis: Long,
    ): HeadsetRuntimeEstimate? {
        val leftOwn = if (left.inUse) estimate(left.points, nowMillis) else null
        val rightOwn = if (right.inUse) estimate(right.points, nowMillis) else null
        val leftEstimate = leftOwn ?: borrowedEstimate(left, right, nowMillis)
        val rightEstimate = rightOwn ?: borrowedEstimate(right, left, nowMillis)
        val candidates = listOfNotNull(
            leftEstimate?.let { Triple(BatteryComponent.LEFT, it, leftOwn == null) },
            rightEstimate?.let { Triple(BatteryComponent.RIGHT, it, rightOwn == null) },
        )
        val (component, estimate, borrowed) = candidates.minByOrNull { it.second.remainingMidMillis } ?: return null
        return HeadsetRuntimeEstimate(
            limitingComponent = component,
            estimate = estimate,
            bothEarbudsKnown = candidates.size == 2,
            rateBorrowedFrom = if (!borrowed) {
                null
            } else if (component == BatteryComponent.LEFT) {
                BatteryComponent.RIGHT
            } else {
                BatteryComponent.LEFT
            },
        )
    }

    /** Picks the earbud that runs out first from already computed estimates. */
    fun headset(
        left: BatteryRuntimeEstimate?,
        right: BatteryRuntimeEstimate?,
    ): HeadsetRuntimeEstimate? = when {
        left == null && right == null -> null
        right == null -> HeadsetRuntimeEstimate(BatteryComponent.LEFT, left!!, bothEarbudsKnown = false)
        left == null -> HeadsetRuntimeEstimate(BatteryComponent.RIGHT, right, bothEarbudsKnown = false)
        left.remainingMidMillis <= right.remainingMidMillis ->
            HeadsetRuntimeEstimate(BatteryComponent.LEFT, left, bothEarbudsKnown = true)
        else -> HeadsetRuntimeEstimate(BatteryComponent.RIGHT, right, bothEarbudsKnown = true)
    }

    private fun borrowedEstimate(
        target: EarbudRuntimeInput,
        donor: EarbudRuntimeInput,
        nowMillis: Long,
    ): BatteryRuntimeEstimate? {
        if (!target.inUse) return null
        val rate = recentDischargeRate(donor.points, nowMillis) ?: return null
        return estimateWithRate(target.points, rate, nowMillis)
    }

    /** Remaining time of [points] at an externally known discharge [rate] (percent per hour). */
    internal fun estimateWithRate(
        points: List<BatteryHistoryPoint>,
        rate: Double,
        nowMillis: Long,
    ): BatteryRuntimeEstimate? {
        if (rate !in MIN_REASONABLE_RATE..MAX_REASONABLE_RATE) return null
        val ordered = orderedPoints(points)
        val latest = ordered.lastOrNull() ?: return null
        if (latest.charging || nowMillis - latest.timestampMillis > MAX_ESTIMATE_GAP_MILLIS) return null
        // The current level started when it was first reported, not at the latest repeat.
        var levelStart = ordered.lastIndex
        while (
            levelStart > 0 &&
            ordered[levelStart - 1].level == latest.level &&
            !ordered[levelStart - 1].charging
        ) {
            levelStart--
        }
        return remainingAt(
            level = latest.level,
            levelReportedAt = ordered[levelStart].timestampMillis,
            rate = rate,
            step = reportingStep(ordered),
            nowMillis = nowMillis,
            observedDrop = 0,
            observedDuration = 0L,
        )
    }

    /**
     * Rate of the most recent valid discharge segment that ended within the estimate gap,
     * skipping later charging (an earbud just put back into the case keeps its session rate).
     */
    internal fun recentDischargeRate(points: List<BatteryHistoryPoint>, nowMillis: Long): Double? {
        val ordered = orderedPoints(points)
        var end = ordered.lastIndex
        while (end >= 0) {
            if (nowMillis - ordered[end].timestampMillis > MAX_ESTIMATE_GAP_MILLIS) return null
            // Charging after the discharge (back in the case) does not invalidate its rate.
            if (ordered[end].charging) {
                end--
                continue
            }
            val start = dischargeSegmentStart(ordered, end)
            val ticks = levelChanges(ordered.subList(start, end + 1))
            if (ticks.size >= 2) {
                val drop = ticks.first().level - ticks.last().level
                val duration = ticks.last().timestampMillis - ticks.first().timestampMillis
                val rate = weightedRate(ticks)
                if (
                    duration >= MIN_ESTIMATE_DURATION_MILLIS &&
                    drop >= MIN_ESTIMATE_DROP &&
                    rate in MIN_REASONABLE_RATE..MAX_REASONABLE_RATE
                ) {
                    return rate
                }
            }
            end = start - 1
        }
        return null
    }

    /**
     * Compares what the case lost with what the earbuds gained while it was discharging.
     * Each run where the case level only falls (not on its own charger) is matched with
     * the earbud rises inside it; the ratio of the totals gives the case cost of charging,
     * so wear and charging losses of this very headset are included.
     */
    fun caseCharges(
        case: List<BatteryHistoryPoint>,
        left: List<BatteryHistoryPoint>,
        right: List<BatteryHistoryPoint>,
    ): CaseChargeEstimate? {
        val ordered = orderedPoints(case)
        val caseLevel = ordered.lastOrNull()?.level ?: return null
        val earbuds = listOf(orderedPoints(left), orderedPoints(right))
        var caseDrop = 0
        var earbudGain = 0
        var start = 0
        for (index in 1..ordered.size) {
            val runEnds = index == ordered.size ||
                ordered[index].level > ordered[index - 1].level ||
                ordered[index - 1].charging
            if (!runEnds) continue
            val run = ordered.subList(start, index)
            start = index
            if (run.size < 2) continue
            val from = run.first().timestampMillis - CASE_MATCH_TOLERANCE_MILLIS
            val to = run.last().timestampMillis + CASE_MATCH_TOLERANCE_MILLIS
            val gain = earbuds.sumOf { points ->
                points.zipWithNext()
                    .filter { (a, b) -> a.timestampMillis >= from && b.timestampMillis <= to }
                    .sumOf { (a, b) -> (b.level - a.level).coerceAtLeast(0) }
            }
            if (gain == 0) continue
            caseDrop += run.first().level - run.last().level
            earbudGain += gain
        }
        if (earbudGain < MIN_CASE_EARBUD_GAIN || caseDrop < MIN_CASE_DROP) return null
        val costPerFullCharge = caseDrop.toDouble() / earbudGain * FULL_CHARGE_OF_BOTH
        return CaseChargeEstimate(
            fullCharges = caseLevel / costPerFullCharge,
            casePercentPerFullCharge = costPerFullCharge.roundToInt(),
        )
    }

    private fun orderedPoints(points: List<BatteryHistoryPoint>): List<BatteryHistoryPoint> =
        points.asSequence().filter { it.level in 1..100 }.sortedBy { it.timestampMillis }.toList()

    private fun latestDischargeSegment(ordered: List<BatteryHistoryPoint>): List<BatteryHistoryPoint> =
        ordered.subList(dischargeSegmentStart(ordered, ordered.lastIndex), ordered.size)

    /** First index of the uninterrupted discharge run that ends at [end]. */
    private fun dischargeSegmentStart(ordered: List<BatteryHistoryPoint>, end: Int): Int {
        var start = end
        while (start > 0) {
            val older = ordered[start - 1]
            val newer = ordered[start]
            val gap = newer.timestampMillis - older.timestampMillis
            if (older.charging || gap <= 0L || gap > MAX_ESTIMATE_GAP_MILLIS) break
            // A higher newer value means that a charging cycle or battery reset occurred.
            if (older.level < newer.level) break
            start--
        }
        return start
    }

    private fun remainingAt(
        level: Int,
        levelReportedAt: Long,
        rate: Double,
        step: Int,
        nowMillis: Long,
        observedDrop: Int,
        observedDuration: Long,
    ): BatteryRuntimeEstimate? {
        // At the moment a level is first reported the true charge lies between the
        // reported value and the step above it (never above 100%); the time since then
        // is already spent.
        val elapsed = (nowMillis - levelReportedAt).coerceAtLeast(0L)
        val atTickMin = level / rate * HOUR_MILLIS
        val atTickMax = (level + step).coerceAtMost(100) / rate * HOUR_MILLIS
        val remainingMax = (atTickMax - elapsed).roundToLong()
        // The level should have dropped already: the rate no longer describes current use.
        if (remainingMax <= 0L) return null
        val remainingMin = (atTickMin - elapsed).roundToLong().coerceAtLeast(0L)
        return BatteryRuntimeEstimate(
            remainingMinMillis = remainingMin.coerceAtMost(MAX_REMAINING_MILLIS),
            remainingMaxMillis = remainingMax.coerceAtMost(MAX_REMAINING_MILLIS),
            dischargePercentPerHour = rate,
            observedDrop = observedDrop,
            observedDurationMillis = observedDuration,
            reportingStepPercent = step,
        )
    }

    /** The first sample of each reported level: the moments the battery crossed a step. */
    private fun levelChanges(segment: List<BatteryHistoryPoint>): List<BatteryHistoryPoint> =
        segment.filterIndexed { index, point -> index == 0 || point.level != segment[index - 1].level }

    /**
     * Rate over the step intervals, with older intervals fading by half every
     * [RATE_HALF_LIFE_MILLIS]. A switch to ANC or louder playback shows up within a
     * couple of steps instead of being diluted by hours of different use.
     */
    private fun weightedRate(ticks: List<BatteryHistoryPoint>): Double {
        val reference = ticks.last().timestampMillis
        var weightedDrop = 0.0
        var weightedHours = 0.0
        for (index in 1..ticks.lastIndex) {
            val older = ticks[index - 1]
            val newer = ticks[index]
            val midpoint = (older.timestampMillis + newer.timestampMillis) / 2.0
            val weight = 0.5.pow((reference - midpoint) / RATE_HALF_LIFE_MILLIS)
            weightedDrop += weight * (older.level - newer.level)
            weightedHours += weight * (newer.timestampMillis - older.timestampMillis) / HOUR_MILLIS
        }
        return if (weightedHours > 0.0) weightedDrop / weightedHours else 0.0
    }

    /** Smallest reporting step seen in the history, e.g. 10 for Air 5 Pro. */
    private fun reportingStep(points: List<BatteryHistoryPoint>): Int {
        val step = points.fold(0) { divisor, point -> gcd(divisor, point.level) }
        return step.coerceIn(1, MAX_REPORTING_STEP)
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

    /** Case and earbud points are stored at slightly different moments. */
    private const val CASE_MATCH_TOLERANCE_MILLIS = 5L * 60L * 1_000L
    /** At least half of one earbud charge and one case step, or the ratio is noise. */
    private const val MIN_CASE_EARBUD_GAIN = 50
    private const val MIN_CASE_DROP = 10
    private const val FULL_CHARGE_OF_BOTH = 200.0
    private const val MIN_ESTIMATE_DROP = 5
    private const val MIN_ESTIMATE_DURATION_MILLIS = 20L * 60L * 1_000L
    private const val MAX_ESTIMATE_GAP_MILLIS = 6L * 60L * 60L * 1_000L
    private const val HOUR_MILLIS = 60L * 60L * 1_000L
    private const val RATE_HALF_LIFE_MILLIS = 60.0 * 60.0 * 1_000.0
    private const val MAX_REMAINING_MILLIS = 7L * 24L * HOUR_MILLIS
    private const val MAX_REPORTING_STEP = 10
    private const val MIN_REASONABLE_RATE = 0.25
    private const val MAX_REASONABLE_RATE = 60.0
}

@Singleton
class BatteryHistoryStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val _history = MutableStateFlow(BatteryHistorySnapshot())
    val history = _history.asStateFlow()
    private var selectedAddress: String? = null

    @Synchronized
    fun selectDevice(address: String?) {
        val normalized = address?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotEmpty)
        if (normalized == selectedAddress && _history.value.deviceAddress == normalized) return
        selectedAddress = normalized
        _history.value = normalized?.let(::loadSnapshot) ?: BatteryHistorySnapshot()
    }

    @Synchronized
    fun record(
        address: String,
        left: BatteryState?,
        case: BatteryState?,
        right: BatteryState?,
        timestampMillis: Long = System.currentTimeMillis(),
    ) {
        val normalized = address.trim().uppercase(Locale.ROOT).takeIf(String::isNotEmpty) ?: return
        if (selectedAddress != normalized) selectDevice(normalized)
        var snapshot = _history.value
        snapshot = snapshot.copy(
            deviceAddress = normalized,
            left = append(snapshot.left, left, timestampMillis),
            // Realme reports case=0 while the closed case is unavailable. Do not turn
            // that sentinel into a false discharge point.
            case = append(snapshot.case, case?.takeIf { it.level > 0 }, timestampMillis),
            right = append(snapshot.right, right, timestampMillis),
        )
        persist(normalized, snapshot)
        _history.value = snapshot
    }

    @Synchronized
    fun clearSelected() {
        val address = selectedAddress ?: return
        preferences.edit {
            BatteryComponent.entries.forEach { remove(key(address, it)) }
        }
        _history.value = BatteryHistorySnapshot(deviceAddress = address)
    }

    private fun append(
        current: List<BatteryHistoryPoint>,
        battery: BatteryState?,
        timestampMillis: Long,
    ): List<BatteryHistoryPoint> {
        if (battery == null || battery.level !in 0..100) return prune(current, timestampMillis)
        val kept = prune(current, timestampMillis)
        val last = kept.lastOrNull()
        if (
            last != null &&
            last.level == battery.level &&
            last.charging == battery.charging &&
            timestampMillis - last.timestampMillis < SAME_LEVEL_SAMPLE_INTERVAL_MILLIS
        ) return kept

        val monotonicTimestamp = if (last == null) timestampMillis else maxOf(timestampMillis, last.timestampMillis + 1)
        return (kept + BatteryHistoryPoint(monotonicTimestamp, battery.level, battery.charging))
            .takeLast(MAX_POINTS_PER_COMPONENT)
    }

    private fun prune(points: List<BatteryHistoryPoint>, now: Long): List<BatteryHistoryPoint> {
        val cutoff = now - RETENTION_MILLIS
        return points.filter { it.timestampMillis >= cutoff }.takeLast(MAX_POINTS_PER_COMPONENT)
    }

    private fun loadSnapshot(address: String): BatteryHistorySnapshot {
        val now = System.currentTimeMillis()
        return BatteryHistorySnapshot(
            deviceAddress = address,
            left = read(address, BatteryComponent.LEFT, now),
            case = read(address, BatteryComponent.CASE, now),
            right = read(address, BatteryComponent.RIGHT, now),
        )
    }

    private fun read(address: String, component: BatteryComponent, now: Long): List<BatteryHistoryPoint> =
        preferences.getString(key(address, component), null)
            .orEmpty()
            .split(';')
            .mapNotNull { encoded ->
                val parts = encoded.split(',')
                if (parts.size != 3) return@mapNotNull null
                val timestamp = parts[0].toLongOrNull() ?: return@mapNotNull null
                val level = parts[1].toIntOrNull()?.takeIf { it in 0..100 } ?: return@mapNotNull null
                val charging = when (parts[2]) {
                    "1" -> true
                    "0" -> false
                    else -> return@mapNotNull null
                }
                BatteryHistoryPoint(timestamp, level, charging)
            }
            .sortedBy { it.timestampMillis }
            .let { prune(it, now) }

    private fun persist(address: String, snapshot: BatteryHistorySnapshot) {
        preferences.edit {
            BatteryComponent.entries.forEach { component ->
                val encoded = snapshot.points(component).joinToString(";") { point ->
                    "${point.timestampMillis},${point.level},${if (point.charging) 1 else 0}"
                }
                putString(key(address, component), encoded)
            }
        }
    }

    private fun key(address: String, component: BatteryComponent) =
        "history.$address.${component.name.lowercase(Locale.ROOT)}"

    private companion object {
        const val PREFERENCES_NAME = "battery_history"
        const val MAX_POINTS_PER_COMPONENT = 700
        const val SAME_LEVEL_SAMPLE_INTERVAL_MILLIS = 30L * 60L * 1_000L
        const val RETENTION_MILLIS = 14L * 24L * 60L * 60L * 1_000L
    }
}
