package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featureorganization.EmptyFolderRegistry
import nl.atlas.gallery.featureorganization.PreferencesEmptyFolderStore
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #1855 ALBUM-M1c New folder in the real Activity at the S24+ size, on
 * invented PNGs this test draws, inserts and deletes. Light 100%: Folders More
 * → New folder, an invalid and a taken name, the empty folder card, which
 * survives recreation; a second empty folder renamed and deleted from its own
 * page More (Atlas's list only, no file is touched); then Pictures selection →
 * Copy to folder lists the empty folder first, the copy lands in it, and
 * Folders shows that folder once, now real. Dark 200%: the menu, the sheet and
 * the empty folder card. Screenshots go to the emulator-only UI-evidence folder.
 */
@RunWith(AndroidJUnit4::class)
class EmptyFolderJourneyTest : EmptyFolderJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class EmptyFolderDark200JourneyTest : EmptyFolderJourney(dark = true, fontScale = 2f)

abstract class EmptyFolderJourney(private val dark: Boolean, private val fontScale: Float) {
    private val fixtures = EmptyFolderFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val look = if (dark) "dark200" else "light"

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(S24DisplayRule())
            .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    @Test fun newEmptyFolderIsKeptThenBecomesRealOnFirstCopy() {
        // 1. Folders More lists New folder next to New album.
        compose.openAlbumsSection()
        openAlbumsMore()
        compose.awaitThat("New folder in More") { compose.exists(hasTestTag("atlas-albums-menu-new-folder")) }
        compose.waitForIdle()
        saveUiEvidence("empty-folder-1855-$look-menu.png")
        compose.tap(hasTestTag("atlas-albums-menu-new-folder")) { compose.exists(hasTestTag("atlas-album-name-field")) }

        if (!dark) {
            // 2. Invalid and taken names say why and change nothing.
            typeName(".hidden")
            compose.awaitThat("invalid-name line") {
                compose.exists(hasTestTag("atlas-album-name-problem") and hasText("Names can't start with a dot"))
            }
            typeName(SOURCE_FOLDER)
            compose.awaitThat("taken-name line") {
                compose.exists(hasTestTag("atlas-album-name-problem") and
                    hasText("A folder with this name already exists"))
            }
            saveUiEvidence("empty-folder-1855-duplicate.png")
            assertTrue(registry().entries().isEmpty())
        }

        // 3. Create: the empty folder card shows at once, first among folders.
        typeName(EMPTY_FOLDER)
        compose.waitForIdle()
        saveUiEvidence("empty-folder-1855-$look-sheet.png")
        compose.tap(hasTestTag("atlas-album-name-confirm")) {
            compose.exists(hasTestTag("atlas-selection-result-text") and hasText("Folder created", substring = true))
        }
        compose.hideKeyboard()
        awaitCard(EMPTY_FOLDER)
        compose.waitForIdle()
        saveUiEvidence("empty-folder-1855-$look-empty.png")
        assertEquals(listOf(EMPTY_PATH), registry().entries().map { it.relativePath })
        assertTrue("no file or MediaStore row is made", fixtures.names(EMPTY_PATH).isEmpty())
        if (dark) return

        // 4. Recreated (the same path as a relaunch for this app-private list): still there.
        compose.activityRule.scenario.recreate()
        compose.openAlbumsSection()
        awaitCard(EMPTY_FOLDER)

        // 5. A second empty folder: Rename then Delete from its page More touch only Atlas's list.
        openAlbumsMore()
        compose.tap(hasTestTag("atlas-albums-menu-new-folder")) { compose.exists(hasTestTag("atlas-album-name-field")) }
        typeName(SPARE_FOLDER)
        compose.tap(hasTestTag("atlas-album-name-confirm")) {
            !compose.exists(hasTestTag("atlas-album-name-field"))
        }
        compose.hideKeyboard()
        openFolder(SPARE_FOLDER)
        openPageMore()
        compose.awaitThat("empty folder page More") {
            compose.exists(hasTestTag("atlas-folder-rename")) && compose.exists(hasTestTag("atlas-empty-folder-delete"))
        }
        assertTrue("no Declutter on an empty folder", !compose.exists(hasTestTag("atlas-open-declutter")))
        compose.waitForIdle()
        saveUiEvidence("empty-folder-1855-page-menu.png")
        compose.tap(hasTestTag("atlas-folder-rename")) {
            compose.exists(hasTestTag("atlas-album-name-field") and hasText(SPARE_FOLDER))
        }
        typeName(RENAMED_FOLDER)
        compose.tap(hasTestTag("atlas-album-name-confirm")) {
            compose.exists(hasTestTag("atlas-header-title") and hasText(RENAMED_FOLDER))
        }
        compose.hideKeyboard()
        assertEquals(setOf(EMPTY_PATH, RENAMED_PATH), registry().entries().map { it.relativePath }.toSet())
        openPageMore()
        compose.tap(hasTestTag("atlas-empty-folder-delete")) {
            compose.exists(hasTestTag("atlas-album-grid"))
        }
        compose.awaitThat("deleted empty folder leaves Folders") {
            !compose.exists(hasTestTag("atlas-album-card") and hasText(RENAMED_FOLDER, substring = true))
        }
        assertEquals(listOf(EMPTY_PATH), registry().entries().map { it.relativePath })

        // 6. Pictures: select one fixture, Copy to folder lists the empty folder; the copy fills it.
        compose.tap(hasTestTag("atlas-nav-photos")) { compose.exists(hasTestTag("atlas-timeline-grid")) }
        val id = fixtures.ids.first()
        val tile = hasTestTag("atlas-timeline-media-$id")
        compose.awaitThat("fixture tile", 60_000L) {
            runCatching { compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(tile) }.isSuccess
        }
        compose.onNode(tile).performTouchInput { longClick() }
        compose.awaitThat("1 selected") { compose.exists(hasTestTag("atlas-selection-count") and hasText("1 selected")) }
        compose.tap(hasTestTag("atlas-selection-more")) { compose.exists(hasTestTag("atlas-selection-copy-to-album")) }
        compose.tap(hasTestTag("atlas-selection-copy-to-album")) { compose.exists(hasTestTag("atlas-album-picker")) }
        // The slot carries the position tag; the card inside it carries the title.
        val destination = hasTestTag("atlas-album-card") and hasText(EMPTY_FOLDER, substring = true) and
            hasAnyAncestor(hasTestTag("atlas-album-picker-album-0"))
        compose.awaitThat("empty folder is the first destination", 60_000L) { compose.exists(destination) }
        compose.waitForIdle()
        saveUiEvidence("empty-folder-1855-picker.png")
        compose.onNode(destination).performSemanticsAction(SemanticsActions.OnClick)
        compose.awaitThat("copy lands in the empty folder", 60_000L) { fixtures.names(EMPTY_PATH).size == 1 }
        assertEquals("the original stays", 1, fixtures.names(SOURCE_PATH).size)
        compose.awaitThat("placeholder reconciled into the real folder", 60_000L) { registry().entries().isEmpty() }

        // 7. Folders lists the folder once, now with its photo.
        compose.openAlbumsSection()
        awaitCard(EMPTY_FOLDER)
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodes(hasTestTag("atlas-album-card") and hasText(EMPTY_FOLDER, substring = true))
            .fetchSemanticsNodes().size)
        saveUiEvidence("empty-folder-1855-after-copy.png")
    }

    private fun registry() = EmptyFolderRegistry(PreferencesEmptyFolderStore.of(
        InstrumentationRegistry.getInstrumentation().targetContext))

    private fun openAlbumsMore() {
        compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-albums-menu-new-album")) }
    }

    private fun openPageMore() {
        compose.tap(hasTestTag("atlas-header-more")) { compose.exists(hasTestTag("atlas-empty-folder-delete")) }
    }

    private fun typeName(name: String) {
        compose.onNodeWithTag("atlas-album-name-field").performTextClearance()
        compose.typeText(hasTestTag("atlas-album-name-field"), name, KeyboardAfter.Shown)
        compose.waitForIdle()
    }

    private fun awaitCard(title: String) {
        val card = hasTestTag("atlas-album-card") and hasText(title, substring = true)
        compose.awaitThat("folder card $title", 60_000L) {
            runCatching { compose.onNodeWithTag("atlas-album-grid").performScrollToNode(card) }.isSuccess
        }
    }

    private fun openFolder(title: String) {
        awaitCard(title)
        // The card's own click action: a scrolled card can sit under the floating slab.
        compose.onNode(hasTestTag("atlas-album-card") and hasText(title, substring = true))
            .performSemanticsAction(SemanticsActions.OnClick)
        compose.awaitThat("folder page $title", 60_000L) {
            compose.exists(hasTestTag("atlas-header-title") and hasText(title))
        }
    }

    private companion object {
        const val SOURCE_FOLDER = "ATLAS-Empty-Source"
        const val EMPTY_FOLDER = "ATLAS-Empty-Trips"
        const val SPARE_FOLDER = "ATLAS-Empty-Spare"
        const val RENAMED_FOLDER = "ATLAS-Empty-Renamed"
        const val SOURCE_PATH = "Pictures/$SOURCE_FOLDER/"
        const val EMPTY_PATH = "Pictures/$EMPTY_FOLDER/"
        const val RENAMED_PATH = "Pictures/$RENAMED_FOLDER/"
    }

    /**
     * One invented square in [SOURCE_PATH] dated three days ahead (top of
     * Pictures). Before and after: Atlas's empty-folder list is cleared, every
     * row in the test folders is deleted, and the media-location question is
     * answered so the copy runs without it (restored afterwards).
     */
    private class EmptyFolderFixtures : TestRule {
        private lateinit var context: Context
        private val made = mutableListOf<Uri>()
        val ids = mutableListOf<Long>()

        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                context = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                }
                val albumPrefs = HiddenAlbums.preferences(context)
                val asked = albumPrefs.contains("mediaLocationAsked")
                val askedValue = albumPrefs.getBoolean("mediaLocationAsked", false)
                albumPrefs.edit().putBoolean("mediaLocationAsked", true).commit()
                clearGalleryInventoryCacheForTest(context)
                clearRegistry()
                deleteTestRows()
                try {
                    insert()
                    base.evaluate()
                } finally {
                    made.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
                    deleteTestRows()
                    clearRegistry()
                    albumPrefs.edit().apply {
                        if (asked) putBoolean("mediaLocationAsked", askedValue) else remove("mediaLocationAsked")
                    }.commit()
                }
            }
        }

        private fun clearRegistry() {
            context.getSharedPreferences(PreferencesEmptyFolderStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        }

        private fun deleteTestRows() {
            listOf(SOURCE_PATH, EMPTY_PATH, RENAMED_PATH, "Pictures/$SPARE_FOLDER/").forEach { path ->
                runCatching {
                    context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(path))
                }
            }
        }

        fun names(path: String): List<String> = buildList {
            context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0",
                arrayOf(path), null)?.use { while (it.moveToNext()) add(it.getString(0)) }
        }

        private fun insert() {
            val taken = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_20990101_120000_emptyfolder.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, SOURCE_PATH)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "Could not create the fixture" }
            made += uri
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(60, 130, 190))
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
            ids += ContentUris.parseId(uri)
        }
    }
}
