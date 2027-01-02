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
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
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
 * #1854 Delete folder in the real Activity at the S24+ size, on invented PNGs.
 * Folder page More → Delete folder, Android's Trash dialog denied (nothing
 * moves), accepted (exactly the folder's items are trashed and the page
 * closes), Undo (restored), accepted again and Open Trash. A folder with one
 * item hidden in Atlas offers no Delete folder.
 */
@RunWith(AndroidJUnit4::class)
class FolderTrashJourneyTest : FolderTrashJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class FolderTrashDark200JourneyTest : FolderTrashJourney(dark = true, fontScale = 2f)

abstract class FolderTrashJourney(private val dark: Boolean, private val fontScale: Float) {
    private val fixtures = TrashFolderFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val look = if (dark) "dark200" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    @Test fun deleteFolderToTrashAndUndo() {
        val all = fixtures.active(FIXTURE_PATH)
        assertEquals(3, all.size)
        openFolder(FIXTURE_ALBUM)
        openDeleteMenu()
        saveUiEvidence("folder-trash-1854-$look-menu.png")

        if (!dark) {
            compose.tap(hasTestTag("atlas-folder-delete"))
            answerConsent(allow = false, shot = "folder-trash-1854-consent.png") { resultSays("Deletion cancelled") }
            compose.waitForIdle()
            saveUiEvidence("folder-trash-1854-cancelled.png")
            assertEquals(all, fixtures.active(FIXTURE_PATH))
            openDeleteMenu()
        }

        compose.tap(hasTestTag("atlas-folder-delete"))
        answerConsent(allow = true) { resultSays("from $FIXTURE_ALBUM to Trash") }
        assertTrue(fixtures.active(FIXTURE_PATH).isEmpty())
        // Nothing outside the folder moved.
        assertEquals(2, fixtures.active(HIDDEN_PATH).size)
        compose.awaitThat("folder page closed", 60_000L) {
            !compose.exists(hasTestTag("atlas-header-title") and hasText(FIXTURE_ALBUM))
        }
        compose.waitForIdle()
        saveUiEvidence("folder-trash-1854-$look-result.png")

        if (!dark) {
            compose.tap(hasTestTag("atlas-trash-undo"))
            answerConsent(allow = true) { fixtures.active(FIXTURE_PATH) == all }
            compose.awaitThat("restored result", 60_000L) { resultSays("Restored 3 items") }

            openFolder(FIXTURE_ALBUM)
            openDeleteMenu()
            compose.tap(hasTestTag("atlas-folder-delete"))
            answerConsent(allow = true) { resultSays("from $FIXTURE_ALBUM to Trash") }
            compose.tap(hasTestTag("atlas-folder-trash-open")) { compose.exists(hasTestTag("atlas-trash")) }
            compose.awaitThat("Trash grid", 60_000L) { compose.exists(hasTestTag("atlas-trash-grid")) }
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

            // One item hidden in Atlas: the folder can be renamed or deleted by neither.
            openFolder(HIDDEN_ALBUM)
            openMore()
            compose.waitForIdle()
            assertFalse(compose.exists(hasTestTag("atlas-folder-delete")))
            saveUiEvidence("folder-trash-1854-hidden-absent.png")
        }
    }

    private fun resultSays(part: String) =
        compose.exists(hasTestTag("atlas-selection-result-text") and hasText(part, substring = true))

    private fun openMore() {
        compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-folder-select")) }
    }

    private fun openDeleteMenu() {
        openMore()
        compose.awaitThat("Delete folder in More", 60_000L) { compose.exists(hasTestTag("atlas-folder-delete")) }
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
    private fun answerConsent(allow: Boolean, shot: String? = null, done: () -> Boolean) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation.apply {
            serviceInfo = serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
        }
        var clicks = 0
        var pending = shot
        try {
            compose.awaitThat("Android Trash consent answered (allow=$allow)", timeoutMs = 60_000L) {
                if (done()) return@awaitThat true
                val roots = automation.windows.mapNotNull { it.root } +
                    listOfNotNull(automation.rootInActiveWindow)
                roots.firstOrNull { it.findAccessibilityNodeInfosByText("isn't responding").isNotEmpty() }
                    ?.let { anr -> button(anr) { it.equals("Wait", true) }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                val consent = roots.filter {
                    it.packageName?.toString()?.startsWith("com.android.providers.media") == true
                }
                if (consent.isNotEmpty()) pending?.let { saveUiEvidence(it); pending = null }
                consent.firstNotNullOfOrNull { root ->
                    button(root) { label ->
                        if (allow) label.equals("Allow", true) || label.startsWith("Allow ", true)
                        else label.equals("Deny", true) || label.equals("Cancel", true) ||
                            label.equals("Don't allow", true)
                    }
                }?.let { if (it.performAction(AccessibilityNodeInfo.ACTION_CLICK)) clicks++ }
                false
            }
        } finally {
            Log.i(TAG, "consent allow=$allow clicks=$clicks")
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

    private companion object {
        const val TAG = "ATLAS_TEST_FOLDER_TRASH"
        const val FIXTURE_ALBUM = "ATLAS-Delete-Trips"
        const val HIDDEN_ALBUM = "ATLAS-Delete-Hidden"
        const val FIXTURE_PATH = "Pictures/$FIXTURE_ALBUM/"
        const val HIDDEN_PATH = "Pictures/$HIDDEN_ALBUM/"
    }

    /**
     * Three invented squares in [FIXTURE_PATH] and two in [HIDDEN_PATH], one of
     * them hidden in Atlas. Every row this test made is deleted afterwards.
     */
    private class TrashFolderFixtures : TestRule {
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
                var hidden: String? = null
                try {
                    insert(FIXTURE_PATH, 3, "trip")
                    insert(HIDDEN_PATH, 2, "hidden")
                    val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
                    hidden = "$volume/${ContentUris.parseId(made.last())}"
                    check(HiddenMediaStore(context).use { it.hide(listOf(hidden!!)) }) { "could not hide fixture" }
                    base.evaluate()
                } finally {
                    hidden?.let { key -> HiddenMediaStore(context).use { it.unhide(listOf(key)) } }
                    made.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
                }
            }
        }

        /** Ids in [path] that are not in Trash. */
        fun active(path: String): Set<Long> = buildSet {
            context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(path), null)?.use {
                while (it.moveToNext()) add(it.getLong(0))
            }
        }

        private fun insert(path: String, count: Int, tag: String) {
            repeat(count) { i ->
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "atlas-1854-${System.nanoTime()}-$tag$i.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, path)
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
                }, null, null)
            }
        }
    }
}
