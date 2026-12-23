package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum
import nl.atlas.gallery.featuresearch.AtlasBottomSearchPanel
import nl.atlas.gallery.featuresearch.AtlasBottomSearchState
import nl.atlas.gallery.featuresearch.LocalAtlasBottomSearch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** #2303: a word that matches no hidden person is answered once: by the open bar, or by the page when the bar is silent. */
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

    private fun show(people: List<NativePersonAlbum>) = compose.setContent {
        AtlasGalleryTheme {
            CompositionLocalProvider(LocalAtlasBottomSearch provides bar) {
                Column {
                    Box(Modifier.weight(1f)) { HiddenPeopleScreen(people, {}, {}, {}) }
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
