package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupPhaseTraceTest {
    @Test fun onlyMarkedDebugEmulatorEnablesTracing() {
        assertFalse(perfA1Enabled(false, { error("release") }, { error("release") }))
        assertFalse(perfA1Enabled(true, { false }, { error("handset") }))
        assertFalse(perfA1Enabled(true, { true }, { false }))
        assertTrue(perfA1Enabled(true, { true }, { true }))
    }

    @Test fun retainsFirstDrawAndConvertedCompletionWithoutSamplingCallbackTime() {
        val records = mutableListOf<String>()
        val trace = StartupPhaseTrace(42, 900, { 911_000_123L }) { records.add(it) }
        trace.mark(StartupPhase.DRAW, 76)
        trace.mark(StartupPhase.DRAW, 77)
        trace.mark(StartupPhase.COMPLETE, 76, nowNs = 920_000_100L)
        assertEquals(listOf(
            "event=startup phase=draw pid=42 origin_ms=900 elapsed_ns=11000123 vsync_ns=76",
            "event=startup phase=complete pid=42 origin_ms=900 elapsed_ns=20000100 vsync_ns=76"
        ), records)
    }

    @Test fun incompleteAndReversedEventsStayRawForHostDiagnosis() {
        val records = mutableListOf<String>()
        val trace = StartupPhaseTrace(9, 1, { 999_999L }) { records.add(it) }
        trace.mark(StartupPhase.IO, nowNs = 2_000_000L)
        trace.mark(StartupPhase.READ)
        assertEquals(2, records.size)
        assertTrue(records.last().contains("phase=read pid=9 origin_ms=1 elapsed_ns=-1 "))
    }
}
