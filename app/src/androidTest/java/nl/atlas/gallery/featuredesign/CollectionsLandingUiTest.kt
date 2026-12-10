package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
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
class CollectionsLandingUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun directAndCategoryActionsRemainSeparateAndAccessOffDropsNamedRows() {
        val image = MediaRecord(id = 1L, uri = "content://atlas/image/1",
            name = "synthetic-1", relativePath = "Pictures/Synthetic/",
            sizeBytes = 1024, takenAtMillis = 1000, isVideo = false,
            widthPixels = 800, heightPixels = 1200)
        val access = mutableStateOf(CollectionAccess.PARTIAL)
        val opened = mutableListOf<String>()
        val rows = listOf(CollectionLandingMember(
            name = "Synthetic member", kindLabel = "Person", countLabel = "1 photo",
            latestDateLabel = null, photos = listOf(image), onOpen = { opened += "member" }
        ))
        compose.setContent {
            androidx.compose.material3.MaterialTheme {
                CollectionsLanding(
                    members = rows, access = access.value, load = CollectionLoad.READY,
                    listState = rememberLazyListState(),
                    onCategory = { opened += it.name },
                    onSettings = { opened += "settings" },
                    onPhotoDna = {}, onHideAlbums = {}, onRetry = {}
                ) { _, modifier -> Box(modifier.testTag("fixture")) }
            }
        }
        compose.onNodeWithText("Synthetic member").assertIsDisplayed().performClick()
        compose.onNodeWithText("Albums").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("member", "ALBUMS"), opened) }
        compose.runOnIdle { access.value = CollectionAccess.OFF }
        compose.onNodeWithText("Synthetic member").assertDoesNotExist()
        compose.onNodeWithTag("fixture", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("People and pets").assertIsDisplayed().performClick()
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.onNodeWithTag("atlas-library-status").performClick()
        compose.runOnIdle {
            assertEquals(listOf("member", "ALBUMS", "PEOPLE", "settings"), opened)
        }
    }
}
