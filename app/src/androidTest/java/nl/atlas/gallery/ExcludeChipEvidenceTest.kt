package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SAVED-1B (#578) in the real MainActivity, over eight drawings in two folders: six of one invented person (three
 * in each folder) and one picture without a face in each. On Pictures, in the bar under the thumb, their photos
 * without one album, also after a photo and Back and after a rotation, and turned back to that album alone. On an
 * album page everything but that person. On their own page the same search opens as a living album that says what
 * it leaves out. The JVM frames (ExcludeChipJvmTest) cover light, dark, 200 % and no match.
 */
@RunWith(AndroidJUnit4::class)
class ExcludeChipEvidenceTest : SyntheticPersonDetailsJourney(dark = false, fontScale = 1f) {
    /** Outside the base chain: the keyboard is chosen before the Activity starts. */
    @get:Rule(order = -2) val keyboard = KeyboardRule(TestKeyboard.Fixed)

    override val pictures: Int get() = 8
    override fun folderOf(i: Int) = "Pictures/${if (i % 2 == 1) HARBOUR else HILLS}/"
    // 7 and 8 are a plain ground: the drawn face is a dot no detector reads.
    override fun specOf(i: Int) = if (i <= 6) super.specOf(i) else SyntheticFace.Spec(480, 480, size = 0.02f)

    @Test fun anAlbumOrAPersonIsLeftOutOfASearchAndOfTheAlbumSavedFromIt() {
        scanAndNameOnePerson()
        val inHarbour = ids.filterIndexed { index, _ -> index % 2 == 0 }.toSet()
        val theirs = ids.take(6).toSet()

        // Pictures, the bar under the thumb: this person, but not in that album.
        compose.tap(hasTestTag("atlas-nav-photos")) { !compose.exists(hasTestTag("atlas-people-home")) }
        compose.tap(hasTestTag("atlas-nav-search")) { compose.exists(hasTestTag("atlas-bottom-search")) }
        pick("Synthetic", "Person $PERSON_NAME")
        awaitPhotos("their photos", theirs)
        pick(HARBOUR, "Album $HARBOUR")
        choose("Album $HARBOUR", "exclude-578-menu")
        awaitPhotos("their photos outside that album", theirs - inHarbour)
        val leftOut = hasContentDescription("Album $HARBOUR, left out")
        compose.waitForNode(leftOut and hasText("Not $HARBOUR"))
        compose.awaitScreenStill("exclude-578-pictures")
        saveUiEvidence("exclude-578-pictures.png")

        // A photo and Back, then a rotation: the same album is still left out.
        val one = (theirs - inHarbour).first()
        compose.onNode(SemanticsMatcher("photo $one") { tileId(it) == one }, useUnmergedTree = true).performClick()
        compose.waitForNode(hasTestTag("atlas-viewer"), useUnmergedTree = true)
        compose.backChain(BackStop("the same search", leftOut))
        awaitPhotos("the same photos after Back", theirs - inHarbour)
        compose.recreateMidTask(Recreate.ROTATION)
        compose.waitForNode(leftOut)
        awaitPhotos("the same photos after a rotation", theirs - inHarbour)
        choose("Album $HARBOUR, left out")
        awaitPhotos("only that album again", theirs intersect inHarbour)
        compose.tap(hasTestTag("atlas-search-close")) { !compose.exists(hasTestTag("atlas-bottom-search")) }

        // Album page, the header search: everything here but this person.
        compose.openAlbumsSection()
        compose.tap(hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)) {
            compose.exists(hasTestTag("atlas-header-back"))
        }
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(FIELD) }
        compose.waitForNode(hasContentDescription("Inside $HARBOUR"), useUnmergedTree = true)
        pick("Synthetic", "Person $PERSON_NAME")
        choose("Person $PERSON_NAME")
        awaitPhotos("the picture without them", inHarbour - theirs)
        compose.awaitScreenStill("exclude-578-album")
        saveUiEvidence("exclude-578-album.png")

        // Their own page: saved as a living album, the rule says what it leaves out.
        compose.openPeopleSection()
        val person = hasTestTag("atlas-native-person-album")
        compose.waitForNode(person)
        compose.tap(person) { compose.exists(hasTestTag("atlas-header-back")) && !compose.exists(person) }
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(FIELD) }
        pick(HARBOUR, "Album $HARBOUR")
        choose("Album $HARBOUR")
        awaitPhotos("their photos outside that album", theirs - inHarbour)
        compose.onNodeWithTag("atlas-search-save-living").performClick()
        compose.waitForNode(hasTestTag("atlas-album-name-confirm"))
        compose.onNodeWithTag("atlas-album-name-confirm").performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-chip") and hasText(PERSON_NAME))
        compose.waitForNode(hasTestTag("atlas-living-rule-chip") and hasText("Not $HARBOUR"))
        compose.waitForNode(hasTestTag("atlas-living-rule-count") and hasText("3 photos", substring = true))
        compose.awaitScreenStill("exclude-578-living-rule")
        saveUiEvidence("exclude-578-living-rule.png")
    }

    /** A finger on the words of [chip], then the first choice: leave it out, or take it back in. */
    private fun choose(chip: String, evidence: String? = null) {
        val turn = hasTestTag("atlas-leave-out-turn")
        compose.tap(hasContentDescription(chip)) { compose.exists(turn) }
        if (evidence != null) {
            compose.awaitScreenStill(evidence)
            saveUiEvidence("$evidence.png")
        }
        compose.onNode(turn).performClick()
        compose.awaitThat("the choice to close", 10_000L) { !compose.exists(turn) }
    }

    /** Types [typed] and takes the offered [name]; a semantics click, as the list still settles over the keyboard. */
    private fun pick(typed: String, name: String) {
        compose.typeText(FIELD, typed)
        val offered = hasContentDescription("$name, add as filter")
        compose.waitForNode(offered)
        compose.onNode(offered).performClick()
        compose.waitForNode(hasContentDescription(name))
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
        const val HARBOUR = "ATLAS-Out-Harbour"
        const val HILLS = "ATLAS-Out-Hills"
        /** The dated and the plain grid; the plain one adds "-photo" or "-video". */
        val TILE_TAG = Regex("atlas-(?:timeline|grid)-media-(\\d+)(?:-.*)?")
        val FIELD = hasTestTag("atlas-scoped-search-field")
        val TILE = SemanticsMatcher("media tile") { tileId(it) != null }

        fun tileId(node: SemanticsNode): Long? = node.config.getOrNull(SemanticsProperties.TestTag)
            ?.let { TILE_TAG.matchEntire(it) }?.groupValues?.get(1)?.toLong()
    }
}
