package nl.atlas.gallery

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.BatteryManager
import android.provider.MediaStore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.FavouritesScope
import nl.atlas.gallery.featurealbums.MediaNumbers
import nl.atlas.gallery.featurealbums.MediaTypeAnswers
import nl.atlas.gallery.featurealbums.MediaTypeCollections
import nl.atlas.gallery.featurealbums.album
import nl.atlas.gallery.featurealbums.askMediaTypes
import nl.atlas.gallery.featurealbums.mediaOfType
import nl.atlas.gallery.featurealbums.rememberMediaTypes
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featuremedia.FileMarkStore
import nl.atlas.gallery.featuremedia.FileMarks
import nl.atlas.gallery.featuremedia.MARK_FRONT_CAMERA
import nl.atlas.gallery.featuresearch.UtilityType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * COLLECT-1 (#576) on the JVM, invented media only: the rows "By type" follow each publication; they
 * stay while the next library is counted, but not after a change of access or hiding; what is still
 * being looked for, or could not load, says so by name and leaves the rest alone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class MediaTypesRowsJvmTest {
    @get:Rule(order = 0) val folder = TemporaryFolder()
    @get:Rule(order = 1) val compose = createComposeRule()

    private fun item(id: Long, video: Boolean = false, screenshot: Boolean = false) = MediaRecord(
        id, "content://media/external_primary/${if (video) "video" else "images"}/media/$id", "Synthetic_$id.jpg",
        if (screenshot) "Pictures/Screenshots/" else "DCIM/Camera/", 1_024L, 1_760_000_000_000L - id * 1_000L, video,
        volumeName = "external_primary")

    private fun exists(matcher: SemanticsMatcher) =
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun await(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(20_000L) { compose.waitForIdle(); condition() }
    } catch (timeout: Throwable) {
        throw AssertionError("timed out waiting for $what", timeout)
    }

    private var library by mutableStateOf<List<MediaRecord>?>(null)
    private var epoch by mutableLongStateOf(1L)
    private var retry by mutableIntStateOf(0)
    private var day by mutableIntStateOf(0)
    private val full = FavouritesScope(GalleryMediaGrant(images = true, videos = true, selected = false),
        emptySet(), emptySet())
    private var scope by mutableStateOf<FavouritesScope?>(full)
    private var enabled by mutableStateOf(true)
    private var onScreen by mutableStateOf(true)
    private var viewerOpen by mutableStateOf(false)
    /** Atlas in front or in the background. */
    private val atlas = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }
    private var ask: (ContentResolver, Long, () -> Unit) -> MediaTypeAnswers = { _, now, _ -> answers(now) }
    private var read: (MediaRecord) -> FileMarks = { FileMarks(0, null) }
    private lateinit var types: MediaTypeCollections
    private val gates = ArrayList<CountDownLatch>()
    private val opened = ArrayList<AlbumRoute>()

    private fun answers(now: Long, failed: Set<UtilityType> = emptySet()) =
        MediaTypeAnswers(now, MediaNumbers(), MediaNumbers(), MediaNumbers(), failed)

    /** Holds a question or a file until the test, or its failure, lets go: the process has one thread for the files. */
    private fun gate() = CountDownLatch(1).also { gates += it }
    /** The photos are read one permit at a time; the rest of them when the test is over. */
    private val turns = Semaphore(0)
    @After fun letGo() {
        gates.forEach { it.countDown() }
        turns.release(1_000_000)
    }

    private fun showLanding() {
        val marks = FileMarkStore(File(folder.root, "file-marks")) { read(it) }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLifecycleOwner provides atlas) {
                    types = rememberMediaTypes(library, epoch, retry, day, enabled, scope, onScreen, viewerOpen, marks,
                        republishMillis = 0L) { resolver, now, check -> ask(resolver, now, check) }
                    CollectionsLanding(
                        members = listOf(CollectionLandingMember("Synthetic album", "Album", "3 photos", null,
                            emptyList(), onOpen = {})),
                        access = CollectionAccess.FULL, load = CollectionLoad.READY,
                        listState = rememberLazyListState(),
                        onCategory = {}, onSettings = {}, onPhotoDna = {}, onHideAlbums = {}, onRetry = { retry++ },
                        onOpenTrash = {}, types = types.band({ null }) { opened += it }
                    ) { _, modifier -> Box(modifier) }
                }
            }
        }
    }

    private fun row(type: UtilityType) = hasTestTag("atlas-collections-type-" + type.name.lowercase())
    private fun failure(tag: String) = hasTestTag("atlas-collections-source-failed-$tag")
    private val heading = hasTestTag("atlas-collections-types")
    private val looking = hasTestTag("atlas-collections-types-reading")
    private fun says(type: UtilityType) = compose.onAllNodes(row(type)).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
    private fun trashTop() = compose.onNodeWithTag("atlas-collections-trash-row").fetchSemanticsNode().positionInRoot.y

    /** Runs [change] with every count held back, so the screen shows what stays meanwhile. */
    private fun whileCounting(change: () -> Unit, check: () -> Unit) {
        val held = gate()
        val before = ask
        ask = { resolver, now, active -> held.await(); before(resolver, now, active) }
        try {
            compose.runOnIdle(change)
            compose.waitForIdle()
            check()
        } finally {
            ask = before
            held.countDown()
        }
    }

    @Test fun theRowsFollowEveryPublicationAndEmptyOnesAreNotThere() {
        showLanding()
        compose.waitForIdle()
        assertFalse("nothing before the library is read", exists(heading))
        library = listOf(item(1), item(2))
        await("counted") { types.facts != null && !types.reading }
        compose.waitForIdle()
        assertFalse("only plain photos: no heading either", exists(heading))

        compose.runOnIdle { library = listOf(item(1), item(2, video = true), item(3, screenshot = true)); epoch++ }
        await("two rows") { says(UtilityType.VIDEO) == "Videos, 1 video" && says(UtilityType.SCREENSHOT) == "Screenshots, 1 photo" }
        assertTrue("TalkBack finds the group", exists(heading and isHeading() and hasText("By type")))
        assertEquals(2, compose.onAllNodes(SemanticsMatcher("a type") {
            it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-collections-type-")
        }).fetchSemanticsNodes().size)
        compose.onNode(row(UtilityType.SCREENSHOT)).performClick()
        compose.runOnIdle { assertEquals(listOf(UtilityType.SCREENSHOT.album), opened.toList()) }

        compose.runOnIdle { library = listOf(item(1), item(3, screenshot = true)); epoch++ }
        await("no videos") { !exists(row(UtilityType.VIDEO)) && exists(row(UtilityType.SCREENSHOT)) }
    }

    @Test fun theRowsStayWhileTheNextLibraryIsCounted() {
        library = listOf(item(1, video = true))
        showLanding()
        await("the row") { exists(row(UtilityType.VIDEO)) }
        val top = trashTop()
        // As the app does it: the hidden albums are applied first, then the list is counted.
        whileCounting({ library = null; epoch++ }) {
            assertTrue("before the new list", exists(row(UtilityType.VIDEO)))
            whileCounting({ library = listOf(item(1, video = true), item(2, video = true)) }) {
                assertEquals("while it is counted", "Videos, 1 video", says(UtilityType.VIDEO))
                assertEquals("the rows below do not move", top, trashTop(), 0.5f)
            }
        }
        await("the new count") { says(UtilityType.VIDEO) == "Videos, 2 videos" }
    }

    @Test fun theRowsNeverStayAfterAccessOrHidingChanges() {
        library = listOf(item(1, video = true), item(2, video = true))
        showLanding()
        await("the row") { exists(row(UtilityType.VIDEO)) }
        listOf<Pair<String, FavouritesScope?>>(
            "a hidden photo" to full.copy(hiddenPhotos = setOf(item(2, video = true).uri)),
            "a hidden album" to full.copy(hiddenAlbums = setOf(AlbumBucketKey("external_primary", "DCIM/Camera/"))),
            "a smaller grant" to full.copy(grant = full.grant.copy(videos = false)),
            // No scope at all: picked photos only, where another pick can look like the same grant.
            "picked photos only" to null, "another pick" to null
        ).forEach { (what, next) ->
            whileCounting({ scope = next; library = listOf(item(1, video = true)); epoch++ }) {
                assertFalse("no old row after $what", exists(row(UtilityType.VIDEO)))
                assertNull("nor anything to fill a page with", types.facts)
            }
            await("the new count after $what") { exists(row(UtilityType.VIDEO)) }
        }
        compose.runOnIdle { scope = full; epoch++ }
        await("the row again") { exists(row(UtilityType.VIDEO)) }
        compose.runOnIdle { enabled = false }
        compose.waitForIdle()
        assertFalse("no row without access", exists(row(UtilityType.VIDEO)))
        whileCounting({ enabled = true }) {
            assertFalse("the old list was dropped with the access", exists(row(UtilityType.VIDEO)))
        }
        await("counted again") { exists(row(UtilityType.VIDEO)) }
    }

    @Test fun whatIsStillBeingLookedForSaysSo() {
        // Photos 1 to 4, the newest first; 2 and 4 are selfies.
        read = { turns.acquire(); FileMarks(if (it.id % 2 == 0L) MARK_FRONT_CAMERA else 0, null) }
        library = (1L..4L).map(::item) + item(5, video = true)
        showLanding()
        await("the types that need no file") { exists(row(UtilityType.VIDEO)) }
        val facts = types.facts
        assertFalse("never a guess", exists(row(UtilityType.SELFIE)))
        turns.release(4)
        await("both selfies") { says(UtilityType.SELFIE) == "Selfies, 2 photos" }
        await("done") { !exists(looking) && !types.reading }
        assertTrue("the pages are filled again as well", types.facts !== facts)
        assertEquals(listOf(2L, 4L), mediaOfType(library!!, UtilityType.SELFIE, types.facts!!).map { it.id })
        val done = types.facts

        // Another start of the count reads nothing again.
        read = { throw AssertionError("photo ${it.id} was read before") }
        compose.runOnIdle { epoch++ }
        await("counted again") { types.facts !== done && !types.reading }
        assertEquals("Selfies, 2 photos", says(UtilityType.SELFIE))
    }

    /** The line itself, with a store that tells how far it is after every photo. */
    @Test fun theLineCountsAndThePageSaysSoFar() {
        read = { turns.acquire(); Thread.sleep(1_050L); FileMarks(MARK_FRONT_CAMERA, null) }
        library = (1L..3L).map(::item)
        showLanding()
        turns.release(1)
        await("the first of three") { exists(looking) }
        val line = "Looking for selfies and panoramas, 1 of 3"
        assertTrue(exists(hasText(line)))
        assertNull("a screen reader hears it once",
            compose.onNode(looking).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertTrue("under the heading, also without a row", exists(heading))
        await("the first selfie") { says(UtilityType.SELFIE) == "Selfies, 1 photo" }
        assertEquals("1 photo so far", types.countWords(UtilityType.SELFIE.album, "1 photo"))
        assertEquals("known at once", "1 video", types.countWords(UtilityType.VIDEO.album, "1 video"))
        assertNull(types.countWords(UtilityType.SELFIE.album, null))
        turns.release(2)
        await("all three") { says(UtilityType.SELFIE) == "Selfies, 3 photos" && !exists(looking) }
        assertEquals("3 photos", types.countWords(UtilityType.SELFIE.album, "3 photos"))
    }

    /** One new selfie among photos that were read before: its row changes, and nothing else moves. */
    @Test fun aNewSelfieDoesNotMoveTheRowsBelow() {
        read = { FileMarks(MARK_FRONT_CAMERA, null) }
        // Three and four portraits both fit at 96 dp. A fourth square shrinks the strip to 79 dp.
        val selfies = (1L..4L).map { item(it).copy(widthPixels = 900, heightPixels = 1200) }
        library = selfies.take(3)
        showLanding()
        await("three selfies") { says(UtilityType.SELFIE) == "Selfies, 3 photos" && !types.reading }
        val top = trashTop()
        val seen = LinkedHashSet<String>()
        // Counting takes a while, as over a large library.
        compose.runOnIdle { library = Slow(selfies); epoch++ }
        val until = System.nanoTime() + 20_000_000_000L
        while (true) {
            assertTrue("counted in time: $seen", System.nanoTime() < until)
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val done = says(UtilityType.SELFIE) == "Selfies, 4 photos" && !types.reading
            seen += "Trash at ${trashTop() - top}, line ${exists(looking)}, ${types.countWords(UtilityType.SELFIE.album, "photos")}"
            if (done) break
            Thread.sleep(5)
        }
        assertEquals(setOf("Trash at 0.0, line false, photos"), seen)
    }

    private class Slow(private val items: List<MediaRecord>) : AbstractList<MediaRecord>() {
        override val size get() = items.size
        override fun get(index: Int) = items[index]
        override fun iterator(): Iterator<MediaRecord> { Thread.sleep(300); return items.iterator() }
    }

    /** The count composes the whole host again, so it waits until someone looks at it. */
    @Test fun nothingIsCountedBehindAnotherPage() {
        val asked = AtomicInteger()
        ask = { _, now, _ -> asked.incrementAndGet(); answers(now) }
        val read = AtomicInteger()
        // A second each, so the store tells about every one of them.
        this.read = { turns.acquire(); Thread.sleep(1_050L); read.incrementAndGet(); FileMarks(MARK_FRONT_CAMERA, null) }
        charging(true)
        library = (1L..4L).map(::item)
        showLanding()
        await("counted") { types.facts != null }
        val first = types.facts
        compose.runOnIdle { onScreen = false }
        turns.release(2)
        settle { read.get() == 2 }
        assertSame("two selfies more, and nobody looks", first, types.facts)
        compose.runOnIdle { onScreen = true }
        await("they are there at the first look") { says(UtilityType.SELFIE) == "Selfies, 2 photos" }

        compose.runOnIdle { onScreen = false }
        turns.release(2)
        compose.runOnIdle { library = (1L..4L).map(::item) + item(5, video = true); epoch++ }
        settle { read.get() == 4 }
        assertEquals("the next library is not asked about either", 1, asked.get())
        assertEquals("the last rows stay meanwhile", "Selfies, 2 photos", says(UtilityType.SELFIE))
        compose.runOnIdle { onScreen = true }
        await("all of it at the next look") {
            says(UtilityType.SELFIE) == "Selfies, 4 photos" && says(UtilityType.VIDEO) == "Videos, 1 video" && !types.reading
        }
        assertEquals(2, asked.get())
    }

    /** Until [reached], and half a second more in which something could still go wrong. */
    private fun settle(reached: () -> Boolean) {
        await("what may happen", reached)
        repeat(50) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle(); Thread.sleep(10) }
    }

    private fun charging(yes: Boolean) = RuntimeEnvironment.getApplication().sendStickyBroadcast(
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_STATUS,
            if (yes) BatteryManager.BATTERY_STATUS_CHARGING else BatteryManager.BATTERY_STATUS_DISCHARGING))

    @Test fun nothingIsReadInTheBackgroundAlsoNotOnTheCharger() {
        val read = AtomicInteger()
        this.read = { read.incrementAndGet(); Thread.sleep(2); FileMarks(0, null) }
        charging(true)
        library = (1L..5_000L).map(::item)
        showLanding()
        await("it reads") { read.get() > 5 }
        compose.runOnIdle { atlas.lifecycle.currentState = Lifecycle.State.CREATED }
        settle { true }
        val before = read.get()
        settle { true }
        assertEquals("in the background", before, read.get())
        assertTrue("what was read is kept, Atlas can be ended now", File(folder.root, "file-marks").exists())
        compose.runOnIdle { atlas.lifecycle.currentState = Lifecycle.State.STARTED }
        await("it goes on") { read.get() > before + 5 }
        library = null
        compose.waitForIdle()
    }

    @Test fun oneAnswerThatFailsLeavesTheOtherRowsAlone() {
        ask = { _, now, _ -> answers(now, setOf(UtilityType.RECENTLY_ADDED)) }
        library = listOf(item(1, video = true))
        showLanding()
        await("its own line") { exists(failure("recently_added")) }
        assertTrue(exists(hasText("Recently added could not load")))
        assertTrue("the other rows stay", exists(row(UtilityType.VIDEO)))
        assertFalse(exists(failure("types")))
        ask = { _, now, _ -> MediaTypeAnswers(now, MediaNumbers(),
            MediaNumbers().apply { add("external_primary", 1L, now) }, MediaNumbers(), emptySet()) }
        compose.onNodeWithText("Retry").performClick()
        await("the row after Retry") { says(UtilityType.RECENTLY_ADDED) == "Recently added, 1 video" }
        assertFalse(exists(failure("recently_added")))
    }

    @Test fun aCountThatFailsSaysSoAndRetryBringsTheRows() {
        // Asked for the date added, the answer fails: the count as a whole.
        ask = { _, now, _ -> MediaTypeAnswers(now, null, null, null, emptySet()).also { broken = true } }
        library = Broken(listOf(item(1, video = true)))
        showLanding()
        await("the failure line") { exists(failure("types")) }
        assertTrue(exists(hasText("Photos by type could not load")))
        assertTrue("the rest of Collections stays", exists(hasText("Synthetic album")))
        val log = ShadowLog.getLogsForTag("AtlasCollections").single { it.msg == "media types load failed (1 items)" }
        assertEquals("with its cause", "synthetic catalogue failure", log.throwable.message)
        broken = false
        ask = { _, now, _ -> answers(now) }
        compose.onNodeWithText("Retry").performClick()
        await("the rows after Retry") { exists(row(UtilityType.VIDEO)) && !exists(failure("types")) }
    }

    @Volatile private var broken = false
    private inner class Broken(private val items: List<MediaRecord>) : AbstractList<MediaRecord>() {
        override val size get() = items.size
        override fun get(index: Int) = if (broken) throw IllegalStateException("synthetic catalogue failure") else items[index]
        override fun iterator(): Iterator<MediaRecord> =
            if (broken) throw IllegalStateException("synthetic catalogue failure") else items.iterator()
    }

    private class Refusing : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?,
                           sortOrder: String?) = throw IllegalArgumentException("Invalid column ${projection?.last()}")
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }

    /** Android refuses both questions: two rows say so, and the log has what Android said. */
    @Test fun aRefusedQuestionKeepsItsReason() {
        val app = RuntimeEnvironment.getApplication()
        ContentProviderController.of(Refusing()).create(ProviderInfo().apply {
            authority = MediaStore.AUTHORITY
            name = Refusing::class.java.name
        })
        val answer = askMediaTypes(app.contentResolver, 1_790_000_000_000L) {}
        assertEquals(setOf(UtilityType.RECENTLY_ADDED, UtilityType.SLOW_MOTION), answer.failed)
        assertEquals(listOf("RECENTLY_ADDED could not be asked: Invalid column date_added",
            "SLOW_MOTION could not be asked: Invalid column capture_framerate"),
            ShadowLog.getLogsForTag("AtlasCollections").map { it.msg + ": " + it.throwable.message })
        assertNull(answer.facts { null }.addedAtMillis(item(1)))
    }

    @Test fun aNewDayCountsAgain() {
        val asked = ArrayList<Long>()
        ask = { _, now, _ -> synchronized(asked) { asked += now }; answers(now) }
        library = listOf(item(1, video = true))
        showLanding()
        await("counted") { exists(row(UtilityType.VIDEO)) && synchronized(asked) { asked.size == 1 } }
        compose.runOnIdle { day++ }
        await("asked again") { synchronized(asked) { asked.size == 2 } }
        assertTrue(exists(row(UtilityType.VIDEO)))
    }

    /** #2153: a row that comes while a finger is down waits for it. */
    @Test fun aRowDoesNotMoveWhatIsUnderAFinger() {
        library = listOf(item(1))
        showLanding()
        await("counted") { types.facts != null && !types.reading }
        compose.waitForIdle()
        val top = trashTop()
        val trash = compose.onNodeWithTag("atlas-collections-trash-row")
        trash.performTouchInput { down(center) }
        val facts = types.facts
        compose.runOnIdle { library = listOf(item(1), item(2, video = true)); epoch++ }
        await("counted under the finger") { types.facts !== facts && types.rows.isNotEmpty() }
        compose.waitForIdle()
        assertEquals(top, trashTop(), 0.5f)
        trash.performTouchInput { up() }
        await("the row after the finger") { exists(row(UtilityType.VIDEO)) }
        assertTrue(trashTop() > top)
    }

    @Test fun anEmptyPageSaysWhy() {
        var type by mutableStateOf(UtilityType.SCREENSHOT)
        val gate = gate()
        read = { gate.await(); throw IOException("synthetic") }
        library = listOf(item(1))
        ask = { _, now, _ -> answers(now, setOf(UtilityType.SLOW_MOTION)) }
        val marks = FileMarkStore(File(folder.root, "file-marks")) { read(it) }
        var retried = 0
        compose.setContent {
            MaterialTheme {
                types = rememberMediaTypes(library, epoch, retry, day, enabled, scope, onScreen, viewerOpen, marks) { resolver, now, check -> ask(resolver, now, check) }
                types.EmptyPage(type) { retried++ }
            }
        }
        await("counted") { types.facts != null }
        fun open(next: UtilityType) { compose.runOnIdle { type = next }; compose.waitForIdle() }
        assertTrue(exists(hasText("No screenshots")))
        open(UtilityType.RECENTLY_ADDED)
        assertTrue(exists(hasText("Nothing recently added")))
        assertTrue(exists(hasText("Photos and videos that came onto this phone in the last 30 days show\u00a0here.")))
        open(UtilityType.LARGE_FILE)
        assertTrue(exists(hasText("No large files")) && exists(hasText("Photos and videos of 100 MB or more show\u00a0here.")))
        open(UtilityType.SLOW_MOTION)
        assertTrue(exists(hasText("Slow motion could not load")))
        compose.onNodeWithText("Retry").performClick()
        compose.runOnIdle { assertEquals(1, retried) }
        open(UtilityType.SELFIE)
        assertFalse("not known yet", exists(hasText("No selfies")))
        assertTrue(exists(hasTestTag("atlas-quiet-loading")))
        await("what it is doing") { exists(hasText("Looking for selfies")) }
        gate.countDown()
        await("nothing left to look at") { !exists(hasTestTag("atlas-quiet-loading")) }
        assertTrue(exists(hasText("No selfies")))
        assertSame("a file that cannot be read is no selfie", null, types.facts!!.fileMarks(item(1)))
    }
}
