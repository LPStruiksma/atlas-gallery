package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2303: a word that matches no hidden person is answered once: by the open bar, or by the page when the bar is silent.
 * #2343: the same list with ignored groups without a name.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class HiddenPeopleNoMatchJvmTest {
    @get:Rule val compose = createComposeRule()
    private val bar = AtlasBottomSearchState()

    @Test fun withNobodyHiddenThePageSaysIt() {
        show(emptyList())
        assertEquals(listOf("No hidden people"), said())
        type("ada")
        assertEquals(listOf("No matching people"), said())
    }

    @Test fun withSomeoneHiddenTheBarSaysIt() {
        show(listOf(NativePersonAlbum(PersonKey("hidden-1"), "Bo", emptyList(), emptyList())))
        type("ada")
        assertEquals(listOf("No people match “ada”"), said())
    }

    @Test fun aListThatIsNotReadYetSaysNothing() {
        show(emptyList(), ignored = true, known = false)
        assertEquals(emptyList<String>(), said())
    }

    @Test fun groupsWithoutANameStandUnderThePeopleAndASearchPassesThemBy() {
        show(listOf(NativePersonAlbum(PersonKey("ignored-1"), "Bo", emptyList(), emptyList())), ignored = true,
            groups = listOf(group(1, "1,204 photos"), group(2, "1 video"), group(3, null)))
        assertEquals(listOf("No name", "No name", "No name"), said())
        val rows = compose.onAllNodes(hasTestTag("atlas-people-ignored-group") or hasTestTag("atlas-people-ignored-person"))
            .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }
        assertEquals("what TalkBack reads", listOf(null, "Person without a name, 1,204 photos", "Person without a name, 1 video",
            "Person without a name"), rows.map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() })
        for (row in rows) assertTrue("${row.size}", row.size.height >= with(compose.density) { 48.dp.toPx() })
        type("Bo")
        assertEquals("only Bo", emptyList<String>(), said())
        assertEquals(0, compose.onAllNodes(hasTestTag("atlas-people-ignored-group")).fetchSemanticsNodes().size)
    }

    @Test fun withOnlyGroupsTheBarAnswersAWord() {
        show(emptyList(), ignored = true, groups = listOf(group(1, "3 photos")))
        assertEquals(listOf("No name"), said())
        type("ada")
        assertEquals(listOf("No people match “ada”"), said())
    }

    /** The headline ends in a line, and the first row used to draw a second one right under it. */
    @Test fun theFirstRowDrawsNoLineOfItsOwn() {
        var groups by mutableStateOf(emptyList<IgnoredGroupRow>())
        var people by mutableStateOf(listOf(somebody(1), somebody(2)))
        var splitting by mutableStateOf<(() -> Unit)?>(null)
        compose.setContent {
            AtlasGalleryTheme {
                HiddenPeopleScreen(people, {}, {}, {}, ignored = true, groups = groups, onOpenNeedsSplitting = splitting)
            }
        }
        val line = with(compose.density) { 1.dp.roundToPx() }
        fun lines(what: String, vararg expected: Int) {
            compose.waitForIdle()
            val rows = compose.onAllNodes(hasTestTag("atlas-people-ignored-group") or hasTestTag("atlas-people-ignored-person"))
                .fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { it.size.height }
            val without = rows.max() - line
            assertEquals(what, expected.map { without + it * line }, rows)
        }
        lines("two people", 0, 1)
        groups = listOf(group(1, null), group(2, null))
        lines("two people and two groups", 0, 1, 1, 1)
        people = emptyList()
        lines("two groups", 0, 1)
        people = listOf(somebody(1), somebody(2))
        splitting = {}
        lines("a button between the headline and the list", 1, 1, 1, 1)
    }

    private fun somebody(n: Int) = NativePersonAlbum(PersonKey("ignored-$n"), "Bo $n", emptyList(), emptyList())

    private fun group(n: Int, count: String?) =
        IgnoredGroupRow(FaceClusterId(NativeFaceObservationId("%032x".format(n))), count)

    private fun show(people: List<NativePersonAlbum>, ignored: Boolean = false, groups: List<IgnoredGroupRow> = emptyList(),
                     known: Boolean = true) = compose.setContent {
        AtlasGalleryTheme {
            CompositionLocalProvider(LocalAtlasBottomSearch provides bar) {
                Column {
                    Box(Modifier.weight(1f)) { HiddenPeopleScreen(people, {}, {}, {}, ignored = ignored, groups = groups, known = known) }
                    AtlasBottomSearchPanel(bar)
                }
            }
        }
    }

    private fun type(word: String) {
        compose.runOnIdle { bar.requestOpen() }
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-scoped-search-field").performTextInput(word)
        compose.waitForIdle()
    }

    /** Every line on screen that says there is nothing. */
    private fun said(): List<String> = compose.onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
        .map { it.text }.filter { it.startsWith("No ") }
}
