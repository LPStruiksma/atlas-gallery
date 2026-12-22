package nl.atlas.gallery

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.HangWatchdogRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/*
 * SHARE-1BC (#1127): Set as wallpaper and Copy image in the viewer More menu, on the real
 * MainActivity at S24+ size with two synthetic MediaStore PNGs (no personal media, no network).
 *
 * Proven here, on the real build:
 * - More holds AI Edit (and Swap person when eligible, then Print) first, then Set as wallpaper, then Copy
 *   image; at >= 150% font the pinned "This photo" row names the item.
 * - Copy image writes exactly one URI item for the current photo with its concrete MIME, and the
 *   viewer stays on the same photo.
 * - Set as wallpaper starts exactly one implicit ACTION_ATTACH_DATA: the current photo's URI and
 *   concrete type, a matching single-item ClipData, FLAG_GRANT_READ_URI_PERMISSION only, no
 *   component, package or chooser. The test's ActivityMonitor answers that start, so no handler
 *   runs and nothing is set; the viewer stays on the same photo with no dialog.
 * - An EXTERNAL or SECURE viewer of a readable still shows no More.
 * Renders: menu (and scrolled menu in 200% landscape) per theme and font size, and every
 * Atlas-owned error dialog. Declared in scripts/ui-evidence.d/1127-share-1bc.txt.
 * Not proven: a real wallpaper app or paste target, TalkBack traversal, an OEM without a handler.
 */

@RunWith(AndroidJUnit4::class)
class Share1bcViewerLight100EvidenceTest : Share1bcViewerJourney(dark = false, fontScale = 1f, landscape = false)

@RunWith(AndroidJUnit4::class)
class Share1bcViewerDark100EvidenceTest : Share1bcViewerJourney(dark = true, fontScale = 1f, landscape = false)

@RunWith(AndroidJUnit4::class)
class Share1bcViewerLight200EvidenceTest : Share1bcViewerJourney(dark = false, fontScale = 2f, landscape = false)

@RunWith(AndroidJUnit4::class)
class Share1bcViewerDark200EvidenceTest : Share1bcViewerJourney(dark = true, fontScale = 2f, landscape = false)

@RunWith(AndroidJUnit4::class)
class Share1bcViewerLight200LandscapeEvidenceTest :
    Share1bcViewerJourney(dark = false, fontScale = 2f, landscape = true)

@RunWith(AndroidJUnit4::class)
class Share1bcViewerDark200LandscapeEvidenceTest :
    Share1bcViewerJourney(dark = true, fontScale = 2f, landscape = true)

