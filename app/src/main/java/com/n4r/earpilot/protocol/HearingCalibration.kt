package com.n4r.earpilot.protocol

import java.util.Base64

enum class HearingEar(val rawValue: Int, val title: String) {
    LEFT(1, "Левый"),
    RIGHT(2, "Правый"),
}

data class HearingThreshold(
    val ear: HearingEar,
    val frequencyId: Int,
    val dbValue: Int,
)

enum class HearingPreviewMode(val title: String) {
    ORIGINAL("Обычный звук"),
    PERSONALIZED("Персональный"),
}

enum class HearingCalibrationStage {
    IDLE,
    EAR_CANAL_SCAN,
    EAR_CANAL_SCAN_COMPLETE,
    HEARING_TEST,
    COMPLETE,
}

data class HearingCalibrationState(
    val active: Boolean = false,
    val stage: HearingCalibrationStage = HearingCalibrationStage.IDLE,
    val currentEar: HearingEar? = null,
    val currentFrequencyId: Int? = null,
    val currentDbValue: Int = 0,
    val completedSteps: Int = 0,
    val totalSteps: Int = 12,
    val thresholds: List<HearingThreshold> = emptyList(),
    val profileApplied: Boolean = false,
    val profileUid: Int? = null,
    val profileName: String? = null,
    val previewMode: HearingPreviewMode? = null,
    val earScanUid: Int? = null,
    val earScanResult: ByteArray? = null,
    /** The last ear-canal scan produced no result before its deadline. */
    val earScanTimedOut: Boolean = false,
) {
    val progress: Float get() = if (totalSteps == 0) 0f else completedSteps.toFloat() / totalSteps
}

data class EarCanalScanResult(
    val action: Int,
    // Air 5 Pro may return its own result identifier here instead of echoing the
    // identifier supplied with the start command. The original app accepts the
    // result for the currently active scan without comparing these values.
    val uid: Int,
    val data: ByteArray,
)

/** Verified Golden Sound ear-canal scan payloads from the original TL implementation. */
object EarCanalScanCodec {
    const val NOTIFICATION_EVENT = 14
    private const val ACTION_TYPE = 4

    fun startPayload(uid: Int): ByteArray = actionPayload(enabled = true, uid = uid)

    fun stopPayload(uid: Int): ByteArray = actionPayload(enabled = false, uid = uid)

    fun parseNotification(payload: ByteArray): EarCanalScanResult? {
        if (payload.size < 8 || payload[0].u8() != NOTIFICATION_EVENT) return null
        val dataLength = payload[2].u8() or (payload[3].u8() shl 8)
        val uidOffset = 4 + dataLength
        if (dataLength < 0 || payload.size < uidOffset + 4) return null
        val uid = (payload[uidOffset].u8() shl 24) or
            (payload[uidOffset + 1].u8() shl 16) or
            (payload[uidOffset + 2].u8() shl 8) or
            payload[uidOffset + 3].u8()
        return EarCanalScanResult(
            action = payload[1].u8(),
            uid = uid,
            data = payload.copyOfRange(4, uidOffset),
        )
    }

    private fun actionPayload(enabled: Boolean, uid: Int): ByteArray = byteArrayOf(
        ACTION_TYPE.toByte(),
        if (enabled) 1 else 0,
        (uid ushr 24).toByte(),
        (uid ushr 16).toByte(),
        (uid ushr 8).toByte(),
        uid.toByte(),
    )

    private fun Byte.u8(): Int = toInt() and 0xFF
}

data class HearingProfile(
    val uid: Int,
    val name: String,
    val createdAtMillis: Long,
    val thresholds: List<HearingThreshold>,
)

data class HearingProfileLibrary(
    val profiles: List<HearingProfile> = emptyList(),
    val selectedUid: Int? = null,
) {
    val selectedProfile: HearingProfile?
        get() = profiles.firstOrNull { it.uid == selectedUid }
}

enum class HearingBand(val title: String, val frequencyIds: IntRange) {
    LOW("Низкие", 1..2),
    MID("Средние", 3..4),
    HIGH("Высокие", 5..6),
}

data class HearingBandReport(
    val band: HearingBand,
    val leftCorrectionPercent: Int,
    val rightCorrectionPercent: Int,
)

object HearingReportAnalyzer {
    fun analyze(thresholds: List<HearingThreshold>): List<HearingBandReport> =
        HearingBand.entries.map { band ->
            HearingBandReport(
                band = band,
                leftCorrectionPercent = averageCorrection(thresholds, HearingEar.LEFT, band),
                rightCorrectionPercent = averageCorrection(thresholds, HearingEar.RIGHT, band),
            )
        }

