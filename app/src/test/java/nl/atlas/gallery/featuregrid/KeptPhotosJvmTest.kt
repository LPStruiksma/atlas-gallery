package nl.atlas.gallery.featuregrid

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.displayAspectRatioOrNull
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2303, #576: photos that take over on an open page, on the squares with and without days, on day rows and on the original rows.
 * Under the same access, hidden photos and order the ones on screen stay until the new ones are laid
 * out; under another they are gone in the next frame. #2266: a page that keeps its place shows the
 * photos that stay where they were, however many before them come or go.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class KeptPhotosJvmTest(private val view: View) {
    enum class View(val tag: String) {
        SQUARES("atlas-timeline-grid"), PLAIN("atlas-feature-grid"), DAY_ROWS("atlas-ratio-gallery"), ORIGINAL_ROWS("atlas-ratio-gallery");

        val rows get() = tag == "atlas-ratio-gallery"
    }

    @get:Rule val compose = createComposeRule()

    private val former = photos(1L..300L)
    private val newer = photos(1L..301L)
    private var items by mutableStateOf(former, referentialEqualityPolicy())
    private var epoch by mutableStateOf(1L)
    private val grid = LazyGridState()
    private val rows = LazyListState()
    private var scope by mutableStateOf<Any?>("access")
    private var search: Any? = null
    private lateinit var glides: CoroutineScope
    /** Per list the page reported as its layout: how many photos that layout has. */
    private val reported = mutableListOf<Pair<List<MediaRecord>, Int>>()
    /** What the page's host has of the rows on screen, as MainActivity keeps it. */
    private var hosted by mutableStateOf<Pair<List<MediaRecord>, Int>?>(null, referentialEqualityPolicy())

    @Volatile private var layingOutWaits = false
    private val goOn = CountDownLatch(1)

    @Test fun theFormerPhotosStayUntilTheNewOnesAreLaidOut() {
        open()
        val seen = newestAfter { items = newer; epoch = 2L }
        assertEquals("the photos before, then the new ones, and no empty page between", listOf(300L, 301L),
            (listOf(300L) + seen).distinct())
        // Squares without days need no layout of their own.
        if (view == View.PLAIN) return
        assertTrue("laid out on another thread, so they stayed a moment: $seen", seen.first() == 300L)
        assertEquals("a layout is only reported with its own photos", listOf(300 to 300, 301 to 301),
            reported.map { it.first.size to it.second }.distinct())
    }

    @Test fun aNewPublicationOfTheSamePhotosLeavesThePageAsItIs() {
        open()
        assertEquals(listOf(300L), newestAfter { epoch = 2L }.distinct())
    }

    @Test fun underAnotherAccessTheFormerPhotosAreGoneAtOnce() {
        open()
        val seen = newestAfter { items = photos(1L..299L); epoch = 2L; scope = "less access" }
        assertTrue("photo 300 is on no frame: $seen", 300L !in seen)
        assertEquals(299L, seen.last())
    }

    @Test fun withoutAScopeTheyTakeOverAtOnce() {
        scope = null
        open()
        val seen = newestAfter { items = photos(1L..299L); epoch = 2L }
        assertTrue("photo 300 is on no frame: $seen", 300L !in seen)
    }

    /** The host of the rows forgets their layout with every other list, and must have it for the ones on screen. */
    @Test fun photosThatComeBackBeforeTheOthersWereLaidOutHaveTheirLayout() {
        assumeTrue(view.rows)
        open()
        reported.clear()
        compose.mainClock.autoAdvance = false
        layingOutWaits = true
        inTheNextFrame { items = newer }
        repeat(10) { compose.mainClock.advanceTimeByFrame() }
        assertEquals(300L, newest())
        assertEquals("nothing to report yet", emptyList<Any>(), reported)
        assertEquals(300 to 300, hosted?.let { it.first.size to it.second })
        inTheNextFrame { items = former }
        repeat(10) { compose.mainClock.advanceTimeByFrame() }
        goOn.countDown()
        repeat(60) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(3) }
        assertEquals(300L, newest())
        assertEquals(300 to 300, hosted?.let { it.first.size to it.second })
    }

    @Test fun nothingChangesUnderAPinch() {
        open()
        val grid = compose.onNodeWithTag(view.tag)
        val centre = grid.fetchSemanticsNode().size.let { Offset(it.width / 2f, it.height / 2f) }
        fun spread(by: Float) = Offset(0f, by)
        grid.performTouchInput { down(0, centre - spread(400f)); down(1, centre + spread(400f)) }
        for (step in 1..6) grid.performTouchInput {
            moveTo(0, centre - spread(400f + step * 20f)); moveTo(1, centre + spread(400f + step * 20f))
        }
        val during = newestAfter { items = newer; epoch = 2L }
        assertEquals("while the fingers are down", listOf(300L), during.distinct())
        grid.performTouchInput { up(0); up(1) }
        newestAfter { }
        // The pinch made the page longer and it stays at the photos it was on: the new one is above them.
        grid.performScrollToIndex(0)
        assertEquals("once they are up", 301L, newest())
    }

    @Test fun nothingChangesWhileItGlides() {
        open()
        lateinit var glide: Job
        compose.runOnUiThread {
            glide = glides.launch { (if (view.rows) rows else grid).scroll { awaitCancellation() } }
        }
        compose.waitForIdle()
        val during = newestAfter { items = newer; epoch = 2L }
        assertEquals("while it glides", listOf(300L), during.distinct())
        // #576. The squares say it from their own prefetch, which is not running here.
        if (view != View.SQUARES) assertTrue("and no files are read behind it", ThumbnailPipeline.gridScrolling)
        compose.runOnUiThread { glide.cancel() }
        newestAfter { }
        assertEquals("once it lies still", 301L, newest())
        assertFalse("nothing holds the reading up any more", ThumbnailPipeline.gridScrolling)
    }

    @Test fun thePhotosThatStayKeepTheirHeight() {
        search = "a search in the folder"
        open()
        compose.onNodeWithTag(view.tag).performScrollToIndex(if (view.rows) 30 else 90)
        compose.waitForIdle()
        fun heights() = tiles().associate { idOf(it) to it.positionInRoot.y }
        val before = heights()
        val first = checkNotNull(before.keys.maxOrNull())
        assertTrue("away from the top: $first", first < 290L)
        // Five of the newest leave, then nine come: no whole number of rows in any view.
        for (now in listOf(former.drop(5), photos(1L..309L).filter { it.id !in 296L..300L })) {
            newestAfter { items = now; epoch++ }
            assertEquals("photo $first among ${now.size} photos", before[first], heights()[first])
        }
    }

    /** #576: each new photo moves the others a column on; placed by another one every time, the page would creep. */
    @Test fun photosThatComeInOneByOneLeaveOnePhotoWhereItIs() {
        search = "the folder"
        open()
        compose.onNodeWithTag(view.tag).performScrollToIndex(if (view.rows) 30 else 90)
        compose.waitForIdle()
        fun heights() = tiles().associate { idOf(it) to it.positionInRoot.y }
        val before = heights()
        for (last in 301L..308L) newestAfter { items = photos(1L..last); epoch++ }
        val now = heights()
        assertTrue("photos at their height: before $before, now $now",
            before.any { (photo, height) -> now[photo]?.let { abs(it - height) <= 1f } == true })
    }

    private fun photos(ids: LongRange) = ids.reversed().map { id ->
        MediaRecord(id, "content://atlas.test/2303/$id", "Photo $id", "DCIM/ATLAS-TEST/", 1_000L,
            1_760_000_000_000L + id * 1_000L, isVideo = false, widthPixels = 800, heightPixels = 600)
    }

    /** Read on the thread that lays the rows out, which has no looper, and by the tiles. */
    private fun shapeOf(photo: MediaRecord): Float? {
        if (layingOutWaits && Looper.myLooper() == null) goOn.await()
        return photo.displayAspectRatioOrNull()
    }

    private fun open() {
        compose.setContent {
            val page = remember { PicturesKeeper() }.show(items, epoch, epoch, keepFor = scope, pending = false,
                order = MediaSort.default)
            val shown = page.items
            LaunchedEffect(CatalogSourceKey(shown)) { if (hosted?.first !== shown) hosted = null }
            glides = rememberCoroutineScope()
            MaterialTheme { CompositionLocalProvider(LocalPicturesKeeper provides page.keeper) {
                if (view == View.PLAIN) AtlasFeatureGrid(shown, grid, busy = false, onOpen = {},
                    modifier = Modifier.fillMaxSize(), viewKey = "kept-test", catalogueEpoch = page.publicationEpoch,
                    keepPlaceFor = search)
                else if (view == View.SQUARES) AtlasTimelineGallery(shown, TimelineSort.NEWEST, grid, onOpen = {},
                    modifier = Modifier.fillMaxSize(), viewKey = "kept-test", catalogueEpoch = page.publicationEpoch,
                    preserveScrollOnIncremental = search != null, keepPlaceFor = search,
                    onOriginalProportionsRequested = {},
                    onDisplayedSlots = { slots -> slots?.let { reported += it.source to it.timeline.mediaCount } })
                else AtlasRatioGallery(shown, ::shapeOf, onOpen = {},
                    modifier = Modifier.fillMaxSize(), state = rows, catalogueEpoch = page.catalogueEpoch,
                    keepPlaceFor = search,
                    onCompactGridRequested = {}, dateMillisOf = { it.takenAtMillis },
                    dayStop = GalleryZoomStop.MEDIUM.takeIf { view == View.DAY_ROWS }, onDayStopChange = {},
                    onLayoutReady = { (shown to it.mediaCount).let { layout -> reported += layout; hosted = layout } })
            } }
        }
        compose.waitUntil(10_000L) { compose.waitForIdle(); newest() == 300L }
        compose.mainClock.advanceTimeBy(2_000L)
        compose.waitForIdle()
    }

    /** The newest photo on screen in every frame from [change] on; null is an empty page. */
    private fun newestAfter(change: () -> Unit): List<Long?> {
        compose.mainClock.autoAdvance = false
        inTheNextFrame(change)
        val seen = List(120) {
            compose.mainClock.advanceTimeByFrame()
            newest().also { Thread.sleep(3) }
        }
        compose.mainClock.autoAdvance = true
        return seen
    }

    private fun inTheNextFrame(change: () -> Unit) = compose.runOnUiThread {
        change()
        Snapshot.sendApplyNotifications()
    }

    private fun newest(): Long? = tiles().maxOfOrNull(::idOf)

    private fun tiles() = compose.onAllNodes(SemanticsMatcher("media tile") { node ->
        TILE.containsMatchIn(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
    }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)

    private fun idOf(tile: SemanticsNode) = TILE.find(tile.config[SemanticsProperties.TestTag])!!.groupValues[1].toLong()

    companion object {
        private val TILE = Regex("^atlas-(?:timeline|ratio|grid)-media-(\\d+)")

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun views(): List<Array<Any>> = View.entries.map { arrayOf<Any>(it) }
    }
}
