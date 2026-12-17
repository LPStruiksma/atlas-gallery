package nl.atlas.gallery

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.MessageDigest
import java.util.UUID
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #1853 ALBUM-M1a Rename folder in the real Activity at the S24+ size, on
 * invented PNGs this test draws, inserts and deletes. Light 100%: folder page
 * More → Rename folder, an invalid name, a name already taken, Android's
 * consent denied (nothing moves), then accepted (every item moves, bytes and
 * DATE_TAKEN unchanged, the page follows the new name), and a Screenshots
 * folder whose More has no Rename folder. Dark 200%: the menu, the sheet and
 * the success result. Screenshots go to the emulator-only UI-evidence folder.
 */
@RunWith(AndroidJUnit4::class)
class FolderRenameJourneyTest : FolderRenameJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class FolderRenameDark200JourneyTest : FolderRenameJourney(dark = true, fontScale = 2f)

abstract class FolderRenameJourney(private val dark: Boolean, private val fontScale: Float) {
    private val fixtures = RenameFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val look = if (dark) "dark200" else "light"

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(S24DisplayRule())
            .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    @Test fun renameFolderAfterAndroidConsentVerifiedPerItem() {
        // #2062: removing the media rows can leave an empty directory on disk.
        // The next theme or replay must not try to rename into that directory.
        val newAlbum = "Holidays-${UUID.randomUUID().toString().take(8)}"
        val newPath = "Pictures/$newAlbum/"
        val before = fixtures.snapshot(FIXTURE_PATH)
        assertEquals(3, before.size)
        openFolder(FIXTURE_ALBUM)

        // 1. Folder page More lists Rename folder.
        openMore()
        compose.awaitThat("Rename folder in More", 60_000L) { compose.exists(hasTestTag("atlas-folder-rename")) }
        compose.waitForIdle()
        saveUiEvidence("folder-rename-1853-$look-menu.png")
        compose.tap(hasTestTag("atlas-folder-rename")) { compose.exists(hasTestTag("atlas-album-name-field")) }
        compose.awaitThat("sheet shows the current name") {
            compose.exists(hasTestTag("atlas-album-name-field") and hasText(FIXTURE_ALBUM))
        }

        if (!dark) {
            // 2. An invalid name says what is wrong and dims Save.
            typeName(".hidden")
            compose.awaitThat("invalid-name line") {
                compose.exists(hasTestTag("atlas-album-name-problem") and hasText("Names can't start with a dot"))
            }
            saveUiEvidence("folder-rename-1853-invalid.png")

            // 3. A name another folder already has: refused at Save, nothing asked of Android.
            typeName(TAKEN_ALBUM)
            compose.tap(hasTestTag("atlas-album-name-confirm")) {
                compose.exists(hasTestTag("atlas-album-name-problem") and
                    hasText("A folder with this name already exists"))
            }
            saveUiEvidence("folder-rename-1853-collision.png")
            assertEquals(before, fixtures.snapshot(FIXTURE_PATH))

            // 4. Android's consent denied: nothing moves.
            typeName(newAlbum)
            compose.tap(hasTestTag("atlas-album-name-confirm"))
            answerWriteConsent(allow = false) {
                compose.exists(hasTestTag("atlas-selection-result-text") and hasText("Rename canceled", substring = true))
            }
            compose.waitForIdle()
            saveUiEvidence("folder-rename-1853-denied.png")
            assertEquals(before, fixtures.snapshot(FIXTURE_PATH))
            assertTrue(fixtures.snapshot(newPath).isEmpty())

            openMore()
            compose.tap(hasTestTag("atlas-folder-rename")) { compose.exists(hasTestTag("atlas-album-name-field")) }
        }

        // 5. Accepted: every item moves and is verified; the page follows the new name.
        typeName(newAlbum)
        if (dark) saveUiEvidence("folder-rename-1853-$look-sheet.png")
        compose.tap(hasTestTag("atlas-album-name-confirm"))
        answerWriteConsent(allow = true) { fixtures.snapshot(newPath).size == 3 }
        compose.awaitThat("success result", 60_000L) {
            compose.exists(hasTestTag("atlas-selection-result-text") and hasText("Renamed to $newAlbum"))
        }
        compose.awaitThat("page follows the new name", 60_000L) {
            compose.exists(hasTestTag("atlas-header-title") and hasText(newAlbum))
        }
        compose.waitForIdle()
        saveUiEvidence("folder-rename-1853-$look-success.png")
        val after = fixtures.snapshot(newPath)
        assertTrue(fixtures.snapshot(FIXTURE_PATH).isEmpty())
        // Same rows, names, bytes and capture dates; only the folder changed.
        assertEquals(before.mapValues { it.value.copy(path = newPath) }, after)

        if (!dark) {
            // 6. A system folder (Screenshots) offers no Rename folder.
            compose.hideKeyboard()
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            openFolder("Screenshots")
            openMore()
            compose.awaitThat("folder More is open") { compose.exists(hasTestTag("atlas-library-status")) }
            compose.waitForIdle()
            assertFalse(compose.exists(hasTestTag("atlas-folder-rename")))
            saveUiEvidence("folder-rename-1853-system-absent.png")
        }
    }

