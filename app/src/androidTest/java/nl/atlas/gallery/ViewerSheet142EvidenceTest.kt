package nl.atlas.gallery

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Calendar
import kotlinx.coroutines.flow.MutableStateFlow
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.testkit.HangWatchdogRule
import nl.atlas.gallery.testkit.awaitScreenStill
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
 * DESIGN-8 (#142): the viewer's two states at S24+ size, on the emulator's own
 * insets, fonts and decoder: the Editorial sheet under (landscape: beside) the
 * photo and the photo full screen, in both themes and at 100 % and 200 % text,
 * with the ways between them. Synthetic MediaStore photos and clip, drawn faces
 * and invented names only. Renders: scripts/ui-evidence.d/142-viewer-sheet.txt,
 * to compare with docs/design/viewer-142-target/boards.
 */
@RunWith(AndroidJUnit4::class)
class ViewerSheet142EvidenceTest {
    private val fixtures = V01Fixtures()
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule()).around(S24DisplayRule())
        .around(fixtures).around(compose)

    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)
    private var density = 1f

    private fun face(skin: Int, hair: Int) = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawColor(Color.rgb(92, 107, 122))
        paint.color = hair; canvas.drawCircle(80f, 70f, 58f, paint)
        paint.color = skin; canvas.drawOval(34f, 40f, 126f, 150f, paint)
    }.asImageBitmap()

    private val faces by lazy { mapOf(
        "Ada" to face(Color.rgb(232, 196, 160), Color.rgb(59, 42, 32)),
        "Bram" to face(Color.rgb(198, 156, 114), Color.rgb(17, 17, 17)),
        "Cleo" to face(Color.rgb(241, 211, 181), Color.rgb(184, 134, 47))) }

    private val people = ViewerPhotoPeople(changes = MutableStateFlow(0L),
        load = { faces.keys.map { PhotoPerson.Named("e", it, PersonKey(it), it) } },
        crop = { faces[(it as PhotoPerson.Named).name] }, onOpen = {}, onName = { _, _ -> false })

    /** Four photos of one evening, then the clip. */
    private fun library(): List<MediaRecord> {
        val evening = Calendar.getInstance().apply { clear(); set(2026, Calendar.NOVEMBER, 20, 18, 42) }.timeInMillis
        return fixtures.photos.mapIndexed { i, uri ->
            MediaRecord(ContentUris.parseId(uri), uri.toString(), "IMG_V01_785_$i.png", "Pictures/ATLAS-V01-785/",
                4_200_000L, evening - i * 7 * 60_000L, isVideo = false, widthPixels = 900, heightPixels = 1200)
        } + MediaRecord(ContentUris.parseId(fixtures.video), fixtures.video.toString(), "v01-clip.mp4",
            "Movies/ATLAS-V01-785/", 40_000L, evening - 60 * 60_000L, isVideo = true, durationMillis = 2_000L)
    }

    private fun show(items: List<MediaRecord>, withPeople: Boolean = true) {
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                val base = LocalDensity.current
                density = base.density
                CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                    AtlasDarkRoute(pageColor = androidx.compose.ui.graphics.Color.Transparent) {
                        Box(Modifier.fillMaxSize()) {
                            GalleryViewer(items, items[0].uri, onEdit = { true }, onTrashed = {}, onPrint = {},
                                photoPeople = people.takeIf { withPeople },
                                albums = ViewerAlbums({ emptyList() }, {}, {}),
                                sheetFirst = true, onBack = {})
                        }
                    }
                }
            }
        }
        compose.awaitThat("the photo with its sheet", 20_000L) { compose.exists(hasTestTag("atlas-viewer-details")) }
    }

    private fun look(dark: Boolean, fontScale: Float) {
        compose.runOnIdle { this.dark = dark; this.fontScale = fontScale }
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        compose.awaitScreenStill("viewer-142-$name")
        saveUiEvidence("viewer-142-$name.png")
    }

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun assertTargets(vararg tags: String) {
        val least = 48f * density - 2f
        for (tag in tags) bounds(tag).let {
            assertTrue("$tag $it must keep a 48 dp target", it.width >= least && it.height >= least) }
        for (a in tags) for (b in tags) if (a < b) assertTrue("$a and $b overlap", !bounds(a).overlaps(bounds(b)))
    }

    private fun mediaAction(label: String): Boolean {
        val photo = compose.onNode(hasTestTag("atlas-photo-surface") and hasClickAction()).fetchSemanticsNode()
        return compose.runOnIdle { photo.config[SemanticsActions.CustomActions].single { it.label == label }.action() }
    }

    @Test fun portraitSheetAndFullScreen() {
        show(library())
        for ((theme, isDark) in listOf("light" to false, "dark" to true)) for (font in listOf(1f, 2f)) {
            look(isDark, font)
            compose.awaitThat("people on the sheet") { compose.exists(hasTestTag("atlas-details-people")) }
            shot("sheet-$theme-${(font * 100).toInt()}")
        }
        look(dark = false, fontScale = 1f)
        assertTargets("atlas-back", "atlas-share-media", "atlas-edit-photo", "atlas-viewer-add-to-album",
            "atlas-viewer-trash", "atlas-viewer-more")
        compose.onAllNodesWithTag("atlas-viewer-action-slab").assertCountEquals(0)

        // A finger on the photo: held halfway, then on until the sheet is gone.
        val viewer = compose.onNodeWithTag("atlas-viewer")
        viewer.performTouchInput {
            down(Offset(centerX, height * .35f))
            repeat(10) { moveBy(Offset(0f, -height * .015f), delayMillis = 32L) }
        }
        shot("sheet-mid-drag-light")
        viewer.performTouchInput {
            repeat(12) { moveBy(Offset(0f, -height * .015f), delayMillis = 32L) }
            up()
        }
        compose.awaitThat("the photo full screen") { !compose.exists(hasTestTag("atlas-viewer-details")) &&
            compose.exists(hasTestTag("atlas-viewer-action-slab")) }
        assertTargets("atlas-back", "atlas-viewer-details-open", "atlas-share-media", "atlas-edit-photo",
            "atlas-viewer-add-to-album", "atlas-viewer-trash", "atlas-viewer-more")
        shot("full-100")
        look(dark = false, fontScale = 2f); shot("full-200"); look(dark = false, fontScale = 1f)

        // Back to the sheet: swipe up, the Details button, and TalkBack's own action.
        viewer.performTouchInput {
            down(Offset(centerX, height * .6f))
            repeat(20) { moveBy(Offset(0f, -height * .015f), delayMillis = 32L) }
            up()
        }
        compose.awaitThat("swipe up shows the sheet") { compose.exists(hasTestTag("atlas-viewer-details")) }
        compose.showViewerFullScreen()
        compose.tap(hasTestTag("atlas-viewer-details-open")) { compose.exists(hasTestTag("atlas-viewer-details")) }
        assertTrue(mediaAction("Hide details"))
        compose.awaitThat("TalkBack hid the sheet") { !compose.exists(hasTestTag("atlas-viewer-details")) }
        assertTrue(mediaAction("Show details"))
        compose.awaitThat("TalkBack showed the sheet") { compose.exists(hasTestTag("atlas-viewer-details")) }
    }

    @Test fun missingFactsStayOut() {
        val long = "Holiday_export_of_the_whole_family_archive_2026_final_version_2_edited_by_everyone.png"
        show(library().mapIndexed { i, it -> if (i == 0) it.copy(name = long, takenAtMillis = 0L) else it },
            withPeople = false)
        compose.onNodeWithTag("atlas-details-headline").assertIsDisplayed()
        for (tag in listOf("atlas-details-capture-date", "atlas-details-people", "atlas-viewer-same-time"))
            compose.onAllNodesWithTag(tag).assertCountEquals(0)
        shot("sheet-no-facts-light")
        look(dark = true, fontScale = 2f); shot("sheet-no-facts-dark-200")
    }

    @Test fun landscapeBandAndSheet() {
        show(library())
        compose.showViewerFullScreen()
        try {
            rotateViewerEvidenceLandscape()
            compose.awaitThat("landscape viewer", 10_000L) { bounds("atlas-viewer").let { it.width > it.height } }
            look(dark = true, fontScale = 2f)
            assertOneClearBand("atlas-filmstrip")
            shot("landscape-photo-200")
            compose.tap(hasTestTag("atlas-viewer-details-open")) { compose.exists(hasTestTag("atlas-viewer-details")) }
            shot("landscape-sheet-dark-200")
            look(dark = false, fontScale = 1f); shot("landscape-sheet-light-100")
            compose.showViewerFullScreen()
            // The clip: transport and actions share the band; the strip stays above it only where it fits.
            repeat(fixtures.photos.size) {
                compose.awaitScreenStill("viewer-142-landscape-page-$it")
                compose.swipeViewerPhoto()
            }
            compose.awaitThat("the clip's transport", 20_000L) { compose.exists(hasTestTag("atlas-video-seek")) }
            for (font in listOf(1f, 2f)) {
                look(dark = true, fontScale = font)
                assertOneClearBand("atlas-video-controls")
                val controls = bounds("atlas-video-controls")
                val centreBottom = bounds("atlas-viewer").height * .6f
                compose.onAllNodesWithTag("atlas-filmstrip").fetchSemanticsNodes().map { it.boundsInRoot }.forEach {
                    assertTrue("strip $it above the transport $controls", it.bottom <= controls.top)
                    assertTrue("strip $it clear of the picture's centre $centreBottom", it.top >= centreBottom)
                }
                assertTargets("atlas-video-play-pause", "atlas-video-seek", "atlas-share-media",
                    "atlas-video-save-frame", "atlas-viewer-more")
                val seek = bounds("atlas-video-seek").width / density
                assertTrue("seek bar $seek dp at font $font", seek >= 200f)
                shot("landscape-video-${(font * 100).toInt()}")
            }
        } finally {
            restoreViewerEvidencePortrait()
        }
    }

    /** One band at the bottom, with the middle fifth of the picture free. */
    private fun assertOneClearBand(neighbour: String) {
        val viewer = bounds("atlas-viewer")
        val slab = bounds("atlas-viewer-action-slab")
        val beside = bounds(neighbour)
        assertTrue("$neighbour $beside is left of the slab $slab", beside.right <= slab.left)
        assertTrue("one band: $beside and $slab", beside.bottom > slab.top && slab.bottom > beside.top)
        val centre = Rect(viewer.width * .4f, viewer.height * .4f, viewer.width * .6f, viewer.height * .6f)
        assertEquals("nothing over the picture's centre", emptyList<String>(),
            listOf(neighbour, "atlas-viewer-action-slab", "atlas-back", "atlas-viewer-details-open")
                .filter { bounds(it).overlaps(centre) })
    }
}
