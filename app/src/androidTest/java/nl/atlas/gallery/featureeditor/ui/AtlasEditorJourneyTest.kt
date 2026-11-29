package nl.atlas.gallery.featureeditor.ui

import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureeditor.save.EditorSaver
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasTestTag
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.GalleryViewer
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureeditor.engine.EditOperation
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
 * EDIT-4 (#634) end to end on a real MediaStore with a generated 12 MP photo: the viewer's pencil
 * opens Atlas Editor upright (EXIF rotate 90), the open time is measured against BUDGETS.md, and
 * Save / Revert go through EDIT-3. Synthetic pixels only.
 */
@RunWith(AndroidJUnit4::class)
class AtlasEditorJourneyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val created = ArrayList<Uri>()

    @After fun cleanup() {
        for (uri in created.reversed()) runCatching { resolver.delete(uri, null, null) }
        File(context.noBackupFilesDir, "editor-save").deleteRecursively()
    }

    /** A 4000 x 3000 test card stored landscape with EXIF "rotate 90": upright it is portrait. */
    private fun insertRotatedPhoto(): Pair<Uri, ByteArray> {
        val card = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val half = IntArray(2000 * 3000)
        half.fill(0xff2040e0.toInt()); card.setPixels(half, 0, 2000, 0, 0, 2000, 3000)
        half.fill(0xffe04020.toInt()); card.setPixels(half, 0, 2000, 2000, 0, 2000, 3000)
        val jpeg = ByteArrayOutputStream().also { card.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        card.recycle()
        val tmp = File(context.cacheDir, "edit4-${UUID.randomUUID()}.jpg")
        tmp.writeBytes(jpeg)
        ExifInterface(tmp.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val bytes = tmp.readBytes().also { tmp.delete() }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "edit4-" + UUID.randomUUID() + ".jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Atlas-Edit-Synthetic/")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        created += uri
        resolver.openOutputStream(uri, "w")!!.use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        return uri to bytes
    }

    private fun record(uri: Uri) = MediaRecord(
        ContentUris.parseId(uri), uri.toString(), "Synthetic test card", "Pictures/Atlas-Edit-Synthetic/",
        1L, System.currentTimeMillis(), false,
    )

    private fun pressBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun bytes(uri: Uri) = resolver.openInputStream(uri)!!.use { it.readBytes() }

    private fun shown(tag: String) = compose.awaitThat("$tag to show", 30_000L) { compose.exists(hasTestTag(tag)) }

    private fun gone(tag: String) = compose.awaitThat("$tag to close", 30_000L) { !compose.exists(hasTestTag(tag)) }

    private fun nearestRank(sorted: List<Long>, p: Double) = sorted[((p * sorted.size).toInt().coerceAtMost(sorted.size) - 1).coerceAtLeast(0)]

    @Test fun pencilOpensUprightPhotoAndSaveThenRevertRoundTrip() {
        val (uri, originalBytes) = insertRotatedPhoto()
        val edit = mutableStateOf<((EditOperation) -> Unit)?>(null)
        val exits = mutableListOf<EditorExit>()
        // 0: the viewer; 1: the editor host for Save; 2: the host reopened for Revert.
        val mode = mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(mode.intValue) {
                    when (mode.intValue) {
                        0 -> GalleryViewer(listOf(record(uri)), uri.toString(), onEdit = { false }) {}
                        else -> AtlasEditorHost(
                            uri = uri.toString(), tapNanos = editorOpenStart(), dark = mode.intValue == 1,
                            onExit = { exits += it }, onReady = { edit.value = it },
                        )
                    }
                }
            }
        }
        EditorOpenTiming.drain()

        // 10 openings in one process: the first is the process's first editor open, the rest warm.
        repeat(10) {
            compose.tap(hasTestTag("atlas-edit-photo"))
            shown("atlas-editor-preview")
            compose.tap(hasTestTag("atlas-editor-cancel"))
            gone("atlas-editor")
        }
        val samples = EditorOpenTiming.drain()
        assertEquals("one open-time sample per opening", 10, samples.size)
        val warm = samples.drop(1).sorted()
        Log.i("ATLAS_EDIT4_OPEN", "device_kind=EMULATOR operation=open_first sample_count=1 elapsed_ms=${samples[0]}")
        Log.i("ATLAS_EDIT4_OPEN", "device_kind=EMULATOR operation=open_warm sample_count=${warm.size} " +
            "median_ms=${warm[warm.size / 2]} p95_ms=${nearestRank(warm, 0.95)} worst_ms=${warm.last()} " +
            "budget_ms=300 samples=$samples")

        // Upright: the EXIF-rotated landscape card opens as a portrait picture.
        val opened = runBlocking { EditorPhotoLoader(context, EditorSaver(context)).open(uri, 2340) }
        val photo = (opened as OpenResult.Opened).photo
        assertEquals(3000, photo.sourceWidth); assertEquals(4000, photo.sourceHeight)
        assertTrue("proxy ${photo.proxy.width}x${photo.proxy.height} is upright", photo.proxy.height > photo.proxy.width)
        compose.tap(hasTestTag("atlas-edit-photo"))
        shown("atlas-editor-preview")
        compose.onNodeWithTag("atlas-editor-save").assertExists()
        compose.onNodeWithTag("atlas-editor-revert").assertDoesNotExist()
        pressBack() // clean: Back closes at once
        gone("atlas-editor")

        // Save in place through the host (a rotate stands in for the M2 Transform tool).
        compose.runOnIdle { mode.intValue = 1 }
        compose.awaitThat("the editor to open", 30_000L) { edit.value != null }
        compose.runOnIdle { edit.value!!(EditOperation.Rotate90("r1", 1)) }
        compose.onNodeWithTag("atlas-editor-compare").assertExists()
        // Dirty Back asks; Keep editing keeps the edit.
        pressBack()
        shown("atlas-editor-discard-dialog")
        compose.tap(hasTestTag("atlas-editor-keep-editing"))
        compose.tap(hasTestTag("atlas-editor-save"))
        compose.awaitThat("Save to finish", 60_000L) { exits.isNotEmpty() }
        assertEquals(EditorExit.SavedInPlace(uri.toString()), exits.single())
        val saved = bytes(uri)
        assertFalse("Save changed the file", saved.contentEquals(originalBytes))
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(saved, 0, saved.size, bounds)
        // Upright portrait 3000 x 4000, turned once more clockwise: 4000 x 3000, orientation normal.
        assertEquals(4000, bounds.outWidth); assertEquals(3000, bounds.outHeight)

        // Reopen: Revert is offered, and confirming restores the original bytes exactly.
        exits.clear()
        compose.runOnIdle { edit.value = null; mode.intValue = 2 }
        shown("atlas-editor-revert")
        compose.tap(hasTestTag("atlas-editor-revert"))
        shown("atlas-editor-revert-dialog")
        compose.tap(hasTestTag("atlas-editor-confirm-revert"))
        compose.awaitThat("Revert to restore the original bytes", 60_000L) { bytes(uri).contentEquals(originalBytes) }
        assertArrayEquals(originalBytes, bytes(uri))
        shown("atlas-editor-preview")
        gone("atlas-editor-revert")
        assertTrue(exits.isEmpty())
    }
}
