package nl.atlas.gallery

import android.Manifest
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.os.BatteryManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION
import nl.atlas.gallery.featuregrid.SMALLER_TILES_ACTION
import nl.atlas.gallery.featuremedia.FileMarkStore
import nl.atlas.gallery.featuremedia.FileMarks
import nl.atlas.gallery.testkit.CameraFile
import nl.atlas.gallery.testkit.FakePicture
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * COLLECT-1 (#576) in the real MainActivity: when the photos' own files are read, what is kept of
 * it, and that Collections stays where it is when the first count comes in. More photos than are
 * read during a test, two in three a selfie. Synthetic pictures only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class MediaTypesReadingJvmTest : ReadingDriver() {
    @Test fun onBatteryFilesAreReadWhereTheTypesAreAndNowhereElse() {
        power(BatteryManager.BATTERY_STATUS_DISCHARGING)
        waitFor("Pictures") { ids().isNotEmpty() }
        assertRead("before Collections was opened", false)
        openCollections()
        assertRead("in Collections", true)
        openSelfies()
        assertRead("on the page of a type", true)
        openPhoto(ids().first())
        assertRead("behind an open photo", false)
        back()
        waitFor("the page again") { !exists(hasTestTag("atlas-viewer")) }
        assertRead("on the page after the photo", true)
        back()
        openCollection("albums", hasTestTag("atlas-album-grid"))
        assertRead("in Albums", false)
        openCollections()
        assertRead("in Collections again", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures") { ids().isNotEmpty() }
        assertRead("in Pictures", false)
    }

    @Test fun onTheChargerItGoesOnButNeverBehindAnOpenPhoto() {
        power(BatteryManager.BATTERY_STATUS_CHARGING)
        openCollections()
        assertRead("in Collections", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("Pictures") { ids().isNotEmpty() }
        assertRead("in Pictures on the charger", true)
        openPhoto(ids().first())
        assertRead("behind an open photo on the charger", false)
        back()
        waitFor("Pictures") { !exists(hasTestTag("atlas-viewer")) }
        assertRead("in Pictures again", true)
        power(BatteryManager.BATTERY_STATUS_DISCHARGING)
        assertRead("in Pictures off the charger", false)
        power(BatteryManager.BATTERY_STATUS_FULL)
        assertRead("in Pictures, full and on the charger", true)
    }

    /** A finger that selects by dragging goes on over photos that were there, however many more are found. */
    @Test fun aSelectionGrowsUnderTheFingerWhileSelfiesCome() = dragOver(Layout.SQUARES)

    @Test fun theSameInTheirOwnShapes() = dragOver(Layout.SHAPES)

    @Test fun theSameWithoutDays() = dragOver(Layout.PLAIN)

    /** Away from the top of the page the photos stand still: no empty moment, and none slides away. */
    @Test fun thePageStandsStillWhileSelfiesCome() = standsStill(Layout.SQUARES)

    @Test fun rowsInTheirOwnShapesStandStillToo() = standsStill(Layout.SHAPES)

    @Test fun theGridWithoutDaysStandsStillToo() = standsStill(Layout.PLAIN)

    /** A search on the page of a type is asked again for every selfie that is found: its last answer stays meanwhile. */
    @Test fun aSearchOnThePageStandsStillToo() = standsStill(Layout.SQUARES, search = "p")

    @Test fun aSearchInTheirOwnShapesStandsStillToo() = standsStill(Layout.SHAPES, search = "p")

    private enum class Layout(val grid: String) {
        SQUARES("atlas-timeline-grid"), SHAPES("atlas-ratio-gallery"), PLAIN("atlas-feature-grid")
    }

    @OptIn(ExperimentalTestApi::class)
    private fun turnTo(layout: Layout) {
        if (layout == Layout.SHAPES)
            compose.onNodeWithTag("atlas-timeline-grid").performCustomAccessibilityActionWithLabel(ORIGINAL_PROPORTIONS_ACTION)
        waitFor("$layout") { exists(hasTestTag(layout.grid)) && ids().isNotEmpty() }
    }

    /** Photos without days are chosen on the page itself: Pictures and the other pages each keep their own view (#1439). */
    private fun openSelfiesIn(layout: Layout) {
        openCollections()
        openSelfies()
        if (layout == Layout.PLAIN) {
            waitFor("its View button") { exists(hasTestTag("atlas-photos-view")) && ids().isNotEmpty() }
            compose.onNodeWithTag("atlas-photos-view").performClick()
            waitFor("the View sheet") { exists(hasTestTag("atlas-timeline-toggle")) }
            compose.onNodeWithTag("atlas-timeline-toggle").performScrollTo().performClick()
            waitFor("no days") { exists(hasTestTag(layout.grid)) }
            compose.onNodeWithTag("one2-view-close").performClick()
            waitFor("no View sheet") { !exists(hasTestTag("atlas-timeline-toggle")) }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun dragOver(layout: Layout) {
        openSelfiesIn(layout)
        turnTo(layout)
        if (layout == Layout.SHAPES) {
            // From the squares the page comes in at the photo that was in the middle.
            val rows = compose.onNodeWithTag(layout.grid)
            rows.performCustomAccessibilityActionWithLabel(SMALLER_TILES_ACTION)
            frames(60)
            rows.performScrollToIndex(0)
            waitFor("the newest") { 1 in ids() }
            frames(20)
        }
        waitFor("photos to drag over") { ids().size >= 8 }
        turnByTurn()
        val before = count()
        val under = ids().take(8)
        fun at(n: Int) = compose.onNode(tile(under[n]), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        val root = compose.onAllNodes(isRoot())[0]
        val pressed = at(0)
        root.performTouchInput {
            down(pressed)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100L)
            moveBy(Offset(1f, 1f))
        }
        waitFor("one, and the bars of a selection") { chosen() == under.take(1) }
        frames(30)
        fun moveOver(n: Int) = at(n).let { root.performTouchInput { moveTo(it) } }
        moveOver(1)
        waitFor("two", { "chosen ${chosen()} of ${ids()}" }) { chosen() == under.take(2) }
        moreSelfies { assertEquals("while the finger rests", under.take(2), chosen()) }
        for (n in 2..under.lastIndex) {
            moveOver(n)
            frames(3)
        }
        assertEquals("dragged on", under, chosen())
        root.performTouchInput { up() }
        moreSelfies { assertEquals("let go", under, chosen()) }
        back()
        // Only the squares have the name of the page and the count above them.
        waitFor("more than $before selfies") { !exists(hasTestTag("atlas-selection-top-bar")) && (before < 0 || count() > before) }
    }

    /** With the oldest first, every selfie that is found comes above the photos on screen. */
    private fun standsStill(layout: Layout, search: String? = null) {
        openSelfiesIn(layout)
        compose.onNodeWithTag("atlas-photos-sort-direction").performClick()
        waitFor("the oldest first") { ids().let { it.size > 1 && it[0] > it[1] } }
        turnTo(layout)
        if (search != null) {
            compose.onNodeWithTag("atlas-search-expand").performClick()
            waitFor("the search field") { exists(hasTestTag("atlas-scoped-search-field")) }
            compose.onNodeWithTag("atlas-scoped-search-field").performTextInput(search)
            waitFor("what it finds") { exists(hasTestTag("atlas-scoped-search-field") and hasText(search)) && ids().isNotEmpty() }
        }
        waitFor("a longer page") { READS.get() > 400 }
        turnByTurn()
        moreSelfies()
        val oldest = ids().first()
        compose.onNodeWithTag(layout.grid).performScrollToIndex(if (layout == Layout.SHAPES) 12 else 21)
        frames(20)
        val first = ids().first()
        val top = top(first)
        repeat(3) { moreSelfies { assertEquals("photo $first", top, top(first)) } }
        compose.onNodeWithTag(layout.grid).performScrollToIndex(0)
        waitFor("older selfies than $oldest above them") { ids().firstOrNull()?.let { it > oldest } == true }
    }

    /** How high the photo stands; null while it is not on screen. */
    private fun top(id: Int) = compose.onAllNodes(tile(id), useUnmergedTree = true).fetchSemanticsNodes()
        .firstOrNull()?.positionInRoot?.y?.roundToInt()

    /** From here on files are only read in [moreSelfies]. */
    private fun turnByTurn() { ALLOWED.set(READS.get()) }

    /** Another hundred files, the page is told, and time to draw it: [eachFrame] is asked all the while. */
    private fun moreSelfies(eachFrame: () -> Unit = {}) {
        ALLOWED.addAndGet(100)
        waitFor("a hundred more files") { eachFrame(); READS.get() >= ALLOWED.get() }
        // The page is told about once a second, with the first file after that.
        val until = System.nanoTime() + 1_100_000_000L
        while (System.nanoTime() < until) { frames(1); eachFrame() }
        ALLOWED.addAndGet(2)
        repeat(60) { Thread.sleep(5); frames(1); eachFrame() }
    }

    /** "12 photos so far", under the name of the page. */
    private fun count() = compose.onAllNodes(hasText(" so far", substring = true)).fetchSemanticsNodes()
        .firstNotNullOfOrNull { node -> node.config[SemanticsProperties.Text].joinToString { it.text }
            .filter(Char::isDigit).toIntOrNull() } ?: -1

    private fun chosen() = ids().filter { id ->
        compose.onNode(tile(id), useUnmergedTree = true).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.Selected) == true
    }

    /** Android can end Atlas at any moment it is not in front. */
    @Test fun whatWasReadIsKeptAsSoonAsItWaits() {
        openCollections()
        assertRead("in Collections", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        // A library that changed kept a part before: wait for the photo that was being read just now too.
        waitFor("every photo that was read to be kept") {
            val next = FileMarkStore(marksFile) { FileMarks(0, null) }
            runBlocking { next.load() }
            READS.get() == model.publishedInventory.value.items.count { next.marksOf(it) != null }
        }
    }

    @Test fun collectionsStaysWhereItIsWhenTheTypesAreCounted() {
        val counted = holdTheFirstCount()
        look(font = 2f)
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("the other rows") { exists(hasText(HARBOUR, substring = true)) && scrollsTo("atlas-collections-trash-row") }
        frames(20)
        assertFalse("nothing counted yet", exists(hasTestTag("atlas-collections-types")))
        val stories = top("atlas-collections-category-stories")
        assertTrue("scrolled", !exists(hasTestTag("atlas-collections-category-people")) || top("atlas-collections-category-people") < 1_200f)
        counted.countDown()
        waitFor("the types under it") { exists(hasTestTag("atlas-collections-types")) }
        frames(20)
        assertEquals("Stories is still where the finger left it", stories, top("atlas-collections-category-stories"), 1f)
    }

    /** Android ends an app that loses full access; this is the first thing the next start does. */
    @Test fun withPickedPhotosOnlyTheKeptMarksAreDeleted() {
        openCollections()
        assertRead("in Collections", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        waitFor("the marks to be kept") { marksFile.exists() }
        shadowOf(RuntimeEnvironment.getApplication())
            .denyPermissions(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        rotate()
        waitFor("the marks to be gone") { !marksFile.exists() }
        waitFor("the picked photos") { ids().isNotEmpty() }
        openCollections()
        assertRead("in Collections with picked photos only", true)
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        assertRead("in Pictures", false)
        assertFalse("and nothing is written again", marksFile.exists())
    }
}

/** The hidden photos cannot be read for a while: then the library is unknown, not empty. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class MediaTypesWithoutHiddenJvmTest : ReadingDriver() {
    private val database get() = RuntimeEnvironment.getApplication().getDatabasePath("atlas_hidden_media.db")

    /** Before the app starts: a hidden list of a later version, and the marks of the last time. */
    @get:Rule(order = -3) val before = object : ExternalResource() {
        override fun before() {
            database.parentFile!!.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(database, null).use { it.version = 9 }
            val gone = List(1_200) { MediaRecord(10_000L + it, "content://x/$it", "$it.jpg", "DCIM/", 1, 1, false) }
            FileMarkStore(marksFile) { FileMarks(0, null) }.run {
                runBlocking { load(); readMissing(gone, MutableStateFlow(true)) { _, _ -> } }
            }
        }
    }

    @Test fun marksStayWhileTheHiddenPhotosAreUnknown() {
        val kept = marksFile.readBytes()
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        val until = System.nanoTime() + 2_500_000_000L
        while (System.nanoTime() < until) frames(1)
        assertEquals("no photo is read", 0, READS.get())
        assertArrayEquals(kept, marksFile.readBytes())
        assertFalse("nor is a library counted that is not known", asksForTheTypes())
        SQLiteDatabase.openOrCreateDatabase(database, null).use {
            it.execSQL("CREATE TABLE hidden_media(media_key TEXT PRIMARY KEY NOT NULL)")
            it.version = 1
        }
        waitFor("the types once they are known") { scrollsTo("atlas-collections-type-selfie") }
        assertTrue(asksForTheTypes())
    }

    private fun asksForTheTypes() = library.questions.any { it == "date_added >= ?" }
}

internal abstract class ReadingDriver : SortedPagesDriver(PICTURES) {
    init {
        ALLOWED.set(Int.MAX_VALUE)
        // The process has one thread for the files: the one of the test before may still be open there.
        runBlocking { FileMarkStore(File("no-marks")) { FileMarks(0, null) }.load() }
        READS.set(0)
    }
    protected val marksFile get() = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "file-marks")

    protected fun power(status: Int) = RuntimeEnvironment.getApplication()
        .sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_STATUS, status))

    protected fun openCollections() {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag(LANDING)) }
    }

    protected fun openSelfies() {
        waitFor("a selfie") { scrollsTo("atlas-collections-type-selfie") }
        compose.onNodeWithTag("atlas-collections-type-selfie")
            .performSemanticsAction(SemanticsActions.OnClick) // it may stand behind the slab
        waitFor("the page") { exists(hasTestTag("atlas-header-title") and hasText("Selfies")) && ids().isNotEmpty() }
    }

    protected fun scrollsTo(tag: String) =
        runCatching { compose.onNodeWithTag(LANDING).performScrollToNode(hasTestTag(tag)) }.isSuccess

    protected fun top(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    /** Whether files are opened now; the one that was open when the page changed may be finished. */
    protected fun assertRead(where: String, expected: Boolean) {
        frames(20)
        Thread.sleep(100)
        var from = READS.get()
        if (expected) return waitFor("photos to be read $where") { READS.get() > from + 5 }
        // On a busy machine that one takes a while; files that are read one after another never stop this long.
        waitFor("no photo to be read $where") {
            val before = READS.get()
            Thread.sleep(300)
            from = READS.get()
            from == before
        }
        val until = System.nanoTime() + 700_000_000L
        while (System.nanoTime() < until) frames(1)
        assertEquals("no photo is read $where", from, READS.get())
    }

    private var held: CountDownLatch? = null
    @After fun letGo() { held?.countDown(); ALLOWED.set(Int.MAX_VALUE) }

    /** The process has one thread for the files: as long as this photo takes, nothing is counted. */
    protected fun holdTheFirstCount(): CountDownLatch {
        val gate = CountDownLatch(1).also { held = it }
        val started = CountDownLatch(1)
        val other = FileMarkStore(File(RuntimeEnvironment.getApplication().cacheDir, "other-marks")) {
            started.countDown(); gate.await(); FileMarks(0, null)
        }
        thread {
            runBlocking {
                other.readMissing(listOf(MediaRecord(1, "content://x/1", "a.jpg", "DCIM/", 1, 1, false)),
                    MutableStateFlow(true)) { _, _ -> }
            }
        }
        started.await()
        return gate
    }

    protected companion object {
        const val LANDING = "atlas-collections-list"
        val READS = AtomicInteger()
        /** The file after this many waits until there is a turn for it. */
        val ALLOWED = AtomicInteger(Int.MAX_VALUE)
        private val JPEG = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888).run {
                eraseColor(0xff337788.toInt())
                compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
        }.toByteArray()
        val PICTURES = (1..2_000).map { n ->
            FakePicture("p%04d.jpg".format(n), "Pictures/$HARBOUR/", NOW - n * 7_200_000L, file = {
                if (Thread.currentThread().name.startsWith("atlas-file-marks")) {
                    while (READS.get() >= ALLOWED.get()) Thread.sleep(2)
                    READS.incrementAndGet(); Thread.sleep(8)
                }
                CameraFile(if (n % 3 != 0) CameraFile.FRONT_LENS else null, picture = JPEG).bytes()
            })
        }
    }
}
