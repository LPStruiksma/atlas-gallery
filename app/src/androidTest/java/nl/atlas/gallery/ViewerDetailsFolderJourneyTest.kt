package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.provider.MediaStore
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.exists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * DETAILS-TAPS (#1653), real MainActivity at S24+ size, on invented PNGs this
 * test draws, inserts and deletes in two folders: open a photo from Pictures,
 * Details → Open folder shows only that folder's items, a neighbour opens in a
 * second viewer, then system Back peels the routes in order: neighbour viewer →
 * folder → Details on the original photo → the original viewer. A wrong Back
 * order would close the original viewer instead. Light and dark at 100 %, and
 * dark at 200 % with a long folder name for the Path row.
 */
@RunWith(AndroidJUnit4::class)
class ViewerDetailsFolderLightJourneyTest : ViewerDetailsFolderJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class ViewerDetailsFolderDarkJourneyTest : ViewerDetailsFolderJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class ViewerDetailsFolderDark200JourneyTest : ViewerDetailsFolderJourney(dark = true, fontScale = 2f)

abstract class ViewerDetailsFolderJourney(private val dark: Boolean, private val fontScale: Float) {
    private val fixtures = DetailsFolderFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    @Test fun openFolderFromDetailsThenBackPeelsEachRouteInOrder() {
        val a = fixtures.folderIds
        val b = fixtures.otherIds
        shown("Photos", hasTestTag("atlas-nav-photos"))
        shown("last fixture", hasTestTag("atlas-timeline-media-${a.last()}"))
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag("atlas-timeline-media-${a[0]}"))
        compose.onNodeWithTag("atlas-timeline-media-${a[0]}").performClick()

        // 1. The original viewer, then its Details with the Path row's folder target.
        shown("viewer", hasTestTag("atlas-viewer-details-open"))
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        shown("Details", hasTestTag("atlas-viewer-details"))
        val open = compose.onNodeWithTag("atlas-details-open-folder").performScrollTo()
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val target = open.getUnclippedBoundsInRoot()
        check(target.right <= root.right && target.left >= root.left) {
            "Open folder $target is clipped by the screen $root"
        }
        val path = compose.onNodeWithTag("atlas-details-value-Path", useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        check(path.right <= target.left) { "Path text $path overlaps Open folder $target" }
        compose.waitForIdle()
        saveUiEvidence("details-taps-1653-$suffix-path.png")

        // 2. Open folder: only this folder's items, under its own header.
        compose.onNodeWithTag("atlas-details-open-folder").performClick()
        shown("folder layer", hasTestTag("atlas-details-folder-album"))
        val inFolder = hasAnyAncestor(hasTestTag("atlas-details-folder-album"))
        a.forEach { shown("folder item $it", hasTestTag("atlas-grid-media-$it-photo") and inFolder) }
        b.forEach {
            assertTrue("Other folder's item $it must not be in this folder",
                !compose.exists(hasTestTag("atlas-grid-media-$it-photo") and inFolder))
        }
        shown("item count", hasText("${a.size} items", substring = true) and inFolder)
        compose.waitForIdle()
        // An album page follows the phone's theme, not the viewer's dark (review of dc18d3f5).
        val page = compose.onNodeWithTag("atlas-details-folder-album").captureWhole().asAndroidBitmap()
        val corner = page.getPixel(page.width - 4, page.height - 4)
        val luminance = (Color.red(corner) * 299 + Color.green(corner) * 587 + Color.blue(corner) * 114) / 1000
        assertTrue("folder page ground ${Integer.toHexString(corner)} must be " +
            (if (dark) "dark" else "light"), if (dark) luminance < 80 else luminance > 175)
        saveUiEvidence("details-taps-1653-$suffix-folder.png")

        // 3. A neighbour from the folder opens in a second viewer over it.
        compose.onNode(hasTestTag("atlas-grid-media-${a[1]}-photo") and inFolder).performClick()
        shown("folder photo", hasTestTag("atlas-details-layer-photo"))
        compose.waitForIdle()
        saveUiEvidence("details-taps-1653-$suffix-folder-photo.png")

        // 4. Back closes only the topmost route each time.
        back()
        gone("folder photo", hasTestTag("atlas-details-layer-photo"))
        shown("folder after Back", hasTestTag("atlas-details-folder-album"))
        shown("same folder items", hasTestTag("atlas-grid-media-${a[1]}-photo") and inFolder)

        back()
        gone("folder layer", hasTestTag("atlas-details-folder-album"))
        shown("Details after Back", hasTestTag("atlas-viewer-details"))
        shown("Details of the original photo",
            hasTestTag("atlas-details-value-Name") and hasText(fixtures.nameOf(a[0])))

        back()
        gone("Details", hasTestTag("atlas-viewer-details"))
        shown("original viewer kept", hasTestTag("atlas-viewer-details-open"))
        assertTrue("The original viewer must still be open",
            compose.exists(hasTestTag("atlas-viewer")))
    }

    /**
     * #1653 rev 2: the date headline opens that day (every fixture shares it,
     * across both folders), the Album row opens the folder page, and Back
     * peels each layer until Details of the same photo is back.
     */
    @Test fun openDayAndAlbumFromDetailsThenBackReturnsToThePhoto() {
        val a = fixtures.folderIds
        val b = fixtures.otherIds
        shown("Photos", hasTestTag("atlas-nav-photos"))
        // The tabs are there before the library is read, the grid is not (#2116, #2225).
        shown("last fixture", hasTestTag("atlas-timeline-media-${a.last()}"))
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag("atlas-timeline-media-${a[0]}"))
        compose.onNodeWithTag("atlas-timeline-media-${a[0]}").performClick()
        shown("viewer", hasTestTag("atlas-viewer-details-open"))
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        shown("Details", hasTestTag("atlas-viewer-details"))

        // 1. Date: one quiet chevron, a 48 dp target, opens the day page.
        shown("date chevron", hasTestTag("atlas-details-open-day"))
        compose.onNodeWithTag("atlas-details-open-day").performScrollTo()
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.waitForIdle()
        saveUiEvidence("details-taps-1653-$suffix-date.png")
        compose.onNodeWithTag("atlas-details-open-day").performClick()
        shown("day layer", hasTestTag("atlas-details-layer-day"))
        val inDay = hasAnyAncestor(hasTestTag("atlas-details-layer-day"))
        (a + b).forEach { shown("day item $it", hasTestTag("atlas-ratio-media-$it-photo") and inDay) }
        // EDITORIAL §2 day lede: the plain count of that day (all five fixtures).
        // The lede merges its lines for TalkBack; the unmerged tree keeps the text on the child.
        shown("day lede count", hasText("${a.size + b.size} photos") and
            hasAnyAncestor(hasTestTag("atlas-details-day-lede")))
        compose.waitForIdle()
        saveUiEvidence("details-taps-1653-$suffix-day.png")
        // #1018: its rows are a grid like any other, so scrolling them counts frames.
        compose.assertGridDragIsCounted(REAL_SHAPE_ROWS, "the day page of Details")

        // 2. A photo from the day page, then Back, Back: the same Details.
        compose.onNode(hasTestTag("atlas-ratio-media-${b[0]}-photo") and inDay).performClick()
        shown("day photo", hasTestTag("atlas-details-layer-photo"))
        back()
        gone("day photo", hasTestTag("atlas-details-layer-photo"))
        shown("day after Back", hasTestTag("atlas-details-layer-day"))
        back()
        gone("day layer", hasTestTag("atlas-details-layer-day"))
        shown("Details of the original photo",
            hasTestTag("atlas-details-value-Name") and hasText(fixtures.nameOf(a[0])))

        // 3. Album row: the same folder page as Path, and Back to the photo.
        compose.onNodeWithTag("atlas-details-open-album").performScrollTo()
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.waitForIdle()
        saveUiEvidence("details-taps-1653-$suffix-album-row.png")
        compose.onNodeWithTag("atlas-details-open-album").performClick()
        shown("folder layer from Album", hasTestTag("atlas-details-folder-album"))
        val inFolder = hasAnyAncestor(hasTestTag("atlas-details-folder-album"))
        a.forEach { shown("folder item $it", hasTestTag("atlas-grid-media-$it-photo") and inFolder) }
        back()
        gone("folder layer", hasTestTag("atlas-details-folder-album"))
        shown("Details after Back", hasTestTag("atlas-viewer-details"))
        shown("still the original photo",
            hasTestTag("atlas-details-value-Name") and hasText(fixtures.nameOf(a[0])))
        back()
        gone("Details", hasTestTag("atlas-viewer-details"))
        assertTrue("The original viewer must still be open",
            compose.exists(hasTestTag("atlas-viewer")))
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun shown(what: String, matcher: SemanticsMatcher) {
        compose.awaitThat(what, 60_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun gone(what: String, matcher: SemanticsMatcher) {
        compose.awaitThat("$what gone", 30_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }
}

/** Three photos in a long-named folder, two in another; dated ahead so they lead Pictures. */
internal class DetailsFolderFixtures : TestRule {
    companion object {
        const val FOLDER_PATH = "Pictures/ATLAS-Details-Folder-With-A-Long-Name-1653/"
        const val OTHER_PATH = "Pictures/ATLAS-Details-Other-1653/"
    }
    private lateinit var context: Context
    private val ids = mutableListOf<Long>()
    private val names = mutableMapOf<Long, String>()
    val folderIds: List<Long> get() = ids.take(3)
    val otherIds: List<Long> get() = ids.drop(3)
    fun nameOf(id: Long): String = names.getValue(id)

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            context = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
            clearGalleryInventoryCacheForTest(context)
            delete()
            try {
                insert()
                base.evaluate()
            } finally {
                delete()
            }
        }
    }

    private fun delete() {
        listOf(FOLDER_PATH, OTHER_PATH).forEach { path ->
            runCatching {
                context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(path))
            }
        }
    }

    private fun insert() {
        val noon = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        repeat(5) { i ->
            val inFolder = i < 3
            val taken = noon - i * 60_000L
            // The scanner can drop DATE_TAKEN on a PNG; a camera-style name keeps the day and order.
            val name = "IMG_" + java.time.Instant.ofEpochMilli(taken).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".png"
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, if (inFolder) FOLDER_PATH else OTHER_PATH)
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Could not create fixture $i" }
            val bitmap = Bitmap.createBitmap(120, 90, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(40 + 40 * i, 120, 200 - 30 * i))
            try {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
            context.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
            val id = ContentUris.parseId(uri)
            ids += id
            names[id] = name
        }
        assertEquals(5, ids.size)
    }
}
