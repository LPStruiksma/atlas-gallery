package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.util.Locale
import nl.atlas.gallery.featureinsights.InsightsRow
import nl.atlas.gallery.featureinsights.InsightsScope
import nl.atlas.gallery.featureinsights.InsightsType
import nl.atlas.gallery.featureinsights.InsightsUiState
import nl.atlas.gallery.featureinsights.LibraryInsights
import nl.atlas.gallery.featureinsights.LibraryInsightsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * JVM-4 (#1306): pilot of full-screen JVM renders. The production [LibraryInsightsScreen] is
 * captured unchanged, light and dark, in two states: `Ready` with a coherent synthetic snapshot
 * and `Failed(lastKnown = null)`. Record only; no golden comparison. The visible viewport is the
 * scope, not the whole scrollable list. Synthetic numbers only, no MediaStore or library access.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class JvmScreenshotInsightsTest {

    @Test
    fun recordsReadyAndFailedInsightsInLightAndDark() {
        val t0 = System.nanoTime()
        val ready = jvmScreenshot("jvm-insights-ready") { Screen(InsightsUiState.Ready(SAMPLE)) }
        val t1 = System.nanoTime()
        val failed = jvmScreenshot("jvm-insights-failed") { Screen(InsightsUiState.Failed(lastKnown = null)) }
        val t2 = System.nanoTime()
        println("JVM-4 capture cost: ready pair ${(t1 - t0) / 1_000_000} ms, failed pair ${(t2 - t1) / 1_000_000} ms")

        val images = mapOf(
            "ready-light" to decode(ready.light), "ready-dark" to decode(ready.dark),
            "failed-light" to decode(failed.light), "failed-dark" to decode(failed.dark),
        )
        for ((label, image) in images) {
            assertEquals("$label width", JVM_SCREENSHOT_WIDTH_PX, image.width)
            assertEquals("$label height", JVM_SCREENSHOT_HEIGHT_PX, image.height)
        }
        for ((a, b) in listOf(
            "ready-light" to "ready-dark", "failed-light" to "failed-dark",
            "ready-light" to "failed-light", "ready-dark" to "failed-dark",
        )) {
            val differing = countDifferingPixels(images.getValue(a), images.getValue(b))
            assertTrue("$a and $b must differ; differing pixels = $differing", differing > MIN_DIFFERING_PIXELS)
        }
    }

    private fun decode(file: File): Bitmap {
        assertTrue(
            "missing capture ${file.absolutePath}; directory holds ${file.parentFile?.list()?.sorted()}",
            file.isFile,
        )
        val image = BitmapFactory.decodeFile(file.absolutePath)
        assertNotNull("not a decodable PNG: ${file.absolutePath} (${file.length()} bytes)", image)
        return image
    }

    private fun countDifferingPixels(a: Bitmap, b: Bitmap): Int {
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return pa.indices.count { pa[it] != pb[it] }
    }

    private companion object {
        /** Text-only differences between two states still change far more than this many pixels. */
        const val MIN_DIFFERING_PIXELS = 10_000

        const val GB = 1_000_000_000L

        fun folder(name: String, bytes: Long, count: Int) =
            InsightsRow(InsightsScope.Folder("external_primary", "Pictures/$name/"), name, "Pictures/$name/", bytes, count,
                videos = count / 9)

        fun type(type: InsightsType, bytes: Long, count: Int) =
            InsightsRow(InsightsScope.Type(type), type.label, null, bytes, count,
                videos = if (type == InsightsType.VIDEOS) count else 0)

        fun year(year: Int?, bytes: Long, count: Int) =
            InsightsRow(InsightsScope.Year(year), year?.toString() ?: "Unknown date", null, bytes, count, videos = count / 9)

        /**
         * Coherent synthetic snapshot: folders, Photos + Videos, and years each sum to the total
         * bytes and count; Screenshots matches its folder; RAW is a subgroup of Photos.
         */
        val SAMPLE = LibraryInsights(
            totalBytes = 48_200_000_000L, totalCount = 12_305,
            videoDurationMillis = (19 * 60 + 24) * 60_000L, videoDurationExact = true,
            folders = listOf(
                folder("Camera", 25_400_000_000L, 6_920), folder("Downloads", 8_900_000_000L, 2_100),
                folder("Café Ünï", 5_900_000_000L, 395), folder("WhatsApp", 4_300_000_000L, 1_510),
                folder("Screenshots", 2_100_000_000L, 980), folder("Edited", 1_600_000_000L, 400),
            ),
            types = listOf(
                type(InsightsType.PHOTOS, 34_800_000_000L, 11_800), type(InsightsType.VIDEOS, 13_400_000_000L, 505),
                type(InsightsType.SCREENSHOTS, 2_100_000_000L, 980), type(InsightsType.RAW, 4_700_000_000L, 210),
            ),
            years = listOf(
                year(2026, 12 * GB, 3_100), year(2025, 15 * GB, 4_000), year(2024, 9 * GB, 2_900),
                year(2023, 7 * GB, 1_900), year(2022, 4_600_000_000L, 300), year(null, 600_000_000L, 105),
            ),
        )
    }
}

@androidx.compose.runtime.Composable
private fun Screen(state: InsightsUiState) {
    LibraryInsightsScreen(state = state, onBack = {}, onOpenRow = {}, onRetry = {}, locale = Locale.US)
}
