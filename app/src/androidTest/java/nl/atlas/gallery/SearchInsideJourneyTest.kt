package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.testkit.BackStop
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.Recreate
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.backChain
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.recreateMidTask
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchInsideJourneyTest : SearchInsideJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class SearchInsideDark200JourneyTest : SearchInsideJourney(dark = true, fontScale = 2f)

/**
 * FIND-2 (#181) in the real MainActivity with People's own models, over eight
 * drawings in two folders: six of one invented person, three in each folder, and
 * one picture without a face in each. From the bar under the thumb of one folder,
 * Faces offers that folder's photos only; the matches are its three and never the
 * other folder's; the folder's own order holds the same three; a photo, a
 * rotation and Back lead the same way out to the folder with its bar.
 */
abstract class SearchInsideJourney(dark: Boolean, fontScale: Float) :
    SyntheticPersonDetailsJourney(dark, fontScale) {
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    /** Outside the base chain: the keyboard is chosen before the Activity starts. */
    @get:Rule(order = -2) val keyboard = KeyboardRule(TestKeyboard.Fixed)

    override val pictures: Int get() = 8
    override fun folderOf(i: Int) = "Pictures/${if (i % 2 == 1) HARBOUR else HILLS}/"
    // 7 and 8 are a plain ground: the drawn face is a dot no detector reads.
    override fun specOf(i: Int) = if (i <= 6) super.specOf(i) else SyntheticFace.Spec(480, 480, size = 0.02f)

    @Test fun facesInsideAFolderFindsOnlyThatFoldersPhotosAndBackLeadsOutTheSameWay() {
        scanAndNameOnePerson()
        compose.openAlbumsSection()
        val card = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        compose.awaitThat("the folder's card") { compose.exists(card) }
        // At 200% the card's middle lies under the slab, which would take the tap.
        compose.onNodeWithTag("atlas-album-grid").performScrollToNode(card)
        compose.liftAboveNavPill(card, "atlas-album-grid")
        compose.tap(card) { compose.exists(hasTestTag("atlas-header-back")) }
        // The page's own order, which on the emulator is not the order of the dates they were made with.
        compose.awaitThat("the folder's four photos") { onThePage().size == 4 }
        val folder = onThePage()
        val plain = folder.indexOf(ids[6])
        assertTrue("$folder has the plain picture ${ids[6]} of $ids", plain >= 0)
        val withFace = folder.indices.first { it != plain }
        val theirs = (folder - ids[6]).map(names::getValue)

        // The chooser: the folder's four photos, nothing picked, nothing searched.
        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(BAR) }
        compose.tap(hasTestTag("atlas-bottom-search-faces")) { compose.exists(CHOOSER) }
        shown("the folder is named", hasText(HARBOUR, substring = true) and hasText("4 photos", substring = true))
        compose.onNodeWithTag(FIND).assertIsNotEnabled()
        compose.awaitScreenStill("find-2-181-choose")
        saveUiEvidence("find-2-181-choose-$suffix.png")
        scrollChooserTo("atlas-search-inside-photo-3")
        assertTrue("only this folder's photos", !compose.exists(hasTestTag("atlas-search-inside-photo-4")))

        // A photo without a face says so and cannot be searched with; one with a face can.
        scrollChooserTo("atlas-search-inside-photo-$plain")
        compose.tap(hasTestTag("atlas-search-inside-photo-$plain"))
        compose.awaitThat("no face on the plain picture", 60_000L) {
            compose.exists(hasTestTag("atlas-search-inside-no-face"))
        }
        compose.onNodeWithTag(FIND).assertIsNotEnabled()
        scrollChooserTo("atlas-search-inside-photo-$withFace")
        compose.tap(hasTestTag("atlas-search-inside-photo-$withFace"))
        compose.awaitThat("the one face on the photo, picked", 60_000L) {
            compose.exists(hasTestTag("atlas-search-inside-face-0"))
        }
        compose.onNodeWithTag(FIND).assertIsEnabled()
        compose.awaitScreenStill("find-2-181-picked")
        saveUiEvidence("find-2-181-picked-$suffix.png")

        // The matches: this folder's three, in the engine's order and in the folder's own.
        compose.tap(hasTestTag(FIND)) { compose.exists(hasTestTag("atlas-search-inside-results")) }
        awaitResults("the person in this folder", theirs.toSet())
        compose.awaitScreenStill("find-2-181-results")
        saveUiEvidence("find-2-181-results-$suffix.png")
        // The order is in the header, which scrolls away with the photos.
        compose.onNodeWithTag(GRID).performScrollToIndex(0)
        pickOrder("atlas-media-sort-page")
        awaitResults("the same photos in the folder's order", theirs.toSet())
        assertEquals("newest first, as the folder shows them", theirs.first(), nameOf(0))
        compose.awaitScreenStill("find-2-181-folder-order")
        saveUiEvidence("find-2-181-folder-order-$suffix.png")

        // A photo and a rotation keep the results; Back goes chooser, then the folder with its bar.
        compose.onNodeWithTag(GRID).performScrollToNode(hasTestTag("atlas-search-inside-result-1"))
        compose.tap(hasTestTag("atlas-search-inside-result-1")) { compose.exists(hasTestTag("atlas-viewer")) }
        compose.backChain(BackStop("the results", hasTestTag(GRID)))
        gone("viewer", hasTestTag("atlas-viewer"))
        awaitResults("the results after a photo", theirs.toSet())
        compose.recreateMidTask(Recreate.ROTATION)
        awaitResults("the results after a rotation", theirs.toSet())
        compose.backChain(
            BackStop("the chooser with the picked photo", CHOOSER, hasTestTag("atlas-search-inside-face-0")),
            BackStop("the folder with its bar", BAR), timeoutMs = 60_000L)
        assertTrue("still in the folder", compose.exists(hasTestTag("atlas-header-back")))
        compose.awaitScreenStill("find-2-181-back")
        saveUiEvidence("find-2-181-back-$suffix.png")

        // With a picture: the same four photos to start from, and one from the phone.
        compose.tap(hasTestTag("atlas-bottom-search-picture")) { compose.exists(CHOOSER) }
        shown("a picture from the phone", hasTestTag("atlas-search-inside-phone"))
        scrollChooserTo("atlas-search-inside-photo-0")
        compose.tap(hasTestTag("atlas-search-inside-photo-0"))
        compose.awaitThat("ready to search with the picture") {
            compose.onNodeWithTag(FIND).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null
        }
        compose.awaitScreenStill("find-2-181-picture")
        saveUiEvidence("find-2-181-picture-$suffix.png")
    }

    private fun pickOrder(tag: String) {
        compose.tap(hasTestTag("atlas-photos-sort")) { compose.exists(hasTestTag(tag)) }
        compose.tap(hasTestTag(tag)) { !compose.exists(hasTestTag(tag)) }
    }

    private fun scrollChooserTo(tag: String) {
        compose.onNodeWithTag("atlas-search-inside-photos").performScrollToNode(hasTestTag(tag))
        compose.waitForIdle()
    }

    /** The files behind the results, scrolling through them: at 200 % text they do not all fit. */
    private fun awaitResults(what: String, expected: Set<String>) {
        compose.awaitThat(what, 60_000L) { compose.exists(hasTestTag(GRID)) }
        val seen = (0 until expected.size).mapNotNull { index ->
            compose.onNodeWithTag(GRID).performScrollToNode(hasTestTag("atlas-search-inside-result-$index"))
            nameOf(index)
        }
        assertEquals(what, expected, seen.toSet())
        assertTrue("$what: and no more", !compose.exists(hasTestTag("atlas-search-inside-result-${expected.size}")))
    }

    /** The photos of the open folder, in the order its page shows them. */
    private fun onThePage(): List<Long> = compose.onAllNodes(SemanticsMatcher("a photo of the page") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.let(TILE::matchEntire) != null
    }, useUnmergedTree = true).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { node -> checkNotNull(TILE.matchEntire(node.config[SemanticsProperties.TestTag])).groupValues.drop(1).first(String::isNotEmpty).toLong() }
        .distinct()

    private fun nameOf(index: Int): String? =
        compose.onAllNodes(hasTestTag("atlas-search-inside-result-$index")).fetchSemanticsNodes().firstOrNull()
            ?.config?.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()?.substringAfterLast(", ")

    private companion object {
        const val HARBOUR = "ATLAS-Inside-Harbour"
        const val HILLS = "ATLAS-Inside-Hills"
        const val FIND = "atlas-search-inside-find"
        const val GRID = "atlas-search-inside-grid"
        val TILE = Regex("atlas-timeline-media-(\\d+)|atlas-grid-media-(\\d+)-photo")
        val BAR: SemanticsMatcher = hasTestTag("atlas-bottom-search")
        val CHOOSER: SemanticsMatcher = hasTestTag("atlas-search-inside")
    }
}
