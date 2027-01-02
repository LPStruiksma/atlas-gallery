package nl.atlas.gallery.featurecollections

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.clearGalleryInventoryCacheForTest
import nl.atlas.gallery.openAlbumsSection
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.waitForNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * ORG-2 (#1568) in the real Activity on three invented PNGs: select two, Add
 * to album, New album, Create; the album shows on the Albums home above the
 * Folders heading; inside it, Remove one with Undo; Delete the album with
 * Undo. After every step the MediaStore row count and total bytes of the
 * whole library are exactly as before: no file is copied, moved or deleted.
 * Run once in light and once in dark (night mode), for the renders.
 */
abstract class AlbumsJourneyBase(private val theme: String) {
    private val fixtures = AlbumFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(DisplayPrefsRule(dark = theme == "dark"))
            .around(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun albumsAreListsThatNeverTouchAFile() {
        val ids = fixtures.ids
        val storage = fixtures.storage()
        Log.i(TAG, "theme=$theme storage-before rows=${storage.first} bytes=${storage.second}")
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-${ids[2]}"))
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-${ids[0]}"))
        compose.onNodeWithTag("atlas-timeline-media-${ids[0]}").performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.onNodeWithTag("atlas-timeline-media-${ids[1]}").performClick()
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("2 selected"))
        // D1: Add to album is the pill's direct action.
        compose.waitForNode(hasTestTag("atlas-selection-transfer") and hasText("Add to album"))
        compose.onNodeWithTag("atlas-selection-transfer").performClick()
        compose.waitForNode(hasTestTag("atlas-add-to-album-sheet"))
        compose.waitForNode(hasTestTag("atlas-add-sheet-new-album"))
        compose.waitForIdle()
        saveUiEvidence("org2-1568-add-sheet-empty-$theme.png")

        compose.onNodeWithTag("atlas-add-sheet-new-album").performClick()
        compose.typeText(hasTestTag("atlas-album-name-field"), ALBUM, KeyboardAfter.Shown)
        compose.assertAboveKeyboard(hasTestTag("atlas-album-name-confirm"))
        compose.waitForIdle()
        saveUiEvidence("org2-1568-add-sheet-new-album-keyboard-$theme.png")
        compose.onNodeWithTag("atlas-album-name-confirm").performClick()
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and hasText("Added 2 to $ALBUM"))
        compose.waitForNode(hasTestTag("atlas-album-undo"))
        compose.waitForNode(hasTestTag("atlas-nav-photos")) // selection ended
        compose.waitForIdle()
        saveUiEvidence("org2-1568-added-$theme.png")
        assertStorage(storage, "after add")

        // H1/A2: the Albums section comes first, then the Folders heading.
        compose.openAlbumsSection()
        compose.waitForNode(hasTestTag("atlas-albums-section-albums"))
        compose.waitForNode(hasTestTag("atlas-list-album-card"))
        compose.waitForNode(hasTestTag("atlas-albums-section-folders"))
        compose.waitForIdle()
        saveUiEvidence("org2-1568-albums-home-$theme.png")

        // C1: the album page shows exactly the two members.
        compose.onNodeWithTag("atlas-list-album-card").performClick()
        compose.waitForNode(hasTestTag("atlas-timeline-media-${ids[1]}"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-${ids[0]}"))
        assertFalse("the third photo is not in the album",
            compose.exists(hasTestTag("atlas-timeline-media-${ids[2]}")))
        compose.waitForIdle()
        saveUiEvidence("org2-1568-album-page-$theme.png")

        // C8/C3: Remove one; only the album changes; Undo brings it back.
        compose.onNodeWithTag("atlas-timeline-media-${ids[0]}").performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.waitForNode(hasTestTag("atlas-selection-transfer") and hasText("Remove"))
        compose.waitForIdle()
        saveUiEvidence("org2-1568-select-in-album-$theme.png")
        compose.onNodeWithTag("atlas-selection-transfer").performClick()
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and hasText("Removed 1 from $ALBUM"))
        compose.waitUntil(60_000L) { !compose.exists(hasTestTag("atlas-timeline-media-${ids[0]}")) }
        compose.waitForIdle()
        saveUiEvidence("org2-1568-removed-$theme.png")
        assertStorage(storage, "after remove")
        compose.onNodeWithTag("atlas-album-undo").performClick()
        compose.waitForNode(hasTestTag("atlas-timeline-media-${ids[0]}"))
        assertStorage(storage, "after undo remove")

        // C2/C7: Delete album says photos stay; no dialog; Undo restores the album.
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.waitForNode(hasTestTag("atlas-list-album-delete"))
        compose.waitForIdle()
        saveUiEvidence("org2-1568-album-more-$theme.png")
        compose.onNodeWithTag("atlas-list-album-delete").performClick()
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and hasText("Deleted $ALBUM"))
        compose.waitForNode(hasTestTag("atlas-albums-new-album-card"))
        compose.waitForIdle()
        saveUiEvidence("org2-1568-deleted-$theme.png")
        assertStorage(storage, "after delete album")
        compose.onNodeWithTag("atlas-album-undo").performClick()
        compose.waitForNode(hasTestTag("atlas-list-album-card"))
        assertStorage(storage, "after undo delete")
    }

    private fun assertStorage(before: Pair<Int, Long>, step: String) {
        val now = fixtures.storage()
        Log.i(TAG, "theme=$theme storage-$step rows=${now.first} bytes=${now.second}")
        assertEquals("MediaStore rows and bytes unchanged $step", before, now)
    }

    private companion object {
        const val TAG = "ATLAS_COLLECTIONS"
        const val ALBUM = "ORG2 Trip"
    }
}

