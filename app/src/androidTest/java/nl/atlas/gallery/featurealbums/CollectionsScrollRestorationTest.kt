package nl.atlas.gallery.featurealbums

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionsLanding
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real landing composable with synthetic rows; no media or identity I/O. */
@RunWith(AndroidJUnit4::class)
class CollectionsScrollRestorationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun restoredPositionSurvivesNavigationAndLoadingAfterRecreation() {
        val restoration = StateRestorationTester(compose)
        val landingOpen = mutableStateOf(true)
        val load = mutableStateOf(CollectionLoad.READY)
        val access = mutableStateOf(CollectionAccess.FULL)
        val rows = (1L..16L).map { id ->
            val photo = MediaRecord(id = id, uri = "content://atlas/image/$id",
                name = "synthetic-$id", relativePath = "Pictures/Synthetic/",
                sizeBytes = 1024, takenAtMillis = id, isVideo = false,
                widthPixels = 800, heightPixels = 1200)
            CollectionLandingMember("Synthetic member $id", "Person", "1 photo",
                null, listOf(photo), onOpen = {})
        }
        lateinit var scroll: CollectionsScrollStates
        restoration.setContent {
            scroll = rememberCollectionsScrollStates()
            MaterialTheme {
                if (landingOpen.value) {
                    CollectionsLanding(
                        members = rows, access = access.value, load = load.value,
                        listState = scroll.forContent(
                            access.value != CollectionAccess.OFF &&
                                load.value == CollectionLoad.READY),
                        onCategory = {}, onSettings = {}, onPhotoDna = {},
                        onHideAlbums = {}, onRetry = {}
                    ) { _, modifier -> Box(modifier.testTag("synthetic-strip")) }
                }
            }
        }
        compose.onNodeWithTag("atlas-collections-list").performScrollToIndex(8)
        val anchor = compose.runOnIdle {
            assertEquals(8, scroll.ready.firstVisibleItemIndex)
            scroll.ready.firstVisibleItemIndex to scroll.ready.firstVisibleItemScrollOffset
        }
        compose.runOnIdle { landingOpen.value = false }
        compose.runOnIdle { landingOpen.value = true }
        compose.runOnIdle {
            assertEquals(anchor, scroll.ready.firstVisibleItemIndex to
                scroll.ready.firstVisibleItemScrollOffset)
            load.value = CollectionLoad.LOADING
        }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            assertEquals(anchor, scroll.ready.firstVisibleItemIndex to
                scroll.ready.firstVisibleItemScrollOffset)
            access.value = CollectionAccess.OFF
        }
        compose.onNodeWithTag("synthetic-strip", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle {
            access.value = CollectionAccess.FULL
            load.value = CollectionLoad.READY
        }
        compose.runOnIdle {
            assertEquals(anchor, scroll.ready.firstVisibleItemIndex to
                scroll.ready.firstVisibleItemScrollOffset)
        }
    }
}
