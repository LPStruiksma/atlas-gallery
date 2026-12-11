package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import androidx.activity.BackEventCompat
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.withAnimatorScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.ByteArrayOutputStream

/**
 * FLOW-7A (#1592): page motion on the real Activity, light and dark, with
 * deleted-after-test synthetic pictures. Album and Settings open and Back are
 * sampled at 0/25/50/75/100 % of their duration (plus one settled frame); a
 * predictive Back gesture is held at 50 %, cancelled (page and its layout
 * unchanged) and committed (exactly one page back). With animations removed
 * the same open is sampled again and must be a cut. The slab never moves.
 */
@RunWith(Parameterized::class)
class Flow7aPageMotionEvidenceTest(private val dark: Boolean) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "dark={0}")
        fun modes() = listOf(false, true)
        private const val FOLDER = "ATLAS-Flow7a-1592"
    }

    private val mode get() = if (dark) "dark" else "light"
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(12) { if (it % 2 == 0) 120 to 90 else 90 to 120 },
        folderOf = { FOLDER },
        nameOf = { step, _ -> "IMG_FLOW7A_$step.png" },
    )
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark)).around(fixtures).around(compose)

    private val albumCard = hasTestTag("atlas-album-card") and hasText(FOLDER, substring = true) and
        hasContentDescription("Pictures, 12 photos", substring = true)

    @Test fun pageMotion() = withAnimatorScale("1") {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        sample("album-open", push = true, prepare = { openAlbums() }) {
            compose.onNode(albumCard).performClick()
        }
        sample("album-back", push = false, prepare = { openAlbums(); openAlbum() }) {
            compose.onNodeWithTag("atlas-header-back").performClick()
        }
        sample("settings-open", push = true, prepare = { openMenu() }) {
            compose.onNodeWithTag("atlas-library-status").performClick()
        }
        sample("settings-back", push = false, prepare = {
            openMenu()
            compose.onNodeWithTag("atlas-library-status").performClick()
            compose.waitForNode(hasTestTag("atlas-settings-screen"))
        }) {
            compose.onNodeWithTag("atlas-header-back").performClick()
        }
        predictiveBack()
    }

    @Test fun animationsRemovedCut() = withAnimatorScale("0") {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        sample("reduced-album-open", push = true, prepare = { openAlbums() }) {
            compose.onNode(albumCard).performClick()
        }
    }

    /** Hold at 50 %, cancel (nothing changes), then commit (one page back). */
    private fun predictiveBack() {
        resetToPictures()
        openAlbums()
        openAlbum()
        compose.waitForIdle()
        val before = albumLayout()
        val frames = mutableListOf<Bitmap>()
        try {
            compose.mainClock.autoAdvance = false
            onMain { it.onBackPressedDispatcher.dispatchOnBackStarted(edge(0f)) }
            onMain { it.onBackPressedDispatcher.dispatchOnBackProgressed(edge(0.25f)) }
            frames += frameAfter(32L)
            onMain { it.onBackPressedDispatcher.dispatchOnBackProgressed(edge(0.5f)) }
            frames += frameAfter(32L)
            onMain { it.onBackPressedDispatcher.dispatchOnBackCancelled() }
            for (step in listOf(40L, 40L, 40L, 80L)) frames += frameAfter(step)
            publish("predictive-cancel", frames)
        } finally {
            compose.mainClock.autoAdvance = true
            frames.forEach { it.recycle() }
        }
        compose.waitForIdle()
        // A cancel settles back with no state change: same page, same layout.
        compose.waitForNode(hasTestTag("atlas-header-back"))
        assertEquals("album layout after a cancelled Back", before, albumLayout())
        assertTrue("album card must not show after a cancel",
            compose.onAllNodes(albumCard).fetchSemanticsNodes().isEmpty())

        val commit = mutableListOf<Bitmap>()
        try {
            compose.mainClock.autoAdvance = false
            onMain { it.onBackPressedDispatcher.dispatchOnBackStarted(edge(0f)) }
            onMain { it.onBackPressedDispatcher.dispatchOnBackProgressed(edge(0.5f)) }
            commit += frameAfter(32L)
            onMain { it.onBackPressedDispatcher.onBackPressed() }
            for (step in listOf(0L, 60L, 60L, 60L, 120L)) commit += frameAfter(step)
            publish("predictive-commit", commit)
        } finally {
            compose.mainClock.autoAdvance = true
            commit.forEach { it.recycle() }
        }
        // Exactly one pop: back on the Albums list, not further.
        compose.waitForNode(albumCard)
        assertTrue("one Back must not leave Collections",
            compose.onAllNodes(hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-feature-grid"))
                .fetchSemanticsNodes().isEmpty())
    }

    private fun sample(name: String, push: Boolean, prepare: () -> Unit, trigger: () -> Unit) {
        resetToPictures()
        val ms = if (push) 300L else 250L
        val frames = mutableListOf<Bitmap>()
        val slab = mutableListOf<ComposeRect?>()
        try {
            prepare()
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            trigger()
            var previous = 0L
            for (at in listOf(0L, ms / 4, ms / 2, ms * 3 / 4, ms, ms + 100L)) {
                frames += frameAfter(at - previous)
                slab += slabBounds()
                previous = at
            }
            publish(name, frames)
            Log.i("ATLAS_FLOW7A", "$name/$mode: slab ${slab.joinToString()}")
        } catch (failure: Throwable) {
            throw AssertionError("FLOW-7A $name/$mode failed: ${Log.getStackTraceString(failure)}", failure)
        } finally {
            compose.mainClock.autoAdvance = true
            frames.forEach { it.recycle() }
        }
        // The slab is one owner outside the page layer: wherever it shows, it stays put.
        val shown = slab.filterNotNull()
        assertTrue("$name/$mode: slab moved during a page move: $slab", shown.distinct().size <= 1)
    }

    private fun frameAfter(ms: Long): Bitmap {
        if (ms > 0) compose.mainClock.advanceTimeBy(ms)
        return requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) {
            "FLOW-7A: screenshot acquisition failed"
        }
    }

    private fun slabBounds(): ComposeRect? = compose.onAllNodes(hasTestTag("atlas-nav-photos"))
        .fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    /** The album's back button and every media tile, by tag: equal lists mean same page, same scroll. */
    private fun albumLayout(): List<Pair<String, ComposeRect>> = compose.onAllNodes(
        SemanticsMatcher("album back or media tile") { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            tag == "atlas-header-back" || tag.contains("-media-")
        }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }

    private fun edge(progress: Float) = BackEventCompat(4f, 1200f, progress, BackEventCompat.EDGE_LEFT)

    private fun onMain(block: (MainActivity) -> Unit) {
        compose.activityRule.scenario.onActivity(block)
    }

    private fun openAlbums() {
        compose.openAlbumsSection()
        compose.waitForNode(albumCard)
    }

    private fun openAlbum() {
        compose.onNode(albumCard).performClick()
        compose.waitForNode(hasTestTag("atlas-header-back"))
    }

    private fun openMenu() {
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.waitForNode(hasTestTag("atlas-library-status"))
    }

    private fun resetToPictures() {
        compose.mainClock.autoAdvance = true
        repeat(5) {
            if (compose.onAllNodes(hasTestTag("atlas-nav-photos")).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag("atlas-nav-photos").performClick()
                compose.waitForNode(hasTestTag("atlas-timeline-grid") or hasTestTag("atlas-feature-grid"))
                return
            }
            onMain { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
        error("Cannot return to Pictures for FLOW-7A; ${compose.screenDump("reset")}")
    }

    private fun publish(name: String, frames: List<Bitmap>) {
        check(frames.size == 6) { "$name: expected six frames, got ${frames.size}" }
        val tileWidth = 360
        val tileHeight = 780
        val sheet = Bitmap.createBitmap(tileWidth * 3, tileHeight * 2, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(sheet)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            frames.forEachIndexed { index, image ->
                val x = (index % 3) * tileWidth
                val y = (index / 3) * tileHeight
                canvas.drawBitmap(image, null, Rect(x, y, x + tileWidth, y + tileHeight), paint)
            }
            val bytes = ByteArrayOutputStream().use { out ->
                check(sheet.compress(Bitmap.CompressFormat.PNG, 100, out)) { "$name: PNG encoding failed" }
                out.toByteArray()
            }
            writeUiEvidenceFile(uiEvidenceDisplayName("flow7a-$name-$mode.png"), bytes)
        } finally {
            sheet.recycle()
        }
    }
}
