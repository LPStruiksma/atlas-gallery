package nl.atlas.gallery.featurealbums

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.GalleryPublishedInventory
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
import org.junit.Assert.assertEquals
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
        val full = GalleryMediaGrant(true, true, false)
        val partial = GalleryMediaGrant(false, false, true)
        val off = GalleryMediaGrant(false, false, false)
        val publication = mutableStateOf(GalleryPublishedInventory(10L, listOf(first, revoked), full))
        // ONE-5 (#1219): the first member has the large photo, which shows its newest picture; the
        // second stands under Recent, whose row shows up to three. So both pictures are on screen.
        val both = setOf(first.absolutePath, revoked.absolutePath)
        val roster = listOf(PersonEntry(1L, "Synthetic grant member", both),
            PersonEntry(2L, "Synthetic second member", both))
        val grant = mutableStateOf(full)
        val requiredEpoch = mutableStateOf(0L)
        val projection = mutableStateOf(buildReviewedPeopleProjection(publication.value.items, roster,
            "10", isAuthorizedPrimaryImage = { true }))

        compose.setContent {
            val currentToken = currentCollectionsGrant(publication.value, grant.value, requiredEpoch.value)
            val access = when {
                !grant.value.hasAny -> CollectionAccess.OFF
                grant.value.selected && !grant.value.images -> CollectionAccess.PARTIAL
                else -> CollectionAccess.FULL
            }
            val current = currentReviewedPeopleCollectionRowsOrNull(
                projection.value, publication.value.items, roster, currentToken, hiddenAlbums = emptySet())
            val load = if (current == null) CollectionLoad.LOADING else CollectionLoad.READY
            val scroll = rememberCollectionsScrollStates()
            AtlasEvidenceHarness(dark = false) {
                CollectionsLanding(
                    members = current.orEmpty().map { row ->
                        CollectionLandingMember(row.name,
                            "${row.accessiblePhotos} photo" +
                                if (row.accessiblePhotos == 1) "" else "s",
                            "1 Jan 2001", row.photos, onOpen = {})
                    },
                    access = access, load = load,
                    listState = scroll.forContent(access != CollectionAccess.OFF &&
                        load == CollectionLoad.READY),
                    onCategory = {}, onSettings = {}, onPhotoDna = {}, onRetry = {}
                ) { record, modifier ->
                    Box(modifier.testTag("grant-preview-${record.id}")
                        .background(if (record.id == 1L) Color.Cyan else Color.Magenta))
                }
            }
        }
        assertOnScreen("Synthetic grant member", "Synthetic second member")
        assertEquals(1, previews(1))
        assertEquals(2, previews(2))
        capture("full")

        // Changed grant, old publication still in memory. It must not render.
        compose.runOnIdle {
            grant.value = partial
            requiredEpoch.value = 11L
        }
        assertNoPreviews()
        compose.onNodeWithText("Loading collections…").assertExists()
        capture("partial-awaiting-publication")

        // New authorized inventory; revoked URI cannot return from old projection.
        compose.runOnIdle {
            publication.value = GalleryPublishedInventory(11L, listOf(first), partial)
            projection.value = buildReviewedPeopleProjection(publication.value.items, roster,
                "11", isAuthorizedPrimaryImage = { it.id == first.id })
        }
        assertOnScreen("Synthetic grant member", "Synthetic second member")
        assertEquals(2, previews(1))
        assertEquals(0, previews(2))
        capture("partial-current")

        // Android can replace a selected-photo set without changing permission bits.
        // The outstanding request ticket is sufficient to hide the old strips.
        compose.runOnIdle { requiredEpoch.value = 12L }
        assertNoPreviews()
        capture("same-bit-reselection-pending")

        compose.runOnIdle {
            grant.value = off
        }
        assertNoPreviews()
        compose.onNodeWithText("Synthetic grant member").assertDoesNotExist()
        compose.onNodeWithText("Synthetic second member").assertDoesNotExist()
        compose.onNodeWithText("Collections need photo access").assertExists()
        capture("off")
    }

    private fun assertOnScreen(vararg names: String) =
        names.forEach { compose.onNodeWithText(it).assertIsDisplayed().assertHasClickAction() }

    private fun previews(id: Long): Int = compose.onAllNodesWithTag("grant-preview-$id", useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private fun assertNoPreviews() = assertEquals(0, previews(1) + previews(2))

    private fun capture(state: String) {
        val name = "l5f-synthetic-grant-$state"
        compose.awaitScreenStill(name)
        saveUiEvidence("$name.png")
    }
}
