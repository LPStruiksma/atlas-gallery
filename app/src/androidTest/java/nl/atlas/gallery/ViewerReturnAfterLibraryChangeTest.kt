package nl.atlas.gallery

import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelProvider
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * VIEW-R1 (#1184): a synthetic MediaStore deletion republishes the Photos
 * catalogue while a full-screen viewer is open. Back must restore the photo
 * the user ended on at its NEW index, not the pre-open grid position.
 *
 * Only disposable generated PNGs are used. The fixture and the additional
 * deleted row are cleaned up by the fixture rule; no user media is touched.
 */
@RunWith(AndroidJUnit4::class)
class ViewerReturnAfterLibraryChangeTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(FIXTURES) { 120 to 90 },
        folderOf = { FOLDER },
        nameOf = { step, _ -> "IMG_VIEW_R1_FIXTURE_$step.png" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun backRestoresEndedOnPhotoAfterEarlierMediaIsRemoved() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
        compose.awaitThat("all VIEW-R1 synthetic photos published", timeoutMs = 90_000L) {
            val publication = vm.publishedInventory.value
            !publication.fromCache && publication.observedGrant?.images == true &&
                publication.observedGrant?.videos == true &&
                publication.items.count { it.name.startsWith(PREFIX) } == FIXTURES
        }
        val source = vm.publishedInventory.value.items.filter { it.name.startsWith(PREFIX) }
        assertEquals(FIXTURES, source.size)

        // Fix the order independently of preferences left by another test.
        pickDateTakenNewestFirst()
        val ordered = sortMedia(
            source,
            MediaSort(MediaSortKey.DATE_CREATED, SortDirection.DESCENDING),
            12345L
        )
        assertTrue("fixture catalogue has enough distinct items", ordered.size > 24)

        // Open the first tile, then scrub well beyond the initial viewport.
        compose.onNode(tileOf(ordered.first().id), useUnmergedTree = true).performClick()
        compose.waitUntil(20_000L) {
            compose.onAllNodes(hasTestTag("atlas-photo-counter"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val strip = compose.onNodeWithTag("atlas-filmstrip")
        repeat(8) {
            if (viewerIndex() < 20) {
                strip.performTouchInput {
                    swipeLeft(startX = width * .82f, endX = width * .22f, durationMillis = 220)
                }
                compose.waitForIdle()
            }
        }
        val settledIndex = viewerIndex()
        assertTrue("viewer scrub must move beyond the original viewport: $settledIndex", settledIndex >= 12)
        val endedOn = ordered[settledIndex]
        val removed = ordered.first()
        assertTrue("remove a different photo from the one left open", removed.uri != endedOn.uri)

        // A real provider removal changes the live catalogue/list identity and
        // its position map while the viewer continues to show its frozen list.
        val beforeEpoch = vm.publishedInventory.value.epoch
        assertEquals(1, instrumentation.targetContext.contentResolver.delete(
            Uri.parse(removed.uri), null, null))
        instrumentation.runOnMainSync { vm.refresh() }
        compose.waitUntil(60_000L) {
            val publication = vm.publishedInventory.value
            publication.epoch > beforeEpoch &&
                publication.items.none { it.uri == removed.uri } &&
                publication.items.any { it.uri == endedOn.uri } &&
                !vm.busy.value
        }
        compose.onNodeWithTag("atlas-photo-counter").assertExists()

        // Back must resolve the settled URI against the re-published Photos
        // list and scroll to its shifted position, rather than preserve index N.
        compose.onNodeWithTag("atlas-back").performClick()
        compose.waitUntil(20_000L) {
            compose.onAllNodes(hasTestTag("atlas-photo-counter"))
                .fetchSemanticsNodes().isEmpty()
        }
        // Restoration promises visibility, not first-row alignment: the grid
        // retains its scroll offset when the destination is already visible.
        // Date headers and grid row clamping can also place earlier tiles first.
        compose.awaitThat("ended-on photo is visibly restored after publication",
            timeoutMs = 20_000L) {
            visibleFixtureIds().contains(endedOn.id)
        }
        assertTrue(
            "ended-on photo ${endedOn.id} must be visible after Back; " +
                "visible fixture ids=${visibleFixtureIds()}",
            visibleFixtureIds().contains(endedOn.id)
        )
    }

    // Current main: Date taken is picked in the sort menu; the direction is the
    // order line's own toggle (same steps as GalleryMediaStoreObserverJourneyTest).
    private fun pickDateTakenNewestFirst() {
        compose.tap(hasTestTag("atlas-photos-sort"))
        compose.awaitThat("Date taken in the sort menu", timeoutMs = 15_000L) {
            compose.exists(hasTestTag("atlas-media-sort-date_created"))
        }
        compose.tap(hasTestTag("atlas-media-sort-date_created"))
        compose.awaitThat("sort menu closed", timeoutMs = 15_000L) {
            !compose.exists(hasTestTag("atlas-photos-sort-menu")) &&
                !compose.exists(hasTestTag("atlas-photos-sort-sheet"))
        }
        if (compose.exists(hasTestTag("atlas-photos-sort-direction") and
                hasContentDescription("Oldest first", substring = true))) {
            compose.tap(hasTestTag("atlas-photos-sort-direction"))
        }
        compose.awaitThat("order line reads Newest first", timeoutMs = 15_000L) {
            compose.exists(hasTestTag("atlas-photos-sort-direction") and
                hasContentDescription("Newest first", substring = true))
        }
    }

    private fun viewerIndex(): Int = compose.onNodeWithTag("atlas-photo-counter")
        .fetchSemanticsNode().config[SemanticsProperties.Text]
        .joinToString("") { it.text }.substringBefore(" of ").toInt() - 1

    private fun tileOf(id: Long) = SemanticsMatcher("VIEW-R1 synthetic photo $id") { node ->
        val tag = node.config.getOrNull(SemanticsProperties.TestTag)
        tag == "atlas-timeline-media-$id" || tag == "atlas-grid-media-$id-photo"
    }

    private fun visibleFixtureIds(): List<Long> {
        val nodes = compose.onAllNodes(SemanticsMatcher("VIEW-R1 fixture tile") { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
        }, useUnmergedTree = true).fetchSemanticsNodes()
        val fixtureIds = compose.activity.let { activity ->
            ViewModelProvider(activity)[GalleryViewModel::class.java]
                .publishedInventory.value.items
                .filter { it.name.startsWith(PREFIX) }
                .map { it.id }.toSet()
        }
        return nodes
            .filter { it.size.width > 0 && it.size.height > 0 }
            .sortedWith(compareBy({ it.boundsInRoot.top }, { it.boundsInRoot.left }))
            .mapNotNull { node ->
                val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                val id = when {
                    tag.startsWith("atlas-timeline-media-") ->
                        tag.removePrefix("atlas-timeline-media-")
                    tag.startsWith("atlas-grid-media-") ->
                        tag.removePrefix("atlas-grid-media-").substringBefore('-')
                    else -> ""
                }
                id.toLongOrNull()?.takeIf { it in fixtureIds }
            }
    }

    private companion object {
        const val FIXTURES = 40
        const val FOLDER = "ATLAS-View-R1-Return"
        const val PREFIX = "IMG_VIEW_R1_FIXTURE_"
    }
}
