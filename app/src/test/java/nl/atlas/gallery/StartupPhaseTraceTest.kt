package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupPhaseTraceTest {
    @Test fun onlyAMarkedEmulatorEnablesTracing() {
        assertFalse(perfA1Enabled({ false }, { error("handset") }))
        assertFalse(perfA1Enabled({ true }, { false }))
        assertTrue(perfA1Enabled({ true }, { true }))
    }

    /** #603: one line per finished step, with the time its thread worked beside the time it took. */
    @Test fun aStepOverTheLibraryIsOneLine() {
        val records = mutableListOf<String>()
        var time = 1_000_000_000L
        var worked = 7_000_000L
        val trace = StartupPhaseTrace(42, 900, { time }, { worked }) { records.add(it) }
        val sorted = trace.stage("sort", { it: List<Int> -> it.size }) {
            time += 12_345_678L
            worked += 10_000_000L
            listOf(3, 1, 2).sorted()
        }
        assertEquals(listOf(1, 2, 3), sorted)
        assertEquals(listOf("event=stage stage=sort pid=42 rows=3 elapsed_ms=12.346 cpu_ms=10.000 began_ms=100.000"),
            records)
        runCatching { trace.stage<Int>("decode", { it }) { error("cancelled") } }
        assertEquals("a step that did not finish has no time", 1, records.size)
    }

    @Test fun withoutATracedStartAStepJustRuns() {
        assertEquals(null, startupTrace)
        assertEquals(5, startupStage("sort", { error("rows") }) { 5 })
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
        val trace = if (perfA1Enabled({ true }, { false })) {
            StartupPhaseTrace(42, 900, { error("clock") }) { error("log") }
        } else null
        trace?.inventory(StartupPhase.OBSERVED, error("inventory"))
        trace?.milestone(StartupPhase.SCAN, 1)
        trace?.tile(error("ticket"), 0)
        trace?.path(PathStage.DAY, error("ticket"), 0, 6)
    }

    @Test fun remembersPublisherAcrossReplacementAndConfirmationWithoutRetainingRows() {
        val records = mutableListOf<String>()
        var time = 900_000_000L
        val trace = StartupPhaseTrace(42, 900, { ++time }) { records.add(it) }
        val day = checkNotNull(trace.path(PathStage.DAY, 0, 0, 6))
        val effect = checkNotNull(day.step(PathStage.CONSTRAINTS)?.step(PathStage.INPUTS)?.step(PathStage.EFFECT))
        val slot = StartupPlanSlot()
        val prefix = Any()
        val attempt = checkNotNull(effect.step(PathStage.PREFIX))
        val work = StartupWork(attempt)
        work.mark(PathStage.WORKER)
        work.mark(PathStage.FINISHED)
        slot.publish(prefix, 6, work.mark(PathStage.RETURNED))
        assertTrue(records.last().endsWith("node=10 parent=9 count=6 total=6 plan=5"))
        val confirmed = checkNotNull(trace.path(PathStage.DAY, 1, 0, 6))
        val rows = checkNotNull(slot.observe(prefix, 6, confirmed))
        assertTrue(records.last().contains("ticket=1 catalogue=0 node=12 parent=10"))
        val other = Any()
        val reused = checkNotNull(confirmed.step(PathStage.REUSED))
        slot.publish(other, 6, reused)
        assertEquals(reused.id, slot.observe(other, 6, confirmed)?.plan)
        val cell = checkNotNull(rows.step(PathStage.ROW)?.step(PathStage.CELL))
        assertEquals(attempt.id, cell.plan)
        val media = checkNotNull(confirmed.step(PathStage.MEDIA, parent = cell.id))
        val tile = checkNotNull(trace.tile(1, 0, media.id))
        assertTrue(records.last().endsWith("media=${media.id}"))
        trace.milestone(StartupPhase.DECODED, 1, 0, photo = PhotoDraw(4, tile, 1, 0))
        assertEquals(null, cell.step(PathStage.MEDIA))
    }

    @Test fun cancelledComputationCannotOwnRetainedRows() {
        val records = mutableListOf<String>()
        val trace = StartupPhaseTrace(42, 900, { 911_000_123L }) { records.add(it) }
        val day = checkNotNull(trace.path(PathStage.DAY, 0, 0, 6))
        val effect = checkNotNull(day.step(PathStage.EFFECT))
        val work = StartupWork(checkNotNull(effect.step(PathStage.COMPLETE)))
        work.mark(PathStage.WORKER)
        effect.step(PathStage.CANCELLED)
        assertTrue(records.last().contains("stage=cancelled "))
        val slot = StartupPlanSlot()
        val rows = checkNotNull(slot.observe(Any(), 6, day))
        assertTrue(records[6].contains("stage=retained "))
        assertEquals(7L, rows.plan)
        assertFalse(records.any { "stage=published " in it })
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

    private fun inputsPath(records: MutableList<String>): Pair<StartupPhaseTrace, StartupPath> {
        var time = 900_000_000L
        val trace = StartupPhaseTrace(42, 900, { time += 1000; time }) { records.add(it) }
        val inputs = checkNotNull(trace.path(PathStage.DAY, 0, 0, 6)?.step(PathStage.CONSTRAINTS)?.step(PathStage.INPUTS))
        return trace to inputs
    }

    @Test fun effectProbeSeparatesDeclarationFromObservedApplication() {
        val records = mutableListOf<String>()
        val (_, inputs) = inputsPath(records)
        val frames = mutableListOf<(Long) -> Unit>()
        val before = StartupEffectProbe(inputs, StartupEffectProbe.Edge.BEFORE) { frames.add(it) }
        val after = StartupEffectProbe(inputs, StartupEffectProbe.Edge.AFTER)
        assertTrue(records.any { "stage=declared " in it && "parent=${inputs.id} " in it })
        assertTrue(records.any { "stage=subcomposed " in it })
        assertFalse(records.any { "stage=launching " in it || "stage=settled " in it })
        before.onRemembered()
        after.onRemembered()
        before.onRemembered()
        assertEquals(1, records.count { "stage=launching " in it })
        assertEquals(1, records.count { "stage=settled " in it })
        assertTrue(records.indexOf(records.first { "stage=launching " in it }) <
            records.indexOf(records.first { "stage=settled " in it }))
    }

    @Test fun abandonedProbeNeverRecordsApplicationAndIsDistinguishedByEdge() {
        val records = mutableListOf<String>()
        val (_, inputs) = inputsPath(records)
        val before = StartupEffectProbe(inputs, StartupEffectProbe.Edge.BEFORE)
        val after = StartupEffectProbe(inputs, StartupEffectProbe.Edge.AFTER)
        before.onAbandoned()
        after.onAbandoned()
        before.onRemembered()
        after.onForgotten()
        assertFalse(records.any { "stage=launching " in it || "stage=settled " in it || "stage=forgotten " in it })
        assertTrue(records.any { "stage=abandoned " in it && "count=1 " in it })
        assertTrue(records.any { "stage=abandoned " in it && "count=2 " in it })
    }

    @Test fun forgottenAfterApplicationMarksReplacementAndStopsFrames() {
        val records = mutableListOf<String>()
        val (_, inputs) = inputsPath(records)
        val posted = mutableListOf<(Long) -> Unit>()
        val before = StartupEffectProbe(inputs, StartupEffectProbe.Edge.BEFORE) { posted.add(it) }
        assertEquals(1, posted.size)
        posted.removeAt(0)(7_000L)
        assertEquals(1, posted.size)
        assertTrue(records.last().endsWith("count=1 total=6 plan=0 vsync_ns=7000"))
        before.onRemembered()
        before.entered()
        posted.removeAt(0)(8_000L)
        assertEquals(0, posted.size)
        assertEquals(1, records.count { "stage=frame " in it })
        before.onForgotten()
        before.onForgotten()
        assertEquals(1, records.count { "stage=forgotten " in it })
    }

    @Test fun framesAreBoundedAndEveryObservationKeepsTheOriginalInputsNode() {
        val records = mutableListOf<String>()
        val (trace, inputs) = inputsPath(records)
        val posted = mutableListOf<(Long) -> Unit>()
        StartupEffectProbe(inputs, StartupEffectProbe.Edge.BEFORE) { posted.add(it) }
        // A recomposition with unchanged keys makes a newer INPUTS node but not a newer probe.
        val newer = checkNotNull(trace.path(PathStage.DAY, 0, 0, 6)?.step(PathStage.INPUTS))
        var guard = 0
        while (posted.isNotEmpty() && guard++ < 10) posted.removeAt(0)(guard * 1000L)
        assertEquals(StartupEffectProbe.MAX_FRAMES, records.count { "stage=frame " in it })
        assertTrue(records.filter { "stage=frame " in it }.all { "parent=${inputs.id} " in it })
        assertFalse(records.any { "parent=${newer.id} " in it })
    }

    @Test fun probeIsSilentOnceTheFirstDecodedDrawStopsTracing() {
        val records = mutableListOf<String>()
        val (trace, inputs) = inputsPath(records)
        trace.milestone(StartupPhase.DECODED, 0, 0)
        val before = records.size
        val probe = StartupEffectProbe(inputs, StartupEffectProbe.Edge.BEFORE)
        probe.onRemembered()
        assertEquals(before, records.size)
    }
}
