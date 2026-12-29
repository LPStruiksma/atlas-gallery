package nl.atlas.gallery

import nl.atlas.gallery.featuremedia.SharpOutcome
import nl.atlas.gallery.featuremedia.TileImageProbe
import nl.atlas.gallery.featuremedia.TileLayer
import org.junit.Assert.*
import org.junit.Test

class ThumbnailBenchmarkStatsTest {
    @Test fun firstSampleNeverContaminatesWarmPercentiles() {
        val samples = listOf(50_000L) + (1L..20L).map { it * 1_000L }
        val summary = summarizeThumbnailBenchmark(samples)
        assertEquals(50_000L, summary.firstNs)
        assertEquals(20, summary.warmCount)
        assertEquals(10_000L, summary.warmP50Ns)
        assertEquals(19_000L, summary.warmP95Ns)
    }

    @Test fun inputOrderAndLargeOutlierDoNotInventAverages() {
        val warm = (1L..19L).map { it * 100L } + 5_000_000L
        val stats = summarizeThumbnailBenchmark(listOf(41L) + warm.reversed())
        assertEquals(41L, stats.firstNs)
        assertEquals(1_000L, stats.warmP50Ns)
        assertEquals(1_900L, stats.warmP95Ns)
        assertEquals(5_000_000L, warm.maxOrNull())
    }

    @Test fun missingFailedOrTooFewSamplesMustNeverProduceMisleadingP95() {
        for (samples in listOf(
            emptyList(), listOf(1L), listOf(1L, 2L),
            listOf(1L, 0L, 2L), listOf(1L, -1L, 2L)
        )) {
            try {
                summarizeThumbnailBenchmark(samples)
                fail("Untrustworthy timing list was accepted")
            } catch (expected: IllegalArgumentException) {
                // A failed decoder is not a successful zero-duration sample.
            }
        }
    }

    @Test fun uniformSuccessfulWarmSeriesReportsSameP50AndP95() {
        val stats = summarizeThumbnailBenchmark(listOf(5L) + List(20) { 777L })
        assertEquals(777L, stats.warmP50Ns)
        assertEquals(777L, stats.warmP95Ns)
    }

    @Test fun microPixelsAreNotASharpTile() {
        val probe = TileImageProbe()
        probe.record("a", isMicroLayer = true, hasImage = true)
        assertTrue(probe.showsImage("a"))
        assertEquals(TileLayer.MICRO_ONLY, probe.layer("a"))
        probe.record("a", isMicroLayer = false, hasImage = true) // loading painter
        probe.recordSharpOutcome("a", SharpOutcome.PENDING)
        assertEquals(TileLayer.MICRO_ONLY, probe.layer("a"))
        probe.recordSharpOutcome("a", SharpOutcome.SUCCESS)
        assertEquals(TileLayer.SHARP, probe.layer("a"))
    }

    @Test fun staleSuccessIsResetAndFailureIsNeverSharp() {
        val probe = TileImageProbe()
        probe.recordSharpOutcome("b", SharpOutcome.SUCCESS)
        probe.recordSharpOutcome("b", SharpOutcome.PENDING) // tile recomposed with a new request
        assertEquals(TileLayer.NONE, probe.layer("b"))
        probe.recordSharpOutcome("b", SharpOutcome.FAILED)
        probe.record("b", isMicroLayer = true, hasImage = true)
        assertEquals(TileLayer.FAILED, probe.layer("b"))
        probe.clear()
        assertEquals(TileLayer.NONE, probe.layer("b"))
    }

    @Test fun painterWithoutSuccessIsAnotherLayer() {
        val probe = TileImageProbe()
        probe.record("c", isMicroLayer = false, hasImage = true)
        assertEquals(TileLayer.OTHER_PAINTER, probe.layer("c"))
    }

    @Test fun fallbackVisibilityCountsAsImageWithDistinctNonSharpLayer() {
        val probe = TileImageProbe()
        // When fallback is displayed, GridTilePreview suppresses the micro request (micro == null).
        probe.record("d", isMicroLayer = true, hasImage = false)
        probe.recordFallback("d", hasImage = true)
        assertTrue(probe.showsImage("d"))
        assertEquals(TileLayer.FALLBACK, probe.layer("d"))

        // Pending sharp request or loading painter must not promote fallback to sharp.
        probe.record("d", isMicroLayer = false, hasImage = true)
        probe.recordSharpOutcome("d", SharpOutcome.PENDING)
        assertEquals(TileLayer.FALLBACK, probe.layer("d"))

        // Sharp success promotes the tile to SHARP; failure classifies as FAILED.
        probe.recordSharpOutcome("d", SharpOutcome.SUCCESS)
        assertEquals(TileLayer.SHARP, probe.layer("d"))
        probe.recordSharpOutcome("d", SharpOutcome.FAILED)
        assertEquals(TileLayer.FAILED, probe.layer("d"))

        // Resetting back to pending and clearing fallback removes fallback state cleanly.
        probe.recordSharpOutcome("d", SharpOutcome.PENDING)
        assertEquals(TileLayer.FALLBACK, probe.layer("d"))
        probe.record("d", isMicroLayer = false, hasImage = false)
        probe.recordFallback("d", hasImage = false)
        assertFalse(probe.showsImage("d"))
        assertEquals(TileLayer.NONE, probe.layer("d"))

        // clear() resets fallback entries as well.
        probe.recordFallback("d", hasImage = true)
        assertEquals(TileLayer.FALLBACK, probe.layer("d"))
        probe.clear()
        assertFalse(probe.showsImage("d"))
        assertEquals(TileLayer.NONE, probe.layer("d"))
    }
}
