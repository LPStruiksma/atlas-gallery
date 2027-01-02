package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2312: a photo comes in while a page is open. Every frame from the new library's arrival on is
 * looked at in the real MainActivity: the page goes on showing what it showed, with the new photo
 * added, and never starts over ("Sorting your photos…", "Loading albums…", no cards).
 *
 * The square grid of Pictures and of an open folder still lays its day rows out after the photos
 * have arrived (#1681 keeps the old ones meanwhile), so those two are judged by their header here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PagesStayOnLibraryChangeJvmTest {
    private val library = ChangingMediaLibrary(List(PICTURES) { step ->
        ChangingPicture(step + 1L, "IMG_${step + 1}.png", "Pictures/ATLAS-Stay-${step % FOLDERS}/", NEWEST - step * 1_000L)
    })
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)
    private val vm get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    @Test fun picturesGoesOnWithItsPhotos() {
        waitFor("Pictures") { shown(TILE) > 0 }
        photosArriveWhile("Pictures") { now -> listOfNotNull(
            "no photo count".takeIf { now.none { "photos & videos" in it } }) }
    }

    @Test fun albumsKeepsItsCards() {
        waitFor("Pictures") { shown(TILE) > 0 }
        openAlbums()
        photosArriveWhile("Albums") { now -> listOfNotNull(
            "${shown(CARD)} of $CARDS cards".takeIf { shown(CARD) < CARDS },
            "\"Loading albums…\"".takeIf { now.any { "Loading albums" in it } }) }
    }

    @Test fun anOpenFolderGoesOnWithItsPhotos() {
        waitFor("Pictures") { shown(TILE) > 0 }
        openAlbums()
        click(CARD and hasText("ATLAS-Stay-0", substring = true))
        waitFor("the folder") { shown(TILE) > 0 && shown(hasTestTag("atlas-header-title") and hasText("ATLAS-Stay-0")) > 0 }
        photosArriveWhile("the folder") { now -> listOfNotNull(
            "no count".takeIf { now.none { it.endsWith(" photos") } }) }
    }

    @Test fun anOpenAlbumGoesOnWithItsPhotos() {
        waitFor("Pictures") { shown(TILE) > 0 }
        // Atlas looks at albums once it has a full scan of its own, not the start of one.
        waitFor("a scanned library") { vm.publishedInventory.value.scanBoundGrant != null }
        val albums = vm.collections
        val photos = vm.publishedInventory.value.items.take(30)
        runBlocking { albums.edit { it.add(it.createList("Kept together", 1L).id, photos, 2L) } }
        openAlbums()
        waitFor("the album's card") { shown(hasTestTag("atlas-list-album-card")) > 0 }
        click(hasTestTag("atlas-list-album-card"))
        waitFor("the album") { shown(TILE) > 0 && shown(hasTestTag("atlas-header-title") and hasText("Kept together")) > 0 }
        photosArriveWhile("the album") { now -> listOfNotNull(
            "no count".takeIf { now.none { it.startsWith("30 photos") } }) }
    }

    @Test fun picturesGoesOnWhenTheCameraAddsAPhoto() {
        waitFor("Pictures") { shown(TILE) > 0 }
        photosArriveWhile("Pictures", arrive = library::arrive) { now -> listOfNotNull(
            "no photo count".takeIf { now.none { "photos & videos" in it } }) }
    }

    /** Nothing is drawn while Atlas is in the background; the first frame after it has both photos. */
    @Test fun albumsKeepsItsCardsWhenTwoPhotosCameBetweenTwoFrames() {
        waitFor("Pictures") { shown(TILE) > 0 }
        openAlbums()
        photosArriveWhile("Albums", betweenFrames = 2) { listOfNotNull(
            "${shown(CARD)} of $CARDS cards".takeIf { shown(CARD) < CARDS }) }
    }

    /** Three times [betweenFrames] photos; [fault] names what is wrong with the page in one frame. */
    private fun photosArriveWhile(page: String, betweenFrames: Int = 1, arrive: (ChangingPicture) -> Unit = {
        library.pictures = listOf(it) + library.pictures
        compose.runOnUiThread { vm.refresh() }
    }, fault: (List<String>) -> List<String>) {
        settle()
        val faults = ArrayList<String>()
        repeat(3) { round ->
            compose.mainClock.autoAdvance = false
            repeat(betweenFrames) {
                val epoch = vm.publishedInventory.value.epoch
                val number = library.pictures.size + 1L
                arrive(ChangingPicture(number, "IMG_$number.png", "Pictures/ATLAS-Stay-0/", NEWEST + number * 1_000L))
                until("a new library") { vm.publishedInventory.value.epoch != epoch }
            }
            val until = System.nanoTime() + LOOK_NANOS
            var frame = 0
            while (System.nanoTime() < until) {
                compose.mainClock.advanceTimeByFrame()
                shadowOf(Looper.getMainLooper()).idle()
                fault(texts()).forEach { faults.add("photo ${round + 1}, frame $frame: $it; on screen ${texts().take(8)}") }
                frame++
                Thread.sleep(2)
            }
            compose.mainClock.autoAdvance = true
            settle()
        }
        assertTrue("$page started over when a photo came in:\n" + faults.take(12).joinToString("\n"), faults.isEmpty())
        assertTrue("$page does not show a library of ${library.pictures.size}",
            vm.publishedInventory.value.items.size == library.pictures.size)
    }

    private fun openAlbums() {
        click(hasTestTag("atlas-nav-albums"))
        waitFor("Collections") { shown(hasTestTag("atlas-collections-landing")) > 0 || shown(CARD) > 0 }
        if (shown(CARD) == 0) click(hasTestTag("atlas-collections-category-albums"))
        waitFor("Albums") { shown(CARD) >= CARDS && shown(hasText("Folders")) > 0 }
    }

    private fun click(what: SemanticsMatcher) = compose.onNode(what).performSemanticsAction(SemanticsActions.OnClick)

    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher("text") {
        it.config.getOrNull(SemanticsProperties.Text) != null
    }).fetchSemanticsNodes(atLeastOneRootRequired = false)
        .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString { text -> text.text } }

    private fun shown(what: SemanticsMatcher) = compose.onAllNodes(what, useUnmergedTree = what === TILE)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).count { it.boundsInRoot.height > 0f }

    private fun settle() = repeat(30) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(2); compose.waitForIdle() }

    private fun until(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + WAIT_NANOS
        while (!reached()) {
            check(System.nanoTime() < until) { "not reached: $what; on screen ${texts()}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
    }

    private fun waitFor(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + WAIT_NANOS
        compose.waitForIdle()
        while (!reached()) {
            check(System.nanoTime() < until) { "not reached: $what; on screen ${texts()}" }
            repeat(5) { compose.mainClock.advanceTimeByFrame(); Thread.sleep(2); compose.waitForIdle() }
        }
    }

    private companion object {
        /** Enough that putting them in order takes longer than a frame. */
        const val PICTURES = 20_000
        const val FOLDERS = 40
        /** The folders that fit on the screen, below the headings. */
        const val CARDS = 6
        const val NEWEST = 1_790_000_000_000L
        const val LOOK_NANOS = 1_500_000_000L
        const val WAIT_NANOS = 90_000_000_000L
        val CARD = hasTestTag("atlas-album-card")
        val TILE = SemanticsMatcher("a photo of the grid") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
