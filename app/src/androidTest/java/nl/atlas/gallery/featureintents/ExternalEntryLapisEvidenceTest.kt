package nl.atlas.gallery.featureintents

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.Design6SystemBars
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * BRAND-V14 (#800): the Lapis chrome of the external picker and the external
 * viewer's failure state, from the real stateless composables with synthetic
 * values, light, dark and font scale 2: 48 dp targets, tab roles and selection
 * for TalkBack, the quiet unusable-items surface and the Back slab.
 */
@RunWith(Parameterized::class)
class ExternalEntryLapisEvidenceTest(private val dark: Boolean, private val fontScale: Float) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "dark={0},font={1}")
        fun displays(): List<Array<Any>> =
            listOf(arrayOf(false, 1f), arrayOf(true, 1f), arrayOf(false, 2f), arrayOf(true, 2f))
    }

    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = dark, fontScale = fontScale)).around(compose)
    private val suffix get() = (if (dark) "dark" else "light") + (if (fontScale > 1f) "-200" else "")

    private val photos = ExternalEntry.Pick(
        filter = requireNotNull(PickMediaFilter.of(listOf("image/*"))),
        allowMultiple = true,
        legacyPick = false
    )

    @Test fun pickerChromeWithChoiceAndUnusableMessage() {
        compose.setContent {
            Design6SystemBars(dark)
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ExternalPickerFrame(
                        request = photos, hasAccess = true, tab = PickerTab.ALBUMS,
                        error = PickCopy.SOME_UNAVAILABLE, chosenCount = 2, resolving = false,
                        onAllowAccess = {}, onTab = {}, onCancel = {}, onDone = {}
                    ) { PickerEmpty(photos.filter) }
                }
            }
        }
        compose.awaitThat("the picker frame") { compose.exists(hasTestTag(ExternalPickerTags.ROOT)) }
        compose.onNodeWithTag(ExternalPickerTags.TITLE).assertTextEquals("Choose photos")
        compose.onNodeWithTag(ExternalPickerTags.ERROR).assertTextEquals(PickCopy.SOME_UNAVAILABLE)
        val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        compose.onNodeWithTag(ExternalPickerTags.TAB_ALBUMS).assert(tab).assertIsSelected()
        for (tag in listOf(ExternalPickerTags.TAB_PICTURES, ExternalPickerPeopleTags.TAB)) {
            compose.onNodeWithTag(tag).assert(tab).assertIsNotSelected()
        }
        for (tag in listOf(ExternalPickerTags.TAB_PICTURES, ExternalPickerTags.TAB_ALBUMS,
                ExternalPickerPeopleTags.TAB, ExternalPickerTags.TOP_CANCEL, ExternalPickerTags.CANCEL)) {
            compose.onNodeWithTag(tag).assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        // No place may be clipped at the screen edge, even at 200% text.
        val screen = compose.onNodeWithTag(ExternalPickerTags.ROOT).getBoundsInRoot()
        for (tag in listOf(ExternalPickerTags.TAB_PICTURES, ExternalPickerTags.TAB_ALBUMS, ExternalPickerPeopleTags.TAB)) {
            val bounds = compose.onNodeWithTag(tag).getBoundsInRoot()
            assertTrue("$tag is clipped: $bounds outside $screen",
                bounds.left >= screen.left && bounds.right <= screen.right)
        }
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertIsDisplayed().assertIsEnabled()
            .assertTextEquals("Done (2)").assertHeightIsAtLeast(48.dp)
        compose.capture("v14-picker-chrome-$suffix")
    }

    @Test fun viewerCantOpenBackSlab() {
        compose.setContent {
            Design6SystemBars(true)
            ExternalViewerHost(ExternalEntry.Rejected(ExternalRejectReason.MISSING_URI, secure = false), onClose = {})
        }
        compose.awaitThat("the failure state") { compose.exists(hasTestTag(ExternalViewerTags.ERROR)) }
        compose.onNodeWithTag(ExternalViewerTags.ERROR_TITLE).assertTextEquals(EXTERNAL_CANT_OPEN)
        compose.onNodeWithTag(ExternalViewerTags.ERROR_BACK).assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).assertTextEquals("Back")
        compose.capture("v14-viewer-error-$suffix")
    }
}
