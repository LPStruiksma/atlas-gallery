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

    @Test fun tracksCatalogueAcrossTicketsAndKeepsLaterEligibleVsyncs() {
        val records = mutableListOf<String>()
        val trace = StartupPhaseTrace(42, 900, { 911_000_123L }) { records.add(it) }
        val grant = GalleryMediaGrant(true, true, false)
        val cache = GalleryPublishedInventory(0, emptyList(), grant, fromCache = true)
        val confirmed = cache.refreshedWith(2, cache.items, grant)
        trace.inventory(StartupPhase.OBSERVED, GalleryPublishedInventory(0, emptyList()))
        trace.inventory(StartupPhase.PUBLISHED, cache)
        trace.inventory(StartupPhase.OBSERVED, cache)
        trace.inventory(StartupPhase.OBSERVED, cache)
        trace.inventory(StartupPhase.FRESH, confirmed)
        trace.inventory(StartupPhase.OBSERVED, confirmed)
        trace.inventory(StartupPhase.DRAW, cache, 76)
        trace.inventory(StartupPhase.DRAW, confirmed, 77)
        trace.mark(StartupPhase.COMPLETE, 77)
        trace.inventory(StartupPhase.REFRESH, confirmed)
        trace.inventory(StartupPhase.DRAW, confirmed, 78)
        assertEquals(8, records.size)
        assertTrue(records[1].endsWith("ticket=0 catalogue=0"))
        assertTrue(records[3].endsWith("ticket=2 catalogue=0"))
        assertTrue(records[4].endsWith("vsync_ns=76 ticket=0 catalogue=0"))
        assertTrue(records[5].endsWith("vsync_ns=77 ticket=2 catalogue=0"))
        assertTrue(records.last().contains("phase=refresh "))
    }

    @Test fun disabledProbeDoesNotReadInventoryOrSampleTime() {
        val trace = if (perfA1Enabled(true, { true }, { false })) {
            StartupPhaseTrace(42, 900, { error("clock") }) { error("log") }
        } else null
        trace?.inventory(StartupPhase.OBSERVED, error("inventory"))
        trace?.milestone(StartupPhase.SCAN, 1)
        trace?.tile(error("ticket"), 0)
    }

    @Test fun synchronousLayersKeepTheirOwnTileAndStopAtFirstContentDraw() {
        for (layer in listOf(StartupTile.FALLBACK, StartupTile.MICRO)) {
            val records = mutableListOf<String>()
            val trace = StartupPhaseTrace(42, 900, { 911_000_123L }) { records.add(it) }
            val tile = checkNotNull(trace.tile(0, 0))
            tile.available(layer)
            tile.available(layer)
            tile.event(TileStage.APPLY)
            trace.milestone(StartupPhase.DECODED, 0, 0, photo = PhotoDraw(4, tile, layer, 0))
            tile.loading(StartupTile.SHARP)
            assertEquals(null, trace.tile(1, 0))
            assertEquals(4, records.size)
            assertTrue(records[0].startsWith("event=tile stage=compose pid=42 origin_ms=900 elapsed_ns=11000123 "))
            assertTrue(records[1].contains("stage=available "))
            assertTrue(records.last().endsWith("ticket=0 catalogue=0 tile=1 layer=$layer generation=0"))
        }
    }

    @Test fun confirmedDrawKeepsOriginalTileAndLatestSharpAttempt() {
        val records = mutableListOf<String>()
        var time = 900_000_000L
        val trace = StartupPhaseTrace(42, 900, { ++time }) { records.add(it) }
        val other = checkNotNull(trace.tile(0, 0))
        val tile = checkNotNull(trace.tile(0, 0))
        other.loading(StartupTile.SHARP)
        tile.loading(StartupTile.SHARP)
        other.sharpSucceeded()
        other.event(TileStage.DISPOSE)
        trace.milestone(StartupPhase.APPLIED, 0, 0)
        tile.loading(StartupTile.SHARP)
        tile.sharpSucceeded()
        assertFalse(records.any { "phase=decoded" in it })
        val photo = PhotoDraw(4, tile, StartupTile.SHARP, tile.sharpSuccess)
        trace.milestone(StartupPhase.DECODED, 1, 0, photo = photo)
        trace.milestone(StartupPhase.DECODED, 1, 0, photo = PhotoDraw(4, other, 3, 1))
        assertTrue(records[8].endsWith("ticket=0 catalogue=0 tile=2 layer=3 generation=2"))
        assertTrue(records.last().endsWith("ticket=1 catalogue=0 tile=2 layer=3 generation=2"))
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