abstract class Share1bcViewerJourney(
    private val dark: Boolean, private val fontScale: Float, private val landscape: Boolean
) {
    private val fixtures = Share1bcFixtures()
    // Portrait runs the real MainActivity. Landscape hosts GalleryViewer in the test
    // ComponentActivity, which the debug manifest lets rotate without recreation:
    // run 48455750971 showed MainActivity's grid never idling after a rotation, and
    // run 48442074869 showed a rotated MainActivity rebuilding without the viewer.
    private val compose: ComposeContentTestRule =
        if (landscape) createComposeRule() else createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    private fun rootIsLandscape(): Boolean =
        compose.onAllNodes(isRoot()).fetchSemanticsNodes().maxByOrNull { it.size.width * it.size.height }
            ?.size?.let { it.width > it.height } == true

    private val suffix get() =
        "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}${if (landscape) "-landscape" else ""}"

    private fun shot(name: String) {
        compose.awaitScreenStill("share-1127-$name-$suffix")
        saveUiEvidence("share-1127-$name-$suffix.png")
    }

    private fun counter(): String? = compose.onAllNodesWithTag("atlas-photo-counter").fetchSemanticsNodes()
        .firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString()

    private fun inMenu(tag: String) = hasTestTag(tag) and hasAnyAncestor(hasTestTag("atlas-viewer-more-menu"))

    private var settledRows = -1

    private fun menuRows() = listOf("atlas-viewer-ai-edit", "atlas-viewer-swap-person", "atlas-viewer-print", "atlas-viewer-hide", "atlas-viewer-unhide",
        "atlas-viewer-set-wallpaper", "atlas-viewer-copy-image").count { tag ->
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun openMore() {
        compose.tap(hasTestTag("atlas-viewer-more")) { compose.exists(hasTestTag("atlas-viewer-more-menu")) }
        // #1127 review: a reopen must show every row at once; eligibility is kept
        // while it is re-checked, so the menu never opens short and then grows.
        val atOpen = menuRows()
        if (settledRows >= 0) assertEquals("rows right after reopening More", settledRows, atOpen)
        compose.waitForNode(hasTestTag("atlas-viewer-copy-image"), 20_000L, useUnmergedTree = true)
        compose.waitForNode(hasTestTag("atlas-viewer-set-wallpaper"), 20_000L, useUnmergedTree = true)
        settledRows = menuRows()
    }

    private fun closedMenu() = !compose.exists(hasTestTag("atlas-viewer-more-menu"))

    @Test fun wallpaperAndCopyFromMore() {
        val photo = fixtures.photos[0]
        if (!landscape) {
            compose.waitForNode(hasTestTag("atlas-nav-photos"))
            val tile = hasTestTag("atlas-timeline-media-${ContentUris.parseId(photo)}")
            compose.waitForNode(tile)
            compose.tap(tile) { compose.exists(hasTestTag("atlas-viewer-top-chrome")) }
            compose.awaitThat("the viewer counter") { counter()?.contains(" of ") == true }
            journey(photo)
            return
        }
        val records = fixtures.photos.mapIndexed { i, uri ->
            MediaRecord(ContentUris.parseId(uri), uri.toString(), "IMG_SHARE_1127_$i.png", "Pictures/ATLAS-SHARE-1127/",
                1L, System.currentTimeMillis() - (i + 1) * 60_000L, isVideo = false)
        }
        try {
            rotateViewerEvidenceLandscape()
            compose.setContent {
                // As MainActivity hosts it: the dark route around the viewer, AI Edit and an
                // eligible Swap person, so the 200% landscape menu really has to scroll.
                AtlasGalleryTheme(dark = dark) {
                    AtlasDarkRoute(pageColor = androidx.compose.ui.graphics.Color.Transparent) {
                        GalleryViewer(items = records, startUri = records[0].uri, access = ViewerAccess.LIBRARY,
                            onAiEdit = {}, swapPerson = ViewerSwapPerson(eligible = { true }, open = {}),
                            onBack = {})
                    }
                }
            }
            compose.awaitThat("landscape viewer", 10_000L) { rootIsLandscape() }
            compose.waitForNode(hasTestTag("atlas-viewer-top-chrome"))
            compose.awaitThat("the viewer counter") { counter()?.contains(" of ") == true }
            journey(photo)
        } finally {
            // Run 48442074869: a landscape failure left the display turned for the next class.
            restoreViewerEvidencePortrait()
        }
    }

    private fun journey(photo: Uri) {
        val before = counter()

        // a: More lists the existing actions first, then B, then C.
        openMore()
        val order = listOf("atlas-viewer-ai-edit", "atlas-viewer-swap-person", "atlas-viewer-print", "atlas-viewer-hide", "atlas-viewer-unhide",
            "atlas-viewer-set-wallpaper", "atlas-viewer-copy-image").mapNotNull { tag ->
            compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
                ?.let { tag to it.positionInRoot.y }
        }
        assertEquals("menu rows in order", order.sortedBy { it.second }.map { it.first }, order.map { it.first })
        assertEquals("B then C are the last two rows", listOf("atlas-viewer-set-wallpaper", "atlas-viewer-copy-image"),
            order.takeLast(2).map { it.first })
        val identity = compose.exists(hasTestTag("atlas-viewer-more-identity"), useUnmergedTree = true)
        assertEquals("pinned identity row only at >= 150% font", fontScale >= 1.5f, identity)
        val scrollable = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
            and hasAnyAncestor(hasTestTag("atlas-viewer-more-rows")), useUnmergedTree = true)
            .fetchSemanticsNodes().any { (it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue()) > 0f }
        shot("menu")
        if (landscape) {
            // Identity + four 56 dp rows exceed the ~288 dp the safe window leaves in landscape.
            assertTrue("the 200% landscape menu scrolls (E3 scroll cue applies)", scrollable)
            compose.onNodeWithTag("atlas-viewer-more-rows", useUnmergedTree = true)
                .performTouchInput { swipeUp() }
            if (identity) assertTrue("identity stays shown while rows scroll",
                compose.exists(hasTestTag("atlas-viewer-more-identity"), useUnmergedTree = true))
            shot("menu-scrolled")
        }

        // b: Copy image puts exactly this photo's URI and type on the clipboard.
        compose.tap(inMenu("atlas-viewer-copy-image"), useUnmergedTree = true)
        compose.awaitThat("the More menu to close after Copy image", 10_000L) { closedMenu() }
        assertFalse("no error after a copy", compose.exists(hasTestTag("atlas-viewer-image-action-dialog")))
        val clip = readPrimaryClip()
        assertNotNull("a clip after Copy image", clip)
        assertEquals(1, clip!!.itemCount)
        assertSamePhoto(photo, clip.getItemAt(0).uri)
        assertEquals(1, clip.description.mimeTypeCount)
        assertEquals("image/png", clip.description.getMimeType(0))
        assertEquals("same photo after Copy image", before, counter())

        // c: Set as wallpaper starts one direct implicit ACTION_ATTACH_DATA; the monitor answers it.
        val seen = mutableListOf<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_ATTACH_DATA && intent.action != Intent.ACTION_CHOOSER) return null
                synchronized(seen) { seen += Intent(intent) }
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(monitor)
        try {
            compose.awaitScreenStill("share-1127-before-wallpaper-$suffix")
            openMore()
            compose.tap(inMenu("atlas-viewer-set-wallpaper"), useUnmergedTree = true)
            compose.awaitThat("one ACTION_ATTACH_DATA start", 10_000L) { synchronized(seen) { seen.size == 1 } }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        val intent = seen.single()
        assertEquals(Intent.ACTION_ATTACH_DATA, intent.action)
        assertSamePhoto(photo, intent.data)
        assertEquals("image/png", intent.type)
        assertEquals("read grant only", Intent.FLAG_GRANT_READ_URI_PERMISSION,
            intent.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK))
        assertNull(intent.component)
        assertNull(intent.`package`)
        assertNull(intent.selector)
        val clipData = requireNotNull(intent.clipData) { "no ClipData on the wallpaper intent" }
        assertEquals(1, clipData.itemCount)
        assertSamePhoto(photo, clipData.getItemAt(0).uri)
        assertEquals("image/png", clipData.description.getMimeType(0))
        compose.awaitThat("the More menu to close after Set as wallpaper", 10_000L) { closedMenu() }
        assertFalse("a started handoff shows no Atlas dialog",
            compose.exists(hasTestTag("atlas-viewer-image-action-dialog")))
        assertEquals("same photo after Set as wallpaper", before, counter())
        shot("after-wallpaper")
    }

    /**
     * The viewer's item URI is the one the gallery built (volume `external_primary`), the
     * fixture's the one insert() returned (`external`): same row, so compare the row id and
     * the single-image shape, not the volume name.
     */
    private fun assertSamePhoto(fixture: Uri, actual: Uri?) {
        requireNotNull(actual) { "no URI where $fixture was expected" }
        assertEquals("authority of $actual", "media", actual.authority)
        assertTrue("$actual is a single MediaStore image", actual.path.orEmpty().contains("/images/media/"))
        assertEquals("row of $actual", ContentUris.parseId(fixture), ContentUris.parseId(actual))
    }

    private fun readPrimaryClip(): android.content.ClipData? {
        var clip: android.content.ClipData? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            clip = InstrumentationRegistry.getInstrumentation().targetContext
                .getSystemService(ClipboardManager::class.java).primaryClip
        }
        return clip
    }
}

