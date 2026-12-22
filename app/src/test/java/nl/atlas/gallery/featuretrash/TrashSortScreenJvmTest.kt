package nl.atlas.gallery.featuretrash

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import nl.atlas.gallery.JVM_SCREENSHOT_DIR
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.MEDIA_SORT_PREFS
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SORT-1T (#2139): the production [TrashScreen] with an injected load: what each
 * order draws, that the choice is kept, and its state renders (light, dark, 200%
 * font). Restore through Android's own dialog runs in TrashSortJourneyTest.
 * Photos are the licence-clean stock copies of the TRASH-1 frames; names, sizes
 * and dates are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class TrashSortScreenJvmTest {
    @get:Rule val compose = createComposeRule()

    private val now = 1_765_000_000L
    private val prefs get() = RuntimeEnvironment.getApplication()
        .getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)

    @Before fun freshChoice() { prefs.edit().clear().putString("pictures.key", "FILE_NAME").commit() }

    /** Sizes run 3, 1, 4, 2, 5 MB for ids 1 to 5, so no key happens to equal the load order. */
    private fun item(id: Long, daysLeft: Long?, w: Int = 4000, h: Int = 3000) = TrashItem(
        uri = "content://media/external_primary/images/media/$id", id = id, isVideo = false,
        expiresAtSeconds = daysLeft?.let { now + it * 86_400L - 60 }, width = w, height = h,
        sizeBytes = longArrayOf(5, 3, 1, 4, 2)[(id % 5).toInt()] * 1_000_000L + id, name = "IMG_$id.jpg",
        takenAtMillis = (now - id * 86_400L) * 1_000L, modifiedAtSeconds = now - id)

    private val few = listOf(item(1, 29), item(2, 29), item(3, 29), item(4, 3), item(5, 3))

    private var open by mutableStateOf(true)
    private var dark by mutableStateOf(false)
    private var ownBar by mutableStateOf(false)
    private var load by mutableStateOf<TrashLoad>(TrashLoad.Items(few, limited = false))

    private fun show(setContent: (@Composable () -> Unit) -> Unit = compose::setContent) = setContent {
        AtlasGalleryTheme(dark = dark) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                CompositionLocalProvider(LocalAtlasBottomChrome provides 104.dp) {
                    Box(Modifier.fillMaxSize().padding(top = 24.dp)) {
                        if (open) TrashScreen(onClose = { open = false }, onChanged = {},
                            onOwnBarChange = { ownBar = it }, onChooseMore = {}, refreshSignal = load,
                            nowSeconds = { now }, loader = { load },
                            tileRenderer = { item, m ->
                                Image(photos[(item.id % photos.size).toInt()], null,
                                    m.testTag("tile-${item.id}"), contentScale = ContentScale.Crop)
                            },
                            previewRenderer = { _, m -> Box(m.background(MaterialTheme.colorScheme.primary)) })
                        if (!ownBar) AtlasGalleryNavigation(AtlasDestination.ALBUMS, onSelect = {},
                            modifier = Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
    }

    /** Tile ids as read on screen: row by row, left to right (every test tile has one shape). */
    private fun shown(): List<Long> = compose.onAllNodes(tile, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { it.config[SemanticsProperties.TestTag].removePrefix("tile-").toLong() }

    private val tile = SemanticsMatcher("a tile's picture") {
        it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("tile-") == true
    }

    private fun sections() = compose.onAllNodes(hasTestTag("atlas-trash-section"))
        .fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private fun awaitShown(expected: List<Long>) {
        try {
            compose.waitUntil(10_000L) { shown() == expected }
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("expected tiles $expected, on screen ${shown()}", timeout)
        }
    }

    private fun pick(key: String) {
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        compose.onNodeWithTag("atlas-media-sort-$key").performClick()
    }

    private fun assertLine(text: String) =
        compose.onNodeWithTag("atlas-photos-sort").assertContentDescriptionEquals("Sort: $text")

    @Test fun sizeIsOneFlatGridAndTheChoiceSurvivesLeavingTrash() {
        show()
        awaitShown(listOf(1, 2, 3, 4, 5))
        assertLine("Days left, most first")
        assertEquals(2, sections())

        compose.onNodeWithTag("atlas-photos-sort").performClick()
        compose.onNodeWithTag("atlas-media-sort-days_left").assertIsSelected()
        compose.onNodeWithTag("atlas-media-sort-size").performClick()
        awaitShown(listOf(5, 3, 1, 4, 2))
        assertLine("Size, largest first")
        assertEquals("a flat order has no section headers", 0, sections())
        compose.onNodeWithTag("atlas-trash-empty-action").assertIsDisplayed()

        compose.runOnIdle { open = false }
        compose.onNodeWithTag("atlas-trash").assertDoesNotExist()
        compose.runOnIdle { open = true }
        awaitShown(listOf(5, 3, 1, 4, 2))
        assertLine("Size, largest first")

        compose.onNodeWithTag("atlas-photos-sort-direction").performClick()
        awaitShown(listOf(2, 4, 1, 3, 5))
        assertLine("Size, smallest first")
        assertEquals("SIZE", prefs.getString("trash.key", null))
        assertEquals("ASCENDING", prefs.getString("trash.direction", null))
        assertEquals("Pictures keeps its own choice", "FILE_NAME", prefs.getString("pictures.key", null))
    }

    @Test fun daysLeftTurnsAroundAndRandomReshuffles() {
        show()
        awaitShown(listOf(1, 2, 3, 4, 5))
        compose.onNodeWithTag("atlas-photos-sort-direction").performClick()
        awaitShown(listOf(5, 4, 3, 2, 1))
        assertLine("Days left, fewest first")
        assertEquals(2, sections())

        pick("random")
        assertLine("Random, shuffled")
        compose.waitUntil(10_000L) { sections() == 0 }
        val orders = (1..8).map {
            compose.onNodeWithTag("atlas-photos-sort-direction").performClick()
            compose.waitForIdle()
            // The order is worked out off Main: read it once it stops changing.
            var last = shown()
            compose.waitUntil(10_000L) { Thread.sleep(50); shown().let { now -> (now == last).also { last = now } } }
            last
        }
        assertTrue("shuffles $orders", orders.toSet().size > 1)
        assertTrue("shuffles $orders", orders.all { it.sorted() == listOf(1L, 2L, 3L, 4L, 5L) })
    }

    @Test fun selectionWorksTheSameInAMediaOrder() {
        prefs.edit().putString("trash.key", "SIZE").putString("trash.direction", "DESCENDING").commit()
        show()
        awaitShown(listOf(5, 3, 1, 4, 2))
        compose.onNodeWithTag("tile-3", useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithTag("atlas-photos-sort").assertDoesNotExist()
        compose.onNodeWithTag("tile-5", useUnmergedTree = true).performTouchInput { down(center); up() }
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithText("Delete forever, 2").assertIsDisplayed()
        assertEquals(listOf(5L, 3L, 1L, 4L, 2L), shown())
        compose.onNodeWithTag("atlas-trash-select-all").performClick()
        compose.onNodeWithText("5 selected").assertIsDisplayed()
        // A tile still says when it goes, now that no section header does.
        assertTrue(compose.onAllNodes(SemanticsMatcher("tile description") { node ->
            node.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null }
                ?.any { it.startsWith("Photo in Trash. Deleted for good in 3 days") } == true
        }).fetchSemanticsNodes().size == 2)
    }

    @Test fun aNewOrderStartsAtItsFirstItem() {
        val many = (1L..200L).map { item(it, if (it <= 100) 29 else 3) }
        load = TrashLoad.Items(many, limited = false)
        show()
        compose.waitUntil(10_000L) { shown().firstOrNull() == 1L }
        compose.onNodeWithTag("atlas-trash-grid").performScrollToIndex(150)
        compose.waitUntil(10_000L) { 1L !in shown() }
        pick("size")
        val largest = many.maxBy { it.sizeBytes }.id
        compose.waitUntil(10_000L) { shown().firstOrNull() == largest }
        compose.onNodeWithTag("atlas-trash-empty-action").assertIsDisplayed()
    }

    @Test fun aRotationKeepsThePlaceInAMediaOrder() {
        prefs.edit().putString("trash.key", "SIZE").putString("trash.direction", "DESCENDING").commit()
        load = TrashLoad.Items((1L..200L).map { item(it, if (it <= 100) 29 else 3) }, limited = false)
        val activity = StateRestorationTester(compose)
        show(activity::setContent)
        compose.waitUntil(10_000L) { shown().isNotEmpty() }
        compose.onNodeWithTag("atlas-trash-grid").performScrollToIndex(150)
        compose.waitForIdle()
        val before = shown()
        activity.emulateSavedInstanceStateRestore()
        awaitShown(before)
    }

    @Test fun nothingToSortShowsNoOrderLine() {
        load = TrashLoad.Empty
        show()
        compose.onNodeWithTag("atlas-trash-empty").assertIsDisplayed()
        compose.onNodeWithTag("atlas-photos-sort").assertDoesNotExist()
        compose.runOnIdle { load = TrashLoad.Items(emptyList(), limited = true) }
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasTestTag("atlas-trash-none-visible")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("atlas-photos-sort").assertDoesNotExist()
    }

    @Test fun anUnknownStoredValueOpensOnDaysLeft() {
        prefs.edit().putString("trash.key", "NOT_A_KEY").putString("trash.direction", "UP").commit()
        show()
        awaitShown(listOf(1, 2, 3, 4, 5))
        assertLine("Days left, most first")
        assertEquals(2, sections())
    }

    private val photoDir = File("../docs/design/trash-1-preflight/photos")
    private val photos: List<ImageBitmap> by lazy {
        listOf("p42.jpg", "p63.jpg", "p77.jpg", "p82.jpg", "p95.jpg", "p103.jpg", "p106.jpg", "p160.jpg",
            "p225.jpg", "p292.jpg", "p365.jpg", "p431.jpg").map { name ->
            val options = BitmapFactory.Options().apply { inSampleSize = 4 }
            checkNotNull(BitmapFactory.decodeFile(File(photoDir, name).path, options)) { "no photo $name" }
                .asImageBitmap()
        }
    }

    @Test fun rendersLight() = renders(darkTheme = false, fontScale = 1f)
    @Test fun rendersDark() = renders(darkTheme = true, fontScale = 1f)
    @Test fun rendersLightLargeFont() = renders(darkTheme = false, fontScale = 2f)
    @Test fun rendersDarkLargeFont() = renders(darkTheme = true, fontScale = 2f)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun renders(darkTheme: Boolean, fontScale: Float) {
        val look = (if (darkTheme) "dark" else "light") + if (fontScale == 2f) "-font200" else ""
        // The menu is its own window: its font scale comes from the configuration.
        RuntimeEnvironment.setFontScale(fontScale)
        dark = darkTheme
        // Mixed shapes, as a real Trash has.
        val mixed = (1L..14L).map { i ->
            item(i, if (i <= 6) 29 else if (i <= 11) 12 else 3,
                w = if (i % 3 == 1L) 3000 else 4000, h = if (i % 3 == 1L) 4000 else 3000)
        }
        load = TrashLoad.Items(mixed, limited = false)
        show()
        fun shot(state: String) {
            compose.waitForIdle()
            val file = JVM_SCREENSHOT_DIR.resolve("trash-sort-2139-$state-$look.png")
            check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
            captureScreenRoboImage(file.path,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            assertTrue("$file", file.length() > 0)
        }
        compose.waitUntil(10_000L) { shown().isNotEmpty() }
        shot("days-left")
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        shot("menu")
        for (key in listOf("size", "file_name")) {
            if (key != "size") compose.onNodeWithTag("atlas-photos-sort").performClick()
            compose.onNodeWithTag("atlas-media-sort-$key").performClick()
            val by = if (key == "size") mixed.sortedByDescending { it.sizeBytes } else mixed.sortedByDescending { it.id }
            compose.waitUntil(10_000L) { sections() == 0 && shown().firstOrNull() == by.first().id }
            shot(key.replace('_', '-'))
        }
        compose.onNodeWithTag("tile-${mixed.last().id}", useUnmergedTree = true).performTouchInput { longClick() }
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        shot("selected")
        compose.onNodeWithContentDescription("Cancel selection").performClick()
        compose.runOnIdle { load = TrashLoad.Items(mixed.take(6), limited = true) }
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasTestTag("atlas-trash-limited")).fetchSemanticsNodes().isNotEmpty()
        }
        shot("limited")
        compose.runOnIdle { load = TrashLoad.Empty }
        compose.waitUntil(10_000L) {
            compose.onAllNodes(hasText("Trash is empty.")).fetchSemanticsNodes().isNotEmpty()
        }
        shot("empty")
    }
}
