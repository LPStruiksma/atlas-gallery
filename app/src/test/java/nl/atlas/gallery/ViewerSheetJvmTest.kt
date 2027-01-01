package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasPhoneThemeLayer
import nl.atlas.gallery.featureorganization.HiddenUndoMessages
import nl.atlas.gallery.featureorganization.HiddenUndoSnackbarHost
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The owner's S24+: 384 x 832 dp at 450 dpi, 1080 x 2340 px. */
internal const val S24_PORTRAIT = "w384dp-h832dp-port-450dpi"
internal const val S24_LANDSCAPE = "w832dp-h384dp-land-450dpi"

/**
 * DESIGN-8 (#142) on the JVM: the real [GalleryViewer] with the sheet under (or
 * beside) the photo, its two states and every way between them, with the S24+
 * insets. Renders go to app/build/outputs/roborazzi/viewer-142-*.png, next to the
 * approved docs/design/viewer-142-target/boards. The photos are the repo's
 * licence-clean stock copies; names, people and dates are invented.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = S24_PORTRAIT)
class ViewerSheetJvmTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val photoDir = File("../docs/design/trash-1-preflight/photos")
    private val names = listOf("s-bay.jpg", "s-coast.jpg", "bo.jpg", "s-hills.jpg", "daan-lake.jpg", "s-fjord.jpg")
    private val bitmaps by lazy { names.map { BitmapFactory.decodeFile(File(photoDir, it).path)!! } }
    /** Pictures of another shape than the stock one of the same id. */
    private val shapes = mutableMapOf<Int, Bitmap>()
    private val oldLocale = Locale.getDefault()

    private var fontScale by mutableStateOf(1f)
    private var phoneDark by mutableStateOf(false)
    /** Android's "Remove animations". */
    private var withoutMotion = false
    private var closed = 0
    private var sheetOpen: Boolean? = null
    // The host as MainActivity has it: the open list, its entry, the retained sheet state and the messages.
    private var items by mutableStateOf(emptyList<MediaRecord>())
    private var entry by mutableStateOf("")
    private var hostSheetOpen by mutableStateOf(false)
    private var committed: Pair<String, Rect?>? = null
    private val exitDrags = mutableListOf<Boolean>()
    private val restFrame = mutableStateOf<Rect?>(null)
    private val hidden = HiddenUndoMessages()
    private val albumResults = SelectionResultMessages()
    private val messageArea = ViewerMessageArea()
    /** A full-screen layer over the viewer (the editor, a person page): null, or dark bars or not. */
    private var layerDark by mutableStateOf<Boolean?>(null)
    private val actions = mutableStateListOf<String>()

    @Before fun images() {
        Locale.setDefault(Locale.UK)
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(RuntimeEnvironment.getApplication()).components {
            add(coil3.intercept.Interceptor { chain ->
                val id = Uri.parse(chain.request.data.toString()).lastPathSegment!!.toInt()
                SuccessResult((shapes[id] ?: bitmaps[id % bitmaps.size]).asImage(), chain.request, DataSource.MEMORY)
            })
        }.build())
    }

    @After fun restore() {
        Locale.setDefault(oldLocale)
        SingletonImageLoader.reset()
    }

    private fun evening(minute: Int, day: Int = 20) = Calendar.getInstance().apply {
        clear(); set(2026, Calendar.NOVEMBER, day, 18, minute) }.timeInMillis

    /** Six from one evening, newest first, then six from another day. */
    private fun library(vararg videos: Int, sized: Boolean = true) = List(12) { i ->
        MediaRecord(i.toLong(), "content://media/external/${if (i in videos) "video" else "images"}/media/$i", "IMG_2026112$i.jpg",
            "DCIM/ATLAS-SYNTHETIC/", 4_200_000L, if (i < 6) evening(50 - i * 6) else evening(50 - i, day = 19),
            isVideo = i in videos, widthPixels = if (sized) bitmaps[i % bitmaps.size].width else 0,
            heightPixels = if (sized) bitmaps[i % bitmaps.size].height else 0)
    }

    private val people = ViewerPhotoPeople(MutableStateFlow(0L),
        load = { listOf("Anna", "Bram", "Sanne").map { PhotoPerson.Named("e", it, PersonKey(it), it) } },
        crop = { person ->
            val photo = bitmaps[(person as PhotoPerson.Named).name.length % bitmaps.size]
            Bitmap.createBitmap(photo, photo.width / 3, photo.height / 3, photo.width / 4, photo.width / 4,
                Matrix(), false).asImageBitmap()
        },
        onOpen = { actions += "person ${it.name}" }, onName = { _, _ -> true })

    private fun show(list: List<MediaRecord> = library(), start: Int = 2, sheetFirst: Boolean = true,
        withPeople: Boolean = true, access: ViewerAccess = ViewerAccess.LIBRARY, restoredOpen: Boolean = false,
        port: ViewerPhotoPeople? = people.takeIf { withPeople },
        threeButtons: Boolean = false, window: Modifier = Modifier.fillMaxSize()) {
        insets(threeButtons)
        items = list; entry = list[start].uri; hostSheetOpen = restoredOpen
        rule.setContent {
            AtlasGalleryTheme(dark = phoneDark) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale),
                    LocalViewerDimensionsReader provides ViewerDimensionsReader { _, _ -> null },
                    LocalAiEditDetailsReader provides AiEditDetailsReader { _, _ -> null },
                    LocalViewerMetadataReader provides ViewerMetadataReader { _, _ -> null },
                    LocalViewerAnimationsDisabled provides { withoutMotion },
                    LocalViewerZoomPoseProbe provides true,
                    LocalSharedPhotoRestFrame provides restFrame) {
                    Box(window) {
                    AtlasDarkRoute(pageColor = Color.Transparent) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            GalleryViewer(items, entry, onEdit = { true }, onAiEdit = {},
                                onPrint = {}, onTrashed = {}, onHideToggle = {}, access = access,
                                findSimilar = ViewerFindSimilar { _, _ -> actions += "find similar" },
                                photoPeople = port,
                                albums = ViewerAlbums({ emptyList() }, { actions += "album ${it.id}" }, {}),
                                sheetFirst = sheetFirst, restoredDetailsOpen = hostSheetOpen,
                                onDetailsOpenChanged = { sheetOpen = it; hostSheetOpen = it },
                                onCommitGestureFrame = { uri, frame -> committed = uri to frame },
                                onExitDrag = { exitDrags += it },
                                messageArea = messageArea, onBack = { closed++ })
                            layerDark?.let { AtlasPhoneThemeLayer(phoneDark, darkBars = it) {} }
                        }
                    }
                    HiddenUndoSnackbarHost(hidden, Modifier.align(Alignment.BottomCenter).padding(messageArea))
                    SelectionResultSnackbarHost(albumResults,
                        Modifier.align(Alignment.BottomCenter).padding(messageArea))
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /**
     * Navigation on the S24+: gestures as measured in viewer-142-target/gesture-833-input.json,
     * or the 48 dp three-button bar, at the right edge in landscape. A listener, because Robolectric dispatches its own empty insets when the bars change.
     */
    private fun insets(threeButtons: Boolean) = rule.runOnUiThread {
        val d = rule.activity.resources.displayMetrics.density
        val land = rule.activity.resources.configuration.orientation == 2
        fun px(dp: Float) = (dp * d).toInt()
        val status = Insets.of(0, px(if (land) 24.2f else 47.8f), 0, 0)
        val nav = if (threeButtons && land) Insets.of(0, 0, px(48f), 0)
            else Insets.of(0, 0, 0, px(if (threeButtons) 48f else 24.2f))
        val cutout = if (land) Insets.of(px(44.4f), 0, 0, 0) else status
        val all = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), status)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars(), status)
            .setInsets(WindowInsetsCompat.Type.navigationBars(), nav)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars(), nav)
            .setInsets(WindowInsetsCompat.Type.displayCutout(), cutout)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout(), cutout).build()
        ViewCompat.setOnApplyWindowInsetsListener(rule.activity.window.decorView) { view, _ ->
            ViewCompat.onApplyWindowInsets(view, all) }
        rule.activity.window.decorView.requestApplyInsets()
    }

    /** [root] 1 is the open More menu, a window of its own. */
    private fun shot(name: String, root: Int = 0) {
        rule.waitForIdle()
        val file = File(JVM_SCREENSHOT_DIR, "viewer-142-$name.png")
        rule.onAllNodes(isRoot())[root].captureRoboImage(file.path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.length() > 0)
    }

    /** The one node with this tag, or with the first of these tags that is on screen. */
    private fun bounds(vararg tags: String): Rect = tags.firstNotNullOf { tag ->
        rule.onAllNodesWithTag(tag).fetchSemanticsNodes().also { assertTrue("$tag ${it.size}", it.size < 2) }
            .firstOrNull()?.boundsInRoot }
    private val dp get() = rule.activity.resources.displayMetrics.density
    private fun sheetIsOpen() = rule.onAllNodesWithTag("atlas-viewer-details").fetchSemanticsNodes().isNotEmpty()
    private fun counter() = rule.onNodeWithTag("atlas-photo-counter").fetchSemanticsNode()
        .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString()

    /** A slow finger on the photo, so the release position decides. */
    private fun dragPhoto(fromY: Float, toY: Float, release: Boolean = true) {
        rule.onNodeWithTag("atlas-viewer").performTouchInput {
            down(Offset(centerX, height * fromY))
            for (i in 1..20) { advanceEventTime(40); moveTo(Offset(centerX, height * (fromY + (toY - fromY) * i / 20f))) }
            advanceEventTime(400); move()
            if (release) up()
        }
        rule.waitForIdle()
    }

    private fun mediaAction(name: String) = rule.runOnIdle {
        rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
            .fetchSemanticsNodes().flatMap { it.config[SemanticsActions.CustomActions] }.filter { it.label == name }
    }

    // ---- renders beside the boards -------------------------------------------------

    @Test fun rendersPortrait() {
        show()
        shot("portrait-sheet-light")
        val sheet = bounds("atlas-viewer-details")
        assertEquals("sheet runs to the screen edge", 2340f, sheet.bottom, 2f)
        phoneDark = true; shot("portrait-sheet-dark")
        fontScale = 2f; shot("portrait-sheet-font200-dark")
        phoneDark = false; shot("portrait-sheet-font200-light")
        rule.onNodeWithTag("atlas-viewer-more").performScrollTo()
        shot("portrait-sheet-font200-actions-light")
        fontScale = 1f
        dragPhoto(.35f, .22f, release = false); shot("portrait-mid-drag-light")
        rule.onNodeWithTag("atlas-viewer").performTouchInput { up() }
        rule.waitForIdle()
        if (sheetIsOpen()) rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick()
        shot("portrait-full-light")
        fontScale = 2f; shot("portrait-full-font200")
    }

    @Test fun rendersFallbacks() {
        val long = "Holiday_export_of_the_whole_family_archive_2026_final_version_2_edited_by_everyone_and_then_again.jpg"
        val items = library().toMutableList()
        items[2] = MediaRecord(2, items[2].uri, long, "DCIM/", 0L, 0L, false,
            widthPixels = items[2].widthPixels, heightPixels = items[2].heightPixels)
        show(items, withPeople = false)
        shot("portrait-no-facts-light")
        rule.onNodeWithTag("atlas-details-headline").assertIsDisplayed()
        rule.onAllNodesWithTag("atlas-details-capture-date").assertCountEquals(0)
        rule.onAllNodesWithTag("atlas-details-people").assertCountEquals(0)
        rule.onAllNodesWithTag("atlas-viewer-same-time").assertCountEquals(0)
    }

    @Test @Config(qualifiers = S24_LANDSCAPE) fun rendersLandscape() {
        show()
        assertFalse("landscape opens full screen", sheetIsOpen())
        shot("landscape-full")
        fontScale = 2f; shot("landscape-full-font200"); fontScale = 1f
        rule.onNodeWithTag("atlas-viewer-details-open").performClick()
        shot("landscape-sheet-light")
        phoneDark = true; fontScale = 2f; shot("landscape-sheet-font200-dark")
    }

    /** One band at the bottom edge; nothing stands in the middle fifth of the picture (board check). */
    private fun assertOneClearBand(what: String, neighbour: String) {
        val viewer = bounds("atlas-viewer")
        val slab = bounds("atlas-viewer-action-slab")
        val beside = bounds(neighbour)
        assertTrue("$what: $neighbour $beside is left of the slab $slab", beside.right <= slab.left)
        assertTrue("$what: one row, $beside and $slab", beside.bottom > slab.top && slab.bottom > beside.top)
        assertTrue("$what: slab $slab inside $viewer", slab.right <= viewer.right && slab.bottom <= viewer.bottom)
        for (tag in listOf("atlas-viewer-action-slab", neighbour, "atlas-back", "atlas-viewer-details-open"))
            assertFalse("$what: $tag ${bounds(tag)} in the picture's centre", bounds(tag).overlaps(Rect(
                viewer.width * .4f, viewer.height * .4f, viewer.width * .6f, viewer.height * .6f)))
        for (tag in listOf("atlas-share-media", "atlas-viewer-trash", "atlas-viewer-more", "atlas-back",
            "atlas-viewer-details-open")) bounds(tag).let {
            assertTrue("$what: $tag $it", it.width >= 48 * dp - 1 && it.height >= 48 * dp - 1) }
    }

    private fun landscapeBands(name: String, threeButtons: Boolean = false, strip: Boolean = false) {
        show(library(2), start = 1, threeButtons = threeButtons)
        for (scale in listOf(1f, 2f)) {
            fontScale = scale; rule.waitForIdle()
            assertOneClearBand("$name photo font $scale", "atlas-filmstrip")
            shot("$name-photo-font${(scale * 100).toInt()}")
        }
        rule.onNodeWithTag("atlas-thumbnail-2").performClick(); rule.waitForIdle()
        assertEquals("3 of 12", counter())
        for (scale in listOf(1f, 2f)) {
            fontScale = scale; rule.waitForIdle()
            assertOneClearBand("$name video font $scale", "atlas-video-controls")
            rule.onAllNodesWithTag("atlas-filmstrip").assertCountEquals(if (strip) 1 else 0)
            if (strip) {
                val tiles = bounds("atlas-filmstrip")
                assertEquals("12 dp above the transport", 12f,
                    (bounds("atlas-video-controls").top - tiles.bottom) / dp, .5f)
                assertTrue("$tiles clear of the picture's middle fifth", tiles.top > bounds("atlas-viewer").height * .6f)
            }
            shot("$name-video-font${(scale * 100).toInt()}")
        }
    }

    @Test @Config(qualifiers = S24_LANDSCAPE) fun landscapeSharesOneBand() = landscapeBands("landscape-832")

    @Test @Config(qualifiers = "w640dp-h360dp-land-450dpi") fun narrowLandscapeSharesOneBand() =
        landscapeBands("landscape-640")

    /** The three-button board: without a bar at the bottom the strip fits above the transport. */
    @Test @Config(qualifiers = S24_LANDSCAPE) fun threeButtonLandscapeKeepsTheVideoStrip() =
        landscapeBands("landscape-832-buttons", threeButtons = true, strip = true)

    @Test @Config(qualifiers = "w640dp-h360dp-land-450dpi") fun threeButtonNarrowLandscapeHidesTheVideoStrip() =
        landscapeBands("landscape-640-buttons", threeButtons = true)

    /** A small split-screen window: fewer actions in the slab, each still a full target, the rest in More. */
    private fun narrowWindow(name: String, inSlab: List<String>, inMore: List<String>) {
        show(library(2), start = 1)
        val all = inSlab + inMore
        fun fullTargets(where: String, tags: List<String>) = tags.forEach { tag -> bounds(tag).let {
            assertTrue("$where: $tag $it", it.width >= 48 * dp - 1 && it.height >= 48 * dp - 1) } }
        shot("$name-sheet")
        // The sheet lists them as rows here, some below its edge.
        (all + "atlas-viewer-more").forEach { tag ->
            rule.onNodeWithTag(tag).performScrollTo(); fullTargets("sheet", listOf(tag)) }
        rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); rule.waitForIdle()
        fullTargets("full screen", inSlab + "atlas-viewer-more")
        inMore.forEach { rule.onAllNodesWithTag(it).assertCountEquals(0) }
        shot("$name-full")
        rule.onNodeWithTag("atlas-viewer-more").performClick(); rule.waitForIdle()
        inMore.forEach { rule.onNodeWithTag(it).performScrollTo().assertIsDisplayed() }
        shot("$name-more")
    }

    @Test @Config(qualifiers = "w240dp-h480dp-port-450dpi") fun aNarrowWindowKeepsFullTargets() =
        narrowWindow("narrow-240", listOf("atlas-share-media", "atlas-edit-photo"),
            listOf("atlas-viewer-trash", "atlas-viewer-add-to-album"))

    @Test @Config(qualifiers = "w140dp-h360dp-port-450dpi") fun theNarrowestWindowKeepsMore() =
        narrowWindow("narrow-140", emptyList(), listOf("atlas-share-media", "atlas-edit-photo",
            "atlas-viewer-trash", "atlas-viewer-add-to-album"))

    // ---- the two states ------------------------------------------------------------

    @Test fun dragUpHidesTheSheetAndEveryWayBackShowsIt() {
        show()
        assertTrue(sheetIsOpen()); assertEquals(true, sheetOpen)
        rule.onAllNodesWithTag("atlas-viewer-action-slab").assertCountEquals(0)
        rule.onAllNodesWithTag("atlas-filmstrip").assertCountEquals(0)
        dragPhoto(.35f, .05f)
        assertFalse(sheetIsOpen()); assertEquals(false, sheetOpen)
        rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed()
        rule.onNodeWithTag("atlas-filmstrip").assertIsDisplayed()
        // Swipe up again.
        dragPhoto(.6f, .25f)
        assertTrue(sheetIsOpen())
        // The handle hides it, the Details button brings it back.
        rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); rule.waitForIdle()
        assertFalse(sheetIsOpen())
        rule.onNodeWithTag("atlas-viewer-details-open").performClick(); rule.waitForIdle()
        assertTrue(sheetIsOpen())
        // TalkBack.
        rule.runOnIdle { mediaAction("Hide details").single().action() }; rule.waitForIdle()
        assertFalse(sheetIsOpen())
        rule.runOnIdle { mediaAction("Show details").single().action() }; rule.waitForIdle()
        assertTrue(sheetIsOpen())
        assertEquals("the viewer never closed", 0, closed)
    }

    @Test fun aShortDragSpringsBackInBothStates() {
        show()
        dragPhoto(.30f, .24f)
        assertTrue(sheetIsOpen())
        rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); rule.waitForIdle()
        dragPhoto(.60f, .54f)
        assertFalse(sheetIsOpen())
        assertEquals(0, closed)
    }

    @Test fun draggingDownClosesFromEitherState() {
        show()
        rule.onNodeWithTag("atlas-viewer").performTouchInput {
            swipe(Offset(centerX, height * .2f), Offset(centerX, height * .6f), 250) }
        rule.waitForIdle()
        assertEquals(1, closed)
        assertTrue("closing is not hiding", sheetIsOpen())
    }

    /** VIEW-R4 (#2310): the host holds its grid from the first pixel of a drag until the photo is back. */
    @Test fun theHostKnowsHowLongThePhotoHangsFromTheFinger() {
        show()
        assertEquals(listOf(false), exitDrags.distinct())
        exitDrags.clear()
        val photo = rule.onNodeWithTag("atlas-viewer")
        photo.performTouchInput { down(Offset(centerX, height * .2f)); repeat(4) { moveBy(Offset(0f, height * .02f)) } }
        rule.waitForIdle()
        assertEquals("from the first move", listOf(true), exitDrags)
        photo.performTouchInput { repeat(4) { moveBy(Offset(0f, -height * .02f)) }; up() }
        rule.waitForIdle()
        assertEquals("until it is back", listOf(true, false), exitDrags)
        dragPhoto(.35f, .05f)
        assertEquals("the sheet is no way out", listOf(true, false), exitDrags)
        assertEquals(0, closed)
    }

    @Test fun backClosesTheViewerWithTheSheetOpen() {
        show()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, closed)
    }

    @Test fun aTapTogglesTheTopRowAndKeepsTheSheetAndThePhotoInPlace() {
        show()
        val before = bounds("atlas-viewer-details")
        fun tap() { rule.onNodeWithTag("atlas-viewer").performTouchInput {
            down(Offset(centerX, height * .25f)); up() }
            rule.mainClock.advanceTimeBy(600); rule.waitForIdle() }
        tap()
        rule.onAllNodesWithTag("atlas-viewer-top-chrome").assertCountEquals(0)
        assertEquals(before, bounds("atlas-viewer-details"))
        tap()
        rule.onNodeWithTag("atlas-viewer-top-chrome").assertIsDisplayed()
        assertTrue(sheetIsOpen())
    }

    /** On the photo: the middle of the viewer belongs to the sheet. */
    private fun nextPhoto() {
        rule.onNodeWithTag("atlas-viewer").performTouchInput {
            swipe(Offset(width * .9f, height * .25f), Offset(width * .1f, height * .25f), 200) }
        rule.waitForIdle()
    }

    /** The sheet stays from photo to photo; hidden stays hidden; a video starts full screen. */
    @Test fun theChosenStateFollowsThePhotos() {
        show(library(4))
        assertEquals("3 of 12", counter())
        nextPhoto()
        assertEquals("4 of 12", counter())
        assertTrue(sheetIsOpen())
        dragPhoto(.35f, .05f)
        nextPhoto()
        assertEquals("5 of 12", counter())
        assertFalse(sheetIsOpen())
        nextPhoto()
        assertEquals("6 of 12", counter())
        assertFalse("hidden stays hidden after the video", sheetIsOpen())
    }

    private fun id(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().id
    private fun value(row: String) = rule.onNodeWithTag("atlas-details-value-$row", useUnmergedTree = true)
        .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }

    /** #2592: built again for every photo, the rows were most of the frame in which the next photo arrives. */
    @Test fun theRowsStayFromPhotoToPhotoAndNameTheNextOne() {
        show()
        val kept = listOf("atlas-details-content", "atlas-details-capture-date", "atlas-viewer-sheet-actions",
            "atlas-viewer-same-time", "atlas-viewer-same-time-0", "atlas-viewer-same-time-1", "atlas-viewer-same-time-4",
            "atlas-details-value-Name", "atlas-details-value-Size", "atlas-details-value-Resolution",
            "atlas-details-value-Type", "atlas-details-value-Album")
        val before = kept.associateWith(::id)
        assertEquals("IMG_20261122.jpg", value("Name"))
        nextPhoto()
        assertEquals("4 of 12", counter())
        assertEquals(before, kept.associateWith(::id))
        assertEquals("IMG_20261123.jpg", value("Name"))
        assertEquals("${bitmaps[3].width} × ${bitmaps[3].height}", value("Resolution"))
        rule.onNodeWithText(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
            .format(java.util.Date(items[3].takenAtMillis)), substring = true, useUnmergedTree = true).assertIsDisplayed()
        // The photo itself is not among the others of its evening, and the one before it is.
        rule.onAllNodesWithTag("atlas-viewer-same-time-3").assertCountEquals(0)
        rule.onAllNodesWithTag("atlas-viewer-same-time-2").assertCountEquals(1)
    }

    @Test fun theNextPhotoStartsAtTheTopOfItsRows() {
        show()
        // The sheet itself stands under each photo's own shape.
        fun headline() = bounds("atlas-details-capture-date").top - bounds("atlas-viewer-sheet-handle").bottom
        val top = headline()
        val first = bounds("atlas-viewer-same-time-0").left
        rule.onNodeWithTag("atlas-viewer-same-time").performTouchInput { swipeLeft() }
        rule.onNodeWithTag("atlas-details-value-Album").performScrollTo()
        assertTrue(headline() < top)
        nextPhoto()
        assertEquals("4 of 12", counter())
        assertEquals(top, headline(), 1f)
        assertEquals(first, bounds("atlas-viewer-same-time-0").left, 1f)
    }

    /** Who is in the next photo takes a moment; until then it names nobody, and never somebody of the last one. */
    @Test fun nobodyOfTheLastPhotoIsNamedUnderTheNext() {
        val later = CompletableDeferred<List<PhotoPerson>>()
        fun person(name: String) = PhotoPerson.Named("e", name, PersonKey(name), name)
        show(port = ViewerPhotoPeople(MutableStateFlow(0L),
            load = { if (it.id == 2L) listOf(person("Anna")) else later.await() },
            crop = { null }, onOpen = {}, onName = { _, _ -> true }))
        rule.onNodeWithText("Anna").assertExists()
        nextPhoto()
        assertEquals("4 of 12", counter())
        rule.onAllNodesWithText("Anna").assertCountEquals(0)
        later.complete(listOf(person("Bram")))
        rule.waitForIdle()
        rule.onNodeWithText("Bram").assertExists()
        rule.onAllNodesWithText("Anna").assertCountEquals(0)
    }

    /** Paged to with the sheet open, a video is full screen with its player; the next photo has its sheet. */
    @Test fun anOpenSheetSkipsAVideoAndReturnsWithTheNextPhoto() {
        show(library(3))
        assertTrue(sheetIsOpen())
        nextPhoto()
        assertEquals("4 of 12", counter())
        assertFullScreenVideo()
        nextPhoto()
        assertEquals("5 of 12", counter())
        assertTrue(sheetIsOpen()); assertEquals(true, sheetOpen)
        rule.onAllNodesWithTag("atlas-viewer-action-slab").assertCountEquals(0)
    }

    // ---- a zoomed photo and its details ---------------------------------------------

    private val whole = ViewerZoomPosition()
    private fun zoom() = rule.onNode(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(ViewerZoomPoseKey))
        .fetchSemanticsNode().config[ViewerZoomPoseKey]

    private fun doubleTap(settle: Boolean = true) {
        rule.onNodeWithTag("atlas-viewer").performTouchInput {
            repeat(2) { down(Offset(width * .6f, height * .2f)); advanceEventTime(30); up(); advanceEventTime(80) } }
        if (settle) { rule.mainClock.advanceTimeBy(600); rule.waitForIdle() }
    }

    /** Looks at every frame until the photo is whole. */
    private fun framesUntilWhole(): List<Float> {
        val scales = mutableListOf(zoom().scale)
        while (zoom() != whole && scales.size < 60) { rule.mainClock.advanceTimeByFrame(); scales += zoom().scale }
        assertEquals(whole, zoom())
        return scales
    }

    /** Info on a zoomed photo: it returns to fit under the rising sheet, and paging works again. */
    @Test fun detailsOnAZoomedPhotoShowItWhole() {
        show(sheetFirst = false)
        doubleTap()
        assertEquals(2.5f, zoom().scale, .01f)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("atlas-viewer-details-open").performClick()
        val scales = framesUntilWhole()
        assertTrue("a zoom, not a cut: $scales", scales.distinct().size > 5)
        assertEquals("one way only: $scales", scales.sortedDescending(), scales)
        rule.mainClock.autoAdvance = true; rule.waitForIdle()
        assertTrue("the sheet stays", sheetIsOpen()); assertEquals(true, sheetOpen)
        nextPhoto()
        assertEquals("4 of 12", counter())
        assertTrue(sheetIsOpen())
        // TalkBack's way there is the same one.
        rule.runOnIdle { mediaAction("Hide details").single().action() }; rule.waitForIdle()
        doubleTap()
        assertEquals(2.5f, zoom().scale, .01f)
        rule.runOnIdle { mediaAction("Show details").single().action() }; rule.waitForIdle()
        assertEquals(whole, zoom())
        assertTrue(sheetIsOpen())
    }

    @Test fun withoutAnimationsDetailsCutAZoomedPhotoToWhole() {
        withoutMotion = true
        show(sheetFirst = false)
        doubleTap()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("atlas-viewer-details-open").performClick()
        val scales = framesUntilWhole()
        assertEquals("no size in between: $scales", 2, scales.distinct().size)
        assertTrue("$scales", scales.size <= 4)
        rule.mainClock.autoAdvance = true; rule.waitForIdle()
        assertTrue(sheetIsOpen())
    }

    /** Neither a zoom still under way nor a finger during the return closes the sheet or keeps the photo zoomed. */
    @Test fun detailsStayOpenWhateverTheZoomWasDoing() {
        show(sheetFirst = false)
        rule.mainClock.autoAdvance = false
        doubleTap(settle = false)
        while (zoom().scale < 1.3f) rule.mainClock.advanceTimeByFrame()
        assertTrue("still zooming in, ${zoom()}", zoom().scale < 2.4f)
        rule.onNodeWithTag("atlas-viewer-details-open").performClick()
        while (zoom().scale > 1.2f) rule.mainClock.advanceTimeByFrame()
        assertTrue("still on its way back, ${zoom()}", zoom().scale > 1.01f)
        rule.onNodeWithTag("atlas-viewer").performTouchInput { down(Offset(width * .6f, height * .15f)) }
        rule.mainClock.advanceTimeByFrame(); rule.mainClock.advanceTimeByFrame()
        assertEquals("whole under the finger", whole, zoom())
        rule.onNodeWithTag("atlas-viewer").performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        rule.mainClock.advanceTimeBy(600); rule.waitForIdle()
        assertEquals(whole, zoom())
        assertTrue(sheetIsOpen()); assertEquals(true, sheetOpen)
    }

    private fun assertZoomHidesDetailsHereOnly(zoomIn: () -> Unit) {
        show()
        assertTrue(sheetIsOpen())
        zoomIn()
        assertTrue("${zoom()}", zoom().scale > 1.5f)
        assertFalse("looking closer needs the whole screen", sheetIsOpen())
        doubleTap()
        assertEquals(whole, zoom())
        assertFalse("still hidden for this photo", sheetIsOpen())
        nextPhoto()
        assertEquals("4 of 12", counter())
        assertTrue("the next photo opens with its details", sheetIsOpen()); assertEquals(true, sheetOpen)
    }

    @Test fun aDoubleTapHidesTheDetailsOfThisPhotoOnly() = assertZoomHidesDetailsHereOnly { doubleTap() }

    /** Here the viewer's own drag also lets go of the sheet halfway; that is no choice either. */
    @Test fun aPinchHidesTheDetailsOfThisPhotoOnly() = assertZoomHidesDetailsHereOnly {
        rule.onNodeWithTag("atlas-viewer").performTouchInput {
            val middle = Offset(centerX, height * .2f)
            fun at(finger: Int, apart: Float) = middle + Offset(if (finger == 0) -apart else apart, 0f)
            down(0, at(0, 60f)); down(1, at(1, 60f))
            for (i in 1..10) { updatePointerTo(0, at(0, 60f + 12 * i)); updatePointerTo(1, at(1, 60f + 12 * i)); move() }
            up(0); up(1)
        }
        rule.waitForIdle()
    }

    /** Letting the sheet spring back is no choice: what zooming hid returns with the next photo. */
    @Test fun aDragThatSpringsBackKeepsTheChoice() {
        show()
        doubleTap(); doubleTap()
        assertFalse(sheetIsOpen())
        dragPhoto(.60f, .54f)
        assertFalse(sheetIsOpen())
        nextPhoto()
        assertTrue(sheetIsOpen())
    }

    private fun assertFullScreenVideo() {
        assertFalse(sheetIsOpen()); assertEquals(false, sheetOpen)
        // The player mounts once the page has been still for a moment.
        rule.mainClock.advanceTimeBy(1_000); rule.waitForIdle()
        val player = rule.onNodeWithTag("atlas-viewer-video-player", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals("the video fills the viewer", bounds("atlas-viewer"), player.boundsInRoot)
        rule.onNodeWithTag("atlas-viewer-action-slab").assertIsDisplayed()
    }

    /** Delete or Hide: the host drops the item on screen and enters the list at its neighbour. */
    private fun dropCurrent() {
        rule.runOnIdle {
            val index = counter().substringBefore(' ').toInt() - 1
            items = items - items[index]
            entry = items[index].uri
        }
        rule.waitForIdle()
    }

    @Test fun afterDeleteOrHideTheNextItemStartsByItsOwnRule() {
        show(library(3))
        assertTrue(sheetIsOpen())
        dropCurrent()
        assertEquals("3 of 11", counter())
        assertFullScreenVideo()
        dropCurrent()
        assertEquals("3 of 10", counter())
        assertTrue("a photo keeps the sheet", sheetIsOpen()); assertEquals(true, sheetOpen)
        rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); rule.waitForIdle()
        dropCurrent()
        assertEquals("3 of 9", counter())
        assertFalse("and keeps it hidden", sheetIsOpen())
    }

    /** A recreated Activity gives the video its open details back; only that item gets them. */
    @Test fun aRecreationRestoresTheDetailsOfAVideoOnce() {
        show(library(2, 3), restoredOpen = true)
        assertTrue(sheetIsOpen())
        dropCurrent()
        assertFullScreenVideo()
    }

    /** What the return motion and the sheet's drag know belongs to the photo on screen, not the first one. */
    @Test fun aSwipeToAPhotoOfAnotherShapeMovesTheReturnAndTheDragToIt() {
        // Upright, then wide; the library knows neither size, so only the decoded picture tells.
        val upright = Bitmap.createBitmap(bitmaps[3], 200, 0, 300, 525)
        shapes[2] = upright
        val list = library(sized = false)
        fun awaitShape(aspect: Float) = rule.waitUntil("the photo's own shape $aspect", 10_000) {
            restFrame.value?.let { kotlin.math.abs(it.height / it.width - aspect) < .01f } == true }
        show(list)
        awaitShape(525f / 300f)
        val uprightTop = bounds("atlas-viewer-details").top
        val uprightRest = restFrame.value!!
        nextPhoto()
        assertEquals("4 of 12", counter())
        awaitShape(525f / 700f)
        val wideTop = bounds("atlas-viewer-details").top
        assertTrue("$wideTop above $uprightTop", wideTop < uprightTop - 30 * dp)
        assertTrue("at rest $uprightRest, then ${restFrame.value}", restFrame.value!!.width > uprightRest.width)

        // The sheet's edge stays under the finger.
        dragPhoto(.30f, .24f, release = false)
        val from = bounds("atlas-viewer-details").top
        rule.onNodeWithTag("atlas-viewer").performTouchInput { moveBy(Offset(0f, -60f)) }
        rule.waitForIdle()
        assertEquals("60 px of finger", 60f, bounds("atlas-details-drag-preview", "atlas-viewer-details").top - from, 1.5f)
        rule.onNodeWithTag("atlas-viewer").performTouchInput { moveBy(Offset(0f, 200f)); advanceEventTime(400); move(); up() }
        rule.waitForIdle()
        assertTrue(sheetIsOpen())

        // Back returns from the rest frame above; a drag down from the frame it lets go of.
        fun dragHome(): Pair<String, Rect?>? {
            rule.onNodeWithTag("atlas-viewer").performTouchInput {
                swipe(Offset(centerX, height * .2f), Offset(centerX, height * .6f), 250) }
            rule.waitForIdle()
            return committed
        }
        val swiped = dragHome()
        assertEquals(list[3].uri, swiped?.first)
        // The same photo opened directly returns from exactly the same frame.
        restFrame.value = null; entry = list[3].uri; committed = null
        rule.waitForIdle()
        awaitShape(525f / 700f)
        assertEquals(dragHome(), swiped)
        assertEquals("$swiped", 525f / 700f, swiped!!.second!!.let { it.height / it.width }, .01f)
    }

    /** Board gesture rule 5: at their top edge the rows stop; only the handle lets a finger hide the sheet. */
    @Test fun scrollingTheRowsNeverHidesTheSheet() {
        show()
        val rest = bounds("atlas-viewer-details")
        fun rows(from: Float, to: Float, millis: Long) {
            rule.onNodeWithTag("atlas-viewer-details").performTouchInput {
                swipe(Offset(centerX, height * from), Offset(centerX, height * to), millis) }
            rule.waitForIdle()
            assertEquals(rest, bounds("atlas-viewer-details"))
            assertTrue(sheetIsOpen())
        }
        rows(.3f, .95f, 900)
        rows(.3f, .95f, 90)
        rows(.9f, .4f, 300)
        rows(.3f, .95f, 90)
        rows(.3f, .95f, 90)
        assertEquals(0, closed)
    }

    /** The band under the rows, where the system draws its bar, belongs to the sheet and not to the photo. */
    @Test fun aSwipeFromTheNavigationBandNeverHidesTheSheet() {
        show(threeButtons = true)
        val place = bounds("atlas-viewer-details")
        rule.onNodeWithTag("atlas-viewer").performTouchInput {
            swipe(Offset(centerX, height - 10f), Offset(centerX, place.top), 200) }
        rule.waitForIdle()
        assertTrue("the details are still there", sheetIsOpen())
        assertEquals(place, bounds("atlas-viewer-details"))
    }

    @Test fun theHandleMovesTheSheetWithTheFinger() {
        show()
        val rest = bounds("atlas-viewer-details").top
        fun handle() = rule.onNodeWithTag("atlas-viewer-sheet-handle")
        fun top() = bounds("atlas-viewer-details").top
        handle().performTouchInput { down(center); moveBy(Offset(0f, viewConfiguration.touchSlop + 10f)) }
        rule.waitForIdle()
        val start = top()
        handle().performTouchInput { repeat(5) { advanceEventTime(40); moveBy(Offset(0f, 30f)) } }
        rule.waitForIdle()
        assertEquals("150 px of finger", 150f, top() - start, 2f)
        // A short slow drag falls back.
        handle().performTouchInput { advanceEventTime(400); move(); up() }
        rule.waitForIdle()
        assertTrue(sheetIsOpen()); assertEquals(rest, top(), 1f)
        // A flick hides it, and so does a slow drag past the turn.
        handle().performTouchInput { swipe(center, center + Offset(0f, 90 * dp), 60) }
        rule.waitForIdle()
        assertFalse(sheetIsOpen())
        rule.onNodeWithTag("atlas-viewer-details-open").performClick(); rule.waitForIdle()
        handle().performTouchInput { down(center)
            repeat(20) { advanceEventTime(40); moveBy(Offset(0f, 15 * dp)) }; advanceEventTime(400); move(); up() }
        rule.waitForIdle()
        assertFalse(sheetIsOpen())
        assertEquals(0, closed)
    }

    // ---- around the sheet ----------------------------------------------------------

    /** Edit and Cancel, or a person page and Back: the light sheet's navigation bar is as it was. */
    @Test fun aLayerOverTheSheetGivesTheNavigationBarBack() {
        val window = rule.activity.window
        val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        @Suppress("DEPRECATION")
        fun look() = rule.runOnIdle { listOf(bars.isAppearanceLightNavigationBars, bars.isAppearanceLightStatusBars,
            window.navigationBarColor, window.statusBarColor) }
        show(threeButtons = true)
        val sheet = look()
        assertEquals("dark buttons on the light sheet, light status icons on black", listOf(true, false), sheet.take(2))
        for (dark in listOf(true, false)) {
            layerDark = dark; rule.waitForIdle()
            assertEquals("layer dark $dark", listOf(!dark, !dark), look().take(2))
            layerDark = null; rule.waitForIdle()
            assertEquals("back from a layer, dark $dark", sheet, look())
        }
        // Its bars can change while it is open (a viewer over a page).
        layerDark = false; rule.waitForIdle(); layerDark = true; rule.waitForIdle(); layerDark = null; rule.waitForIdle()
        assertEquals(sheet, look())
        rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); rule.waitForIdle()
        val full = look()
        assertEquals("light buttons on the black viewer", listOf(false, false), full.take(2))
        layerDark = false; rule.waitForIdle(); layerDark = null; rule.waitForIdle()
        assertEquals(full, look())
    }

    /** "Moved to Trash" with Undo, and an album result: over the photo, never over an action. */
    private fun messagesStayClear(name: String, threeButtons: Boolean = false) {
        show(library(4), threeButtons = threeButtons)
        fun check(what: String) {
            rule.waitForIdle()
            val viewer = bounds("atlas-viewer")
            for (host in listOf("atlas-hidden-result", "atlas-selection-result")) {
                if (host == "atlas-hidden-result") hidden.show("Moved to Trash") {}
                else albumResults.show("Added 1 to The long summer with everyone")
                rule.waitForIdle()
                val message = bounds(host)
                assertTrue("$what: $message inside $viewer", message.left >= viewer.left && message.top >= viewer.top &&
                    message.right <= viewer.right && message.bottom <= viewer.bottom)
                for (tag in listOf("atlas-viewer-details", "atlas-viewer-action-slab", "atlas-filmstrip",
                    "atlas-video-controls", "atlas-back", "atlas-viewer-details-open"))
                    rule.onAllNodesWithTag(tag).fetchSemanticsNodes().forEach {
                        assertFalse("$what: $host $message over $tag ${it.boundsInRoot}", it.boundsInRoot.overlaps(message)) }
                shot("message-$name-$what-${if (host == "atlas-hidden-result") "trash" else "album"}")
                rule.runOnIdle { hidden.current?.let { hidden.dismiss(it.generation) }
                    albumResults.current?.let { albumResults.dismiss(it.generation) } }
            }
        }
        for (scale in listOf(1f, 2f)) {
            fontScale = scale; rule.waitForIdle()
            val font = "font${(scale * 100).toInt()}"
            if (!sheetIsOpen()) { rule.onNodeWithTag("atlas-viewer-details-open").performClick(); rule.waitForIdle() }
            check("sheet-$font")
            rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); rule.waitForIdle()
            check("full-$font")
        }
        rule.onNodeWithTag("atlas-thumbnail-4").performClick()
        for (scale in listOf(1f, 2f)) { fontScale = scale; check("video-font${(scale * 100).toInt()}") }
    }

    @Test fun messagesStayClearInPortrait() = messagesStayClear("portrait")

    @Test @Config(qualifiers = S24_LANDSCAPE) fun messagesStayClearInLandscape() = messagesStayClear("landscape-832")

    @Test @Config(qualifiers = S24_LANDSCAPE) fun messagesStayClearInThreeButtonLandscape() =
        messagesStayClear("landscape-832-buttons", threeButtons = true)

    @Test @Config(qualifiers = "w640dp-h360dp-land-450dpi") fun messagesStayClearInNarrowLandscape() =
        messagesStayClear("landscape-640")

    /** Split screen on an older Android: the configuration says upright, the viewer is wider than tall. */
    @Test @Config(qualifiers = "w600dp-h900dp-port-320dpi") fun aWideWindowInAnUprightConfigurationKeepsItsTopRow() {
        show(window = Modifier.size(600.dp, 440.dp))
        if (!sheetIsOpen()) { rule.onNodeWithTag("atlas-viewer-details-open").performClick(); rule.waitForIdle() }
        val sheet = bounds("atlas-viewer-details")
        assertTrue("beside the photo: $sheet", sheet.left > 200 * dp)
        fun assertBack() = bounds("atlas-back").let {
            assertTrue("Back $it", it.left >= 0f && it.width >= 48 * dp - 1 && it.height >= 48 * dp - 1) }
        assertBack()
        assertTrue("Back beside the sheet", bounds("atlas-back").right <= sheet.left)
        shot("split-600x440-sheet")
        rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); rule.waitForIdle()
        shot("split-600x440-full")
        assertBack()
        assertTrue("one band", bounds("atlas-filmstrip").let { strip ->
            strip.right <= bounds("atlas-viewer-action-slab").left })
        rule.onNodeWithTag("atlas-back").performClick(); rule.waitForIdle()
        assertEquals(1, closed)
    }

    @Test fun moreFromThisEveningShowsThatPhotoHere() {
        show(start = 0)
        rule.onNodeWithText("More from this evening").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("atlas-viewer-same-time-2").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("3 of 12", counter())
        assertTrue(sheetIsOpen())
    }

    // ---- the actions ---------------------------------------------------------------

    @Test fun theSameNamedActionsInBothStates() {
        show()
        val named = listOf("atlas-share-media" to "Share", "atlas-edit-photo" to "Edit",
            "atlas-viewer-add-to-album" to "Add to album", "atlas-viewer-trash" to "Delete", "atlas-viewer-more" to "More")
        fun check() {
            named.forEach { (tag, label) ->
                rule.onNodeWithTag(tag).assertIsDisplayed()
                assertTrue(label, rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty())
                val box = bounds(tag)
                assertTrue("$tag $box", box.width >= 48 * dp - 1 && box.height >= 48 * dp - 1)
            }
            assertEquals("policy order", named.map { it.first }, named.map { it.first }.sortedBy { bounds(it).left })
        }
        check()
        rule.onNodeWithTag("atlas-viewer-add-to-album").performClick()
        rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick(); rule.waitForIdle()
        check()
        rule.onNodeWithTag("atlas-viewer-add-to-album").performClick()
        rule.onNodeWithTag("atlas-viewer-more").performClick(); rule.waitForIdle()
        for (tag in listOf("atlas-viewer-favourite", "atlas-viewer-find-similar", "atlas-viewer-menu-details",
            "atlas-viewer-ai-edit", "atlas-viewer-samsung-editor", "atlas-viewer-print", "atlas-viewer-hide"))
            rule.onNodeWithTag(tag).assertExists()
        rule.onNodeWithTag("atlas-viewer-find-similar").performClick(); rule.waitForIdle()
        rule.onAllNodesWithTag("atlas-viewer-more-menu").assertCountEquals(0)
        assertEquals(listOf("album 2", "album 2", "find similar"), actions.toList())
    }

    /** More says whether it is open, and each of its rows has an icon and its whole name. */
    @Test fun moreOpensAMenuOfNamedRows() {
        show()
        fun more() = rule.onNodeWithTag("atlas-viewer-more").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertEquals("Collapsed", more())
        rule.onNodeWithTag("atlas-viewer-more").performClick(); rule.waitForIdle()
        assertEquals("Expanded", more())
        shot("more-light", root = 1)
        rule.onNodeWithTag("atlas-viewer-favourite").assertIsDisplayed()
        rule.onNodeWithTag("atlas-viewer-find-similar").performClick(); rule.waitForIdle()
        assertEquals("Collapsed", more())
    }

    /** The menu is its own window and takes the device's text size, not the test's local one. */
    @Test @Config(fontScale = 2f) fun moreKeepsWholeNamesAtLargeText() {
        fontScale = 2f
        show()
        rule.onNodeWithTag("atlas-viewer-more").performScrollTo().performClick(); rule.waitForIdle()
        shot("more-font200-light", root = 1)
        // Its place on the screen is ViewerMoreMenuTest's; here only that names wrap instead of widening it.
        assertTrue("${bounds("atlas-viewer-more-menu")}", bounds("atlas-viewer-more-menu").width <= 280 * dp + 1)
        rule.onNodeWithTag("atlas-viewer-hide").performScrollTo().assertIsDisplayed()
    }

    /** At 200 % text every action is a full-width row with its whole name. */
    @Test fun largeTextListsTheActions() {
        fontScale = 2f
        show()
        for (tag in listOf("atlas-share-media", "atlas-edit-photo", "atlas-viewer-add-to-album",
            "atlas-viewer-trash", "atlas-viewer-more")) {
            rule.onNodeWithTag(tag).performScrollTo()
            assertTrue(tag, bounds(tag).height >= 56 * dp - 1 && bounds(tag).width > 300 * dp)
        }
    }

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** #2605: the title in the frame in which the finger moves, the rest in the next ones, while none of it shows. */
    @Test fun aSwipeUpBuildsTheSheetOverAFewFrames() {
        show(sheetFirst = false)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("atlas-viewer").performTouchInput { down(Offset(centerX, height * .6f)) }
        var frame = 0
        while (!exists("atlas-details-drag-preview")) {
            assertTrue("the sheet follows the finger", frame++ < 10)
            rule.onNodeWithTag("atlas-viewer").performTouchInput { moveBy(Offset(0f, -12f)) }
            rule.mainClock.advanceTimeByFrame()
        }
        // The buttons of the controls are still there too.
        val parts = mapOf("title" to { exists("atlas-details-capture-date") },
            "buttons" to { rule.onAllNodesWithTag("atlas-viewer-more").fetchSemanticsNodes().size == 2 },
            "same time" to { exists("atlas-viewer-same-time") },
            "file" to { rule.onAllNodesWithText("Resolution").fetchSemanticsNodes().isNotEmpty() },
            "type" to { rule.onAllNodesWithText("Type").fetchSemanticsNodes().isNotEmpty() })
        val first = parts.mapValues { Int.MAX_VALUE }.toMutableMap()
        for (n in 0..6) {
            for ((part, here) in parts) if (first[part] == Int.MAX_VALUE && here()) first[part] = n
            rule.mainClock.advanceTimeByFrame()
        }
        assertEquals("the title is there at once", 0, first["title"])
        assertEquals("each part has its own frame: $first", first.values.sorted().distinct(), first.values.toList())
        assertTrue("whole within a tenth of a second: $first", first.values.all { it <= 5 })
        rule.onNodeWithTag("atlas-viewer").performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    /** #2605: the buttons and the strip used to come in one frame. */
    @Test fun afterTheSheetTheStripFollowsTheButtonsByAFrame() {
        show()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithTag("atlas-viewer-sheet-handle").performClick()
        var frame = 0
        while (!exists("atlas-viewer-action-slab")) {
            assertTrue("the buttons come back", frame++ < 60)
            rule.mainClock.advanceTimeByFrame()
        }
        val place = bounds("atlas-viewer-action-slab")
        assertFalse("the strip waits a frame", exists("atlas-filmstrip"))
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        assertTrue("then it is there", exists("atlas-filmstrip"))
        assertEquals("and the buttons stay where they are", place, bounds("atlas-viewer-action-slab"))
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    /** #2605: built in steps, a sheet that comes back scrolled would be too short for its place for a moment. */
    @Test fun aSheetThatComesBackScrolledKeepsItsPlace() {
        val scroll = androidx.compose.foundation.ScrollState(600)
        rule.setContent {
            AtlasGalleryTheme(dark = false) {
                Box(Modifier.size(384.dp, 300.dp)) {
                    ViewerDetailsContent(library()[2], loadMetadata = false, scrollState = scroll,
                        sameTime = { Box(Modifier.size(200.dp)) })
                }
            }
        }
        rule.waitForIdle()
        assertEquals(600, scroll.value)
    }
}
