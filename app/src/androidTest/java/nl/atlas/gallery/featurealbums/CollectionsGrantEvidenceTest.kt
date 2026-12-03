package nl.atlas.gallery.featurealbums

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featurepeopleui.buildReviewedPeopleProjection
import nl.atlas.gallery.featurepeopleui.currentReviewedPeopleCollectionRowsOrNull
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Synthetic grant/publication transition while the real landing stays mounted.
 * Uses the reviewed-person production publication fence, not Android permission
 * revocation: Android may kill the app when OS permission bits are revoked.
 */
@RunWith(AndroidJUnit4::class)
class CollectionsGrantEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark = false)).around(compose)

    @Test fun oldPublicationDropsBeforeNewPartialRowsAndOffHidesEverything() {
        val first = MediaRecord(1L, "content://media/external/images/media/1",
            "synthetic-allowed.jpg", "Pictures/Synthetic/", 1024, 1000, false,
            widthPixels = 800, heightPixels = 1200)
        val revoked = first.copy(id = 2L, uri = "content://media/external/images/media/2",
            name = "synthetic-revoked.jpg", takenAtMillis = 2000)
        val source = mutableStateOf(listOf(first, revoked))
        val roster = listOf(PersonEntry(1L, "Synthetic grant member",
            setOf(first.absolutePath, revoked.absolutePath)))
        val grant = mutableStateOf<String?>("full")
        val access = mutableStateOf(CollectionAccess.FULL)
        val projection = mutableStateOf(buildReviewedPeopleProjection(source.value, roster,
            "full", isAuthorizedPrimaryImage = { true }))

        compose.setContent {
            val current = currentReviewedPeopleCollectionRowsOrNull(
                projection.value, source.value, roster, grant.value)
            val load = if (current == null) CollectionLoad.LOADING else CollectionLoad.READY
            val scroll = rememberCollectionsScrollStates()
            AtlasEvidenceHarness(dark = false) {
                CollectionsLanding(
                    members = current.orEmpty().map { row ->
                        CollectionLandingMember(row.name, "Person",
                            "${row.accessiblePhotos} photo" +
                                if (row.accessiblePhotos == 1) "" else "s",
                            null, row.photos, onOpen = {})
                    },
                    access = access.value, load = load,
                    listState = scroll.forContent(access.value != CollectionAccess.OFF &&
                        load == CollectionLoad.READY),
                    onCategory = {}, onSettings = {}, onPhotoDna = {},
                    onHideAlbums = {}, onRetry = {}
                ) { record, modifier ->
                    Box(modifier.testTag("grant-preview-${record.id}")
                        .background(if (record.id == 1L) Color.Cyan else Color.Magenta))
                }
            }
        }
        compose.onNodeWithText("Synthetic grant member").assertHasClickAction()
        preview(1).assertExists()
        preview(2).assertExists()
        capture("full")

        // Changed grant, old publication still in memory. It must not render.
        compose.runOnIdle {
            grant.value = "partial"
            access.value = CollectionAccess.PARTIAL
        }
        preview(1).assertDoesNotExist()
        preview(2).assertDoesNotExist()
        compose.onNodeWithText("Loading collections…").assertExists()
        capture("partial-awaiting-publication")

        // New authorized inventory; revoked URI cannot return from old projection.
        compose.runOnIdle {
            source.value = listOf(first)
            projection.value = buildReviewedPeopleProjection(source.value, roster,
                "partial", isAuthorizedPrimaryImage = { it.id == first.id })
        }
        preview(1).assertExists()
        preview(2).assertDoesNotExist()
        compose.onNodeWithText("Synthetic grant member").assertHasClickAction()
        capture("partial-current")

        compose.runOnIdle {
            grant.value = null
            access.value = CollectionAccess.OFF
        }
        preview(1).assertDoesNotExist()
        preview(2).assertDoesNotExist()
        compose.onNodeWithText("Synthetic grant member").assertDoesNotExist()
        compose.onNodeWithText("Collections need photo access").assertExists()
        capture("off")
    }

    private fun preview(id: Long) =
        compose.onNodeWithTag("grant-preview-$id", useUnmergedTree = true)

    private fun capture(state: String) {
        val name = "l5f-synthetic-grant-$state"
        compose.awaitScreenStill(name)
        saveUiEvidence("$name.png")
    }
}
