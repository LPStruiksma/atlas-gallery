package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SYS-1 (#1595): the viewer's More menu with the new Print row, in light and dark, both
 * with AI Edit above it and as the only row (AI Edit unavailable). Synthetic MediaStore-style
 * URIs only; this proves the row's look and tap target, not the OS print sheet.
 */
@RunWith(AndroidJUnit4::class)
class Sys1PrintMenuEvidenceTest {
    @get:Rule val rule = createComposeRule()

    private val photo = MediaRecord(
        0L, "content://media/external/images/media/9100", "Synthetic frame",
        "DCIM/ATLAS-TEST/", 100, 0L, isVideo = false)

    private fun openMenu(dark: Boolean, withAiEdit: Boolean, name: String) {
        var printed: MediaRecord? = null
        rule.setContent {
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    GalleryViewer(
                        listOf(photo), photo.uri,
                        onAiEdit = if (withAiEdit) ({ }) else null,
                        onPrint = { printed = it },
                        onBack = {})
                }
            }
        }
        rule.onNodeWithTag("atlas-viewer-more").performClick()
        // Same 56 dp row as the AI Edit and Swap person siblings.
        rule.onNodeWithTag("atlas-viewer-print").assertHeightIsAtLeast(56.dp)
        if (withAiEdit) rule.onNodeWithTag("atlas-viewer-ai-edit").assertHeightIsAtLeast(56.dp)
        saveUiEvidence(name) { rule.waitForIdle() }
        rule.onNodeWithTag("atlas-viewer-print").performClick()
        rule.runOnIdle { assertEquals(photo.uri, printed?.uri) }
    }

    @Test fun printWithAiEditLight() = openMenu(false, true, "sys1-1595-viewer-more-print-light.png")
    @Test fun printWithAiEditDark() = openMenu(true, true, "sys1-1595-viewer-more-print-dark.png")
    @Test fun printOnlyLight() = openMenu(false, false, "sys1-1595-viewer-more-print-only-light.png")
    @Test fun printOnlyDark() = openMenu(true, false, "sys1-1595-viewer-more-print-only-dark.png")
}
