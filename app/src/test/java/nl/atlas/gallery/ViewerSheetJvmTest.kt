package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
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
import kotlinx.coroutines.flow.MutableStateFlow
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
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
    private val oldLocale = Locale.getDefault()

    private var fontScale by mutableStateOf(1f)
    private var phoneDark by mutableStateOf(false)
    private var closed = 0
    private var sheetOpen: Boolean? = null
    private val actions = mutableStateListOf<String>()

    @Before fun images() {
        Locale.setDefault(Locale.UK)
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(RuntimeEnvironment.getApplication()).components {
            add(coil3.intercept.Interceptor { chain ->
                val id = Uri.parse(chain.request.data.toString()).lastPathSegment!!.toInt()
                SuccessResult(bitmaps[id % bitmaps.size].asImage(), chain.request, DataSource.MEMORY)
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
    private fun library(video: Int = -1) = List(12) { i ->
        MediaRecord(i.toLong(), "content://media/external/${if (i == video) "video" else "images"}/media/$i", "IMG_2026112$i.jpg",
            "DCIM/ATLAS-SYNTHETIC/", 4_200_000L, if (i < 6) evening(50 - i * 6) else evening(50 - i, day = 19),
            isVideo = i == video, widthPixels = bitmaps[i % bitmaps.size].width,
            heightPixels = bitmaps[i % bitmaps.size].height)
    }

    private val people = ViewerPhotoPeople(MutableStateFlow(0L),
        load = { listOf("Anna", "Bram", "Sanne").map { PhotoPerson.Named("e", it, PersonKey(it), it) } },
        crop = { person ->
            val photo = bitmaps[(person as PhotoPerson.Named).name.length % bitmaps.size]
            Bitmap.createBitmap(photo, photo.width / 3, photo.height / 3, photo.width / 4, photo.width / 4,
                Matrix(), false).asImageBitmap()
        },
        onOpen = { actions += "person ${it.name}" }, onName = { _, _ -> true })

    private fun show(items: List<MediaRecord> = library(), start: Int = 2, sheetFirst: Boolean = true,
        withPeople: Boolean = true, access: ViewerAccess = ViewerAccess.LIBRARY) {
        insets()
        rule.setContent {
            AtlasGalleryTheme(dark = phoneDark) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale),
                    LocalViewerDimensionsReader provides ViewerDimensionsReader { _, _ -> null },
                    LocalAiEditDetailsReader provides AiEditDetailsReader { _, _ -> null },
                    LocalViewerMetadataReader provides ViewerMetadataReader { _, _ -> null }) {
                    AtlasDarkRoute(pageColor = Color.Transparent) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            GalleryViewer(items, items[start].uri, onEdit = { true }, onAiEdit = {},
                                onPrint = {}, onTrashed = {}, onHideToggle = {}, access = access,
                                findSimilar = ViewerFindSimilar { _, _ -> actions += "find similar" },
                                photoPeople = people.takeIf { withPeople },
                                albums = ViewerAlbums({ emptyList() }, { actions += "album ${it.id}" }, {}),
                                sheetFirst = sheetFirst, onDetailsOpenChanged = { sheetOpen = it },
                                onBack = { closed++ })
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /**
     * Gesture navigation on the S24+, measured in viewer-142-target/gesture-833-input.json.
     * A listener, because Robolectric dispatches its own empty insets when the bars change.
     */
    private fun insets() = rule.runOnUiThread {
        val d = rule.activity.resources.displayMetrics.density
        val land = rule.activity.resources.configuration.orientation == 2
        fun px(dp: Float) = (dp * d).toInt()
        val status = Insets.of(0, px(if (land) 24.2f else 47.8f), 0, 0)
        val nav = Insets.of(0, 0, 0, px(24.2f))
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

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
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

    private fun landscapeBands(name: String) {
        show(library(video = 2), start = 1)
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
            rule.onAllNodesWithTag("atlas-filmstrip").assertCountEquals(0)
            shot("$name-video-font${(scale * 100).toInt()}")
        }
    }

    @Test @Config(qualifiers = S24_LANDSCAPE) fun landscapeSharesOneBand() = landscapeBands("landscape-832")

    @Test @Config(qualifiers = "w640dp-h360dp-land-450dpi") fun narrowLandscapeSharesOneBand() =
        landscapeBands("landscape-640")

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

    /** The sheet stays from photo to photo; hidden stays hidden; a video starts full screen. */
    @Test fun theChosenStateFollowsThePhotos() {
        show(library(video = 4))
        // On the photo: the middle of the viewer belongs to the sheet.
        fun next() { rule.onNodeWithTag("atlas-viewer").performTouchInput {
            swipe(Offset(width * .9f, height * .25f), Offset(width * .1f, height * .25f), 200) }
            rule.waitForIdle() }
        assertEquals("3 of 12", counter())
        next()
        assertEquals("4 of 12", counter())
        assertTrue(sheetIsOpen())
        dragPhoto(.35f, .05f)
        next()
        assertEquals("5 of 12", counter())
        assertFalse(sheetIsOpen())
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
}
