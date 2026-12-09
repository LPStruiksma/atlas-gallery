package nl.atlas.gallery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic media; no permission, external provider, or personal photo. */
@RunWith(AndroidJUnit4::class)
class ViewerDetailsTapsTest {
    @get:Rule val rule = createComposeRule()

    private val photo = MediaRecord(
        1653L, "content://synthetic-atlas-test/images/1653", "Album photo.jpg",
        "DCIM/Camera/", 1234L, 1600000000000L, false,
        widthPixels = 4000, heightPixels = 3000
    )

    @Test fun folderActionIsAccessibleAndPassesExactMediaRecord() {
        var opened: MediaRecord? = null
        rule.setContent {
            AtlasGalleryTheme {
                ViewerDetailsContent(photo, loadMetadata = false,
                    onOpenFolder = { opened = it }, modifier = Modifier.fillMaxSize())
            }
        }
        rule.onNodeWithTag("atlas-details-open-folder").performScrollTo().assertIsDisplayed()
            .assertContentDescriptionEquals("Open folder").performClick()
        rule.runOnIdle { assertEquals(photo, opened) }
    }

    @Test fun longPressCopiesFullNameAndExposesCopyAction() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("initial", "initial"))
        rule.setContent {
            AtlasGalleryTheme {
                ViewerDetailsContent(photo, loadMetadata = false, modifier = Modifier.fillMaxSize())
            }
        }
        rule.onNodeWithTag("atlas-details-value-Name", useUnmergedTree = true)
            .performScrollTo().performSemanticsAction(SemanticsActions.OnLongClick)
        rule.runOnIdle {
            assertEquals("Album photo.jpg",
                clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString())
        }
    }

    @Test fun restrictedDetailsHaveNoFolderOrCopySemantics() {
        var opened: MediaRecord? = null
        rule.setContent {
            AtlasGalleryTheme {
                ViewerDetailsContent(photo, loadMetadata = false, actionsEnabled = false,
                    onOpenFolder = { opened = it }, modifier = Modifier.fillMaxSize())
            }
        }
        rule.onAllNodesWithTag("atlas-details-open-folder").assertCountEquals(0)
        rule.onNodeWithTag("atlas-details-value-Name", useUnmergedTree = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        rule.runOnIdle { assertNull(opened) }
    }
    @Test fun folderMemberBackJourneyRetainsOriginAndDetails() {
        // Synthetic host-route state: the underlying Details node remains mounted
        // while the indexed-folder grid and then its selected photo are shown.
        // This contract complements the real MediaStore/emulator journey.
        val neighbour = photo.copy(id = 1654L,
            uri = "content://synthetic-atlas-test/images/1654",
            displayName = "Second photo.jpg")
        var route by mutableStateOf(false)
        var selected by mutableStateOf<MediaRecord?>(null)

        rule.setContent {
            AtlasGalleryTheme {
                Box(Modifier.fillMaxSize()) {
                    ViewerDetailsContent(photo, loadMetadata = false,
                        onOpenFolder = { route = true },
                        modifier = Modifier.fillMaxSize())
                    if (route) {
                        Box(Modifier.fillMaxSize().testTag("atlas-details-folder-album")) {
                            androidx.compose.material3.Button(
                                onClick = { selected = neighbour },
                                modifier = Modifier.testTag("atlas-test-open-member")
                            ) {
                                androidx.compose.material3.Text("Second photo")
                            }
                        }
                    }
                    if (selected != null) {
                        Box(Modifier.fillMaxSize().testTag("atlas-details-folder-photo")) {
                            androidx.compose.material3.Button(
                                onClick = { selected = null },
                                modifier = Modifier.testTag("atlas-test-back-to-folder")
                            ) {
                                androidx.compose.material3.Text("Back to folder")
                            }
                        }
                    }
                }
            }
        }

        rule.onNodeWithTag("atlas-details-open-folder", useUnmergedTree = true)
            .performScrollTo().performClick()
        rule.onNodeWithTag("atlas-details-folder-album").assertExists()
        rule.onNodeWithTag("atlas-test-open-member").performClick()
        rule.onNodeWithTag("atlas-details-folder-photo").assertExists()
        rule.runOnIdle { assertEquals(neighbour, selected) }

        rule.onNodeWithTag("atlas-test-back-to-folder").performClick()
        rule.onNodeWithTag("atlas-details-folder-album").assertExists()
        rule.onNodeWithTag("atlas-details-folder-photo").assertDoesNotExist()
        rule.runOnIdle { route = false }
        rule.onNodeWithTag("atlas-details-open-folder", useUnmergedTree = true).assertExists()
        rule.runOnIdle { assertNull(selected) }
    }

}
