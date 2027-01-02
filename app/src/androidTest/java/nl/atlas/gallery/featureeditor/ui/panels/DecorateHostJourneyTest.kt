package nl.atlas.gallery.featureeditor.ui.panels

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featureeditor.ui.AtlasEditorHost
import nl.atlas.gallery.featureeditor.ui.EditorExit
import nl.atlas.gallery.featureeditor.ui.editorOpenStart
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * #2089 review, finding 1: a sticker added through the production host (Atlas sticker set,
 * content-addressed store, PlanRenderer) is in the saved photo, and the reopened editor shows the
 * layer with its pixels. Synthetic grey photo in MediaStore; no real-person data.
 */
@RunWith(AndroidJUnit4::class)
class DecorateHostJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val created = ArrayList<Uri>()
    private val grey = 0xff808080.toInt()

    @After fun cleanup() {
        for (uri in created.reversed()) runCatching { resolver.delete(uri, null, null) }
        File(context.noBackupFilesDir, "editor-save").deleteRecursively()
    }

    private fun insertGreyPhoto(): Uri {
        val card = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(grey) }
        val jpeg = ByteArrayOutputStream().also { card.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        card.recycle()
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "edit16-" + UUID.randomUUID() + ".jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Atlas-Edit-Synthetic/")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        created += uri
        resolver.openOutputStream(uri, "w")!!.use { it.write(jpeg) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return uri
    }

    private fun bytes(uri: Uri) = resolver.openInputStream(uri)!!.use { it.readBytes() }
    private fun shown(tag: String) = compose.awaitThat("$tag to show", 30_000L) { compose.exists(hasTestTag(tag)) }

    /** The Heart sticker's red (0xE03A5C) rather than the grey photo, allowing JPEG drift. */
    private fun isHeartRed(c: Int) = Color.red(c) > 170 && Color.green(c) < 110 && Color.blue(c) in 50..140

    @Test fun stickerAddedThroughTheHostIsSavedAndReopensWithItsPixels() {
        val uri = insertGreyPhoto()
        val original = bytes(uri)
        val exits = mutableListOf<EditorExit>()
        val mode = mutableIntStateOf(1)
        compose.setContent {
            MaterialTheme {
                key(mode.intValue) {
                    AtlasEditorHost(uri = uri.toString(), tapNanos = editorOpenStart(), onExit = { exits += it })
                }
            }
        }
        shown("atlas-editor-preview")
        compose.tap(hasTestTag("atlas-editor-tool-decorate"))
        shown("decorate-panel")
        compose.tap(hasTestTag("decorate-tool-sticker"))
        shown("decorate-sticker-import")
        // The Atlas set is drawn and stored on first use: Heart is its first entry.
        shown("decorate-sticker-0")
        compose.tap(hasTestTag("decorate-sticker-0"))
        shown("decorate-handle-move")
        // The host's live preview (PlanRenderer + the sticker store) draws the new layer.
        compose.awaitThat("the live preview to show the sticker", 30_000L) {
            val stage = compose.onNodeWithTag("decorate-stage", useUnmergedTree = true).captureWhole().asAndroidBitmap()
            isHeartRed(stage.getPixel(stage.width / 2, stage.height / 2))
        }
        saveUiEvidence("decorate-917-host-sticker-light.png") { compose.waitForIdle() }

        compose.tap(hasTestTag("atlas-editor-save"))
        compose.awaitThat("Save to finish", 60_000L) { exits.isNotEmpty() }
        assertEquals(EditorExit.SavedInPlace(uri.toString()), exits.single())
        val saved = bytes(uri)
        assertFalse("Save changed the file", saved.contentEquals(original))
        val photo = BitmapFactory.decodeByteArray(saved, 0, saved.size)
        assertEquals(1600, photo.width)
        val centre = photo.getPixel(800, 600)
        val corner = photo.getPixel(40, 40)
        Log.i("ATLAS_EDIT16_STICKER", "saved centre=#${Integer.toHexString(centre)} corner=#${Integer.toHexString(corner)}")
        assertTrue("sticker pixels in the saved photo: centre #${Integer.toHexString(centre)}", isHeartRed(centre))
        assertFalse("the photo around it stays grey: corner #${Integer.toHexString(corner)}", isHeartRed(corner))

        // Reopen: the saved recipe's sticker layer is listed and drawn from the store again.
        exits.clear()
        compose.runOnIdle { mode.intValue = 2 }
        shown("atlas-editor-preview")
        compose.tap(hasTestTag("atlas-editor-tool-decorate"))
        shown("decorate-panel")
        compose.awaitThat("the reopened sticker layer to be listed", 30_000L) {
            compose.exists(hasTestTag("decorate-layers-toggle") and hasText("Layers (1)", substring = true))
        }
        compose.awaitThat("the reopened stage to show the sticker", 30_000L) {
            val stage = compose.onNodeWithTag("decorate-stage", useUnmergedTree = true).captureWhole().asAndroidBitmap()
            isHeartRed(stage.getPixel(stage.width / 2, stage.height / 2))
        }
        saveUiEvidence("decorate-917-host-reopened-light.png") { compose.waitForIdle() }
        assertTrue(exits.isEmpty())
    }
}
