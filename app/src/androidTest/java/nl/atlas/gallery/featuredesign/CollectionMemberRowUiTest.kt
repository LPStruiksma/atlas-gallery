package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CollectionMemberRowUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun memberIsOneActionAndPreviewRefsFollowCurrentInput() {
        val first = MediaRecord(id = 1L, uri = "content://atlas/image/1",
            name = "synthetic-1", relativePath = "Pictures/Synthetic/",
            sizeBytes = 1024, takenAtMillis = 1000, isVideo = false,
            widthPixels = 800, heightPixels = 1200)
        val second = first.copy(id = 2L, uri = "content://atlas/image/2",
            widthPixels = 1600, heightPixels = 800)
        val refs = mutableStateOf(listOf(first, second))
        var opens = 0
        compose.setContent {
            androidx.compose.material3.MaterialTheme {
                CollectionMemberRow(
                    name = "Synthetic member", countLabel = "2 photos",
                    latestDateLabel = "Nov 30, 2026", photos = refs.value,
                    onOpen = { opens++ }, modifier = Modifier.testTag("member")
                ) { record, modifier ->
                    Box(modifier.testTag("fixture-${record.id}"))
                }
            }
        }
        compose.onNodeWithTag("member").assertHasClickAction()
            .assertTextContains("Synthetic member")
            .assertTextContains("2 photos", substring = true)
            .assertTextContains("Nov 30, 2026", substring = true)
            .performClick()
        compose.runOnIdle { assertEquals(1, opens) }
        compose.onNodeWithTag("fixture-1", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("fixture-2", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { refs.value = listOf(second) }
        compose.onNodeWithTag("fixture-1", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("fixture-2", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnIdle { refs.value = emptyList() }
        compose.onNodeWithTag("fixture-2", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("No photo previews", useUnmergedTree = true).assertIsDisplayed()
    }
}
