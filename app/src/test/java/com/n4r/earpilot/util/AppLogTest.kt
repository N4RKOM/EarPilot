package com.n4r.earpilot.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogTest {
    @Test
    fun `raw capture is disabled by default`() {
        val log = AppLog()

        log.rawRx("01 02")
        log.rawTx("03 04")
        log.info("ready")

        assertEquals(listOf("INFO"), log.entries.value.map(LogEntry::direction))
    }

    @Test
    fun `disabling capture purges raw entries but keeps service messages`() {
        val log = AppLog()
        log.setRawCaptureEnabled(true)
        log.rawRx("01 02")
        log.info("ready")
        log.rawTx("03 04")

        log.setRawCaptureEnabled(false)

        assertEquals(listOf("INFO"), log.entries.value.map(LogEntry::direction))
    }

    @Test
    fun `export excludes raw entries unless explicitly allowed`() {
        val log = AppLog()
        log.setRawCaptureEnabled(true)
        log.rawRx("01 02")
        log.info("ready")

        val safeExport = log.exportText()
        val diagnosticExport = log.exportText(includeRaw = true)

        assertFalse(safeExport.contains("01 02"))
        assertTrue(safeExport.contains("ready"))
        assertTrue(diagnosticExport.contains("01 02"))
    }

    @Test
    fun `bounded append retains newest entries in order with one target list`() {
        val initial = listOf(1, 2, 3, 4)

        val result = appendBounded(initial, entry = 5, limit = 3)

        assertEquals(listOf(3, 4, 5), result)
        assertTrue(result is ArrayList<*>)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `bounded append rejects non-positive capacity`() {
        appendBounded(emptyList<Int>(), entry = 1, limit = 0)
    }
}