@RunWith(AndroidJUnit4::class)
class AlbumsJourneyLightTest : AlbumsJourneyBase("light")

@RunWith(AndroidJUnit4::class)
class AlbumsJourneyDarkTest : AlbumsJourneyBase("dark")

/**
 * Three invented squares in one folder dated three days ahead (top of Newest
 * first). The app's album ledger starts empty and is removed afterwards with
 * the fixture rows. [otherFolder] gets one square more, an hour older, and every
 * row in it is removed afterwards too.
 */
internal class AlbumFixtures(private val otherFolder: String? = null) : TestRule {
    private val uris = mutableListOf<Uri>()
    val ids: List<Long> get() = uris.map { ContentUris.parseId(it) }

    /** The file names, in the order of [ids]. */
    val names = mutableListOf<String>()
    private lateinit var context: Context

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            context = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
            clearGalleryInventoryCacheForTest(context)
            context.deleteDatabase(CollectionLedger.DATABASE_NAME)
            deleteRows()
            try {
                insertAll()
                base.evaluate()
            } finally {
                deleteRows()
                context.deleteDatabase(CollectionLedger.DATABASE_NAME)
            }
        }
    }

    /** Every row the provider shows this app, and their total bytes. */
    fun storage(): Pair<Int, Long> {
        var rows = 0
        var bytes = 0L
        context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use {
            while (it.moveToNext()) { rows++; bytes += it.getLong(0) }
        }
        return rows to bytes
    }

    /** The names in [folder] by row id, as MediaStore has them now. */
    fun filesIn(folder: String): Map<Long, String> = buildMap {
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(folder), null)?.use {
            while (it.moveToNext()) put(it.getLong(0), it.getString(1))
        }
    }

    private fun deleteRows() {
        for (folder in listOfNotNull(PATH, otherFolder)) runCatching {
            context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(folder))
        }
    }

    private fun insertAll() {
        val noon = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        repeat(if (otherFolder == null) 3 else 4) { i ->
            val taken = noon - i * 60_000L - if (i == 3) 3_600_000L else 0L
            // The scanner drops DATE_TAKEN on a PNG; a camera-style name keeps the day and the order.
            // Without it the order changed whenever a second began between two of the files (#2354).
            val name = "IMG_" + java.time.Instant.ofEpochMilli(taken).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + "_org2-$i.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, if (i == 3) otherFolder else PATH)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "Could not create fixture $i" }
            uris += uri
            names += name
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(60 + 60 * i, 110, 200 - 50 * i))
            try {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { bitmap.recycle() }
            context.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
        }
    }

    companion object { const val PATH = "Pictures/ATLAS-ORG2-Fixture/" }
}