/** EXTERNAL and SECURE viewers of a readable library still never show More (no B/C). */
@RunWith(AndroidJUnit4::class)
class Share1bcRestrictedViewerTest {
    private val fixtures = Share1bcFixtures()
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule()).around(fixtures).around(compose)

    @Test fun externalAndSecureShowNoMore() {
        val uri = fixtures.photos[0]
        val record = MediaRecord(ContentUris.parseId(uri), uri.toString(), "IMG_SHARE_1127_0.png", "Pictures/",
            1L, System.currentTimeMillis(), isVideo = false)
        var access by mutableStateOf(ViewerAccess.EXTERNAL)
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                GalleryViewer(items = listOf(record), startUri = record.uri, access = access, onBack = {})
            }
        }
        for (mode in listOf(ViewerAccess.EXTERNAL, ViewerAccess.SECURE)) {
            access = mode
            compose.waitForNode(hasTestTag("atlas-viewer-top-chrome"))
            // EXTERNAL/SECURE are refused before any provider read, so idle is final.
            compose.waitForIdle()
            assertFalse("$mode shows no More", compose.exists(hasTestTag("atlas-viewer-more")))
        }
    }
}

/** Every Atlas-owned B/C error, as the person sees it, per theme and font size. */
abstract class Share1bcDialogJourney(private val dark: Boolean, private val fontScale: Float) {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    @Test fun errorDialogs() {
        var shown by mutableStateOf<ViewerImageActionError?>(null)
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Box(Modifier.fillMaxSizeBlack())
                shown?.let { e -> ViewerImageActionErrorDialog(e) { shown = null } }
            }
        }
        for (error in ViewerImageActionError.entries) {
            shown = error
            compose.waitForNode(hasTestTag("atlas-viewer-image-action-message"))
            compose.waitForNode(hasTestTag("atlas-viewer-image-action-ok"))
            val name = "share-1127-dialog-${error.name.lowercase().replace('_', '-')}-" +
                "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"
            compose.awaitScreenStill(name)
            saveUiEvidence("$name.png")
            compose.tap(hasTestTag("atlas-viewer-image-action-ok")) {
                !compose.exists(hasTestTag("atlas-viewer-image-action-dialog"))
            }
        }
    }
}

