package nl.atlas.gallery.featurecollections

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.test.hasContentDescription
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
import nl.atlas.gallery.openGlobalSearch
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertAboveKeyboard
import nl.atlas.gallery.testkit.awaitThat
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
import java.util.Calendar

/**
 * ORG-LIVE (#1788) in the real Activity on invented PNGs: Albums → New album
 * → Living album → Choose a rule (this year) → Save. The album fills itself;
 * a new matching photo inserted through MediaStore appears after the rescan
 * with "1 added this week"; Remove keeps a matching photo out (Undo works);
 * a photo from two years ago added by hand stays in; both survive the
 * Activity being recreated and are on disk in the ledger. After every album
 * step the MediaStore row count and total bytes are exactly as before.
 *
 * The rule here is a date rule: the app's People index cannot be seeded with
 * confirmed people inside MainActivity without a real face scan. Person rules
 * go through the same evaluator and search engine, proven in the JVM
 * LivingAlbumsTest.
 */
abstract class LivingAlbumsJourneyBase(private val theme: String) {
    private val fixtures = LivingFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(DisplayPrefsRule(dark = theme == "dark"))
            .around(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun livingAlbumFillsItselfAndKeepsHandChoicesWithoutTouchingAFile() {
        val ids = fixtures.ids
        var storage = fixtures.storage()
        Log.i(TAG, "theme=$theme storage-before rows=${storage.first} bytes=${storage.second}")

        // Albums → New album: the kind choice sits next to the name (frame 02).
        compose.openAlbumsSection()
        compose.waitForNode(hasTestTag("atlas-albums-new-album-card"))
        compose.onNodeWithTag("atlas-albums-new-album-card").performClick()
        compose.waitForNode(hasTestTag("atlas-new-album-kind-living"))
        compose.typeText(hasTestTag("atlas-album-name-field"), ALBUM, KeyboardAfter.Shown)
        compose.onNodeWithTag("atlas-new-album-kind-living").performClick()
        compose.waitForNode(hasTestTag("atlas-album-name-confirm") and hasText("Choose rules"))
        compose.assertAboveKeyboard(hasTestTag("atlas-album-name-confirm"))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-new-album-kind-$theme.png")
        compose.onNodeWithTag("atlas-album-name-confirm").performClick()

        // Choose a rule (frame 03): Save stays off until there is a condition.
        compose.waitForNode(hasTestTag("atlas-living-rule-sheet"))
        compose.waitForNode(hasTestTag("atlas-living-rule-count") and hasText("Choose a rule"))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-rule-sheet-empty-$theme.png")
        // Typed dates are offered as one Date row, with the keyboard open (frame 04).
        compose.typeText(hasTestTag("atlas-living-rule-search"), "summer 2024", KeyboardAfter.Shown)
        compose.waitForNode(hasTestTag("atlas-living-rule-suggestion-date") and hasText("Summer 2024"))
        compose.assertAboveKeyboard(hasTestTag("atlas-living-rule-save"))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-rule-search-keyboard-$theme.png")
        compose.onNode(hasContentDescription("Clear")).performClick()
        compose.waitUntil(30_000L) { !compose.exists(hasTestTag("atlas-living-rule-suggestion-date")) }
        val year = Calendar.getInstance().get(Calendar.YEAR).toString()
        compose.waitForNode(hasTestTag("atlas-living-rule-date") and hasText(year))
        compose.onNode(hasTestTag("atlas-living-rule-date") and hasText(year)).performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-chip") and hasText(year))
        compose.waitUntil(60_000L) {
            compose.exists(hasTestTag("atlas-living-rule-count") and hasText("photo", substring = true))
        }
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-rule-sheet-one-$theme.png")
        compose.onNodeWithTag("atlas-living-rule-save").performClick()

        // The saved album fills itself: this year's fixtures, not the old one (frame 06).
        compose.waitForNode(hasText("Made $ALBUM"))
        compose.waitForNode(hasTestTag("atlas-living-rule-block"))
        ids.take(3).forEach { compose.waitForNode(hasTestTag("atlas-timeline-media-$it")) }
        assertFalse("the photo from two years ago does not match",
            compose.exists(hasTestTag("atlas-timeline-media-${ids[3]}")))
        compose.waitForNode(hasText("Living album", substring = true))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-album-saved-$theme.png")
        assertStorage(storage, "after create")

        // A new matching photo arrives through MediaStore: after the rescan it is in, counted once.
        val added = fixtures.insert("orglive-new.png", System.currentTimeMillis() - 30 * 60_000L, 4)
        storage = fixtures.storage()
        compose.waitForNode(hasTestTag("atlas-timeline-media-$added"), 120_000L)
        compose.waitForNode(hasText("1 added this week", substring = true), 120_000L)
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-added-this-week-$theme.png")

        // Remove a matching photo: it stays out although it matches; Undo puts it back.
        hold(ids[0])
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.waitForNode(hasTestTag("atlas-selection-transfer") and hasText("Remove"))
        compose.onNodeWithTag("atlas-selection-transfer").performClick()
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and hasText("Removed 1 from $ALBUM"))
        compose.waitUntil(60_000L) { !compose.exists(hasTestTag("atlas-timeline-media-${ids[0]}")) }
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-removed-undo-$theme.png")
        assertStorage(storage, "after remove")
        compose.onNodeWithTag("atlas-album-undo").performClick()
        compose.waitForNode(hasTestTag("atlas-timeline-media-${ids[0]}"))
        assertStorage(storage, "after undo remove")
        hold(ids[0])
        compose.waitForNode(hasTestTag("atlas-selection-transfer") and hasText("Remove"))
        compose.onNodeWithTag("atlas-selection-transfer").performClick()
        compose.waitUntil(60_000L) { !compose.exists(hasTestTag("atlas-timeline-media-${ids[0]}")) }

        // Edit rules from the header (frame 07), then leave it unchanged.
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.waitForNode(hasTestTag("atlas-living-edit-rules"))
        compose.onNodeWithTag("atlas-living-edit-rules").performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-sheet"))
        compose.waitForNode(hasText("Edit rules"))
        compose.waitForNode(hasTestTag("atlas-living-rule-chip") and hasText(year))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-edit-rules-$theme.png")
        // The sheet is its own dialog window: the activity's back dispatcher
        // never reaches it (CI run 49015127067), a real Back key does.
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(30_000L) { !compose.exists(hasTestTag("atlas-living-rule-sheet")) }

        // Add the old photo by hand from Pictures: it stays in although it does not match.
        back()
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        compose.waitForNode(hasTestTag("atlas-timeline-grid"))
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-${ids[3]}"))
        hold(ids[3])
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        compose.onNodeWithTag("atlas-selection-transfer").performClick()
        compose.waitForNode(hasTestTag("atlas-add-sheet-album") and hasText(ALBUM, substring = true))
        compose.onNode(hasTestTag("atlas-add-sheet-album") and hasText(ALBUM, substring = true)).performClick()
        compose.waitForNode(hasTestTag("atlas-selection-result-text") and hasText("Added 1 to $ALBUM"))
        assertStorage(storage, "after pin")
        openLivingAlbum()
        scrollTo(ids[3])
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-pinned-$theme.png")

        // Albums home: an ordinary card with the quiet Living line (frame 19).
        back()
        // The card merges its children into one description (CI run
        // 49018736473 showed the mark only in that merged node).
        compose.waitForNode(hasTestTag("atlas-list-album-card") and
            hasContentDescription("Living", substring = true))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-albums-home-$theme.png")

        // Recreate the Activity: the removal and the pin come back from the ledger on disk.
        compose.activityRule.scenario.recreate()
        openLivingAlbum()
        scrollTo(ids[3])
        scrollTo(ids[1])
        assertFalse("the removed photo stays out after recreate",
            compose.exists(hasTestTag("atlas-timeline-media-${ids[0]}")))
        fixtures.ledgerRows().let { (pins, exclusions) ->
            Log.i(TAG, "theme=$theme ledger pins=$pins exclusions=$exclusions")
            assertEquals(listOf(ids[3]), pins)
            assertEquals(listOf(ids[0]), exclusions)
        }
        assertStorage(storage, "after recreate")
    }

