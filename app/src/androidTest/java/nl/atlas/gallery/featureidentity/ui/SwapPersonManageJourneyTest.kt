package nl.atlas.gallery.featureidentity.ui

import android.content.ContentValues
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.datedPngName
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.testkit.visibilityProblem
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #1204, Done 1: what Swap person does today with the four findings, in the real MainActivity with
 * the production host. It records (logcat tag ATLAS_1204, one JSON line) and judges nothing; the
 * journey that judges the repair takes its place in the next commit.
 */
@RunWith(AndroidJUnit4::class)
class SwapPersonManageJourneyTest {
    private val people = SwapManyPeople(List(66) { "Person %02d".format(it + 1) })
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false, fontScale = 1f)).around(people)
        .around(TestRule { base, _ ->
            object : Statement() {
                override fun evaluate() {
                    dateTheNames()
                    base.evaluate()
                }
            }
        }).around(compose)
    private val report = JSONObject()

    /**
     * The scanner drops DATE_TAKEN of a picture without EXIF, so all of them got the second in which they
     * were written and the newest stood last. The name says the time they were given, a minute apart.
     */
    private fun dateTheNames() {
        val newest = System.currentTimeMillis() + 4 * 86_400_000L
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        people.photos.forEachIndexed { i, uri ->
            val name = datedPngName(newest - i * 60_000L, "SWAP1204_$i").removeSuffix(".png") + ".jpg"
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) },
                null, null) == 1) { "photo $i did not get the name $name" }
        }
    }

    private fun shot(name: String) {
        compose.awaitScreenStill(name)
        saveUiEvidence("1204-before-$name.png")
    }

    /** The names on the sheet in their order, of the tiles that are wholly on the screen. */
    private fun shownNames() = compose.onAllNodes(hasTestTag("swap-person-tile")).fetchSemanticsNodes()
        .filter { it.visibilityProblem() == null }
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() }

    private fun words(text: String) = compose.exists(hasText(text, substring = true), useUnmergedTree = true)

    private fun chooseThree(): List<File> {
        compose.onNode(hasTestTag("swap-person-grid")).performScrollToNode(hasTestTag("swap-choose-photos"))
        compose.tap(hasTestTag("swap-choose-photos"), timeoutMs = 60_000L) { compose.exists(hasTestTag("swap-choose-sheet")) }
        val files = ArrayList<File>()
        repeat(3) { i ->
            val before = people.prepared()
            compose.tap(people.photo(i) and hasAnyAncestor(hasTestTag("swap-choose-sheet")), timeoutMs = 60_000L) {
                compose.exists(hasTestTag("swap-choose-count") and hasText("${i + 1} chosen", substring = true))
            }
            files += (people.prepared() - before).single()
        }
        compose.tap(hasTestTag("swap-choose-next")) { compose.exists(hasTestTag("swap-name-page")) }
        return files
    }

    /** What the store and the folders hold of the people made here. */
    private fun saved() = JSONObject().apply {
        people.made().forEachIndexed { i, profile ->
            put("$i", JSONObject().put("name", profile.label)
                .put("references", profile.variants.sumOf { it.references.size }).put("crops", people.crops(profile)))
        }
    }

    @Test fun whatItDoesToday() {
        people.discover(compose)
        people.openSwapPerson(compose)
        // D: every portrait is cut out before the list shows, and only the first sixty.
        report.put("portraits_cut_before_the_list_shows", people.portraits())
        // B: the way to somebody's photos.
        report.put("photos_used_in_words_on_the_list", words("Photos used"))
        shot("people")
        val seen = LinkedHashMap<String, String?>()
        for (i in 0..62 step 3) {
            compose.onNode(hasTestTag("swap-person-grid")).performScrollToNode(people.tile("Person %02d".format(i + 1)))
            compose.awaitScreenStill("row $i")
            for (name in shownNames()) if (name !in seen) seen[name] = people.portraitIn(compose, people.tile(name))
        }
        compose.onNode(hasTestTag("swap-person-grid")).performScrollToNode(hasTestTag("swap-choose-photos"))
        shot("people-end")
        for (name in shownNames()) if (name !in seen) seen[name] = people.portraitIn(compose, people.tile(name))
        report.put("portraits_cut_in_all", people.portraits())
        report.put("people_seen", seen.size).put("with_their_own_portrait", seen.count { (name, whose) -> name == whose })
            .put("without_a_portrait", seen.filter { (_, whose) -> whose == null }.keys.joinToString())
            .put("with_somebody_elses", seen.filter { (name, whose) -> whose != null && whose != name }.toString())

        // A, thrown: the store refuses the photos.
        chooseThree()
        compose.typeText(hasTestTag("swap-name-field"), "Juno", KeyboardAfter.Shown)
        people.refuseReferences("Synthetic refusal of a reference photo")
        compose.tap(hasTestTag("swap-name-done"), timeoutMs = 60_000L) {
            words("Synthetic refusal") || !compose.exists(hasTestTag("swap-name-page"))
        }
        shot("thrown-failure")
        report.put("thrown_page_stays", compose.exists(hasTestTag("swap-name-page")))
            .put("thrown_full_record", words("Synthetic refusal of a reference photo"))
            .put("thrown_saved", saved())
        people.refuseReferences(null)
        compose.tap(hasTestTag("swap-name-back")) { !compose.exists(hasTestTag("swap-name-page")) }
        compose.tap(hasTestTag("swap-choose-close")) { compose.exists(hasTestTag("swap-choose-discard")) }
        compose.tap(hasTestTag("swap-choose-discard")) { !compose.exists(hasTestTag("swap-choose-sheet")) }

        // A, partial: the second of the chosen photos cannot be read any more.
        val files = chooseThree()
        compose.typeText(hasTestTag("swap-name-field"), "Juno", KeyboardAfter.Shown)
        check(files[1].delete())
        compose.tap(hasTestTag("swap-name-done"), timeoutMs = 60_000L) { !compose.exists(hasTestTag("swap-name-page")) }
        compose.awaitThat("somebody is saved", 60_000L) { people.made().isNotEmpty() }
        report.put("partial_saved_first", saved())
        compose.awaitScreenStill("after Done")
        report.put("partial_says_so", words("Couldn't") || words("couldn't"))
            .put("partial_saved_later", saved())
            .put("partial_goes_on_to", listOf("swap-setup-sheet", "swap-person-sheet", "swap-choose-sheet", "swap-name-page")
                .filter { compose.exists(hasTestTag(it)) }.joinToString())
        shot("partial-failure")
        if (compose.exists(hasTestTag("swap-setup-not-now"))) {
            compose.tap(hasTestTag("swap-setup-not-now")) { !compose.exists(hasTestTag("swap-person-flow")) }
            compose.tap(hasTestTag("atlas-viewer-more")) { compose.exists(hasTestTag("atlas-viewer-swap-person")) }
            compose.tap(hasTestTag("atlas-viewer-swap-person")) { compose.exists(hasTestTag("swap-person-sheet")) }
        }

        // B and C: a long press is the way in, and there is no way to another name.
        val juno = people.tile("Juno")
        compose.waitForJuno(juno)
        compose.onNode(juno).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.awaitThat("the photos used", 60_000L) { compose.exists(hasTestTag("swap-reference")) }
        report.put("name_field_with_the_photos", compose.exists(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
            and hasAnyAncestor(hasTestTag("swap-photos-used-sheet"))))
        shot("photos-used")
        report.toString().chunked(3_000).let { parts ->
            parts.forEachIndexed { i, part -> Log.i("ATLAS_1204", "before, part ${i + 1}/${parts.size} $part") }
        }
        println("ATLAS_1204 before $report")
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.waitForJuno(tile: SemanticsMatcher) =
        awaitThat("Juno in the list", 60_000L) {
            runCatching { onNode(hasTestTag("swap-person-grid")).performScrollToNode(tile) }.isSuccess && exists(tile)
        }
}
