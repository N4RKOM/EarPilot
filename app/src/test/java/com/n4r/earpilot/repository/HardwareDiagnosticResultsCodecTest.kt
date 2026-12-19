package com.n4r.earpilot.repository

import com.n4r.earpilot.protocol.HardwareDiagnosticResult
import org.junit.Test
import org.junit.Assert.assertEquals

class HardwareDiagnosticResultsCodecTest {
    @Test
    fun roundTripsResults() {
        val results = listOf(HardwareDiagnosticResult(2, 2), HardwareDiagnosticResult(13, -52))
        assertEquals(results, HardwareDiagnosticResultsCodec.decode(HardwareDiagnosticResultsCodec.encode(results)))
    }

    @Test
    fun skipsMalformedAndUnknownEntries() {
        val decoded = HardwareDiagnosticResultsCodec.decode("2,2;x,1;99,1;3;4,5,6;5,15")
        assertEquals(listOf(2, 5), decoded.map { it.featureId })
    }

    @Test
    fun emptyStringGivesNoResults() {
        assertEquals(emptyList<HardwareDiagnosticResult>(), HardwareDiagnosticResultsCodec.decode(""))
    }
}