    private fun averageCorrection(
        thresholds: List<HearingThreshold>,
        ear: HearingEar,
        band: HearingBand,
    ): Int {
        val values = thresholds.filter { it.ear == ear && it.frequencyId in band.frequencyIds }
        if (values.isEmpty()) return 0
        return (values.map(HearingProfileCodec::visualCorrectionStrength).average() * 100.0)
            .toInt()
            .coerceIn(0, 100)
    }
}

/** Compact, versioned SharedPreferences representation with safe profile-name escaping. */
object HearingProfileLibraryCodec {
    fun encode(library: HearingProfileLibrary): String = buildString {
        append("v1|")
        append(library.selectedUid ?: "")
        library.profiles.forEach { profile ->
            append('\n')
            append(profile.uid)
            append('|')
            append(profile.createdAtMillis)
            append('|')
            append(Base64.getUrlEncoder().withoutPadding().encodeToString(profile.name.toByteArray(Charsets.UTF_8)))
            append('|')
            append(profile.thresholds.joinToString(";") {
                "${it.ear.rawValue},${it.frequencyId},${it.dbValue}"
            })
        }
    }

    fun decode(value: String): HearingProfileLibrary {
        val lines = value.lineSequence().filter(String::isNotBlank).toList()
        require(lines.isNotEmpty()) { "Пустая библиотека профилей" }
        val header = lines.first().split('|', limit = 2)
        require(header.first() == "v1") { "Неизвестная версия библиотеки профилей" }
        val profiles = lines.drop(1).map { line ->
            val fields = line.split('|', limit = 4)
            require(fields.size == 4) { "Повреждённая запись профиля" }
            val thresholds = fields[3].split(';').filter(String::isNotBlank).map { encoded ->
                val threshold = encoded.split(',')
                require(threshold.size == 3) { "Повреждённый результат теста" }
                HearingThreshold(
                    ear = HearingEar.entries.first { it.rawValue == threshold[0].toInt() },
                    frequencyId = threshold[1].toInt(),
                    dbValue = threshold[2].toInt(),
                )
            }
            require(thresholds.size == 12) { "Профиль должен содержать 12 результатов" }
            HearingProfile(
                uid = fields[0].toInt(),
                createdAtMillis = fields[1].toLong(),
                name = Base64.getUrlDecoder().decode(fields[2]).toString(Charsets.UTF_8),
                thresholds = thresholds,
            )
        }
        val selected = header.getOrNull(1)?.toIntOrNull()?.takeIf { uid -> profiles.any { it.uid == uid } }
        return HearingProfileLibrary(profiles = profiles, selectedUid = selected)
    }
}

/** Fixed payloads used by the original app for safe before/after audition. */
object HearingProfileCodec {
    private const val ACTION_AUDITION = 1
    private const val ACTION_STOP = 2
    private const val EXPECTED_THRESHOLD_COUNT = 12

    fun previewPayload(mode: HearingPreviewMode, thresholds: List<HearingThreshold>): ByteArray {
        val includedThresholds = when (mode) {
            HearingPreviewMode.ORIGINAL -> emptyList()
            HearingPreviewMode.PERSONALIZED -> thresholds.also {
                require(it.size == EXPECTED_THRESHOLD_COUNT) { "Для предпрослушивания нужен полный профиль" }
            }
        }
        val thresholdBytes = includedThresholds.flatMap { threshold ->
            listOf(threshold.ear.rawValue.toByte(), threshold.frequencyId.toByte(), threshold.dbValue.toByte())
        }.toByteArray()
        // Audition uses a transient profile (UID 0), exactly as in the original app.
        return byteArrayOf(
            ACTION_AUDITION.toByte(),
            includedThresholds.size.toByte(),
            *thresholdBytes,
            0,
            0,
            0,
            0,
        )
    }

    fun stopPreviewPayload(): ByteArray = byteArrayOf(ACTION_STOP.toByte())

    fun filterPayload(profile: HearingProfile): ByteArray = byteArrayOf(
        profile.thresholds.size.toByte(),
        *thresholdBytes(profile.thresholds),
        *uidBytes(profile.uid),
    )

    fun applyPayload(profile: HearingProfile): ByteArray = byteArrayOf(
        3,
        profile.thresholds.size.toByte(),
        *thresholdBytes(profile.thresholds),
        *uidBytes(profile.uid),
        *profile.name.toByteArray(Charsets.UTF_8),
    )

    /** Relative correction strength for the non-clinical six-axis result chart. */
    fun correctionStrength(threshold: HearingThreshold): Float =
        ((threshold.dbValue - HearingCalibrationEngine.MIN_DB).toFloat() /
            (HearingCalibrationEngine.MAX_DB - HearingCalibrationEngine.MIN_DB))
            .coerceIn(0f, 1f)

