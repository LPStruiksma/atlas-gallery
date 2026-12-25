package nl.atlas.gallery

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitKeyboardShown
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * ALBUM-M1d (#1856): the real Details Name row and rename dialog on synthetic
 * MediaStore images. The fixture is inserted and written by the shell uid
 * (the instrumentation package shares the app's uid, so its rows would be
 * app-owned), making it non-owned by the app under test so Android's
 * exact-URI consent is exercised. Only these synthetic rows are read or deleted.
 */
@RunWith(AndroidJUnit4::class)
class FileRenameDetailsLightEvidenceTest : FileRenameDetailsJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class FileRenameDetailsDark200EvidenceTest : FileRenameDetailsJourney(dark = true, fontScale = 2f)

abstract class FileRenameDetailsJourney(
    private val dark: Boolean,
    private val fontScale: Float
) {
    private val fixtures = FileRenameDetailsFixtures()
    // GalleryViewer is hosted alone: MainActivity already sets its own content, so a
    // test-rule setContent on it throws "has already set content".
    private val compose = createComposeRule()
    private val look = if (dark) "dark200" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark, fontScale))
        .around(fixtures).around(compose)

    @Test fun detailsRenameShowsValidationConsentAndPreservesTheExactFile() {
        renderViewer()
        openDetails()
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-details-rename-file").performScrollTo().assertIsDisplayed()
        saveUiEvidence("album-m1d-name-row-$look.png")

        openRename()
        saveUiEvidence("album-m1d-edit-$look.png")

        // Invalid components are rejected before any provider update.
        typeName(".hidden")
        compose.onNodeWithTag("atlas-file-rename-error")
            .assertTextContains("Names can't start with a dot")
        compose.onNodeWithTag("atlas-file-rename-save").assertIsNotEnabled()
        saveUiEvidence("album-m1d-invalid-$look.png")
        assertEquals(fixtures.originalName, fixtures.snapshot().name)

        if (dark) return

        // A same-folder collision is checked against MediaStore at Save time.
        typeName(fixtures.collisionStem)
        compose.tap(hasTestTag("atlas-file-rename-save"))
        compose.awaitThat("same-folder collision is shown", 60_000L) {
            compose.exists(hasTestTag("atlas-file-rename-error") and
                hasText("A file with that name already exists in this folder"))
        }
        saveUiEvidence("album-m1d-collision-light.png")
        assertEquals(fixtures.originalName, fixtures.snapshot().name)
        assertArrayEquals(fixtures.originalBytes, fixtures.bytes())

        // A provider change after opening Details is reported as an error; no
        // stale write is attempted and the original selection remains visible.
        fixtures.setDisplayName(fixtures.externalName)
        typeName(fixtures.targetStem)
        compose.onNodeWithTag("atlas-file-rename-save").performClick()
        compose.awaitThat("stale provider row is reported") {
            compose.exists(hasTestTag("atlas-file-rename-error") and
                hasText("The selected file changed; reopen Details"))
        }
        saveUiEvidence("album-m1d-error-light.png")
        compose.tap(hasText("Cancel"))
        compose.awaitThat("stale-source dialog closes") {
            !compose.exists(hasTestTag("atlas-file-rename-dialog"))
        }
        fixtures.setDisplayName(fixtures.originalName)
        assertArrayEquals(fixtures.originalBytes, fixtures.bytes())

        // Denying Android's one-URI write request leaves the original unchanged.
        // Cancel closed the dialog above, so reopen it from the Name row first.
        openRename()
        typeName(fixtures.deniedStem)
        compose.onNodeWithTag("atlas-file-rename-save").performClick()
        assertConsentDialogVisible()
        saveUiEvidence("album-m1d-consent-light.png")
        answerConsent(allow = false)
        compose.awaitThat("denied consent closes the rename dialog") {
            !compose.exists(hasTestTag("atlas-file-rename-dialog"))
        }
        assertEquals(fixtures.originalName, fixtures.snapshot().name)
        assertArrayEquals(fixtures.originalBytes, fixtures.bytes())
        compose.onNodeWithTag("atlas-viewer-details").assertExists()

        // A second, explicitly allowed request changes only DISPLAY_NAME.
        openRename()
        typeName(fixtures.targetStem)
        compose.onNodeWithTag("atlas-file-rename-save").performClick()
        assertConsentDialogVisible()
        saveUiEvidence("album-m1d-consent-allowed-light.png")
        answerConsent(allow = true) {
            fixtures.snapshot().name == fixtures.targetName
        }
        compose.awaitThat("Details reflects the provider's actual new name", 60_000L) {
            compose.exists(hasText(fixtures.targetName) and
                hasTestTag("atlas-details-value-Name"))
        }
        val after = fixtures.snapshot()
        assertEquals(fixtures.uri.toString(), after.uri)
        assertEquals(fixtures.targetName, after.name)
        assertEquals(fixtures.relativePath, after.path)
        assertEquals(fixtures.originalBytes.size.toLong(), after.size)
        assertEquals("image/png", after.mime)
        assertArrayEquals(fixtures.originalBytes, fixtures.bytes())
        assertTrue("the host refresh callback must run", fixtures.renameCallbackObserved)
        compose.waitForIdle()
        saveUiEvidence("album-m1d-success-light.png")
    }

    private fun renderViewer() {
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                GalleryViewer(
                    items = listOf(fixtures.record),
                    startUri = fixtures.record.uri,
                    onFileRenamed = { _, _ -> fixtures.renameCallbackObserved = true },
                    onBack = {}
                )
            }
        }
        compose.awaitThat("synthetic photo viewer", 60_000L) {
            compose.exists(hasTestTag("atlas-viewer-details-open"))
        }
    }

    private fun openDetails() {
        compose.tap(hasTestTag("atlas-viewer-details-open"))
        compose.awaitThat("Details sheet is open", 30_000L) {
            compose.exists(hasTestTag("atlas-viewer-details"))
        }
    }

    private fun openRename() {
        compose.tap(hasTestTag("atlas-details-rename-file"))
        compose.awaitThat("file rename dialog is open", 30_000L) {
            compose.exists(hasTestTag("atlas-file-rename-dialog"))
        }
        // #1647: the name before the extension is selected and the keyboard is up.
        assertTrue("the keyboard is up", compose.awaitKeyboardShown() > 0)
        val field = compose.onNodeWithTag("atlas-file-rename-input").fetchSemanticsNode().config
        val name = checkNotNull(field.getOrNull(SemanticsProperties.EditableText)).text
        assertEquals(TextRange(0, name.length), field.getOrNull(SemanticsProperties.TextSelectionRange))
    }

    private fun typeName(name: String) {
        compose.onNodeWithTag("atlas-file-rename-input").performTextClearance()
        compose.typeText(hasTestTag("atlas-file-rename-input"), name, KeyboardAfter.Shown)
        compose.waitForIdle()
    }

    private fun mediaRoots(): List<AccessibilityNodeInfo> {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation.apply {
            serviceInfo = serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
        }
        return automation.windows.mapNotNull { it.root } +
            listOfNotNull(automation.rootInActiveWindow)
    }

    private fun assertConsentDialogVisible() {
        compose.awaitThat("Android MediaStore write consent is visible", 60_000L) {
            mediaRoots().any {
                it.packageName?.toString()?.startsWith("com.android.providers.media") == true
            }
        }
    }

    private fun answerConsent(allow: Boolean, done: () -> Boolean = { true }) {
        val roots = mediaRoots().filter {
            it.packageName?.toString()?.startsWith("com.android.providers.media") == true
        }
        val clicked = roots.firstNotNullOfOrNull { root ->
            findButton(root) { label ->
                if (allow) label.equals("Allow", true) || label.startsWith("Allow ", true)
                else label.equals("Deny", true) || label.equals("Cancel", true) ||
                    label.equals("Don't allow", true)
            }
        }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        assertTrue("MediaStore consent button was not found (allow=$allow)", clicked)
        compose.awaitThat("Android consent result completed", 60_000L) {
            done() && mediaRoots().none {
                it.packageName?.toString()?.startsWith("com.android.providers.media") == true
            }
        }
        compose.awaitWindowSettled()
        Log.i("ATLAS_TEST_RENAME", "answered MediaStore consent allow=$allow")
    }

    private fun findButton(
        root: AccessibilityNodeInfo,
        accept: (String) -> Boolean
    ): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 30) return null
            val label = (node.text ?: node.contentDescription)?.toString()?.trim()
            if (label != null && accept(label)) {
                return generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 0)
    }
}

