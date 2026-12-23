package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FIND-COMBO-3 (#1920) in the real MainActivity, over eight drawings in two
 * folders: six of one invented person (three in each folder) and one picture
 * without a face in each. On the People tab, in the bar under the thumb, an
 * album chip keeps the person and a date chip of a day without photos hides
 * them; Back from their page returns to the same chips. On an album page, in
 * the header, a person chip leaves exactly that person's photos in that album,
 * also after a photo and Back, and after a rotation. On Pictures an album chip
 * leaves that album. One theme and one font size: the JVM frames cover light,
 * dark and 200 %.
 */
@RunWith(AndroidJUnit4::class)
class SearchPagesChipsJourneyTest : SyntheticPersonDetailsJourney(dark = false, fontScale = 1f) {
    /** Outside the base chain: the keyboard is chosen before the Activity starts. */
    @get:Rule(order = -2) val keyboard = KeyboardRule(TestKeyboard.Fixed)

    override val pictures: Int get() = 8
    override fun folderOf(i: Int) = "Pictures/${if (i % 2 == 1) HARBOUR else HILLS}/"
    // 7 and 8 are a plain ground: the drawn face is a dot no detector reads.
    override fun specOf(i: Int) = if (i <= 6) super.specOf(i) else SyntheticFace.Spec(480, 480, size = 0.02f)

    @Test fun albumAndPersonChipsNarrowThePeopleTabAnAlbumPageAndPictures() {
        scanAndNameOnePerson()
        val person = hasTestTag("atlas-native-person-album")
        shown("the named person", person)

        // People tab, the bar under the thumb.
        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(FIELD) }
        assertTrue("the search opened under the thumb", compose.exists(hasTestTag("atlas-bottom-search")))
        pick(HILLS, "Album $HILLS")
        shown("the person is on photos in that album", person)
        compose.awaitScreenStill("find-combo-1920-people-album")
        saveUiEvidence("find-combo-1920-people-album.png")

        // A day without photos: nobody. The chip goes, the person is back.
        compose.typeText(FIELD, "3 May 2001")
        compose.waitForNode(hasTestTag("atlas-scoped-date-suggestion"), useUnmergedTree = true)
        compose.onNodeWithTag("atlas-scoped-date-suggestion", useUnmergedTree = true).performClick()
        compose.waitForNode(hasText("No people match these filters"))
        gone("the person", person)
        compose.awaitScreenStill("find-combo-1920-people-none")
        saveUiEvidence("find-combo-1920-people-none.png")
        compose.tap(hasTestTag("atlas-scoped-date-chip"))
        shown("the person again", person)

        // Their page and Back: the tab's own search with its chip.
        // The search panel under the thumb leaves less room than a whole card, so the finger goes to the name.
        compose.tap(hasText(PERSON_NAME) and hasAnyAncestor(person), useUnmergedTree = true) {
            compose.exists(hasTestTag("atlas-header-back"))
        }
        compose.backChain(BackStop("People with its album chip", chip("Album $HILLS"), person))
        compose.tap(hasTestTag("atlas-search-close")) { !compose.exists(hasTestTag("atlas-bottom-search")) }

        // Album page, the header search: this person's photos of this album only.
        compose.openAlbumsSection()
        compose.tap(hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)) {
            compose.exists(hasTestTag("atlas-header-back"))
        }
        val album = ids.filterIndexed { index, _ -> index % 2 == 0 }.toSet()
        val theirs = ids.take(6).toSet() intersect album
        awaitPhotos("the whole album", album)
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(FIELD) }
        compose.waitForNode(hasContentDescription("Inside $HARBOUR"), useUnmergedTree = true)
        pick("Synthetic", "Person $PERSON_NAME")
        awaitPhotos("their photos in this album", theirs)
        compose.awaitScreenStill("find-combo-1920-album-person")
        saveUiEvidence("find-combo-1920-album-person.png")

        // A photo and Back, then a rotation: the same chip on the same album.
        compose.onNode(SemanticsMatcher("photo ${theirs.first()}") { tileId(it) == theirs.first() },
            useUnmergedTree = true).performClick()
        shown("viewer", hasTestTag("atlas-viewer"))
        compose.backChain(BackStop("the narrowed album", chip("Person $PERSON_NAME")))
        gone("viewer", hasTestTag("atlas-viewer"))
        awaitPhotos("their photos after Back", theirs)
        compose.recreateMidTask(Recreate.ROTATION)
        compose.waitForNode(chip("Person $PERSON_NAME"))
        awaitPhotos("their photos after a rotation", theirs)
        compose.tap(chip("Person $PERSON_NAME"))
        awaitPhotos("the whole album again", album)

        // Pictures, the bar under the thumb: an album chip leaves that album of all of them.
        compose.tap(hasTestTag("atlas-nav-photos")) { !compose.exists(hasTestTag("atlas-header-back")) }
        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(hasTestTag("atlas-bottom-search")) }
        pick(HARBOUR, "Album $HARBOUR")
        awaitPhotos("the album's photos on Pictures", album)
        compose.awaitScreenStill("find-combo-1920-pictures-album")
        saveUiEvidence("find-combo-1920-pictures-album.png")
    }

    private fun chip(name: String) = hasContentDescription("$name, remove filter")

    /** Types [typed] and takes the offered [name]; a semantics click, as the list still settles over the keyboard. */
    private fun pick(typed: String, name: String) {
        compose.typeText(FIELD, typed)
        val offered = hasContentDescription("$name, add as filter")
        compose.waitForNode(offered)
        compose.onNode(offered).performClick()
        compose.waitForNode(chip(name))
    }

    private fun awaitPhotos(what: String, expected: Set<Long>) {
        try {
            compose.awaitThat(what, 30_000L) { photosShown() == expected }
        } catch (timeout: AssertionError) {
            throw AssertionError("${timeout.message}; expected $expected, on screen ${photosShown()}", timeout)
        }
        assertEquals(what, expected, photosShown())
    }

    private fun photosShown(): Set<Long> = compose.onAllNodes(TILE, useUnmergedTree = true)
        .fetchSemanticsNodes().mapNotNull(::tileId).toSet()

    private companion object {
        const val HARBOUR = "ATLAS-Chips-Harbour"
        const val HILLS = "ATLAS-Chips-Hills"
        /** The dated and the plain grid; the plain one adds "-photo" or "-video". */
        val TILE_TAG = Regex("atlas-(?:timeline|grid)-media-(\\d+)(?:-.*)?")
        val FIELD = hasTestTag("atlas-scoped-search-field")
        val TILE = SemanticsMatcher("media tile") { tileId(it) != null }

        fun tileId(node: SemanticsNode): Long? = node.config.getOrNull(SemanticsProperties.TestTag)
            ?.let { TILE_TAG.matchEntire(it) }?.groupValues?.get(1)?.toLong()
    }
}
