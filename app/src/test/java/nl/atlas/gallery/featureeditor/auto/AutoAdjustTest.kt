package nl.atlas.gallery.featureeditor.auto

import nl.atlas.gallery.featureeditor.engine.AdjustParam
import nl.atlas.gallery.featureeditor.render.AdjustValues
import nl.atlas.gallery.featureeditor.render.ColourOps
import nl.atlas.gallery.featureeditor.render.ColourScience
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoAdjustTest {
    @Test fun darkAndBrightHistogramsMoveExposureTowardMiddleGrey() {
        val dark = values(AutoAdjust.suggest(gradient(0, 100)))
        val bright = values(AutoAdjust.suggest(gradient(155, 255)))
        assertTrue(dark.getValue(AdjustParam.EXPOSURE) > 0.15)
        assertTrue(dark.getValue(AdjustParam.HIGHLIGHTS) > 0.1)
        assertTrue(bright.getValue(AdjustParam.EXPOSURE) < -0.15)
        assertTrue(bright.getValue(AdjustParam.SHADOWS) < -0.1)
    }

    @Test fun renderedGradientsMoveCloserToMiddleGrey() {
        for (range in listOf(0..100, 155..255)) {
            val controls = AdjustValues()
            for (op in AutoAdjust.suggest(gradient(range.first, range.last))) {
                controls.values[op.param.ordinal] = op.value.toFloat()
            }
            val corrected = range.map { level ->
                val pixel = FloatArray(3) { ColourScience.decode(level / 255f) }
                ColourOps.apply(controls, pixel, nx = 0.5f, ny = 0.5f)
                ColourScience.encode(pixel[0]).coerceIn(0f, 1f)
            }.average()
            val original = range.average() / 255.0
            assertTrue("$original to $corrected", kotlin.math.abs(corrected - 0.5) < kotlin.math.abs(original - 0.5))
        }
    }

    @Test fun solidMiddleGreyNeedsNoCorrection() {
        AutoAdjust.suggest(channelStats(128, 128, 128)).forEach { assertEquals(0.0, it.value, 0.025) }
    }

    @Test fun neutralFullGradientNeedsAlmostNoCorrection() {
        values(AutoAdjust.suggest(gradient(0, 255))).values.forEach { assertEquals(0.0, it, 0.025) }
    }

    @Test fun colourCastsReceiveOpposingTemperatureAndTint() {
        val cool = channelStats(red = 90, green = 128, blue = 180)
        val green = channelStats(red = 128, green = 180, blue = 128)
        assertTrue(values(AutoAdjust.suggest(cool)).getValue(AdjustParam.TEMPERATURE) > 0.2)
        assertTrue(values(AutoAdjust.suggest(green)).getValue(AdjustParam.TINT) > 0.2)
    }


    @Test fun greenHeavyTintSuggestionMovesRendererPixelTowardNeutral() {
        val tint = values(AutoAdjust.suggest(channelStats(128, 180, 128))).getValue(AdjustParam.TINT)
        assertTrue(tint > 0.0)
        val pixel = floatArrayOf(0.5f, 0.7f, 0.5f)
        val originalImbalance = kotlin.math.abs(pixel[1] - (pixel[0] + pixel[2]) / 2f)
        val controls = nl.atlas.gallery.featureeditor.render.AdjustValues(
            FloatArray(AdjustParam.entries.size).also { it[AdjustParam.TINT.ordinal] = tint.toFloat() }
        )
        nl.atlas.gallery.featureeditor.render.ColourOps.apply(controls, pixel, nx = 0.5f, ny = 0.5f)
        val correctedImbalance = kotlin.math.abs(pixel[1] - (pixel[0] + pixel[2]) / 2f)
        assertTrue("Positive tint must reduce a green cast", correctedImbalance < originalImbalance)
    }

    @Test fun operationsAreStableBoundedAndDeterministic() {
        val stats = channelStats(0, 255, 0)
        val first = AutoAdjust.suggest(stats)
        assertEquals(first, AutoAdjust.suggest(stats))
        assertEquals(listOf("auto-exposure", "auto-contrast", "auto-highlights", "auto-shadows", "auto-temperature", "auto-tint"), first.map { it.id })
        first.forEach { assertTrue(it.value.isFinite() && it.value in it.param.min..it.param.max) }
    }

    @Test fun statisticsCopyInputAndRejectInvalidData() {
        val bins = LongArray(256).also { it[127] = 4 }
        val stats = ToneStatistics(bins, bins, bins)
        bins[127] = 0
        assertEquals(4, stats.red[127])
        assertFails { ToneStatistics(LongArray(255), LongArray(256), LongArray(256)) }
        assertFails { ToneStatistics(LongArray(256), LongArray(256), LongArray(256)) }
        assertFails { ToneStatistics(LongArray(256).also { it[0] = -1 }, LongArray(256), LongArray(256)) }
        assertFails { ToneStatistics(LongArray(256).also { it[0] = 1 }, LongArray(256).also { it[0] = 2 }, LongArray(256).also { it[0] = 1 }) }
        assertFails { ToneStatistics.fromRgb(ByteArray(5), 1, 2) }
    }

    private fun gradient(min: Int, max: Int): ToneStatistics {
        val bins = LongArray(256)
        for (value in min..max) bins[value] = 10
        return ToneStatistics(bins, bins, bins)
    }

    private fun channelStats(red: Int, green: Int, blue: Int): ToneStatistics {
        fun at(value: Int) = LongArray(256).also { it[value] = 1_000 }
        return ToneStatistics(at(red), at(green), at(blue))
    }

    private fun values(operations: List<nl.atlas.gallery.featureeditor.engine.EditOperation.Adjust>) =
        operations.associate { it.param to it.value }

    private fun assertFails(block: () -> Unit) {
        try { block(); throw AssertionError("Expected IllegalArgumentException") } catch (_: IllegalArgumentException) { }
    }
}
