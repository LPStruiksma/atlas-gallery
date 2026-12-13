package nl.atlas.gallery.featureeditor.ui

import android.content.ContentUris
import android.Manifest
import android.content.ContentValues
import android.media.MediaScannerConnection
import android.os.Build
import android.os.ParcelFileDescriptor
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import nl.atlas.gallery.featureeditor.save.EditorSaveStore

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
        val bytes = rotatedCard(0xff2040e0.toInt(), 0xffe04020.toInt())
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

    /** JPEG bytes of a 4000 x 3000 two-colour card with EXIF "rotate 90". */
    private fun rotatedCard(left: Int, right: Int): ByteArray {
        val card = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val half = IntArray(2000 * 3000)
        half.fill(left); card.setPixels(half, 0, 2000, 0, 0, 2000, 3000)
        half.fill(right); card.setPixels(half, 0, 2000, 2000, 0, 2000, 3000)
        val jpeg = ByteArrayOutputStream().also { card.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        card.recycle()
        val tmp = File(context.cacheDir, "edit4-${UUID.randomUUID()}.jpg")
        tmp.writeBytes(jpeg)
        ExifInterface(tmp.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        return tmp.readBytes().also { tmp.delete() }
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

    private fun hostOn(uri: Uri, exits: MutableList<EditorExit>, edit: androidx.compose.runtime.MutableState<((EditOperation) -> Unit)?>,
                       mode: androidx.compose.runtime.MutableIntState) {
        compose.setContent {
            MaterialTheme {
                key(mode.intValue) {
                    if (mode.intValue > 0) AtlasEditorHost(
                        uri = uri.toString(), tapNanos = editorOpenStart(),
                        onExit = { exits += it }, onReady = { edit.value = it },
                    )
                }
            }
        }
    }

    /**
     * #1708 review: a user photo is written only on Save. Discard leaves it byte-identical; a
     * photo another app changed after the editor opened is never overwritten with the old render
     * (SourceChanged): the editor reopens the new version, keeps the edit, says why, and only an
     * explicit Try again saves, against the new version.
     */
    @Test fun discardWritesNothingAndSourceChangedReopensInsteadOfOverwriting() {
        val (uri, originalBytes) = insertRotatedPhoto()
        val edit = mutableStateOf<((EditOperation) -> Unit)?>(null)
        val exits = mutableListOf<EditorExit>()
        val mode = mutableIntStateOf(1)
        hostOn(uri, exits, edit, mode)

        compose.awaitThat("the editor to open", 30_000L) { edit.value != null }
        compose.runOnIdle { edit.value!!(EditOperation.Rotate90("r1", 1)) }
        pressBack()
        shown("atlas-editor-discard-dialog")
        compose.tap(hasTestTag("atlas-editor-discard"))
        compose.awaitThat("Discard to close", 10_000L) { exits.isNotEmpty() }
        assertEquals(EditorExit.Cancelled, exits.single())
        assertArrayEquals("Discard wrote nothing", originalBytes, bytes(uri))

        exits.clear()
        compose.runOnIdle { edit.value = null; mode.intValue = 2 }
        compose.awaitThat("the editor to reopen", 30_000L) { edit.value != null }
        compose.runOnIdle { edit.value!!(EditOperation.Rotate90("r1", 1)) }
        // Another writer replaces the photo (same size) while it is open in the editor.
        val replacement = rotatedCard(0xff20a040.toInt(), 0xffe0c020.toInt())
        resolver.openOutputStream(uri, "wt")!!.use { it.write(replacement) }
        compose.tap(hasTestTag("atlas-editor-save"))
        shown("atlas-editor-save-failed")
        assertTrue("no exit on SourceChanged", exits.isEmpty())
        assertArrayEquals("the replacement is not overwritten", replacement, bytes(uri))
        // The edit carried over to the new version: Save stays available.
        compose.onNodeWithTag("atlas-editor-compare").assertExists()
        compose.tap(hasTestTag("atlas-editor-retry-save"))
        compose.awaitThat("Save to finish", 60_000L) { exits.isNotEmpty() }
        assertEquals(EditorExit.SavedInPlace(uri.toString()), exits.single())
        assertFalse("explicit Save wrote the new version", bytes(uri).contentEquals(replacement))
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command))
            .use { String(it.readBytes()) }

    /**
     * #1708 review, consent path: Save on a photo another app created asks Android first and
     * writes nothing; declining the system dialog leaves the file as it was and the editor open
     * with the reason.
     */
    @Test fun saveOnAnotherAppsPhotoAsksAndroidAndWritesNothingWhenDeclined() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (Build.VERSION.SDK_INT >= 33)
            automation.grantRuntimePermission(context.packageName, Manifest.permission.READ_MEDIA_IMAGES)
        else automation.grantRuntimePermission(context.packageName, Manifest.permission.READ_EXTERNAL_STORAGE)
        val folder = "Pictures/Atlas-Edit-Synthetic/"
        val path = "/sdcard/$folder" + "edit4-consent-" + UUID.randomUUID() + ".jpg"
        val payload = rotatedCard(0xff2040e0.toInt(), 0xffe04020.toInt())
        // The shell, not Atlas, creates the file (as in EditorSaverAndroidTest's consent case).
        val staged = File(context.getExternalFilesDir(null), "edit4-stage-" + UUID.randomUUID() + ".jpg")
        staged.writeBytes(payload)
        shell("mkdir -p /sdcard/$folder")
        shell("cp ${staged.absolutePath} $path")
        staged.delete()
        val latch = CountDownLatch(1)
        var scanned: Uri? = null
        MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("image/jpeg")) { _, u -> scanned = u; latch.countDown() }
        assertTrue("media scan", latch.await(20, TimeUnit.SECONDS))
        val uri = requireNotNull(scanned) { "shell-created photo is in MediaStore: ${shell("ls -l $path")}" }
        try {
            val edit = mutableStateOf<((EditOperation) -> Unit)?>(null)
            val exits = mutableListOf<EditorExit>()
            hostOn(uri, exits, edit, mutableIntStateOf(1))
            compose.awaitThat("the editor to open", 30_000L) { edit.value != null }
            compose.runOnIdle { edit.value!!(EditOperation.Rotate90("r1", 1)) }
            compose.tap(hasTestTag("atlas-editor-save"))
            // Android's write-consent dialog is MediaProvider's PermissionActivity (system UI).
            // CI run 49055207189 showed it and a single Back did not close it: decline by tapping
            // its negative button (found in a uiautomator dump), else Back, until Atlas has focus.
            compose.awaitThat("Android's write-consent dialog to take focus", 15_000L) {
                !compose.activity.hasWindowFocus()
            }
            val tried = declineSystemDialog()
            try {
                shown("atlas-editor-save-failed")
            } catch (e: AssertionError) {
                throw AssertionError("after declining (tried: $tried) exits=$exits on-disk=" +
                    shell("sha256sum $path").trim() + " payload=" + EditorSaveStore.sha256(payload), e)
            }
            assertTrue("no exit without consent", exits.isEmpty())
            assertEquals("nothing written without consent",
                EditorSaveStore.sha256(payload), shell("sha256sum $path").trim().substringBefore(' '))
        } finally {
            shell("rm -f $path")
            MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
        }
    }

    /**
     * #2000 review: activity recreation (rotation) keeps the editor and its unsaved edit, not a
     * silent Cancel. StateRestorationTester runs the same save/restore path as a recreation.
     */
    @Test fun recreationKeepsTheEditorAndItsUnsavedEdit() {
        val (uri, originalBytes) = insertRotatedPhoto()
        val restorer = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        val edit = mutableStateOf<((EditOperation) -> Unit)?>(null)
        val exits = mutableListOf<EditorExit>()
        restorer.setContent {
            MaterialTheme {
                AtlasEditorHost(uri = uri.toString(), tapNanos = editorOpenStart(),
                    onExit = { exits += it }, onReady = { edit.value = it })
            }
        }
        compose.awaitThat("the editor to open", 30_000L) { edit.value != null }
        compose.runOnIdle { edit.value!!(EditOperation.Rotate90("r1", 1)) }
        shown("atlas-editor-compare")
        compose.runOnIdle { edit.value = null }
        restorer.emulateSavedInstanceStateRestore()
        compose.awaitThat("the editor to reopen", 30_000L) { edit.value != null }
        shown("atlas-editor-compare") // still dirty: the rotate survived
        pressBack()
        shown("atlas-editor-discard-dialog")
        assertTrue("recreation did not cancel", exits.isEmpty())
        assertArrayEquals("nothing written", originalBytes, bytes(uri))
    }

    /**
     * Declines the system consent dialog through the test's own UiAutomation accessibility view
     * (a `uiautomator dump` from the shell can't run beside it: run 49059210963 got no nodes, and
     * Back alone leaves MediaProvider's PermissionActivity open). Clicks the negative button by
     * text or by android:id/button2; falls back to Back. Up to 30 s; reports what it saw.
     */
    private fun declineSystemDialog(): List<String> {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val negative = Regex("(?i)^(don.t allow|deny|cancel|niet toestaan|weigeren)$")
        val deadline = System.currentTimeMillis() + 30_000L
        val tried = mutableListOf<String>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo?, out: MutableList<android.view.accessibility.AccessibilityNodeInfo>) {
            if (n == null) return
            out += n
            for (i in 0 until n.childCount) walk(n.getChild(i), out)
        }
        while (System.currentTimeMillis() < deadline) {
            var focused = false
            compose.runOnIdle { focused = compose.activity.hasWindowFocus() }
            if (focused) return tried
            val nodes = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
            automation.windows.forEach { walk(it.root, nodes) }
            if (nodes.isEmpty()) walk(automation.rootInActiveWindow, nodes)
            tried += "nodes: " + nodes.map { "${it.viewIdResourceName}='${it.text}'${if (it.isClickable) "*" else ""}" }
                .filter { !it.startsWith("null='null'") }
            // A text match first: the negative label is what the user would press.
            val button = nodes.firstOrNull { it.isClickable && negative.matches(it.text?.toString()?.trim().orEmpty()) }
                ?: nodes.firstOrNull { it.isClickable && it.viewIdResourceName == "android:id/button2" }
            if (button != null) {
                tried += "click '${button.text}' (${button.viewIdResourceName})"
                button.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                // Done: run 49067671228 showed a Back sent after this click lands in Atlas (focus
                // lags the dialog closing) and dismisses the very state the test checks.
                return tried
            } else {
                tried += "back (nodes: ${nodes.mapNotNull { it.text?.toString() }.filter { it.isNotBlank() }})"
                shell("input keyevent 4")
            }
            runCatching {
                compose.awaitThat("Atlas to regain focus", 3_000L) { compose.activity.hasWindowFocus() }
            }
        }
        throw AssertionError("system consent dialog did not close; tried: $tried")
    }
}
