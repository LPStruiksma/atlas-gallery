package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.ViewModelProvider
import nl.atlas.gallery.featuregrid.ORIGINAL_PROPORTIONS_ACTION
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * VIEW-R1 (#1184): a library change republishes the Photos catalogue while a
 * full-screen viewer is open: an earlier photo removed, Favourite and Trash
 * from the viewer itself, and a newer incoming image. Back must restore the
 * photo the user ended on (after Trash: the one the viewer moved on to) at its
 * NEW index, on screen, not the pre-open grid position.
 *
 * VIEW-R2 (#2241): when that photo was on screen before it was opened, Back also
 * leaves the rows around it at the height they had, on an unchanged library and
 * after photos arrived in front of them.
 *
 * Only disposable generated PNGs are used. The fixture and the additional
 * deleted row are cleaned up by the fixture rule; no user media is touched.
 */
@RunWith(AndroidJUnit4::class)
class ViewerReturnAfterLibraryChangeTest {
    private val fixtures = SyntheticHeaderFixtures(
        sizes = List(FIXTURES) { 120 to 90 },
        folderOf = { FOLDER },
        nameOf = { step, taken -> datedPngName(taken, "$MARKER$step") }
    )
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun backRestoresEndedOnPhotoAfterEarlierMediaIsRemoved() = journey("earlier removal") { ordered, settled ->
        // A real provider removal changes the live catalogue/list identity and
        // its position map while the viewer continues to show its frozen list.
        val removed = ordered.first()
        assertTrue("remove a different photo from the one left open", removed.uri != ordered[settled].uri)
        assertEquals(1, targetContext().contentResolver.delete(Uri.parse(removed.uri), null, null))
        refreshAndAwait { items -> items.none { it.uri == removed.uri } }
        ordered[settled]
    }

    /** The reported reproduction: Favourite in the viewer republishes the catalogue. */
    @Test fun backRestoresEndedOnPhotoAfterFavouriteInTheViewer() = journey("viewer Favourite") { ordered, settled ->
        val endedOn = ordered[settled]
        val beforeEpoch = vm().publishedInventory.value.epoch
        compose.tap(hasTestTag("atlas-viewer-more")) { compose.exists(hasTestTag("atlas-viewer-favourite")) }
        compose.tap(hasTestTag("atlas-viewer-favourite"))
        allowMediaConsentUntil("Favourite") { isFavourite(endedOn.uri) }
        compose.waitUntil(60_000L) {
            vm().publishedInventory.value.epoch > beforeEpoch && !vm().busy.value
        }
        endedOn
    }

    /**
     * Viewer Trash replaces the viewer's own list: it moves on to a neighbour.
     * Back must restore the photo the viewer now shows, in the republished grid.
     */
    @Test fun backRestoresTheViewersPhotoAfterViewerTrash() = journey("viewer Trash") { ordered, settled ->
        val trashed = ordered[settled]
        compose.tap(hasTestTag("atlas-viewer-trash"))
        allowMediaConsentUntil("Trash") { isTrashed(trashed.uri) }
        refreshAndAwait { items -> items.none { it.uri == trashed.uri } }
        compose.awaitThat("the viewer moved on from the trashed photo", timeoutMs = 20_000L) {
            compose.exists(hasTestTag("atlas-photo-counter")) &&
                ordered.filter { it.uri != trashed.uri }.getOrNull(viewerIndex()) != null
        }
        ordered.filter { it.uri != trashed.uri }[viewerIndex()]
    }

    /** A newer incoming image publishes in front of everything and shifts every index. */
    @Test fun backRestoresEndedOnPhotoAfterAnIncomingImage() = journey("incoming image") { ordered, settled ->
        // Match by row id: the insert answers with a content://media/external/
        // uri while the catalogue names each row by its volume (external_primary).
        val incomingId = android.content.ContentUris.parseId(insertIncomingImage())
        refreshAndAwait { items -> items.any { it.id == incomingId } }
        ordered[settled]
    }

    @Test fun backLeavesTheRowsWhereTheyWereOnAnUnchangedLibrary() =
        rowsStay("unchanged library", TIMELINE, toItem = 13) { }

    /** Ten newer photos fill a row and a half in front of everything on screen. */
    @Test fun backLeavesTheRowsWhereTheyWereAfterTenIncomingImages() =
        rowsStay("ten incoming images", TIMELINE, toItem = 13) { insertTenAndAwait() }

    @Test fun backLeavesOriginalRowsWhereTheyWere() =
        rowsStay("original proportions", ORIGINAL_ROWS, toItem = 4) { insertTenAndAwait() }

    /** One photo fills the width here, so the next one often only peeks out at the bottom. */
    @Test fun backFromTheNextOriginalPhotoBringsItIntoView() {
        awaitFixtures()
        pickDateTakenNewestFirst()
        openOriginalRows()
        compose.onNode(hasTestTag(ORIGINAL_ROWS)).performScrollToIndex(4)
        compose.awaitWindowSettled()
        // Leave a quarter of the last photo in view at the bottom, and open the one before it.
        val grid = compose.onNode(hasTestTag(ORIGINAL_ROWS)).fetchSemanticsNode()
        val (peeking, top) = tileTops().entries.last()
        val quarter = compose.onNode(tileOf(peeking), useUnmergedTree = true).fetchSemanticsNode().size.height / 4
        val delta = top - (grid.boundsInRoot.bottom - quarter)
        compose.runOnIdle { check(grid.config[SemanticsActions.ScrollBy].action!!.invoke(0f, delta)) }
        compose.awaitWindowSettled()
        val shown = tileTops().keys.toList()
        val opened = shown[shown.indexOf(peeking) - 1]
        val inView = compose.onNode(tileOf(peeking), useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("less than half of photo $peeking before it is opened: ${tileTops()}",
            inView.boundsInRoot.height * 2 < inView.size.height)
        compose.tap(tileOf(opened))
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        val start = viewerIndex()
        compose.swipeViewerPhoto()
        compose.awaitThat("the next photo is open") { viewerIndex() == start + 1 }
        val next = peeking
        compose.onNodeWithTag("atlas-back").performClick()
        compose.awaitThat("at least half of photo $next after Back", timeoutMs = 20_000L) {
            compose.onAllNodes(tileOf(next), useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
                .any { it.boundsInRoot.height * 2 >= it.size.height - 2 }
        }
    }

    private fun openOriginalRows() {
        val action = compose.onNodeWithTag(TIMELINE).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].first { it.label == ORIGINAL_PROPORTIONS_ACTION }
        compose.runOnIdle { check(action.action()) }
        compose.waitForNode(hasTestTag(ORIGINAL_ROWS))
    }

    private fun insertTenAndAwait() {
        val ids = List(10) { android.content.ContentUris.parseId(insertIncomingImage(it)) }.toSet()
        refreshAndAwait { items -> items.count { it.id in ids } == ids.size }
    }

    /** Scrolls down, opens the photo in the middle of the screen, lets [change] happen and presses Back. */
    private fun rowsStay(name: String, gridTag: String, toItem: Int, change: () -> Unit) {
        val grid = hasTestTag(gridTag)
        awaitFixtures()
        // Fix the order independently of preferences left by another test.
        pickDateTakenNewestFirst()
        if (gridTag == ORIGINAL_ROWS) openOriginalRows()
        compose.onNode(grid).performScrollToIndex(toItem)
        compose.awaitWindowSettled()
        val before = tileTops()
        assertTrue("$name: the grid must be off its top: $before",
            compose.onNode(grid).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f)
        val opened = before.keys.toList()[before.size / 2]
        compose.tap(tileOf(opened))
        compose.waitForNode(hasTestTag("atlas-photo-counter"))
        change()
        compose.onNodeWithTag("atlas-photo-counter").assertExists()
        compose.onNodeWithTag("atlas-back").performClick()
        compose.awaitThat("$name: the grid after Back", timeoutMs = 20_000L) {
            !compose.exists(hasTestTag("atlas-photo-counter")) && compose.exists(grid) && tileTops().isNotEmpty()
        }
        compose.awaitWindowSettled()
        val after = tileTops()
        val (first, top) = before.entries.first()
        // The whole record, so a red run needs no second look at the device.
        val record = "before=$before after=$after opened=$opened"
        assertTrue("$name: photo $opened must be on screen after Back; $record", opened in after)
        assertTrue("$name: photo $first left its height $top; $record",
            after[first]?.let { kotlin.math.abs(it - top) <= 2 } == true)
    }

    /**
     * Tops of the media tiles on screen in px (unclipped), by photo id, in reading order. A row that the
     * list only keeps ready is in the tree too, not placed, with the position it had before (#1839).
     */
    private fun tileTops(): Map<Long, Int> {
        val height = compose.activity.window.decorView.height
        return compose.onAllNodes(SemanticsMatcher("a media tile") { node ->
            mediaIdOf(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) != null
        }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .filter { it.layoutInfo.isPlaced && it.positionInRoot.y + it.size.height > 0f && it.positionInRoot.y < height }
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .associate { checkNotNull(mediaIdOf(it.config[SemanticsProperties.TestTag])) to it.positionInRoot.y.toInt() }
    }

    private fun mediaIdOf(tag: String): Long? = when {
        tag.startsWith("atlas-timeline-media-") -> tag.removePrefix("atlas-timeline-media-").toLongOrNull()
        tag.startsWith("atlas-ratio-media-") && tag.endsWith("-photo") ->
            tag.removePrefix("atlas-ratio-media-").substringBefore('-').toLongOrNull()
        else -> null
    }

    private fun awaitFixtures() = compose.awaitThat("all VIEW-R1 synthetic photos published", timeoutMs = 90_000L) {
        val publication = vm().publishedInventory.value
        !publication.fromCache && publication.observedGrant?.images == true &&
            publication.observedGrant?.videos == true &&
            publication.items.count { MARKER in it.name } == FIXTURES
    }

    /**
     * Opens the first fixture, scrubs well past the first screen, lets [change]
     * republish the library under the open viewer, presses Back and checks the
     * photo [change] returns is on screen in the grid.
     */
    private fun journey(name: String, change: (List<MediaRecord>, Int) -> MediaRecord) {
        val vm = vm()
        awaitFixtures()
        val source = vm.publishedInventory.value.items.filter { MARKER in it.name }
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
        compose.showViewerFullScreen()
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

        val expected = change(ordered, settledIndex)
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
        try {
            compose.awaitThat("$name: ended-on photo is on screen after Back", timeoutMs = 20_000L) {
                visibleFixtureIds().contains(expected.id)
            }
        } catch (timeout: AssertionError) {
            throw AssertionError("$name: photo ${expected.id} must be on screen after Back; " +
                "on-screen fixture ids=${visibleFixtureIds()}", timeout)
        }
    }

    private fun targetContext() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun vm() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    private fun refreshAndAwait(published: (List<MediaRecord>) -> Boolean) {
        val vm = vm()
        // Viewer Trash may already have republished the catalogue itself.
        if (!vm.busy.value && published(vm.publishedInventory.value.items)) return
        val beforeEpoch = vm.publishedInventory.value.epoch
        InstrumentationRegistry.getInstrumentation().runOnMainSync { vm.refresh() }
        compose.waitUntil(60_000L) {
            val publication = vm.publishedInventory.value
            publication.epoch > beforeEpoch && published(publication.items) && !vm.busy.value
        }
    }

    private fun queryFlag(uri: String, column: String): Int? {
        val args = android.os.Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        return targetContext().contentResolver.query(Uri.parse(uri), arrayOf(column), args, null)
            ?.use { if (it.moveToFirst()) it.getInt(0) else null }
    }

    private fun isFavourite(uri: String) = queryFlag(uri, MediaStore.MediaColumns.IS_FAVORITE) == 1

    private fun isTrashed(uri: String) = queryFlag(uri, MediaStore.MediaColumns.IS_TRASHED) == 1

    /**
     * Android owns Favourite and Trash consent (MediaStore.create*Request).
     * Press its Allow button whenever it shows, until [done] reads true from
     * MediaStore; an app-owned synthetic row may need no prompt at all.
     */
    private fun allowMediaConsentUntil(what: String, done: () -> Boolean) {
        val automation = interactiveUiAutomation()
        try {
            compose.waitUntil(60_000L) {
                if (done()) return@waitUntil true
                clearSystemAnrDialogs()
                val roots = automation.windows.mapNotNull { it.root } +
                    listOfNotNull(automation.rootInActiveWindow)
                roots.firstOrNull { it.packageName?.toString()?.startsWith("com.android.providers.media") == true }
                    ?.let { media -> allowButton(media)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                false
            }
        } catch (timeout: Throwable) {
            throw AssertionError("$what never reached MediaStore; windows=" +
                automation.windows.joinToString { "${it.type}:${it.title}" }, timeout)
        }
    }

    private fun allowButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 30) return null
            val label = node.text?.toString()?.trim()
            if (label != null && (label.equals("Allow", true) || label.startsWith("Allow ", true))) {
                generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }?.let { return it }
            }
            return (0 until node.childCount).firstNotNullOfOrNull { walk(node.getChild(it), depth + 1) }
        }
        return walk(root, 0)
    }

    /** A newer invented PNG in the fixture folder; removed after the test. */
    private fun insertIncomingImage(number: Int = 0): Uri {
        val resolver = targetContext().contentResolver
        val taken = System.currentTimeMillis() + number * 1_000L
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, datedPngName(taken, "${MARKER}INCOMING_$number"))
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$FOLDER/")
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })) { "Could not create the incoming synthetic image" }
        incoming += uri
        val bitmap = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.rgb(40, 160, 90))
            requireNotNull(resolver.openOutputStream(uri)).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
        }, null, null)
        return uri
    }

    private val incoming = mutableListOf<Uri>()

    @After fun removeIncoming() {
        incoming.forEach { runCatching { targetContext().contentResolver.delete(it, null, null) } }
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
        tag == "atlas-timeline-media-$id" || tag == "atlas-grid-media-$id-photo" ||
            tag == "atlas-ratio-media-$id-photo"
    }

    private fun visibleFixtureIds(): List<Long> {
        val nodes = compose.onAllNodes(SemanticsMatcher("VIEW-R1 fixture tile") { node ->
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            tag.startsWith("atlas-timeline-media-") || tag.startsWith("atlas-grid-media-")
        }, useUnmergedTree = true).fetchSemanticsNodes()
        val fixtureIds = compose.activity.let { activity ->
            ViewModelProvider(activity)[GalleryViewModel::class.java]
                .publishedInventory.value.items
                .filter { MARKER in it.name }
                .map { it.id }.toSet()
        }
        return nodes
            // Composed is not shown: a tile counts when it is placed (one that the grid
            // only prepares reports the grid's corner, #2648) and lies in the window.
            .filter { it.layoutInfo.isPlaced && it.size.width > 0 && it.size.height > 0 && it.boundsInRoot.bottom > 0f &&
                it.boundsInRoot.top < compose.activity.window.decorView.height &&
                it.boundsInRoot.right > 0f && it.boundsInRoot.left < compose.activity.window.decorView.width }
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
        const val TIMELINE = "atlas-timeline-grid"
        const val ORIGINAL_ROWS = "atlas-ratio-gallery"
        /** Pictures opens in squares of 7 columns, about 70 photos on a screen: there is more to scroll to. */
        const val FIXTURES = 120
        const val FOLDER = "ATLAS-View-R1-Return"
        const val MARKER = "VIEW_R1_FIXTURE_"
    }
}