private fun Modifier.fillMaxSizeBlack() = fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)

@RunWith(AndroidJUnit4::class)
class Share1bcDialogLight100EvidenceTest : Share1bcDialogJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class Share1bcDialogDark100EvidenceTest : Share1bcDialogJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class Share1bcDialogLight200EvidenceTest : Share1bcDialogJourney(dark = false, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class Share1bcDialogDark200EvidenceTest : Share1bcDialogJourney(dark = true, fontScale = 2f)

/** Two synthetic MediaStore PNGs, newest first. */
internal class Share1bcFixtures : TestRule {
    lateinit var photos: List<Uri>
    private val created = mutableListOf<Uri>()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
            clearGalleryInventoryCacheForTest(context)
            try {
                val now = System.currentTimeMillis()
                photos = List(2) { i -> png(context, i, now - (i + 1) * 60_000L) }
                base.evaluate()
            } finally {
                created.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
            }
        }
    }

    private fun png(context: Context, i: Int, taken: Long): Uri {
        val resolver = context.contentResolver
        val name = "IMG_SHARE_1127_$i.png"
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-SHARE-1127/")
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "Could not create synthetic fixture $name" }
        created += uri
        requireNotNull(resolver.openOutputStream(uri)) { "No output stream for $uri" }.use { out ->
            val w = 900
            val h = 1200
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(bitmap)
                canvas.drawColor(Color.HSVToColor(floatArrayOf(200f + i * 60f, .16f, .94f)))
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                paint.color = Color.rgb(246, 226, 160)
                canvas.drawCircle(w * .7f, h * .22f, w * .1f, paint)
                paint.color = Color.rgb(84, 112, 140)
                canvas.drawPath(android.graphics.Path().apply {
                    moveTo(0f, h * .8f); lineTo(w * .3f, h * .42f); lineTo(w * .5f, h * .62f)
                    lineTo(w * .72f, h * .4f); lineTo(w.toFloat(), h * .78f)
                    lineTo(w.toFloat(), h.toFloat()); lineTo(0f, h.toFloat()); close()
                }, paint)
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            } finally { bitmap.recycle() }
        }
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
        }, null, null)
        return uri
    }
}
