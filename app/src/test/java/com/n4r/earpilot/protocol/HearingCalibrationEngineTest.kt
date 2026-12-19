package com.n4r.earpilot.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HearingCalibrationEngineTest {
    @Test
    fun `golden sound scans ear canal then covers six frequencies for both ears`() {
        val engine = HearingCalibrationEngine()
        val uid = 0x10203040
        var state = engine.startEarCanalScan(uid)
        assertEquals(HearingCalibrationStage.EAR_CANAL_SCAN, state.stage)
        state = engine.completeEarCanalScan(EarCanalScanResult(1, uid, byteArrayOf(7, 8)))
        assertEquals(HearingCalibrationStage.EAR_CANAL_SCAN_COMPLETE, state.stage)
        state = engine.startHearingTest()
        repeat(12) {
            state = engine.updateLevel(-20)
            state = engine.confirmLevel()
        }

        assertFalse(state.active)
        assertEquals(HearingCalibrationStage.COMPLETE, state.stage)
        assertEquals(12, state.thresholds.size)
        assertEquals((1..6).toList(), state.thresholds.filter { it.ear == HearingEar.LEFT }.map { it.frequencyId })
        assertEquals((1..6).toList(), state.thresholds.filter { it.ear == HearingEar.RIGHT }.map { it.frequencyId })
        assertTrue(state.thresholds.all { it.dbValue == -19 })
    }

    @Test
    fun `ear canal codec uses big endian uid and parses little endian result length`() {
        val uid = 0x10203040
        assertArrayEquals(byteArrayOf(4, 1, 0x10, 0x20, 0x30, 0x40), EarCanalScanCodec.startPayload(uid))
        assertArrayEquals(byteArrayOf(4, 0, 0x10, 0x20, 0x30, 0x40), EarCanalScanCodec.stopPayload(uid))

        val parsed = EarCanalScanCodec.parseNotification(
            byteArrayOf(14, 1, 3, 0, 9, 8, 7, 0x10, 0x20, 0x30, 0x40),
        )

        assertEquals(1, parsed?.action)
        assertEquals(uid, parsed?.uid)
        assertArrayEquals(byteArrayOf(9, 8, 7), parsed?.data)
    }

    @Test
    fun `ear canal scan accepts headset generated result uid`() {
        val engine = HearingCalibrationEngine()
        val requestedUid = 0x10203040
        engine.startEarCanalScan(requestedUid)

        val state = engine.completeEarCanalScan(
            EarCanalScanResult(action = 3, uid = 24, data = byteArrayOf(9, 8, 7)),
        )

        assertEquals(HearingCalibrationStage.EAR_CANAL_SCAN_COMPLETE, state.stage)
        assertEquals(requestedUid, state.earScanUid)
        assertArrayEquals(byteArrayOf(9, 8, 7), state.earScanResult)
    }

    @Test
    fun `regular audition uses an empty transient profile`() {
        val payload = HearingProfileCodec.previewPayload(HearingPreviewMode.ORIGINAL, completeThresholds())

        assertArrayEquals(byteArrayOf(1, 0, 0, 0, 0, 0), payload)
    }

    @Test
    fun `personalized audition contains all twelve threshold triplets and zero uid`() {
        val thresholds = completeThresholds()
        val payload = HearingProfileCodec.previewPayload(HearingPreviewMode.PERSONALIZED, thresholds)

        assertEquals(42, payload.size)
        assertEquals(1, payload[0].toInt())
        assertEquals(12, payload[1].toInt())
        thresholds.forEachIndexed { index, threshold ->
            val offset = 2 + index * 3
            assertEquals(threshold.ear.rawValue, payload[offset].toInt())
            assertEquals(threshold.frequencyId, payload[offset + 1].toInt())
            assertEquals(threshold.dbValue, payload[offset + 2].toInt())
        }
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), payload.copyOfRange(38, 42))
        assertArrayEquals(byteArrayOf(2), HearingProfileCodec.stopPreviewPayload())
    }

    @Test
    fun `chart strength is bounded and rises with threshold`() {
        val quiet = HearingThreshold(HearingEar.LEFT, 1, HearingCalibrationEngine.MIN_DB)
        val modest = HearingThreshold(HearingEar.LEFT, 1, HearingCalibrationEngine.MIN_DB + 5)
        val loud = HearingThreshold(HearingEar.LEFT, 1, HearingCalibrationEngine.MAX_DB)

        assertEquals(0f, HearingProfileCodec.correctionStrength(quiet), 0f)
        assertEquals(1f, HearingProfileCodec.correctionStrength(loud), 0f)
        assertEquals(0f, HearingProfileCodec.visualCorrectionStrength(quiet), 0f)
        assertEquals(1f, HearingProfileCodec.visualCorrectionStrength(loud), 0f)
        assertTrue(
            HearingProfileCodec.visualCorrectionStrength(modest) >
                HearingProfileCodec.correctionStrength(modest),
        )
    }

    @Test
    fun `profile library round trips names selection and thresholds`() {
        val profile = HearingProfile(
            uid = 0x10203040,
            name = "Профиль | поездка",
            createdAtMillis = 123456789L,
            thresholds = completeThresholds(),
        )

        val decoded = HearingProfileLibraryCodec.decode(
            HearingProfileLibraryCodec.encode(HearingProfileLibrary(listOf(profile), profile.uid)),
        )

        assertEquals(profile.uid, decoded.selectedUid)
        assertEquals(profile, decoded.profiles.single())
        val apply = HearingProfileCodec.applyPayload(profile)
        assertEquals(3, apply[0].toInt())
        assertArrayEquals(byteArrayOf(0x10, 0x20, 0x30, 0x40), apply.copyOfRange(38, 42))
    }

    @Test
    fun `hearing report contains low middle and high ranges for both ears`() {
        val report = HearingReportAnalyzer.analyze(completeThresholds())

        assertEquals(HearingBand.entries, report.map { it.band })
        assertTrue(report.all { it.leftCorrectionPercent in 0..100 })
        assertTrue(report.all { it.rightCorrectionPercent in 0..100 })
    }

    private fun completeThresholds(): List<HearingThreshold> =
        HearingEar.entries.flatMap { ear ->
            (1..6).map { frequency -> HearingThreshold(ear, frequency, -40 + frequency) }
        }
}