    /** UI scale matching the original 0..10 radar axis without changing protocol payloads. */
    fun visualCorrectionStrength(threshold: HearingThreshold): Float =
        (correctionStrength(threshold) * 10f).coerceIn(0f, 1f)

    private fun thresholdBytes(thresholds: List<HearingThreshold>): ByteArray {
        require(thresholds.size == EXPECTED_THRESHOLD_COUNT) { "Профиль слуха должен содержать 12 результатов" }
        return thresholds.flatMap { threshold ->
            listOf(threshold.ear.rawValue.toByte(), threshold.frequencyId.toByte(), threshold.dbValue.toByte())
        }.toByteArray()
    }

    private fun uidBytes(uid: Int): ByteArray = byteArrayOf(
        (uid ushr 24).toByte(),
        (uid ushr 16).toByte(),
        (uid ushr 8).toByte(),
        uid.toByte(),
    )
}

/** Pure two-stage Golden Sound state recovered from the original application. */
class HearingCalibrationEngine {
    private val tasks = HearingEar.entries.flatMap { ear -> (1..6).map { ear to it } }
    private var taskIndex = 0
    private var current = START_DB
    private val results = mutableListOf<HearingThreshold>()
    private var earScanUid: Int? = null
    private var earScanResult: ByteArray? = null

    fun startEarCanalScan(uid: Int): HearingCalibrationState {
        taskIndex = 0
        results.clear()
        current = START_DB
        earScanUid = uid
        earScanResult = null
        return HearingCalibrationState(
            active = true,
            stage = HearingCalibrationStage.EAR_CANAL_SCAN,
            currentDbValue = current,
            earScanUid = uid,
        )
    }

    fun completeEarCanalScan(result: EarCanalScanResult): HearingCalibrationState {
        check(result.data.isNotEmpty()) { "Наушники вернули пустой результат сканирования" }
        earScanResult = result.data.copyOf()
        return HearingCalibrationState(
            active = true,
            stage = HearingCalibrationStage.EAR_CANAL_SCAN_COMPLETE,
            currentDbValue = current,
            earScanUid = earScanUid,
            earScanResult = earScanResult?.copyOf(),
        )
    }

    fun startHearingTest(): HearingCalibrationState {
        check(earScanResult != null) { "Сканирование ушного канала ещё не завершено" }
        taskIndex = 0
        results.clear()
        current = START_DB
        return snapshot(active = true, stage = HearingCalibrationStage.HEARING_TEST)
    }

    fun updateLevel(dbValue: Int): HearingCalibrationState {
        check(taskIndex < tasks.size) { "Калибровка уже завершена" }
        current = closestDetectValue(dbValue)
        return snapshot(active = true, stage = HearingCalibrationStage.HEARING_TEST)
    }

    fun confirmLevel(dbValue: Int = current): HearingCalibrationState {
        check(taskIndex < tasks.size) { "Калибровка уже завершена" }
        current = closestDetectValue(dbValue)
        val (ear, frequency) = tasks[taskIndex]
        results += HearingThreshold(ear, frequency, closestResultValue(current))
        taskIndex++
        if (taskIndex >= tasks.size) {
            return snapshot(active = false, stage = HearingCalibrationStage.COMPLETE)
        }
        current = START_DB
        return snapshot(active = true, stage = HearingCalibrationStage.HEARING_TEST)
    }

    fun cancel() = HearingCalibrationState()

    private fun snapshot(active: Boolean, stage: HearingCalibrationStage): HearingCalibrationState {
        val task = tasks.getOrNull(taskIndex)
        return HearingCalibrationState(
            active = active,
            stage = stage,
            currentEar = task?.first,
            currentFrequencyId = task?.second,
            currentDbValue = current,
            completedSteps = results.size,
            thresholds = results.toList(),
            earScanUid = earScanUid,
            earScanResult = earScanResult?.copyOf(),
        )
    }

    private fun closestDetectValue(value: Int): Int = DETECT_VALUES.minBy { kotlin.math.abs(it - value) }

    private fun closestResultValue(value: Int): Int = RESULT_VALUES.minBy { kotlin.math.abs(it - value) }

    companion object {
        val DETECT_VALUES = listOf(-120, -88, -55, -52, -49, -45, -41, -38, -35, -30, -25, -22, -19, -15, -11, -8, -5, -1, 3, 5, 7, 10, 13, 15, 17)
        val RESULT_VALUES = listOf(-55, -49, -41, -35, -25, -19, -11, -5, 3, 7, 13, 17)
        const val MIN_DB = -55
        const val MAX_DB = 17
        const val START_DB = -25
        val START_INDEX: Int = DETECT_VALUES.indexOf(START_DB)
    }
}