    private fun openMore() {
        compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-library-status")) }
    }

    private fun typeName(name: String) {
        compose.onNodeWithTag("atlas-album-name-field").performTextClearance()
        compose.typeText(hasTestTag("atlas-album-name-field"), name, KeyboardAfter.Shown)
        compose.waitForIdle()
    }

    private fun openFolder(title: String) {
        compose.openAlbumsSection()
        val card = hasTestTag("atlas-album-card") and hasText(title, substring = true)
        compose.awaitThat("album card $title", 60_000L) {
            runCatching { compose.onNodeWithTag("atlas-album-grid").performScrollToNode(card) }.isSuccess
        }
        // Scrolled into the grid, a card can still sit under the floating slab
        // (run 48694512542: the pointer hit atlas-nav-albums at 200% text).
        // Opening the folder is not what this test is about, so use the card's
        // own click action, then wait for the folder page.
        compose.onNode(card).performSemanticsAction(SemanticsActions.OnClick)
        compose.awaitThat("folder page $title", 60_000L) {
            compose.exists(hasTestTag("atlas-header-title") and hasText(title))
        }
    }

    /** Taps MediaProvider's own Allow or Deny, never another app's button, until [done]. */
    private fun answerWriteConsent(allow: Boolean, done: () -> Boolean) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation.apply {
            serviceInfo = serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
        }
        var clicks = 0
        var consentSaved = allow
        try {
            compose.awaitThat("Android write consent answered (allow=$allow)", timeoutMs = 60_000L) {
                if (done()) return@awaitThat true
                val roots = automation.windows.mapNotNull { it.root } +
                    listOfNotNull(automation.rootInActiveWindow)
                roots.firstOrNull { it.findAccessibilityNodeInfosByText("isn't responding").isNotEmpty() }
                    ?.let { anr -> button(anr) { it.equals("Wait", true) }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                if (!consentSaved && roots.any {
                        it.packageName?.toString()?.startsWith("com.android.providers.media") == true
                    }) {
                    saveUiEvidence("folder-rename-1853-consent.png")
                    consentSaved = true
                }
                roots.filter {
                    it.packageName?.toString()?.startsWith("com.android.providers.media") == true
                }.firstNotNullOfOrNull { root ->
                    button(root) { label ->
                        if (allow) label.equals("Allow", true) || label.startsWith("Allow ", true)
                        else label.equals("Deny", true) || label.equals("Cancel", true) ||
                            label.equals("Don't allow", true)
                    }
                }?.let { if (it.performAction(AccessibilityNodeInfo.ACTION_CLICK)) clicks++ }
                false
            }
        } finally {
            Log.i(TAG, "consent allow=$allow clicks=$clicks log=${renameLog()}")
        }
    }

