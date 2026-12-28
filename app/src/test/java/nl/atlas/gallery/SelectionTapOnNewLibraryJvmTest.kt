package nl.atlas.gallery

import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import nl.atlas.gallery.featureorganization.BATCH_LOG
import nl.atlas.gallery.featureorganization.BatchOperations
import nl.atlas.gallery.featureorganization.BatchRoundAction
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * #2317 in the real MainActivity: photos are chosen, another app deletes one of them, and the user taps an
 * action [MOMENTS] frames after the new library arrived. No tap is lost, whatever the page is still busy
 * with, and the action gets the chosen photos that are left, never the one that is gone.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SelectionTapOnNewLibraryJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(PICTURES) {
        FakePicture("IMG_2317_$it.png", if (it == PICTURES - 1) "Pictures/$HILLS/" else "Pictures/ATLAS-Harbour/",
            1_790_000_000_000L - it * 1_000L)
    })
    private val app = AppDriver(compose)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    private val vm get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
    private val batches get() = ViewModelProvider(compose.activity)[BatchOperations::class.java]
    /** Every batch that began, with its photos. It ends there: Android is not asked. */
    private val began = ArrayList<Pair<BatchRoundAction, List<Long>>>()

    @Before fun allPhotosAreChosen() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.waitFor("the whole library") { vm.publishedInventory.value.items.size == PICTURES }
        batches.stores = { intent, records, _, _, _ ->
            synchronized(began) { began += intent.action to records.map { idOf(it.uri) } }
            error("the test ends every batch here")
        }
        app.holdPhoto(app.photos().first())
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-all")
        app.awaitSelection("$PICTURES selected")
    }

    @Test fun trash() = everyTapCounts(BatchRoundAction.TRASH) { tapNow("atlas-selection-trash") }

    @Test fun favourite() = everyTapCounts(BatchRoundAction.FAVOURITE, before = { app.tap("atlas-selection-more") }) {
        tapNow("atlas-selection-more-favourite")
    }

    @Test fun moveToAFolder() = everyTapCounts(BatchRoundAction.MOVE, before = { openFolders("move") }) { tapHills() }

    @Test fun copyToAFolder() = everyTapCounts(BatchRoundAction.COPY, before = { openFolders("copy") }) { tapHills() }

    /** The folders open too: this tap is on the menu of the selection bar. */
    @Test fun more() {
        val faults = MOMENTS.mapNotNull { moment ->
            loseOnePhoto(moment)
            tapNow("atlas-selection-more")
            val opened = reached { app.exists("atlas-selection-move-to-album") }
            compose.mainClock.autoAdvance = true
            if (opened) closeTheMenu()
            "$moment frames after the new library: the menu did not open".takeIf { !opened }
        }
        assertEquals("taps that were lost", emptyList<String>(), faults)
    }

    @Test fun share() {
        val faults = MOMENTS.mapNotNull { moment ->
            loseOnePhoto(moment)
            tapNow("atlas-selection-share")
            var sent: Intent? = null
            reached { sent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity ?: sent; sent != null }
            settle()
            val photos = sent?.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                ?.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.map { idOf(it.toString()) }
            fault(moment, photos)
        }
        assertEquals("taps that were lost, or got other photos", emptyList<String>(), faults)
    }

    /** Hiding ends the selection, so this has one moment only: the first. */
    @Test fun hide() {
        app.tap("atlas-selection-more")
        app.node("atlas-selection-hide").performScrollTo()
        loseOnePhoto(0)
        tapNow("atlas-selection-hide")
        compose.mainClock.autoAdvance = true
        app.waitFor("the photos are hidden") { app.exists(hasText("${PICTURES - 1} items hidden")) }
    }

    @Test fun whenNoneIsLeftAMessageAndTheLogSaySo() {
        ShadowLog.clear()
        newLibrary(0) { 
            library.delete(library.ids.toSet())
            library.add(FakePicture("IMG_new.png", "Pictures/$HILLS/", 1_790_000_100_000L))
        }
        tapNow("atlas-selection-trash")
        compose.mainClock.autoAdvance = true
        app.waitFor("why nothing happens") { app.exists(hasText("Selection changed · select again")) }
        assertEquals("no batch began", emptyList<Any>(), began)
        val said = ShadowLog.getLogsForTag(BATCH_LOG).map { it.msg }
        assertTrue("$said", said.any { "TRASH refused: none of them is in the library now" in it })
    }

    // ---------------------------------------------------------------- hands

    private fun everyTapCounts(action: BatchRoundAction, before: () -> Unit = {}, tap: () -> Unit) {
        val faults = MOMENTS.mapNotNull { moment ->
            before()
            synchronized(began) { began.clear() }
            loseOnePhoto(moment)
            tap()
            reached { synchronized(began) { began.isNotEmpty() } }
            settle()
            val (what, photos) = synchronized(began) { began.singleOrNull() } ?: (action to null)
            assertEquals(action, what)
            // A photo that is in the folder already is not moved.
            fault(moment, photos, except = if (action == BatchRoundAction.MOVE) setOf(PICTURES.toLong()) else emptySet())
        }
        assertEquals("taps that were lost, or got other photos", emptyList<String>(), faults)
    }

    private fun fault(moment: Int, photos: List<Long>?, except: Set<Long> = emptySet()): String? {
        val left = library.ids.toSet() - except
        return when (photos?.toSet()) {
            left -> null
            null -> "$moment frames after the new library: nothing happened"
            else -> "$moment frames after the new library: also ${photos!!.toSet() - left}, without ${left - photos.toSet()}"
        }
    }

    /** Another app deletes a chosen photo; the clock then stands still [moment] frames after Atlas knows. */
    private fun loseOnePhoto(moment: Int) = newLibrary(moment) { library.delete(setOf(library.ids.first())) }

    private fun newLibrary(moment: Int, change: () -> Unit) {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val photos = library.ids.size
        change()
        assertTrue(photos != library.ids.size)
        val until = System.nanoTime() + WAIT_NANOS
        while (vm.publishedInventory.value.items.size != library.ids.size) {
            check(System.nanoTime() < until) { "Atlas did not hear of the change" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
        repeat(moment) { frame() }
    }

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** A real touch, at this very moment: a button that is switched off does not get it. */
    private fun tapNow(tag: String) { compose.onNode(hasTestTag(tag)).performClick() }

    private fun tapHills() {
        compose.onNode(hasText(HILLS) and hasTestTag("atlas-album-card") and
            hasAnyAncestor(hasTestTag("atlas-album-picker"))).performClick()
    }

    private fun openFolders(way: String) {
        app.tap("atlas-selection-more")
        app.tap("atlas-selection-$way-to-album")
        app.waitFor("the folders") { app.exists("atlas-album-picker-album-0") }
    }

    /** By way of the folders: Back is not for the menu here, it would end the selection. */
    private fun closeTheMenu() {
        app.tap("atlas-selection-move-to-album")
        app.waitFor("the folders") { app.exists("atlas-album-picker-album-0") }
        app.back()
        app.waitFor("the selection again") { !app.exists("atlas-album-picker") && app.exists("atlas-selection-more") }
    }

    private fun reached(what: () -> Boolean): Boolean {
        val until = System.nanoTime() + LOST_NANOS
        while (!what()) {
            if (System.nanoTime() > until) return false
            frame()
            Thread.sleep(2)
        }
        return true
    }

    private fun settle() {
        compose.mainClock.autoAdvance = true
        app.waitFor("the batch has ended") { !batches.running }
        app.frames(30)
        app.awaitSelection("${library.ids.size} selected")
    }

    private fun idOf(uri: String) = Uri.parse(uri).lastPathSegment!!.toLong()

    private companion object {
        const val PICTURES = 24
        const val HILLS = "ATLAS-Hills"
        val MOMENTS = 0..7
        const val WAIT_NANOS = 60_000_000_000L
        /** A tap that has done nothing after this long has been lost. */
        const val LOST_NANOS = 3_000_000_000L
    }
}
