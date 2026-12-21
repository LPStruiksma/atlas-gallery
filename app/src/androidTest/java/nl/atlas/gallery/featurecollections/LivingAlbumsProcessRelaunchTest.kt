package nl.atlas.gallery.featurecollections

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.GalleryProviderSnapshotChanged
import nl.atlas.gallery.GalleryRepository
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.clearGalleryInventoryCacheForTest
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.openAlbumsSection
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.waitForNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * ORG-LIVE (#1788) across a real process boundary: three separate
 * instrumentation runs with a host `adb shell am force-stop` between seed and
 * verify (scripts/ci_android_upgrade_emulator.sh, upgrade job). Seed writes
 * three living albums of the slice 2/3 kinds (a category rule, a saved
 * search of category + Photos with one removal and one pinned photo, and a
 * folder rule) over invented PNGs, then sees them in MainActivity. Verify runs
 * in a newly started OS process and opens every album in MainActivity: each
 * holds exactly its matching photos, the removal stays out, the pin stays in,
 * the stored rules decode to the same JSON, and the fixture rows and bytes are
 * untouched. The ordinary connected suite skips all three phases.
 */
@RunWith(AndroidJUnit4::class)
class LivingAlbumsProcessRelaunchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val marker get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val compose = createEmptyComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private fun phase(name: String) {
        assumeTrue(InstrumentationRegistry.getArguments().getString(PHASE_ARG) == name)
        assertTrue("Process phases require an isolated emulator",
            android.os.Build.HARDWARE in setOf("ranchu", "goldfish") ||
                android.os.Build.FINGERPRINT.contains("generic") ||
                android.os.Build.FINGERPRINT.contains("emulator"))
        listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
    }

    @Test fun seedBeforeForceStop() {
        phase("seed")
        assertFalse("seed must start without a prior fixture", marker.contains("start"))
        deleteRows()
        context.deleteDatabase(CollectionLedger.DATABASE_NAME)
        clearGalleryInventoryCacheForTest(context)

        val hourAgo = System.currentTimeMillis() - 60 * 60_000L
        val shot0 = insert("orglive-r-shot-0.png", hourAgo, 0, SHOTS_PATH)
        val shot1 = insert("orglive-r-shot-1.png", hourAgo - 60_000L, 1, SHOTS_PATH)
        val plain = insert("orglive-r-plain.png", hourAgo - 5 * 60_000L, 3, PLAIN_PATH)
        val records = settledLoad(GalleryRepository(context)).associateBy { it.id }
        val plainVolume = requireNotNull(records[plain]) { "plain fixture not in the inventory" }.volumeName
        val now = System.currentTimeMillis()
        CollectionLedger(context).use { ledger ->
            ledger.createLiving(CATEGORY_ALBUM, LivingRule(category = SearchQuickFacet.SCREENSHOTS), now)
            val saved = ledger.createLiving(SEARCH_ALBUM,
                LivingRule(category = SearchQuickFacet.SCREENSHOTS, mediaKind = SearchMediaKind.PHOTOS), now)
            ledger.exclude(saved.id, listOf(records.getValue(shot1)), now)
            assertEquals(1, ledger.exclusions(saved.id).size)
            ledger.add(saved.id, listOf(records.getValue(plain)), now)
            ledger.createLiving(FOLDER_ALBUM, LivingRule(folders = listOf(LivingRuleFolder(PLAIN_PATH, plainVolume))), now)
        }
        val storage = storage(listOf(shot0, shot1, plain))
        assertTrue(marker.edit()
            .putLong("start", Process.getStartElapsedRealtime())
            .putString("ids", listOf(shot0, shot1, plain).joinToString(","))
            .putString("rules", rulesOnDisk().toSortedMap().toString())
            .putString("storage", storage)
            .commit())
        Log.i(TAG, "seed pid=${Process.myPid()} ids=$shot0,$shot1,$plain rules=${rulesOnDisk()} storage=$storage")

        // The albums are live in this first process before the force-stop.
        ActivityScenario.launch(MainActivity::class.java).use {
            assertAlbum(SEARCH_ALBUM, present = listOf(shot0, plain), absent = listOf(shot1))
        }
    }

    /**
     * Seed has just inserted three rows and the media scanner keeps touching
     * them for a moment, so a scan may see the provider move under it and
     * refuse itself (GalleryProviderSnapshotChanged, upgrade job on PR #1840,
     * run 50746468788 job 156618774032). Scan again, logging each refusal,
     * as CollectionsRuntimeJourneyTest does.
     */
    private fun settledLoad(repository: GalleryRepository): List<MediaRecord> {
        repeat(SCAN_RETRIES) { attempt ->
            try {
                return repository.load()
            } catch (changed: GalleryProviderSnapshotChanged) {
                Log.i(TAG, "seed scan refused attempt=${attempt + 1}: $changed", changed)
                Thread.sleep(500)
            }
        }
        return repository.load()
    }

    @Test fun verifyAfterForceStop() {
        phase("verify")
        val previousStart = marker.getLong("start", -1L)
        assertTrue("seed phase must have executed", previousStart >= 0L)
        assertTrue("must run in a new OS process", Process.getStartElapsedRealtime() > previousStart)
        val (shot0, shot1, plain) = requireNotNull(marker.getString("ids", null)).split(",").map { it.toLong() }
        Log.i(TAG, "verify pid=${Process.myPid()} start=${Process.getStartElapsedRealtime()} seedStart=$previousStart")

        val rules = rulesOnDisk()
        Log.i(TAG, "verify rules=$rules")
        assertEquals(marker.getString("rules", null), rules.toSortedMap().toString())
        assertEquals("""{"v":1,"conditions":[{"kind":"category","id":"screenshots"},{"kind":"media","media":"photos"}]}""",
            rules[SEARCH_ALBUM])
        CollectionLedger(context).use { ledger ->
            val saved = ledger.collections().single { it.title == SEARCH_ALBUM }
            assertEquals(listOf(plain), ledger.members(saved.id).map { it.stored.ref.row.mediaId })
            assertEquals(listOf(shot1), ledger.exclusions(saved.id).map { it.stored.ref.row.mediaId })
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            assertAlbum(CATEGORY_ALBUM, present = listOf(shot0, shot1), absent = listOf(plain))
            back()
            assertAlbum(SEARCH_ALBUM, present = listOf(shot0, plain), absent = listOf(shot1))
            back()
            assertAlbum(FOLDER_ALBUM, present = listOf(plain), absent = listOf(shot0, shot1))
        }
        assertEquals("fixture rows and bytes unchanged", marker.getString("storage", null),
            storage(listOf(shot0, shot1, plain)))
    }

    @Test fun cleanupAfterForceStop() {
        phase("cleanup")
        deleteRows()
        context.deleteDatabase(CollectionLedger.DATABASE_NAME)
        assertTrue(marker.edit().clear().commit())
    }

    /** Albums → the named living album: [present] tiles shown, [absent] tiles not. */
    private fun assertAlbum(title: String, present: List<Long>, absent: List<Long>) {
        compose.openAlbumsSection()
        val card = hasTestTag("atlas-list-album-card") and hasContentDescription(title, substring = true)
        compose.waitForNode(card, 60_000L)
        compose.onNode(card).performClick()
        compose.waitForNode(hasTestTag("atlas-living-rule-block"), 60_000L)
        present.forEach { compose.waitForNode(hasTestTag("atlas-timeline-media-$it"), 60_000L) }
        compose.waitForIdle()
        absent.forEach {
            assertFalse("$title must not show $it", compose.exists(hasTestTag("atlas-timeline-media-$it")))
        }
        Log.i(TAG, "album '$title' present=$present absent=$absent")
    }

    private fun back() {
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitForIdle()
    }

    private fun rulesOnDisk(): Map<String, String> = CollectionLedger(context).use { ledger ->
        ledger.collections().filter { it.kind == CollectionKind.LIVING }
            .associate { it.title to LivingRuleCodec.encodeText(ledger.livingRule(it.id)!!.rule!!) }
    }

    /** id:size for each fixture row, in order; a missing row reads as id:missing. */
    private fun storage(ids: List<Long>): String = ids.joinToString(",") { id ->
        val size = context.contentResolver.query(
            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
            arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0).toString() else null
        }
        "$id:${size ?: "missing"}"
    }

    private fun insert(name: String, taken: Long, shade: Int, path: String): Long {
        val uri = requireNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, path)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })) { "Could not create fixture $name" }
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(40 + 40 * shade, 120, 210 - 35 * shade))
        try {
            requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
        context.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.Images.Media.DATE_TAKEN, taken)
        }, null, null)
        return ContentUris.parseId(uri)
    }

    private fun deleteRows() {
        listOf(SHOTS_PATH, PLAIN_PATH).forEach { path ->
            runCatching {
                context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(path))
            }
        }
    }

    private companion object {
        const val TAG = "ATLAS_ORGLIVE_RELAUNCH"
        const val SCAN_RETRIES = 6
        const val PHASE_ARG = "atlasLivingRelaunchPhase"
        const val PREFS = "orglive_1788_relaunch_fixture"
        const val SHOTS_PATH = "Pictures/Screenshots/ATLAS-ORGLIVE-R1788/"
        const val PLAIN_PATH = "Pictures/ATLAS-ORGLIVE-R1788-Plain/"
        const val CATEGORY_ALBUM = "Screens after restart"
        const val SEARCH_ALBUM = "Screenshots · Photos after restart"
        const val FOLDER_ALBUM = "Plain folder after restart"
    }
}
