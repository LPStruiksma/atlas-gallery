package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ONE-6A (#1806): a member row whose photos are still loading shows quiet tiles, never words. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-480dpi")
class CollectionStripPlaceholderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun emptyStripShowsPlaceholderTiles() {
        compose.setContent {
            androidx.compose.material3.MaterialTheme {
                CollectionPageRow(name = "Synthetic member", countLabel = "2 photos",
                    photos = emptyList(), onOpen = {}, placeholders = COLLECTION_ROW_PHOTOS,
                    modifier = Modifier.testTag("member")
                ) { record, modifier -> Box(modifier.testTag("fixture-${record.id}")) }
            }
        }
        compose.onNodeWithTag("atlas-collection-strip-placeholder", useUnmergedTree = true)
            .assertIsDisplayed()
        compose.onNodeWithText("No photo previews", useUnmergedTree = true).assertDoesNotExist()
    }
}