    private fun button(root: AccessibilityNodeInfo, accept: (String) -> Boolean): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 30) return null
            val label = (node.text ?: node.contentDescription)?.toString()?.trim()
            if (label != null && accept(label)) {
                return generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)?.let { return it }
            return null
        }
        return walk(root, 0)
    }

    /** The app's own rename lines (counts, outcomes and raw provider reasons on synthetic rows). */
    private fun renameLog(): String {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("logcat -d -t 2000 -s ATLAS_FOLDER_RENAME:V MediaProvider:W")
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().decodeToString() }
            .lines().filter { it.isNotBlank() && !it.startsWith("-----") }.takeLast(40)
            .joinToString(" | ")
    }

    private companion object {
        const val TAG = "ATLAS_TEST_RENAME"
        const val FIXTURE_ALBUM = "ATLAS-Rename-Trips"
        const val TAKEN_ALBUM = "ATLAS-Rename-Taken"
        const val FIXTURE_PATH = "Pictures/$FIXTURE_ALBUM/"
        const val TAKEN_PATH = "Pictures/$TAKEN_ALBUM/"
        const val SYSTEM_PATH = "Pictures/Screenshots/"
    }

    /** One fixture row as MediaStore and its bytes say now. */
    data class Row(val path: String, val name: String, val taken: Long, val sha256: String)

    /**
     * Three invented squares in [FIXTURE_PATH] dated three days ahead, one in
     * [TAKEN_PATH] and one in [SYSTEM_PATH]. Afterwards every row this test
     * made is deleted, wherever it ended up.
     */
    private class RenameFixtures : TestRule {
        private lateinit var context: Context
        private val made = mutableListOf<Uri>()

        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                context = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                }
                clearGalleryInventoryCacheForTest(context)
                deleteTestRows()
                try {
                    insert(FIXTURE_PATH, 3, "trip")
                    insert(TAKEN_PATH, 1, "taken")
                    insert(SYSTEM_PATH, 1, "atlas_rename_shot")
                    base.evaluate()
                } finally {
                    made.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
                    deleteTestRows()
                }
            }
        }

        private fun deleteTestRows() {
            // Moved rows are already removed by their exact URIs in finally.
            listOf(FIXTURE_PATH, TAKEN_PATH).forEach { path ->
                runCatching {
                    context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(path))
                }
            }
            runCatching {
                context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                    arrayOf(SYSTEM_PATH, "IMG_%_atlas_rename_shot%"))
            }
            // Deleting rows leaves their now-empty directories on disk, and Rename folder
            // treats an on-disk directory as a taken name. Remove the empty test folders so
            // the light and dark journeys can run one after the other in the same shard
            // (#2062: the dark run's Holidays folder made the light run's rename refuse).
            listOf(FIXTURE_PATH, TAKEN_PATH, NEW_PATH).forEach { path ->
                val dir = "/sdcard/${path.trimEnd('/')}"
                val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
                    .executeShellCommand("rmdir $dir")
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
            }
        }

        /** Rows in [path] keyed by MediaStore id, with each file's SHA-256. */
        fun snapshot(path: String): Map<Long, Row> = buildMap {
            context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.DATE_TAKEN),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
                arrayOf(path), null)?.use {
                while (it.moveToNext()) {
                    val id = it.getLong(0)
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    val digest = MessageDigest.getInstance("SHA-256")
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        digest.update(input.readBytes())
                    }
                    put(id, Row(path, it.getString(1), it.getLong(2),
                        digest.digest().joinToString("") { b -> "%02x".format(b) }))
                }
            }
        }

        private fun insert(path: String, count: Int, tag: String) {
            val noon = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            repeat(count) { i ->
                val taken = noon - i * 60_000L
                val name = "IMG_20990101_12000${i}_$tag$i.png"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, path)
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = requireNotNull(context.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "Could not create fixture $tag$i" }
                made += uri
                val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.rgb(40 + 50 * i, 120, 200 - 40 * i))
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
            }
        }
    }
}
