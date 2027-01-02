package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurecollections.AlbumFixtures
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * SAVED-1C (#2401) in the real MainActivity on three invented squares: the row Unsorted in Albums, its page, a
 * photo that leaves it for an album without its file being touched, and the row and the page once everything on
 * the phone is in an album. UnsortedCollectionJvmTest holds the counts, Back, hidden photos and living albums.
 */
abstract class UnsortedCollectionEvidence(dark: Boolean, fontScale: Float, private val look: String) {
    private val fixtures = AlbumFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(DisplayPrefsRule(dark, fontScale))
        .around(S24DisplayRule()).around(fixtures).around(compose)

    private val row = hasTestTag("atlas-albums-unsorted")
    private val title = hasTestTag("atlas-header-title") and hasText("Unsorted")
    private val model get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    @Test fun whatIsInNoAlbumHasARowAndAPage() {
        val (first, second) = fixtures.ids
        val storage = fixtures.storage()
        compose.waitForNode(hasTestTag("atlas-timeline-media-$first"))
        compose.awaitThat("a scanned library", 60_000L) { model.publishedInventory.value.scanBoundGrant != null }
        putInAlbum("Trip", setOf(second))

        compose.openAlbumsSection()
        says("not in any album")
        shoot("unsorted-2401-row")
        open()
        compose.waitForNode(hasTestTag("atlas-timeline-media-$first"))
        assertEquals("what is in an album is not here", false, compose.exists(hasTestTag("atlas-timeline-media-$second")))
        shoot("unsorted-2401-page")

        compose.onNodeWithTag("atlas-timeline-media-$first").performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.onNodeWithTag("atlas-selection-transfer").performClick()
        val album = hasTestTag("atlas-add-sheet-album") and hasText("Trip", substring = true)
        compose.waitForNode(album)
        compose.onNode(album).performClick()
        compose.awaitThat("the photo to leave the page", 60_000L) {
            compose.exists(title) && !compose.exists(hasTestTag("atlas-timeline-media-$first"))
        }
        assertEquals("no file was touched", storage, fixtures.storage())
        // Its result lies over the bottom of the screen for a few seconds.
        compose.awaitThat("the result to leave", 60_000L) { !compose.exists(hasTestTag("atlas-selection-result-text")) }

        putInAlbum("Everything", null)
        val empty = hasTestTag("atlas-unsorted-empty") and hasText("All your available photos are in albums.")
        compose.waitForNode(empty)
        shoot("unsorted-2401-empty")
        compose.tap(hasTestTag("atlas-unsorted-back")) { compose.exists(hasTestTag("atlas-album-grid")) }
        says("0 photos not in any album")
        shoot("unsorted-2401-row-zero")
        open()
        compose.waitForNode(empty)
        compose.tap(hasTestTag("atlas-unsorted-pictures")) { compose.exists(hasTestTag("atlas-timeline-media-$first")) }
    }

    /** A new album with the photos [ids], or with everything on this phone. */
    private fun putInAlbum(name: String, ids: Set<Long>?) {
        val photos = model.publishedInventory.value.items.filter { ids == null || it.id in ids }
        runBlocking { model.collections.edit { it.add(it.createList(name, 1L).id, photos, 2L) } }
    }

    private fun says(words: String) = compose.bringAlbumCard(row and hasText(words, substring = true))

    private fun open() {
        compose.onNode(row).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForNode(title)
    }

    private fun shoot(name: String) {
        compose.awaitScreenStill("$name-$look")
        saveUiEvidence("$name-$look.png")
    }
}

@RunWith(AndroidJUnit4::class)
class UnsortedCollectionEvidenceTest : UnsortedCollectionEvidence(dark = false, fontScale = 1f, look = "light")

@RunWith(AndroidJUnit4::class)
class UnsortedCollectionDark200EvidenceTest : UnsortedCollectionEvidence(dark = true, fontScale = 2f, look = "dark-200")
