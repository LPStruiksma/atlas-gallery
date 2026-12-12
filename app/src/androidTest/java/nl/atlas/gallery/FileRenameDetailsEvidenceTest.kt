package nl.atlas.gallery

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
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
 * MediaStore images. The fixture is inserted by the instrumentation package,
 * making it non-owned by the app under test so Android's exact-URI consent is
 * exercised. Only these synthetic rows are read or deleted.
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
    private val compose = createAndroidComposeRule<MainActivity>()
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

/** Instrumentation-owned PNG rows; the app under test must request write consent. */
private class FileRenameDetailsFixtures : TestRule {
    private lateinit var ownerContext: Context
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
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                ownerContext = instrumentation.context
                appContext = instrumentation.targetContext
                instrumentation.uiAutomation.grantRuntimePermission(
                    appContext.packageName, Manifest.permission.READ_MEDIA_IMAGES)
                clearGalleryInventoryCacheForTest(appContext)
                try {
                    originalBytes = pixels()
                    uri = insert(originalName)
                    insert(collisionName)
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
                } finally {
                    deleteFixtures()
                    clearGalleryInventoryCacheForTest(appContext)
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

    fun setDisplayName(name: String) {
        val updated = ownerContext.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        }, null, null)
        check(updated == 1) { "Expected to update one synthetic row, got $updated" }
    }

    private fun queryOwner(row: Uri): String? =
        runCatching {
            appContext.contentResolver.query(row,
                arrayOf(MediaStore.MediaColumns.OWNER_PACKAGE_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()

    private fun insert(name: String): Uri {
        val row = requireNotNull(ownerContext.contentResolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "Could not create synthetic file $name" }
        try {
            requireNotNull(ownerContext.contentResolver.openOutputStream(row)).use {
                it.write(originalBytes)
            }
            ownerContext.contentResolver.update(row, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null)
            return row
        } catch (failure: Exception) {
            ownerContext.contentResolver.delete(row, null, null)
            throw failure
        }
    }

    private fun deleteFixtures() {
        runCatching {
            ownerContext.contentResolver.delete(collection,
                "\${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(relativePath))
        }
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
