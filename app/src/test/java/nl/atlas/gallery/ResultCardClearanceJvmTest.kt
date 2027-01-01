package nl.atlas.gallery

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlin.math.floor
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featurealbums.HiddenMediaScreen
import nl.atlas.gallery.featuredesign.AtlasCollectionsSection
import nl.atlas.gallery.featuredesign.AtlasCollectionsSections
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasFoldWhenScrolled
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasResultClearance
import nl.atlas.gallery.featuredesign.AtlasResultGap
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.LocalAtlasHeaderCollapsed
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.aboveResultCards
import nl.atlas.gallery.featuredesign.holdsResultRoom
import nl.atlas.gallery.featuredesign.rememberAtlasResultClearance
import nl.atlas.gallery.featuredesign.reportsResultCards
import nl.atlas.gallery.featuregrid.AtlasFeatureGrid
import nl.atlas.gallery.featuregrid.AtlasRatioGallery
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.GalleryZoomStop
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featureorganization.HiddenUndoMessages
import nl.atlas.gallery.featureorganization.HiddenUndoSnackbarHost
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featureorganization.folderTrashMessage
import nl.atlas.gallery.featureorganization.folderTrashOutcome
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryUiState
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featuretrash.TrashItem
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashRowState
import nl.atlas.gallery.featuretrash.TrashScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2200 on the JVM at the S24+ emulator's size (1080 x 2340 px, 450 dpi, 135 px navigation bar):
 * while a result card lies above the pill, the last row of a page scrolls clear of it and takes a
 * finger's tap. The real pages, cards and pill, wired as MainActivity wires them (its own wiring is
 * pinned by result-card-clearance-2200.mjs and driven by ResultCardClearanceJourneyTest).
 * Invented names and painted stills only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h832dp-450dpi")
class ResultCardClearanceJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** [ownDp]: what the page itself keeps below its last row, on top of the bar. */
    private enum class Page(val list: String, val lastRow: String, val opens: Any, val ownDp: Int) {
        COLLECTIONS("atlas-collections-list", "atlas-albums-hidden-row", "hidden", 28),
        ALBUMS("atlas-album-grid", "atlas-albums-trash-row", "trash", 28),
        PEOPLE("atlas-people-home", "atlas-people-profile-12", 12L, 12 + 20),
        PICTURES_TIMELINE("atlas-timeline-grid", "atlas-timeline-media-119", 119L, 0),
        PICTURES_DAYS("atlas-ratio-gallery", "atlas-ratio-media-119-photo", 119L, 0),
        PICTURES_GRID("atlas-feature-grid", "atlas-grid-media-119-photo", 119L, 0)
    }

    private val messages = SelectionResultMessages()
    private val hidden = HiddenUndoMessages()
    private var page by mutableStateOf(Page.COLLECTIONS)
    private var fontScale by mutableStateOf(1f)
    private var dark by mutableStateOf(false)
    private var room by mutableStateOf(true)
    /** Trash shows its own buttons in the pill's place. */
    private var ownBar by mutableStateOf(false)
    private var selection by mutableStateOf<Set<String>?>(null)
    private var opened: Any? = null
    private var previewsComposed = 0

    private val ratios = floatArrayOf(1.5f, 0.75f, 1.0f, 0.56f, 1.33f, 1.78f)
    private val photos = List(120) { i ->
        MediaRecord(i.toLong(), "content://atlas.test/2200/$i", "Still $i", "DCIM/ATLAS-TEST/", 1_000L + i,
            1_700_000_000_000L - (i / 9) * 86_400_000L, isVideo = false,
            providerVersion = "synthetic-2200", generationModified = 1L,
            widthPixels = (1000 * ratios[i % ratios.size]).toInt(), heightPixels = 1000)
    }
    private val people = List(12) { i ->
        PeopleProfileUi(i + 1L, "Synthetic person ${i + 1}", accessiblePhotos = 400 - i,
            confirmedPhotoReferences = 400 - i)
    }

    @Composable
    private fun Still(photo: MediaRecord, modifier: Modifier) {
        SideEffect { previewsComposed++ }
        val tint = Color.hsv((photo.id * 47 % 360).toFloat(), .35f, .85f)
        Canvas(modifier) {
            drawRect(Brush.verticalGradient(listOf(tint, Color(0xFFF4D9B0))))
            drawOval(Color(0xFF4E7D5B), Offset(-size.width * .2f, size.height * .6f),
                Size(size.width * 1.4f, size.height * .8f))
        }
    }

    @Composable
    private fun PageContent(modifier: Modifier) {
        val open: (MediaRecord) -> Unit = { opened = it.id }
        val select: (Set<String>) -> Unit = { selection = it }
        val toggle: (MediaRecord) -> Unit = { selection = selection.orEmpty() + it.uri }
        when (page) {
            Page.COLLECTIONS -> CollectionsLanding(
                members = List(4) { i ->
                    CollectionLandingMember("Synthetic album $i", "5 items", "Dec 22, 2026",
                        photos.subList(i * 3, i * 3 + 3)) {}
                },
                access = CollectionAccess.FULL, load = CollectionLoad.READY,
                listState = rememberLazyListState(), modifier = modifier,
                onCategory = {}, onSettings = {}, onPhotoDna = {}, onRetry = {},
                hiddenCount = 1, onOpenHidden = { opened = "hidden" }, onOpenTrash = { opened = "trash" }
            ) { photo, m -> Still(photo, m) }
            Page.ALBUMS -> Column(modifier) {
                AtlasCollectionsSections(AtlasCollectionsSection.ALBUMS, {})
                AtlasAlbumsScreen(
                    albums = List(14) { i ->
                        AlbumSummary("Pictures/Synthetic $i/", "Synthetic $i", 9, 9, 0, null, false, 100L - i,
                            coverMedia = photos[i])
                    },
                    sort = AlbumSort.RECENT, onSort = {}, onOpenAlbum = { opened = it.relativePath },
                    mediaFilter = AlbumMediaFilter.ALL, onMediaFilterChange = {},
                    onReorderAlbums = {}, onOpenHidden = { opened = "hidden" }, hiddenCount = 1,
                    onOpenTrash = { opened = "trash" }, coverRenderer = { photo, m -> Still(photo, m) })
            }
            Page.PEOPLE -> Column(modifier) {
                AtlasCollectionsSections(AtlasCollectionsSection.PEOPLE, {})
                PeopleHomeScreen(
                    state = PeopleHomeUiState(discovery = FaceDiscoveryUiState(FaceDiscoveryPhase.FINISHED,
                        processed = 120, eligible = 120, observedPermissionEpoch = "synthetic-grant"),
                        profiles = people),
                    onOpenProfile = { opened = it }, currentPermissionEpoch = "synthetic-grant",
                    importedPhotoRows = people.associate {
                        it.personId to photos.subList(it.personId.toInt() * 3, it.personId.toInt() * 3 + 3)
                    },
                    photoPreview = { photo, m -> Still(photo, m) })
            }
            Page.PICTURES_TIMELINE -> AtlasTimelineGallery(photos, TimelineSort.NEWEST, rememberLazyGridState(),
                onOpen = open, modifier = modifier, catalogueEpoch = 2200L, selectedMediaUris = selection,
                onSelectionChange = select, onMediaToggle = toggle)
            Page.PICTURES_DAYS -> AtlasRatioGallery(items = photos,
                aspectRatioOf = { it.widthPixels / it.heightPixels.toFloat() }, onOpen = open, modifier = modifier,
                state = rememberLazyListState(), catalogueEpoch = 2200L, onCompactGridRequested = {},
                dayStop = GalleryZoomStop.LARGE, onDayStopChange = {}, dateMillisOf = { it.takenAtMillis },
                selectedMediaUris = selection, onSelectionChange = select, onMediaToggle = toggle)
            Page.PICTURES_GRID -> AtlasFeatureGrid(photos, rememberLazyGridState(), busy = false, onOpen = open,
                modifier = modifier, catalogueEpoch = 2200L, showViewAs = false, selectedMediaUris = selection,
                onSelectionChange = select, onMediaToggle = toggle)
        }
    }

    /** MainActivity's Scaffold: People is padded above the bar, the other pages draw under it. */
    @Composable
    private fun App(content: @Composable (Modifier) -> Unit = { PageContent(it) }) {
        val clearance = rememberAtlasResultClearance()
        Scaffold(
            snackbarHost = {
                Column(if (room) Modifier.reportsResultCards(clearance) else Modifier) {
                    SelectionResultSnackbarHost(messages)
                    HiddenUndoSnackbarHost(hidden)
                }
            },
            bottomBar = { if (!ownBar) AtlasGalleryNavigation(if (page.name.startsWith("PICTURES")) AtlasDestination.PHOTOS
                else AtlasDestination.ALBUMS, {}) }
        ) { insets ->
            val under = page != Page.PEOPLE
            val bottom = insets.calculateBottomPadding()
            CompositionLocalProvider(
                LocalAtlasBottomChrome provides if (under) bottom else 0.dp,
                LocalAtlasResultClearance provides clearance,
                LocalGalleryPublicationEpoch provides 2200L
            ) {
                Column(Modifier.fillMaxSize().holdsResultRoom(clearance)
                    .padding(top = insets.calculateTopPadding(), bottom = if (under) 0.dp else bottom)) {
                    content(Modifier.weight(1f))
                }
            }
        }
    }

    private fun show(first: Page, scale: Float = 1f, inDark: Boolean = false) {
        page = first
        fontScale = scale
        dark = inDark
        mount { key(page, fontScale, dark, room) { App() } }
        awaitPage()
    }

    private fun mount(content: @Composable () -> Unit) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
            AtlasGalleryTheme(dark = dark, content = content)
        }
    }

    /** The S24+ emulator's bars; Robolectric has none of its own. */
    private fun insets(keyboardPx: Int) {
        compose.runOnUiThread {
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            ViewCompat.dispatchApplyWindowInsets(content, WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, STATUS_BAR_PX, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION_BAR_PX))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboardPx))
                .build())
        }
        compose.waitForIdle()
    }

    private fun awaitPage(list: String = page.list) {
        awaitList(list)
        insets(keyboardPx = 0) // last: a rebuilt page asks Robolectric for its own, empty ones
        awaitList(list) // the bars change the page's size, and Pictures plans its rows once more
        assertTrue("the bars are in play", bounds("atlas-nav-pill").bottom <= rootHeight() - NAVIGATION_BAR_PX)
    }

    /** Pictures plans its rows off the main thread and shows no list until it has them. */
    private fun awaitList(list: String) {
        compose.waitUntil(20_000L) {
            compose.mainClock.advanceTimeBy(100L)
            compose.onAllNodesWithTag(list).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    private fun rootHeight() = compose.onRoot().fetchSemanticsNode().size.height

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun px(dp: Int) = dp * compose.activity.resources.displayMetrics.density
    private fun copied(text: String = "Copied 2 items to Trips") = compose.runOnIdle { messages.show(text) }
    private fun dismiss() = compose.runOnUiThread {
        messages.current?.let { messages.dismiss(it.generation) }
        hidden.current?.let { hidden.dismiss(it.generation) }
    }
    private fun cards() = compose.onAllNodesWithTag(CARD)

    private fun atEnd() = with(compose.onNodeWithTag(page.list).fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange]) { value() >= maxValue() }

    /** Drags with a finger that starts above the card and rests before it lifts, so nothing flings. */
    private fun dragUp(listTag: String = page.list) {
        val list = bounds(listTag)
        val limit = compose.onAllNodesWithTag(CARD).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top
            ?: bounds("atlas-nav-pill").top
        val from = minOf(limit, list.bottom) - 40f
        // Whole pixels, as Compose takes a rounded half pixel for a move of the album covers.
        val step = floor((from - list.top - 60f) / 6f)
        compose.onNodeWithTag(listTag).performTouchInput {
            down(Offset(width * .4f, from - list.top))
            repeat(6) { moveBy(Offset(0f, -step)) }
            moveBy(Offset.Zero, delayMillis = 120L)
            up()
        }
        compose.waitForIdle()
    }

    private fun dragToEnd() {
        var drags = 0
        while (!atEnd()) {
            check(drags++ < 40) { "$page never reached its end" }
            dragUp()
        }
    }

    private fun tapsOnTheLastRowArrive(on: Page, scale: Float) {
        show(on, scale)
        dragToEnd()
        copied()
        dragToEnd()
        val card = bounds(CARD)
        val row = bounds(on.lastRow)
        assertTrue("$on: row $row lies under card $card", row.bottom <= card.top)
        // The page's own margin and one gap, so neither the bar nor an inset is counted twice.
        assertEquals("$on: room above the card", px(on.ownDp) + px(AtlasResultGap.value.toInt()),
            card.top - row.bottom, 2f)
        cards().assertCountEquals(1)
        compose.onNodeWithTag(on.lastRow).performClick()
        compose.runOnIdle { assertEquals(on.opens, opened) }
        cards().assertCountEquals(1) // the tap came through while the card was still up
    }

    @Test fun collectionsLastRowAt100() = tapsOnTheLastRowArrive(Page.COLLECTIONS, 1f)
    @Test fun collectionsLastRowAt200() = tapsOnTheLastRowArrive(Page.COLLECTIONS, 2f)
    @Test fun albumsLastRowAt100() = tapsOnTheLastRowArrive(Page.ALBUMS, 1f)
    @Test fun albumsLastRowAt200() = tapsOnTheLastRowArrive(Page.ALBUMS, 2f)
    @Test fun peopleLastRowAt100() = tapsOnTheLastRowArrive(Page.PEOPLE, 1f)
    @Test fun peopleLastRowAt200() = tapsOnTheLastRowArrive(Page.PEOPLE, 2f)
    @Test fun picturesTimelineLastRowAt100() = tapsOnTheLastRowArrive(Page.PICTURES_TIMELINE, 1f)
    @Test fun picturesTimelineLastRowAt200() = tapsOnTheLastRowArrive(Page.PICTURES_TIMELINE, 2f)
    @Test fun picturesDayRowsLastRowAt100() = tapsOnTheLastRowArrive(Page.PICTURES_DAYS, 1f)
    @Test fun picturesDayRowsLastRowAt200() = tapsOnTheLastRowArrive(Page.PICTURES_DAYS, 2f)
    @Test fun picturesGridLastRowAt100() = tapsOnTheLastRowArrive(Page.PICTURES_GRID, 1f)
    @Test fun picturesGridLastRowAt200() = tapsOnTheLastRowArrive(Page.PICTURES_GRID, 2f)

    /** The cause, kept as a test: without the room the card keeps the last row and its tap. */
    @Test fun withoutTheRoomTheCardTakesTheLastRowsTap() {
        room = false
        show(Page.COLLECTIONS)
        copied()
        dragToEnd()
        val row = bounds(page.lastRow)
        val covered = Offset(row.center.x, row.bottom - px(8))
        assertTrue("card ${bounds(CARD)} row $row", bounds(CARD).contains(covered))
        compose.onNodeWithTag(page.lastRow).performTouchInput { click(covered - row.topLeft) }
        compose.runOnIdle { assertNull(opened) }
    }

    /** A page at its very end glides back onto the bar, all of it together, and rests where it was. */
    @Test fun whenTheCardGoesTheEndOfThePageGlidesBack() {
        for (on in Page.entries) {
            if (on == Page.entries.first()) show(on) else {
                compose.runOnIdle { page = on }
                awaitPage()
            }
            dragToEnd()
            val rest = bounds(on.lastRow).bottom
            copied()
            dragToEnd()
            val lifted = bounds(on.lastRow).bottom
            assertTrue("$on: lifted $lifted rest $rest", lifted < rest - 100f)
            compose.mainClock.autoAdvance = false
            val seen = mutableListOf(lifted)
            dismiss()
            repeat(30) {
                compose.mainClock.advanceTimeByFrame()
                seen += bounds(on.lastRow).bottom
                if (on == Page.ALBUMS) assertRowsKeepTogether(seen)
            }
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            assertEquals("$on: never up again: $seen", seen.sorted(), seen)
            assertTrue("$on: a glide, not a jump: $seen", seen.count { it > lifted + 1f && it < rest - 1f } >= 4)
            assertEquals("$on: back at rest: $seen", rest, bounds(on.lastRow).bottom, 1f)
        }
    }

    /** Covers animate their own moves in Albums; the glide must not pull them off the rows below. */
    private var coverToRow = Float.NaN
    private fun assertRowsKeepTogether(frames: List<Float>) {
        val cover = compose.onAllNodesWithTag("atlas-album-card").fetchSemanticsNodes().last()
        val gap = frames.last() - (cover.positionInRoot.y + cover.size.height)
        if (coverToRow.isNaN()) coverToRow = gap
        assertEquals("covers and rows part in frame ${frames.size}: $frames", coverToRow, gap, 2f)
    }

    /** Away from the end nothing moves, no tile changes size and no page recomposes its photos. */
    @Test fun inTheMiddleOfAPageACardMovesNothing() {
        for (on in Page.entries) {
            if (on == Page.entries.first()) show(on) else {
                compose.runOnIdle { page = on }
                awaitPage()
            }
            if (on != Page.COLLECTIONS) dragUp()
            fun picture() = compose.onNodeWithTag(on.list).fetchSemanticsNode().children
                .map { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null } to it.boundsInRoot }
            // Rows that just scrolled out stay in the tree until the next measure, so a node may
            // disappear here; one that moved, changed size or is new would be in the difference.
            val before = picture().toSet()
            val viewport = bounds(on.list)
            val composed = previewsComposed
            copied()
            cards().assertCountEquals(1)
            assertEquals("$on, card up", emptyList<Any>(), picture() - before)
            assertEquals(viewport, bounds(on.list))
            dismiss()
            compose.waitForIdle()
            cards().assertCountEquals(0)
            assertEquals("$on, card gone", emptyList<Any>(), picture() - before)
            assertTrue("$on shows rows", picture().size > 2)
            assertEquals("$on composed its photos again", composed, previewsComposed)
        }
    }

    /** Wrapped text, then a second card: the room follows what is really drawn, up and down. */
    @Test fun theRoomFollowsTheCardsHeight() {
        show(Page.COLLECTIONS, scale = 2f)
        copied("Copied")
        dragToEnd()
        val oneLine = bounds(CARD)
        assertTrue(bounds(page.lastRow).bottom <= oneLine.top)
        copied("Copied 39 of 42 items to Synthetic trips. 3 items could not be copied")
        dragToEnd()
        val wrapped = bounds(CARD)
        assertTrue("wraps: $oneLine $wrapped", wrapped.height > oneLine.height * 1.8f)
        assertTrue("row ${bounds(page.lastRow)} card $wrapped", bounds(page.lastRow).bottom <= wrapped.top)
        compose.runOnIdle { messages.show("Copied"); hidden.show("1 item unhidden") {} }
        dragToEnd()
        val upper = bounds(CARD)
        val lower = bounds("atlas-hidden-result")
        assertTrue("two cards: $upper $lower", upper.bottom <= lower.top)
        assertTrue("row ${bounds(page.lastRow)} cards from ${upper.top}", bounds(page.lastRow).bottom <= upper.top)
        compose.onNodeWithTag(page.lastRow).performClick()
        compose.runOnIdle { assertEquals(page.opens, opened) }
        // One of the two goes: the page settles onto the other.
        compose.runOnUiThread { hidden.dismiss(hidden.current!!.generation) }
        compose.waitForIdle()
        assertEquals(px(28) + px(8), bounds(CARD).top - bounds(page.lastRow).bottom, 2f)
    }

    /** A long-press drag at the end of Pictures survives a card that comes and goes under it. */
    @Test fun aDragSelectionOutlivesTheCard() {
        for (on in listOf(Page.PICTURES_TIMELINE, Page.PICTURES_DAYS, Page.PICTURES_GRID)) {
            selection = null
            if (on == Page.PICTURES_TIMELINE) show(on) else {
                compose.runOnIdle { page = on }
                awaitPage()
            }
            dragToEnd()
            val rest = bounds(on.lastRow).bottom
            copied()
            dragToEnd()
            val list = bounds(on.list)
            val tag = { id: Int -> on.lastRow.replace("119", "$id") }
            val last = bounds(tag(119))
            val earlier = bounds(tag(112))
            compose.onNodeWithTag(on.list).performTouchInput {
                down(last.center - list.topLeft)
                moveBy(Offset.Zero, delayMillis = viewConfiguration.longPressTimeoutMillis + 100L)
            }
            compose.runOnIdle { assertEquals("$on", setOf(photos[119].uri), selection) }
            // The card goes and another comes while the finger is down: nothing slides under it.
            dismiss()
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            cards().assertCountEquals(0)
            assertEquals("$on: held still", last, bounds(tag(119)))
            copied("Copied")
            dismiss()
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            assertEquals("$on: held still", last, bounds(tag(119)))
            compose.onNodeWithTag(on.list).performTouchInput {
                val to = earlier.center - list.topLeft
                val from = last.center - list.topLeft
                repeat(6) { moveTo(from + (to - from) * ((it + 1) / 6f)) }
            }
            compose.runOnIdle { assertEquals("$on", photos.subList(112, 120).map { it.uri }.toSet(), selection) }
            compose.onNodeWithTag(on.list).performTouchInput { up() }
            compose.waitForIdle()
            compose.runOnIdle { assertEquals("$on: kept", 8, selection?.size) }
            assertEquals("$on: settles once the finger lifts", rest, bounds(tag(119)).bottom, 1f)
        }
    }

    /** The room below the last row is not more photos: the fast-scroll handle stays at the bottom. */
    @Test fun theMonthHandleStaysAtTheEndWhenACardComes() {
        fun handle() = compose.onNodeWithTag("atlas-timeline-date-scrub", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        for (on in listOf(Page.PICTURES_TIMELINE, Page.PICTURES_DAYS)) {
            if (on == Page.PICTURES_TIMELINE) show(on) else {
                compose.runOnIdle { page = on }
                awaitPage()
            }
            dragToEnd()
            assertEquals("$on: at the end", 1f, handle(), 0f)
            copied()
            cards().assertCountEquals(1)
            assertEquals("$on: a card came", 1f, handle(), 0f)
            dragToEnd()
            assertEquals("$on: scrolled above the card", 1f, handle(), 0f)
            dismiss()
            compose.waitForIdle()
            assertEquals("$on: the card went", 1f, handle(), 0f)
            repeat(3) {
                compose.onNodeWithTag(on.list).performTouchInput {
                    down(Offset(width * .4f, height * .3f))
                    repeat(6) { moveBy(Offset(0f, 150f)) }
                    moveBy(Offset.Zero, delayMillis = 120L)
                    up()
                }
            }
            copied()
            assertTrue("$on: away from the end it still tells the place", handle() < 1f)
            dismiss()
            compose.waitForIdle()
        }
    }

    /** A headline that folded because its rows then all fit does not open again over a card's room. */
    @Test fun aFoldedHeadlineStaysFoldedWhileACardIsUp() {
        lateinit var clearance: AtlasResultClearance
        lateinit var state: LazyListState
        compose.setContent {
            clearance = rememberAtlasResultClearance()
            state = rememberLazyListState()
            CompositionLocalProvider(LocalAtlasResultClearance provides clearance) {
                Column(Modifier.size(300.dp, 600.dp)) {
                    AtlasFoldWhenScrolled(state) {
                        Box(Modifier.testTag("headline")
                            .size(300.dp, if (LocalAtlasHeaderCollapsed.current) 56.dp else 200.dp))
                    }
                    LazyColumn(Modifier.weight(1f), state, PaddingValues(0.dp).aboveResultCards()) {
                        items(5) { Box(Modifier.size(300.dp, 100.dp)) }
                    }
                }
            }
        }
        fun headline() = bounds("headline").height
        val open = headline()
        compose.runOnIdle { state.dispatchRawDelta(40f) }
        compose.waitForIdle()
        val folded = headline()
        assertTrue("folds: $open $folded", folded < open)
        compose.runOnIdle { clearance.report(slotPx = 300, gapPx = 20) }
        compose.waitForIdle()
        assertTrue("the room can be scrolled into", state.canScrollForward)
        assertEquals("a card is up", folded, headline(), 0f)
        compose.runOnIdle { clearance.report(slotPx = 0, gapPx = 20) }
        compose.waitForIdle()
        assertEquals("the card is gone", folded, headline(), 0f)
    }

    private fun hiddenPageStaysFree(scale: Float) {
        val list = "atlas-hidden-grid"
        fontScale = scale
        mount {
            App {
                HiddenMediaScreen(photos.take(30), onOpen = { opened = it.id }, onUnhide = { _, _ -> opened = "unhide" },
                    onClose = {}, modifier = it) { photo, m -> Still(photo, m) }
            }
        }
        awaitPage(list)
        fun lowest() = compose.onAllNodesWithTag("atlas-hidden-tile").fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        repeat(12) { dragUp(list) }
        val pill = bounds("atlas-nav-pill")
        assertTrue("last photo ${lowest()} under the bar $pill", lowest() <= pill.top)
        copied()
        repeat(2) { dragUp(list) }
        assertTrue("last photo ${lowest()} under card ${bounds(CARD)}", lowest() <= bounds(CARD).top)
        capture("result-card-2200-hidden-light${(scale * 100).toInt()}")
        val tiles = compose.onAllNodesWithTag("atlas-hidden-tile")
        val last = tiles.fetchSemanticsNodes().let { all -> all.indexOf(all.maxBy { it.boundsInRoot.bottom }) }
        tiles[last].performClick()
        compose.runOnIdle { assertTrue("opened $opened", opened is Long) }
        tiles[0].performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue("Unhide under the card", bounds("atlas-hidden-unhide").bottom <= bounds(CARD).top)
        dismiss()
        compose.waitForIdle()
        assertTrue("Unhide ${bounds("atlas-hidden-unhide")} under the bar $pill",
            bounds("atlas-hidden-unhide").bottom <= pill.top)
        capture("result-card-2200-hidden-selecting-light${(scale * 100).toInt()}")
        compose.onNodeWithTag("atlas-hidden-unhide").performClick()
        compose.runOnIdle { assertEquals("unhide", opened) }
    }

    /** Hidden draws under the bar too: its last photos and its Unhide row were covered by it. */
    @Test fun hiddenPageStaysFreeAt100() = hiddenPageStaysFree(1f)
    @Test fun hiddenPageStaysFreeAt200() = hiddenPageStaysFree(2f)

    /** Trash draws under the bar as well (#2303): its last row, its buttons while selecting and those of a preview. */
    private fun trashPageStaysFree(scale: Float) {
        val list = "atlas-trash-grid"
        val deleted = photos.take(30).map { photo ->
            TrashItem(photo.uri, photo.id, isVideo = false, expiresAtSeconds = 1_700_000_000L + 20 * 86_400L,
                width = photo.widthPixels, height = photo.heightPixels, durationMs = null)
        }
        fontScale = scale
        mount {
            App {
                TrashScreen(onClose = {}, onChanged = {}, onOwnBarChange = { own -> ownBar = own },
                    tileRenderer = { item, m -> Still(photos[item.id.toInt()], m) },
                    previewRenderer = { item, m -> Still(photos[item.id.toInt()], m) }, modifier = it,
                    nowSeconds = { 1_700_000_000L }, loader = { TrashLoad.Items(deleted, limited = false) })
            }
        }
        awaitPage(list)
        val tiles = compose.onAllNodesWithTag("atlas-trash-tile")
        fun lowest() = tiles.fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom }
        repeat(14) { dragUp(list) }
        val pill = bounds("atlas-nav-pill")
        assertTrue("last photo ${lowest()} under the bar $pill", lowest() <= pill.top)
        copied()
        compose.waitForIdle()
        repeat(2) { dragUp(list) }
        capture("polish-2303-10-trash-light${(scale * 100).toInt()}")
        assertTrue("last photo ${lowest()} under card ${bounds(CARD)}", lowest() <= bounds(CARD).top)
        val last = tiles.fetchSemanticsNodes().let { all -> all.indexOf(all.maxBy { it.boundsInRoot.bottom }) }
        tiles[last].performClick()
        compose.waitForIdle()
        for (button in listOf("atlas-trash-preview-restore", "atlas-trash-preview-delete"))
            assertTrue("$button under the card", bounds(button).bottom <= bounds(CARD).top)
        compose.onNodeWithTag("atlas-header-back").performClick()
        compose.waitForIdle()
        tiles[0].performTouchInput { longClick() }
        compose.waitForIdle()
        capture("polish-2303-10-trash-selecting-light${(scale * 100).toInt()}")
        for (button in listOf("atlas-trash-restore", "atlas-trash-delete"))
            assertTrue("$button under the card", bounds(button).bottom <= bounds(CARD).top)
        dismiss()
        compose.waitForIdle()
        assertTrue("the buttons go back down", bounds("atlas-trash-delete").bottom >
            rootHeight() - NAVIGATION_BAR_PX - px(20))
    }

    @Test fun trashPageStaysFreeAt100() = trashPageStaysFree(1f)
    @Test fun trashPageStaysFreeAt200() = trashPageStaysFree(2f)

    /** The keyboard covers the bar and the card alike; it must not add room of its own. */
    @Test fun theKeyboardAddsNoRoom() {
        show(Page.PEOPLE)
        copied()
        dragToEnd()
        val row = bounds(page.lastRow)
        insets(keyboardPx = 900)
        dragToEnd()
        assertEquals(row, bounds(page.lastRow))
    }

    /** Sideways at 200 % there is less page than header, card and bar; it must still scroll and settle. */
    @Test @Config(qualifiers = "w832dp-h384dp-land-450dpi") fun sidewaysAt200NothingBreaks() {
        for (on in Page.entries) {
            if (on == Page.entries.first()) show(on, scale = 2f) else {
                compose.runOnIdle { page = on }
                awaitPage()
            }
            copied("Copied 39 of 42 items to Synthetic trips. 3 items could not be copied")
            repeat(3) {
                compose.onNodeWithTag(on.list).performTouchInput {
                    down(Offset(width * .1f, height * .4f))
                    repeat(4) { moveBy(Offset(0f, -height * .08f)) }
                    moveBy(Offset.Zero, delayMillis = 120L)
                    up()
                }
                compose.waitForIdle()
            }
            dismiss()
            compose.waitForIdle()
            compose.onNodeWithTag(on.list).assertExists()
        }
    }

    /**
     * The observation on PR #2179: at dark 200 % the Delete folder result was said to cover the
     * Albums header. It covers neither the header nor the pill; it did cover the last rows.
     */
    @Test fun theDeleteFolderResultLeavesHeaderAndPillFreeAtDark200() {
        show(Page.ALBUMS, scale = 2f, inDark = true)
        showFolderDeleted()
        val card = bounds(CARD)
        val header = bounds("atlas-scrolling-header")
        val pill = bounds("atlas-nav-pill")
        assertTrue("header $header card $card", header.bottom < card.top)
        assertTrue("card $card pill $pill", card.bottom < pill.top)
        capture("result-card-2200-folder-deleted-dark200-top")
        dragToEnd()
        assertTrue("row ${bounds(page.lastRow)} card ${bounds(CARD)}", bounds(page.lastRow).bottom <= bounds(CARD).top)
        capture("result-card-2200-folder-deleted-dark200-end")
        println("ATLAS_2200 header=$header card=$card pill=$pill")
    }

    private fun showFolderDeleted() = compose.runOnIdle {
        val uris = List(3) { "content://media/external_primary/images/media/${it + 1}" }
        messages.show(folderTrashMessage("ATLAS-Delete-Trips",
            folderTrashOutcome(uris, 0, uris.associateWith { TrashRowState.TRASHED }, true)),
            action = SelectionResultAction("Undo", "atlas-trash-undo") {},
            secondAction = SelectionResultAction("Open Trash", "atlas-folder-trash-open") {})
    }

    /** Every page with its last row clear of the card, light and dark, 100 % and 200 %; plus the bug. */
    @Test fun recordsEveryPageAtItsEnd() {
        show(Page.COLLECTIONS)
        for (on in Page.entries) for (scale in listOf(1f, 2f)) for (inDark in listOf(false, true)) {
            for (fixed in if (on == Page.COLLECTIONS) listOf(false, true) else listOf(true)) {
                compose.runOnIdle { page = on; fontScale = scale; dark = inDark; room = fixed }
                awaitPage()
                dismiss()
                copied()
                dragToEnd()
                capture("result-card-2200-${on.name.lowercase().replace('_', '-')}-" +
                    "${if (inDark) "dark" else "light"}${(scale * 100).toInt()}${if (fixed) "" else "-before"}")
            }
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) {
        compose.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        file.delete()
        compose.onRoot().captureRoboImage(file.path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(name, file.length() > 0)
    }

    private companion object {
        const val CARD = "atlas-selection-result"
        const val STATUS_BAR_PX = 125
        const val NAVIGATION_BAR_PX = 135
    }
}

/** With the phone's animations off the room closes in one step, never over several frames. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w384dp-h832dp-450dpi")
class ResultCardClearanceMotionOffJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(object : MotionDurationScale {
        override val scaleFactor = 0f
    })

    @Test fun theRoomClosesInOneStep() {
        var up by mutableStateOf(true)
        lateinit var clearance: AtlasResultClearance
        compose.setContent {
            clearance = rememberAtlasResultClearance()
            Column(Modifier.reportsResultCards(clearance)) { if (up) Box(Modifier.size(56.dp)) }
        }
        val open = compose.runOnIdle { clearance.heightPx }
        assertEquals((56 + 8) * compose.density.density, open.toFloat(), 1f)
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { up = false }
        val seen = List(6) {
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle { clearance.heightPx }
        }
        assertEquals("$seen", listOf(open, 0), (listOf(open) + seen).distinct())
        assertFalse(clearance.closing)
    }
}