    /**
     * Hold a photo. The album's large cover stands above the photos, so the first row lies where the
     * message about the last change stands: wait until that is gone, or the finger lands on it.
     */
    private fun hold(id: Long) {
        compose.waitUntil(30_000L) { !compose.exists(hasTestTag("atlas-selection-result-text")) }
        compose.onNodeWithTag("atlas-timeline-media-$id").performTouchInput { longClick() }
    }

    /** Under the large cover a photo of an earlier day can lie below the screen. */
    private fun scrollTo(id: Long) = compose.awaitThat("the photo $id in the album", 60_000L) {
        runCatching {
            compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-$id"))
        }.isSuccess
    }

    private fun openLivingAlbum() {
        compose.openAlbumsSection()
        compose.waitForNode(hasTestTag("atlas-list-album-card"))
        compose.onNodeWithTag("atlas-list-album-card").performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-block"))
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertStorage(before: Pair<Int, Long>, step: String) {
        val now = fixtures.storage()
        Log.i(TAG, "theme=$theme storage-$step rows=${now.first} bytes=${now.second}")
        assertEquals("MediaStore rows and bytes unchanged $step", before, now)
    }

    private companion object {
        const val TAG = "ATLAS_ORGLIVE"
        const val ALBUM = "Living test"
    }
}

@RunWith(AndroidJUnit4::class)
class LivingAlbumsJourneyLightTest : LivingAlbumsJourneyBase("light")

@RunWith(AndroidJUnit4::class)
class LivingAlbumsJourneyDarkTest : LivingAlbumsJourneyBase("dark")

/**
 * Three invented squares taken an hour ago (this year), one taken two years
 * ago in January. The app's album ledger starts empty and is removed
 * afterwards with the fixture rows.
 */
private class LivingFixtures(
    /** Slice 2/3 journey: its own rows (screenshots and a plain photo); null seeds the slice-1 rows. */
    private val seed: (LivingFixtures.() -> Unit)? = null
) : TestRule {
    private val uris = mutableListOf<Uri>()
    val ids: List<Long> get() = uris.map { ContentUris.parseId(it) }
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
                if (seed != null) { seed.invoke(this@LivingFixtures); base.evaluate(); return }
                val hourAgo = System.currentTimeMillis() - 60 * 60_000L
                repeat(3) { i -> insert("orglive-$i.png", hourAgo - i * 60_000L, i) }
                val old = Calendar.getInstance().apply {
                    set(get(Calendar.YEAR) - 2, Calendar.JANUARY, 15, 12, 0, 0)
                }.timeInMillis
                // A PNG has no capture date of its own, so the provider's scan
                // re-derives DATE_TAKEN (CI run 49010863034 showed the old
                // fixture counted in this year). A JPEG carries EXIF
                // DateTimeOriginal, which the scan keeps, and the IMG_ name is
                // the second source Atlas reads when DATE_TAKEN is missing.
                val stamp = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(old)
                val oldId = insert("IMG_${stamp}_120000.jpg", old, 3, exifDate = java.text.SimpleDateFormat(
                    "yyyy:MM:dd HH:mm:ss", java.util.Locale.ROOT).format(old))
                val providerTaken = takenOf(oldId)
                Log.i("AtlasLivingAlbums", "old fixture DATE_TAKEN=$providerTaken expected=$old")
                check(providerTaken == null || providerTaken <= old + 86_400_000L) {
                    "fixture: provider kept DATE_TAKEN=$providerTaken for the old photo, expected about $old"
                }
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

    /** Living albums on disk: title to stored rule JSON. */
    fun livingRules(): Map<String, String> = CollectionLedger(context).use { ledger ->
        ledger.collections().filter { it.kind == CollectionKind.LIVING }
            .associate { it.title to LivingRuleCodec.encodeText(ledger.livingRule(it.id)!!.rule!!) }
    }

    /** The living album's pins and removals as stored on disk, by MediaStore row id. */
    fun ledgerRows(): Pair<List<Long>, List<Long>> = CollectionLedger(context).use { ledger ->
        val album = ledger.collections().single { it.kind == CollectionKind.LIVING }
        ledger.members(album.id).map { it.stored.ref.row.mediaId } to
            ledger.exclusions(album.id).map { it.stored.ref.row.mediaId }
    }

    fun insert(name: String, taken: Long, shade: Int, exifDate: String? = null, path: String = PATH): Long {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, if (exifDate != null) "image/jpeg" else "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, path)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "Could not create fixture $name" }
        uris += uri
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(40 + 40 * shade, 120, 210 - 35 * shade))
        try {
            if (exifDate == null) {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } else {
                val file = java.io.File(context.cacheDir, "orglive-exif.jpg")
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
                ExifInterface(file.path).apply {
                    setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exifDate)
                    setAttribute(ExifInterface.TAG_DATETIME, exifDate)
                    saveAttributes()
                }
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(file.readBytes()) }
                file.delete()
            }
        } finally { bitmap.recycle() }
        context.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
        }, null, null)
        return ContentUris.parseId(uri)
    }

    /** The provider's DATE_TAKEN for one fixture row, or null when it has none. */
    fun takenOf(id: Long): Long? = context.contentResolver.query(
        ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
        arrayOf(MediaStore.Images.Media.DATE_TAKEN), null, null, null)?.use {
        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
    }

    private fun deleteRows() {
        listOf(PATH, SHOTS_PATH, PLAIN_PATH).forEach { path ->
            runCatching {
                context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(path))
            }
        }
    }

    companion object {
        const val PATH = "Pictures/ATLAS-ORGLIVE-Fixture/"
        /** Search's Screenshots category is any folder named Screenshots on the way. */
        const val SHOTS_PATH = "Pictures/Screenshots/ATLAS-ORGLIVE-S23/"
        const val PLAIN_PATH = "Pictures/ATLAS-ORGLIVE-S23-Plain/"
    }
}