/**
 * Shell-owned PNG rows; the app under test must request write consent.
 * The instrumentation runs in the app's process and uid, so a row inserted
 * through its own resolver is owned by the app and never triggers consent.
 */
private class FileRenameDetailsFixtures : TestRule {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var appContext: Context
    private val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val token = UUID.randomUUID().toString().replace("-", "").take(12)
    val relativePath = "Pictures/ATLAS-ALBUM-M1D-$token/"
    val originalName = "before-$token.png"
    val externalName = "changed-$token.png"
    val collisionName = "occupied-$token.png"
    val collisionStem = "occupied-$token"
    val deniedStem = "denied-$token"
    val targetStem = "after-$token"
    val targetName = "$targetStem.png"
    private val inserted = mutableListOf<Uri>()
    lateinit var uri: Uri
        private set
    lateinit var record: MediaRecord
        private set
    lateinit var originalBytes: ByteArray
        private set
    var renameCallbackObserved = false

    data class Snapshot(
        val uri: String,
        val name: String,
        val path: String,
        val size: Long,
        val mime: String?
    )

    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                appContext = instrumentation.targetContext
                instrumentation.uiAutomation.grantRuntimePermission(
                    appContext.packageName, Manifest.permission.READ_MEDIA_IMAGES)
                clearGalleryInventoryCacheForTest(appContext)
                var failure: Throwable? = null
                try {
                    originalBytes = pixels()
                    uri = publishAsShell(originalName)
                    publishAsShell(collisionName)
                    // OWNER_PACKAGE_NAME is hidden from other apps (null) on API 33+;
                    // the premise rests on the shell uid doing the insert and write.
                    val owner = queryOwner(uri)
                    check(owner != appContext.packageName) {
                        "Fixture must be non-app-owned for Android consent; owner=$owner"
                    }
                    val row = snapshot()
                    record = MediaRecord(
                        id = ContentUris.parseId(uri),
                        uri = uri.toString(),
                        name = row.name,
                        relativePath = row.path,
                        sizeBytes = row.size,
                        takenAtMillis = System.currentTimeMillis(),
                        isVideo = false,
                        volumeName = MediaStore.VOLUME_EXTERNAL_PRIMARY
                    )
                    base.evaluate()
                } catch (thrown: Throwable) {
                    failure = thrown
                    throw thrown
                } finally {
                    // Never leave rows behind: a leftover before-/occupied- file breaks
                    // every later suite test that asserts an exact fixture library.
                    val cleanup = runCatching { deleteFixtures() }
                    clearGalleryInventoryCacheForTest(appContext)
                    cleanup.exceptionOrNull()?.let { cleanupFailure ->
                        val original = failure
                        if (original != null) original.addSuppressed(cleanupFailure)
                        else throw cleanupFailure
                    }
                }
            }
        }

    fun snapshot(): Snapshot = requireNotNull(appContext.contentResolver.query(
        uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE), null, null, null
    )?.use { cursor ->
        if (!cursor.moveToFirst()) null else Snapshot(
            uri = uri.toString(),
            name = cursor.getString(0),
            path = cursor.getString(1),
            size = cursor.getLong(2),
            mime = cursor.getString(3)
        )
    }) { "Synthetic MediaStore row disappeared: $uri" }

    fun bytes(): ByteArray = requireNotNull(appContext.contentResolver.openInputStream(uri))
        .use { it.readBytes() }

    /** An outside app renames the row: done as its shell owner, not through ATLAS. */
    fun setDisplayName(name: String) {
        val output = shell("content update --uri $uri --bind _display_name:s:$name")
        check(snapshot().name == name) {
            "Expected the shell to rename the synthetic row to $name; " +
                "row=${snapshot()} output:\n$output"
        }
    }

    private fun queryOwner(row: Uri): String? =
        runCatching {
            appContext.contentResolver.query(row,
                arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()

    /** Insert the row and write its bytes as the shell uid, so the owner is not ATLAS. */
    private fun publishAsShell(name: String): Uri {
        val insertOutput = shell("content insert --uri $collection " +
            "--bind _display_name:s:$name --bind mime_type:s:image/png " +
            "--bind relative_path:s:$relativePath --bind is_pending:i:0")
        val id = queryId(name) ?: error(
            "shell insert did not create $name in $relativePath; output:\n$insertOutput")
        val row = ContentUris.withAppendedId(collection, id)
        // Record the row before writing bytes so cleanup still finds it if the write fails.
        inserted += row
        val fds = instrumentation.uiAutomation.executeShellCommandRw("content write --uri $row")
        // executeShellCommandRw returns [stdout (stderr merged), stdin].
        val write = runCatching {
            ParcelFileDescriptor.AutoCloseOutputStream(fds[1]).use { it.write(originalBytes) }
        }
        val output = runCatching {
            ParcelFileDescriptor.AutoCloseInputStream(fds[0]).bufferedReader().use { it.readText() }
        }
        output.onSuccess { Log.i("ATLAS_TEST_RENAME", "content write --uri $row: $it") }
        write.exceptionOrNull()?.let { writeFailure ->
            output.exceptionOrNull()?.let { writeFailure.addSuppressed(it) }
            throw writeFailure
        }
        output.getOrThrow()
        val written = requireNotNull(appContext.contentResolver.openInputStream(row))
            .use { it.readBytes() }
        check(written.contentEquals(originalBytes)) {
            "shell write of $name stored ${written.size} bytes, expected ${originalBytes.size}; " +
                "output:\n${output.getOrNull()}"
        }
        return row
    }

    private fun queryId(name: String): Long? = appContext.contentResolver.query(
        collection, arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
        arrayOf(name, relativePath), null
    )?.use { if (it.moveToFirst()) it.getLong(0) else null }

    private fun remainingRows(): List<String> = appContext.contentResolver.query(
        collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
        "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(relativePath), null
    )?.use { cursor ->
        buildList { while (cursor.moveToNext()) add("${cursor.getLong(0)}:${cursor.getString(1)}") }
    }.orEmpty()

    /** Delete each exact shell-owned row (same uri after rename) and prove none remain. */
    private fun deleteFixtures() {
        val outputs = inserted.map { row -> "content delete --uri $row: " +
            shell("content delete --uri $row") }
        val left = remainingRows()
        check(left.isEmpty()) {
            "Synthetic rename fixtures were not deleted from $relativePath: $left\n" +
                outputs.joinToString("\n")
        }
    }

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
            .also { Log.i("ATLAS_TEST_RENAME", "$command: $it") }
    }

    private fun pixels(): ByteArray {
        val bitmap = Bitmap.createBitmap(96, 72, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(Color.rgb(38, 72, 131))
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
