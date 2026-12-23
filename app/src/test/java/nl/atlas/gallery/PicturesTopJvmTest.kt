package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CompletableDeferred
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * #1681 in the real MainActivity: at its very top Pictures stays there when the library changes,
 * with its large header, at every size. A page whose photos are all gone goes on with the next ones.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PicturesTopJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val app get() = RuntimeEnvironment.getApplication()

    /** Enough to scroll at every size; the year alone shows more than a thousand at once. */
    private val pictures = CopyOnWriteArrayList<FakePicture>()
    private val scan = CompletableDeferred<Unit>()

    private val library = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                val count = if ("YEAR" in description.methodName) 1_500 else 400
                pictures += List(count) { step -> FakePicture("IMG_1681_${step + 1}.png",
                    if (step % 10 == 9) "Pictures/$SECRET/" else "Pictures/ATLAS-Top/",
                    NEWEST - step * 7_200_000L, COLORS[step % COLORS.size]) }
                base.evaluate()
            }
        }
    }

    /** The method name says what is there when the app starts: `…saved<STOP>`, `…hiddenFolder`, `…cached`. */
    private val session = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                val name = description.methodName
                app.getSharedPreferences("atlas_featuregrid_density", Context.MODE_PRIVATE).edit().clear().apply {
                    Regex("saved([A-Z]+)").find(name)?.let { putString("photos.zoom.v1", it.groupValues[1]) }
                }.commit()
                if (name.endsWith("hiddenFolder")) app.getSharedPreferences("atlas_album_order", Context.MODE_PRIVATE)
                    .edit().putString("hidden", "external_primary\u0001Pictures/$SECRET/").commit()
                val cache = File(app.noBackupFilesDir, "gallery-inventory.bin")
                if (name.endsWith("cached")) {
                    GalleryInventoryCacheFile(cache).write(readGalleryMediaGrant(app), GalleryRepository(app).load())
                    PicturesScanTestSeam.hook = { scan.await() }
                }
                try { base.evaluate() } finally {
                    PicturesScanTestSeam.hook = null
                    cache.delete()
                }
            }
        }
    }

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(library).around(FakeMediaLibrary(pictures)).around(session).around(compose)

    @Test fun onePhotoPerRow_savedORIGINAL() = staysAtItsTop()
    @Test fun largeRows_savedLARGE() = staysAtItsTop()
    @Test fun mediumRows_savedMEDIUM() = staysAtItsTop()
    @Test fun sevenColumns_savedSMALL() = staysAtItsTop()
    @Test fun twelveColumns_savedMONTH() = staysAtItsTop()
    @Test fun theYear_savedYEAR() = staysAtItsTop()

    private fun staysAtItsTop() {
        opened()
        val top = look()
        assertEquals("the page starts at its top", 0f, top.scroll, 0f)
        assertTrue("and can scroll, so staying means something", scrollRange().maxValue() > 0f)
        change("a scan that finds nothing new") { }
        assertEquals("after a scan that finds nothing new", top, look())
        val last = pictures.size
        change("a new photo") { pictures += FakePicture("IMG_1681_new.png", "Pictures/ATLAS-Top/", NEWEST + 60_000L, COLORS[0]) }
        assertEquals("after a new photo", top, look())
        assertTrue("which is in view", tiles().any { it.first.contains("-media-${last + 1}") && it.second.bottom > top.header })
        change("a photo less") { pictures[4] = pictures[4].copy(deleted = true) }
        assertEquals("after a photo is deleted", top, look())
    }

    /** The page is drawn from the cache, not kept back until the scan has ended; the scan's newer photos follow at the top. */
    @Test fun theCachedPageDoesNotWaitForTheScan_cached() {
        waitFor("the photos, while the scan still runs") { tiles().size >= 8 }
        assertTrue("the scan is still held", vm.busy.value && vm.publishedInventory.value.fromCache)
        frames(40)
        val top = look()
        val last = pictures.size
        pictures += FakePicture("IMG_1681_new.png", "Pictures/ATLAS-Top/", NEWEST + 60_000L, COLORS[0])
        scan.complete(Unit)
        waitFor("the new photo") { tiles().any { it.first.contains("-media-${last + 1}") } }
        frames(60)
        assertEquals(top, look())
    }

    /** Someone who deletes every photo on the screen goes on with the photos that followed them. */
    @Test fun allPhotosInViewGoneFromTheRows_savedMEDIUM() = allInViewGone(ROWS)
    @Test fun allPhotosInViewGoneFromTheSquares_savedSMALL() = allInViewGone(SQUARES)

    private fun allInViewGone(tag: String) {
        opened()
        compose.onNodeWithTag(tag).performScrollToIndex(if (tag == ROWS) 40 else 150)
        frames(40)
        val gone = tiles().map { id(it.first) }
        assertTrue("far down: $gone", gone.min() > 60)
        change("no photo of them left") { for (id in gone) pictures[id - 1] = pictures[id - 1].copy(deleted = true) }
        val shown = tiles().map { id(it.first) }
        assertTrue("the photos after $gone: $shown", gone.max() + 1 in shown && shown.none { it in gone || it < gone.min() - 30 })
    }

    /** Between the new order and the photos without the hidden folder, the library is not empty. */
    @Test fun aNewOrderNeverSaysNoPhotos_hiddenFolder() {
        opened()
        var waiting = 0
        // Frame by frame: a look that lets the app go on first misses what one frame shows.
        compose.mainClock.autoAdvance = false
        for (round in 1..4) {
            compose.onNodeWithTag("atlas-photos-sort-direction", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.OnClick)
            for (frame in 1..30) {
                compose.mainClock.advanceTimeByFrame()
                assertTrue("'No photos yet' in frame $frame of change $round", !exists(hasTestTag("atlas-pictures-empty")))
                if (tiles().isEmpty()) waiting++
                Thread.sleep(2)
            }
        }
        compose.mainClock.autoAdvance = true
        assertTrue("some frames had no photos yet", waiting > 0)
        waitFor("the photos in the new order") { tiles().size >= 8 }
    }

    private data class Look(val header: Float, val heading: Rect, val scroll: Float)

    /** The header's height, the first heading and the scroll: what a page that moved shows first. */
    private fun look() = Look(bounds(HEADER).height, headings().minBy { it.top }, scrollRange().value())

    private val vm get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    private fun opened() {
        waitFor("the photos") { tiles().size >= 2 }
        waitFor("the first scan") { !vm.busy.value && !vm.publishedInventory.value.fromCache }
        frames(60)
    }

    /** [edit] in the library, scanned and shown. */
    private fun change(what: String, edit: () -> Unit) {
        val shown = shownNewer()
        edit()
        compose.runOnUiThread { vm.refresh() }
        waitFor("$what on the page") { shownNewer() > shown && !vm.busy.value }
        frames(60)
    }

    private fun shownNewer() = ShadowLog.getLogsForTag("ATLAS_HOLD").count { "#1681 kept epoch" in it.msg }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    private fun waitFor(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + 60_000_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached: $what; busy ${vm.busy.value}, " +
                "epoch ${vm.publishedInventory.value.epoch}, tiles ${tiles().take(4)}")
            frames(1)
        }
    }

    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun scrollRange() = compose.onNode(hasTestTag(ROWS) or hasTestTag(SQUARES)).fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange]
    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun headings() = tagged { it == "atlas-day-heading" || it.startsWith("atlas-timeline-header") }.map { it.second }
    private fun tiles() = tagged { it.startsWith("atlas-timeline-media-") || it.startsWith("atlas-ratio-media-") }
    private fun id(tag: String) = tag.substringAfter("-media-").substringBefore("-").toInt()

    private fun tagged(tag: (String) -> Boolean): List<Pair<String, Rect>> = compose.onAllNodes(
        SemanticsMatcher("tag") { tag(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) }, useUnmergedTree = true)
        .fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }.map { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }

    private companion object {
        const val NEWEST = 1_790_000_000_000L
        const val SECRET = "ATLAS-Secret"
        const val ROWS = "atlas-ratio-gallery"
        const val SQUARES = "atlas-timeline-grid"
        const val HEADER = "atlas-scrolling-header"
        val COLORS = intArrayOf(0xFF2F7F86.toInt(), 0xFFB5653A.toInt(), 0xFF6A8F3C.toInt(), 0xFF7A5C9E.toInt())
    }
}
