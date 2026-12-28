package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.awaitCancellation
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuretrash.TrashItem
import nl.atlas.gallery.featuretrash.TrashLoad
import nl.atlas.gallery.featuretrash.TrashOp
import nl.atlas.gallery.featuretrash.TrashPlan
import nl.atlas.gallery.featuretrash.TrashScreen
import nl.atlas.gallery.featuretrash.TrashSeed
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * TRASH-1 (#1188): JVM renders (1080 x 2340, light and dark) of the Trash state
 * matrix the brief names, from the production [TrashScreen] with an injected
 * load: loading, confirmed empty, limited access, error with the real reason,
 * few, many, unknown expiry, selection, explicit bulk scope, preview, cancelled,
 * continuation, partial with "Restore again", and 200 % text. The slab is drawn
 * under the page as the app does (hidden while selecting). Android's consent
 * dialog is not drawable here; the emulator journey drives it.
 *
 * Photos are the licence-clean stock copies of the reviewed frames
 * (docs/design/trash-1-preflight/photos, Unsplash licence); counts and dates are synthetic.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class TrashJvmScreenshotTest {
    private val now = 1_765_000_000L
    private val day = 86_400L
    private val photoDir = File("../docs/design/trash-1-preflight/photos")
    private val names = listOf("p42.jpg", "p63.jpg", "p77.jpg", "p82.jpg", "p95.jpg", "p103.jpg",
        "p106.jpg", "p160.jpg", "p225.jpg", "p292.jpg", "p365.jpg", "p431.jpg", "s-bay.jpg", "s-cliff.jpg")
    private val bitmaps: List<ImageBitmap> by lazy {
        names.map { name ->
            val options = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(File(photoDir, name).path, options).asImageBitmap()
        }
    }

    private fun item(i: Int, daysLeft: Long?, video: Boolean = false, w: Int = 4000, h: Int = 3000) = TrashItem(
        uri = "content://media/external/${if (video) "video" else "images"}/media/${1000 + i}",
        id = 1000L + i, isVideo = video,
        expiresAtSeconds = daysLeft?.let { now + it * day - 60 },
        width = w, height = h, durationMs = if (video) 38_000L else null)

    private val few = listOf(item(0, 29), item(1, 29, w = 3000, h = 4000), item(2, 29, video = true),
        item(3, 3), item(4, 3, w = 3000, h = 4000))
    private val many = (0 until 214).map { i ->
        item(i, listOf(30L, 29L, 21L, 12L, 3L)[i * 5 / 214], video = i % 9 == 4,
            w = if (i % 3 == 1) 3000 else 4000, h = if (i % 3 == 1) 4000 else 3000)
    }

    @Composable
    private fun Tile(item: TrashItem, modifier: Modifier) {
        Image(bitmaps[(item.id % bitmaps.size).toInt()], null, modifier, contentScale = ContentScale.Crop)
    }

    @Composable
    private fun Page(load: TrashLoad?, seed: TrashSeed? = null, fontScale: Float = 1f) {
        val density = LocalDensity.current
        var selecting by remember { mutableStateOf(false) }
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, fontScale),
            LocalAtlasBottomChrome provides 104.dp
        ) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(top = 24.dp)) {
                TrashScreen(
                    onClose = {}, onChanged = {}, onOwnBarChange = { selecting = it },
                    tileRenderer = { item, m -> Tile(item, m) },
                    previewRenderer = { item, m -> Tile(item, m) },
                    onChooseMore = {},
                    nowSeconds = { now },
                    loader = { load ?: awaitCancellation() },
                    seed = seed
                )
                if (!selecting) AtlasGalleryNavigation(AtlasDestination.ALBUMS, onSelect = {},
                    modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        val pair = jvmScreenshot("trash-1188-$name", content)
        assertTrue("$name light", pair.light.length() > 0)
        assertTrue("$name dark", pair.dark.length() > 0)
    }

    @Test fun stateMatrix() {
        val sel = setOf(few[0].uri, few[3].uri)
        shot("03-empty") { Page(TrashLoad.Empty) }
        shot("03-empty-font200") { Page(TrashLoad.Empty, fontScale = 2f) }
        shot("04-limited") { Page(TrashLoad.Items(few.take(3), limited = true)) }
        shot("05-error") {
            Page(TrashLoad.Error("java.lang.IllegalStateException: Couldn't read row 0, col -1 from CursorWindow"))
        }
        shot("06-few") { Page(TrashLoad.Items(few, false)) }
        shot("06-few-font200") { Page(TrashLoad.Items(few, false), fontScale = 2f) }
        shot("07-many") { Page(TrashLoad.Items(many, false)) }
        shot("08-preview") { Page(TrashLoad.Items(few, false), TrashSeed(previewUri = few[0].uri)) }
        shot("09-preview-video") { Page(TrashLoad.Items(few, false), TrashSeed(previewUri = few[2].uri)) }
        shot("10-selected") { Page(TrashLoad.Items(few, false), TrashSeed(selected = sel)) }
        shot("10-selected-font200") { Page(TrashLoad.Items(few, false), TrashSeed(selected = sel), 2f) }
        shot("11-bulk-scope") {
            Page(TrashLoad.Items(many, false), TrashSeed(selected = many.map { it.uri }.toSet()))
        }
        shot("13-cancelled-selected") {
            Page(TrashLoad.Items(few, false), TrashSeed(selected = sel, message = TrashPlan.outcome(
                TrashOp.RESTORE, cancelled = true, done = 0, remaining = 2, skipped = 0)))
        }
        shot("13-cancelled") {
            Page(TrashLoad.Items(few, false), TrashSeed(message = TrashPlan.outcome(TrashOp.DELETE_FOREVER,
                cancelled = true, done = 0, remaining = 5, skipped = 0)))
        }
        shot("15-partial") {
            Page(TrashLoad.Items(few.drop(3), false), TrashSeed(
                message = TrashPlan.outcome(TrashOp.RESTORE, false, 3, 2, 0,
                    reason = "Android returned OK, but 2 trashed after the request"),
                againOp = TrashOp.RESTORE, againUris = few.drop(3).map { it.uri }))
        }
        shot("17-unknown-expiry") {
            Page(TrashLoad.Items(few.take(2) + listOf(item(7, null), item(8, null, video = true)), false))
        }
        // Last: the loading arc animates for as long as the load is pending.
        shot("02-loading") { Page(null) }
    }
}