/**
 * ORG-LIVE slices 2 and 3 (#1788) in the real Activity on invented PNGs:
 * (2) New album → Living album → Choose a rule → the Screenshots category →
 * Save: the album holds the screenshots, not the plain photo; a new
 * screenshot inserted through MediaStore appears after the rescan.
 * (3) Search → Screenshots → Photos → Save as living album → name → the rule
 * sheet already holds the search's chips → Save: a second living album whose
 * stored rule equals the search's chips. Both survive the Activity being
 * recreated. MediaStore rows and bytes are unchanged by every album step.
 */
abstract class LivingAlbumsSearchJourneyBase(private val theme: String) {
    private val fixtures = LivingFixtures {
        val hourAgo = System.currentTimeMillis() - 60 * 60_000L
        repeat(2) { i -> insert("orglive-shot-$i.png", hourAgo - i * 60_000L, i, path = LivingFixtures.SHOTS_PATH) }
        insert("orglive-plain.png", hourAgo - 5 * 60_000L, 3, path = LivingFixtures.PLAIN_PATH)
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(DisplayPrefsRule(dark = theme == "dark"))
            .around(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun categoryRuleAndSavedSearchFillThemselvesWithoutTouchingAFile() {
        val (shot0, shot1, plain) = fixtures.ids
        var storage = fixtures.storage()
        Log.i(TAG, "theme=$theme storage-before rows=${storage.first} bytes=${storage.second}")

        // Slice 2: a category rule from the rule sheet.
        compose.openAlbumsSection()
        compose.waitForNode(hasTestTag("atlas-albums-new-album-card"))
        compose.onNodeWithTag("atlas-albums-new-album-card").performClick()
        compose.waitForNode(hasTestTag("atlas-new-album-kind-living"))
        compose.typeText(hasTestTag("atlas-album-name-field"), CATEGORY_ALBUM, KeyboardAfter.Shown)
        compose.onNodeWithTag("atlas-new-album-kind-living").performClick()
        compose.waitForNode(hasTestTag("atlas-album-name-confirm") and hasText("Choose rules"))
        compose.onNodeWithTag("atlas-album-name-confirm").performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-sheet"))
        compose.typeText(hasTestTag("atlas-living-rule-search"), "screen", KeyboardAfter.Shown)
        compose.waitForNode(hasTestTag("atlas-living-rule-suggestion-category") and hasText("Screenshots"), 60_000L)
        compose.assertAboveKeyboard(hasTestTag("atlas-living-rule-save"))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-category-search-keyboard-$theme.png")
        compose.onNode(hasTestTag("atlas-living-rule-suggestion-category") and hasText("Screenshots")).performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-chip") and hasText("Screenshots"))
        compose.waitUntil(60_000L) {
            compose.exists(hasTestTag("atlas-living-rule-count") and hasText("photo", substring = true))
        }
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-category-rule-sheet-$theme.png")
        compose.onNodeWithTag("atlas-living-rule-save").performClick()
        compose.waitForNode(hasText("Made $CATEGORY_ALBUM"))
        compose.waitForNode(hasTestTag("atlas-living-rule-block"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-$shot0"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-$shot1"))
        assertFalse("the plain photo is no screenshot", compose.exists(hasTestTag("atlas-timeline-media-$plain")))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-category-album-$theme.png")
        assertStorage(storage, "after category create")

        // A new screenshot arrives: after the rescan it is in.
        val added = fixtures.insert("orglive-shot-new.png", System.currentTimeMillis() - 10 * 60_000L, 2,
            path = LivingFixtures.SHOTS_PATH)
        storage = fixtures.storage()
        compose.waitForNode(hasTestTag("atlas-timeline-media-$added"), 120_000L)
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-category-after-rescan-$theme.png")

        // Slice 3: the same chips in Search, saved as a living album.
        back()
        compose.waitForNode(hasTestTag("atlas-nav-search"))
        compose.openGlobalSearch()
        compose.waitForNode(hasTestTag("atlas-search-start-SCREENSHOTS"), 60_000L, useUnmergedTree = true)
        compose.onNodeWithTag("atlas-search-start-SCREENSHOTS", useUnmergedTree = true).performClick()
        compose.waitForNode(hasTestTag("atlas-search-kind-PHOTOS"), 60_000L)
        compose.onNodeWithTag("atlas-search-kind-PHOTOS").performClick()
        compose.waitForNode(hasTestTag("atlas-search-save-living"), 60_000L)
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-search-save-living-$theme.png")
        compose.onNodeWithTag("atlas-search-save-living").performClick()
        compose.waitForNode(hasTestTag("atlas-new-album-living-only"))
        compose.waitForNode(hasTestTag("atlas-album-name-field") and hasText("Screenshots · Photos"))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-save-from-search-name-$theme.png")
        compose.onNodeWithTag("atlas-album-name-confirm").performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-sheet"))
        compose.waitForNode(hasTestTag("atlas-living-rule-chip") and hasText("Screenshots"))
        compose.waitForNode(hasTestTag("atlas-living-rule-chip") and hasText("Photos"))
        compose.waitUntil(60_000L) {
            compose.exists(hasTestTag("atlas-living-rule-count") and hasText("photo", substring = true))
        }
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-save-from-search-rule-$theme.png")
        compose.onNodeWithTag("atlas-living-rule-save").performClick()
        compose.waitForNode(hasText("Made $SEARCH_ALBUM"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-$added"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-$shot0"))
        assertFalse(compose.exists(hasTestTag("atlas-timeline-media-$plain")))
        compose.waitForIdle()
        saveUiEvidence("orglive-1788-saved-search-album-$theme.png")
        assertStorage(storage, "after saved search")
        val rules = fixtures.livingRules()
        Log.i(TAG, "theme=$theme rules=$rules")
        assertEquals("""{"v":1,"conditions":[{"kind":"category","id":"screenshots"},{"kind":"media","media":"photos"}]}""",
            rules[SEARCH_ALBUM])

        // Recreate: both albums come back from the ledger and still fill themselves.
        compose.activityRule.scenario.recreate()
        compose.openAlbumsSection()
        compose.waitForNode(hasTestTag("atlas-list-album-card") and hasContentDescription(SEARCH_ALBUM, substring = true))
        compose.onNode(hasTestTag("atlas-list-album-card") and hasContentDescription(SEARCH_ALBUM, substring = true))
            .performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-block"))
        compose.waitForNode(hasTestTag("atlas-timeline-media-$added"))
        assertEquals(2, fixtures.livingRules().size)
        assertStorage(storage, "after recreate")
    }

    private fun back() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertStorage(before: Pair<Int, Long>, step: String) {
        val now = fixtures.storage()
        Log.i(TAG, "theme=$theme storage-$step rows=${now.first} bytes=${now.second}")
        assertEquals("MediaStore rows and bytes unchanged $step", before, now)
    }

    private companion object {
        const val TAG = "ATLAS_ORGLIVE"
        const val CATEGORY_ALBUM = "Screens rule"
        const val SEARCH_ALBUM = "Screenshots · Photos"
    }
}

@RunWith(AndroidJUnit4::class)
class LivingAlbumsSearchJourneyLightTest : LivingAlbumsSearchJourneyBase("light")

@RunWith(AndroidJUnit4::class)
class LivingAlbumsSearchJourneyDarkTest : LivingAlbumsSearchJourneyBase("dark")
