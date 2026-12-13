package nl.atlas.gallery.featurecollections

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.typeText
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * ORG-2 (#1568), required by the design preflight before merge: the Add to
 * album sheet in landscape with the keyboard open on New album. The name
 * field and Create stay above the keyboard. Synthetic album names only.
 */
abstract class AddToAlbumSheetLandscapeBase(private val dark: Boolean) {
    private val rule = createAndroidComposeRule<ComponentActivity>()

    // 184 dp at density 450: the landscape keyboard height the Declutter frames use.
    @get:Rule val chain: RuleChain = RuleChain
        .outerRule(KeyboardRule(TestKeyboard.Fixed, fixedHeightPx = 518))
        .around(S24DisplayRule(landscape = true)).around(rule)

    @Test fun newAlbumFieldAndCreateStayAboveTheKeyboard() {
        val albums = listOf("Honeymoon", "Best of 2026", "Grandma's birthday", "Beach", "Snow").mapIndexed { i, t ->
            AlbumEntry(AtlasCollection(i + 1L, "u$i", CollectionKind.LIST, t, 1, 10L - i), emptyList(), emptyList(), 0)
        }
        rule.setContent {
            AtlasGalleryTheme(dark = dark) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AddToAlbumSheet(albums, albums.map { it.collection }, onAdd = {}, onCreate = {},
                        onMoveToFolder = {}, onCopyToFolder = {}, onDismiss = {})
                }
            }
        }
        rule.awaitWindowSettled()
        rule.awaitThat("sheet laid out in landscape") {
            val bounds = rule.onAllNodes(isRoot()).fetchSemanticsNodes()
                .maxByOrNull { it.boundsInRoot.width * it.boundsInRoot.height }?.boundsInRoot
            bounds != null && bounds.width > bounds.height && rule.exists(hasTestTag("atlas-add-sheet-new-album"))
        }
        rule.onNodeWithTag("atlas-add-sheet-new-album").performClick()
        rule.typeText(hasTestTag("atlas-album-name-field"), "Summer", KeyboardAfter.Shown)
        rule.awaitWindowSettled()
        rule.assertAboveKeyboard(hasTestTag("atlas-album-name-field"))
        rule.assertAboveKeyboard(hasTestTag("atlas-album-name-confirm"))
        rule.waitForIdle()
        saveUiEvidence("org2-1568-add-sheet-landscape-keyboard-${if (dark) "dark" else "light"}.png")
    }
}

@RunWith(AndroidJUnit4::class)
class AddToAlbumSheetLandscapeLightTest : AddToAlbumSheetLandscapeBase(dark = false)

@RunWith(AndroidJUnit4::class)
class AddToAlbumSheetLandscapeDarkTest : AddToAlbumSheetLandscapeBase(dark = true)
