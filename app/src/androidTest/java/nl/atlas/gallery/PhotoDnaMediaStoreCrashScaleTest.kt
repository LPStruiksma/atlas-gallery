package nl.atlas.gallery

import androidx.compose.ui.test.performScrollTo
import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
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

/**
 * #33: unlike PhotoDnaScaleAndroidTest (in-memory records), run against
 * 2,000 genuinely published MediaStore PNGs and the production Activity.
 * Covers Albums -> Photo DNA planning and People -> visual-index toggle.
 * The images are generated on an isolated emulator and deleted by URI.
 * This is a regression at 2k, NOT proof of behavior at the owner's 150k scale.
 */
@RunWith(AndroidJUnit4::class)
class PhotoDnaMediaStoreCrashScaleTest {
    private companion object { const val STEP_TIMEOUT_MS = 120_000L }
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val fixtures = CrashScaleMediaStoreFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(fixtures).around(compose)

    @Test fun twoThousandMediaStoreCopiesSurvivePhotoDnaOpenAndVisualIndexOn() {
        try {
            journey()
        } catch (failure: Throwable) {
            // awaitThat already names the step, the screen and the device;
            // add the tag-only Albums state that #80 diagnoses with.
            logAlbumsUiState("failed-step")
            throw failure
        }
    }

    private fun journey() {
        val crashBefore = LastCrashRecorder.read(context)
        val started = SystemClock.elapsedRealtime()
        compose.awaitThat("Albums nav", STEP_TIMEOUT_MS) { exists("atlas-nav-albums") }
        compose.openAlbumsSection(STEP_TIMEOUT_MS)
        logAlbumsUiState("albums-selected")
        // A header also exists during the initial loading state. Opening its
        // menu there races the transition to the loaded grid and can lose the
        // popup. Wait for the actual grid before interacting with overflow.
        compose.awaitThat("loaded Albums grid", STEP_TIMEOUT_MS) {
            exists("atlas-album-grid") && exists("atlas-header-more")
        }
        logAlbumsUiState("albums-grid-ready")
        logAlbumsUiState("before-overflow")
        compose.onNodeWithTag("atlas-header-more").performClick()
        logAlbumsUiState("after-overflow")
        compose.awaitThat("Photo DNA menu", STEP_TIMEOUT_MS) { exists("atlas-albums-menu-photo-dna") }
        compose.onNodeWithTag("atlas-albums-menu-photo-dna").performClick()
        compose.awaitThat("Photo DNA route", STEP_TIMEOUT_MS) { exists("atlas-photo-dna") }
        // The two byte-identical sets of 1,000 invented files must be hashed
        // from MediaStore, not merely supplied as in-memory CurationAssets.
        compose.awaitThat("1,000-copy Photo DNA group", 180_000L) {
            compose.onAllNodesWithText("1000 copies", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("photo-dna-list").assertExists()
        compose.onNodeWithTag("atlas-photo-dna-failed").assertDoesNotExist()
        scaleLog("photo-dna", started)

        compose.onNodeWithTag("atlas-photo-dna-back").performClick()
        compose.openPeopleSection(STEP_TIMEOUT_MS)
        compose.awaitThat("People home", STEP_TIMEOUT_MS) { exists("atlas-people-home") }
        // Start the real opted-in face scope if it is off. Scan is not drained
        // here: this test checks the visual switch's initialization, not 2k
        // expensive ONNX embeddings or a charging-only background scan.
        if (compose.onAllNodesWithText("Discover faces")
                .fetchSemanticsNodes().isNotEmpty()) {
            compose.onAllNodesWithText("Discover faces")[0].performClick()
        } else {
            compose.onNodeWithTag("atlas-header-more").performClick()
            if (exists("atlas-people-start")) {
                compose.onNodeWithTag("atlas-people-start").performClick()
            } else {
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            }
        }
        compose.awaitThat("People menu after opt-in", STEP_TIMEOUT_MS) { exists("atlas-header-more") }
        compose.onNodeWithTag("atlas-header-more").performClick()
        compose.awaitThat("Library status", STEP_TIMEOUT_MS) { exists("atlas-library-status") }
        compose.onNodeWithTag("atlas-library-status").performClick()
        // ONE-4 (#1213): the switch is a row of Settings itself.
        compose.awaitThat("Visual index switch", STEP_TIMEOUT_MS) { exists("atlas-people-visual-index") }
        compose.onNodeWithTag("atlas-people-visual-index").performScrollTo()
        compose.awaitThat("Visual index can enable", 120_000L) {
            runCatching {
                compose.onNodeWithTag("atlas-people-visual-index").assertIsEnabled()
            }.isSuccess
        }
        compose.onNodeWithTag("atlas-people-visual-index").performClick()
        compose.awaitThat("Visual index enabled", 120_000L) {
            runCatching { compose.onNodeWithTag("atlas-people-visual-index").assertIsOn() }.isSuccess
        }
        scaleLog("visual-index-on", started)
        // Leave the background stage off for subsequent tests on this shard.
        compose.onNodeWithTag("atlas-people-visual-index").performClick()
        compose.awaitThat("Visual index disabled", STEP_TIMEOUT_MS) {
            runCatching { compose.onNodeWithTag("atlas-people-visual-index").assertIsOff() }.isSuccess
        }
        assertEquals("no new handled/fatal exception during the routes",
            crashBefore, LastCrashRecorder.read(context))
    }

    private fun exists(tag: String): Boolean =
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()

    /**
     * Bounded, tag-only snapshot for the emulator fixture. This intentionally
     * records no text, screenshot, URI, album name or raw semantics tree.
     * MainActivity exposes busy || albumsPending as one loading surface; the
     * two private booleans cannot be distinguished by this test, so neither
     * is guessed. Album card count is *visible* lazy-grid cards, not total.
     */
    private fun logAlbumsUiState(phase: String) {
        val summary = runCatching {
            val selectedTab = listOf("photos", "albums", "people", "search")
                .firstOrNull { tab ->
                    compose.onAllNodes(hasTestTag("atlas-nav-$tab"), useUnmergedTree = true)
                        .fetchSemanticsNodes().any {
                            it.config.getOrNull(SemanticsProperties.Selected) == true
                        }
                } ?: "unknown"
            val loading = compose.onAllNodesWithText(
                "Gathering albums on this device", substring = true,
                useUnmergedTree = true
            ).fetchSemanticsNodes().isNotEmpty()
            val visibleAlbumCards = compose.onAllNodes(
                hasTestTag("atlas-album-card"), useUnmergedTree = true
            ).fetchSemanticsNodes().size
            "tab=$selectedTab busy=unobservable albumsPending=unobservable " +
                "loading_combined=$loading visible_album_cards=$visibleAlbumCards " +
                "grid=${exists("atlas-album-grid")} " +
                "header_more=${exists("atlas-header-more")} " +
                "photo_dna_menu=${exists("atlas-albums-menu-photo-dna")} " +
                "photo_dna_route=${exists("atlas-photo-dna")}"
        }.getOrElse { "state_unavailable=${it.javaClass.simpleName}" }
        Log.i("ATLAS_SCALE", "crash33 ui_phase=$phase $summary")
    }

    private fun scaleLog(phase: String, started: Long) {
        val heap = Runtime.getRuntime()
        val usedMiB = (heap.totalMemory() - heap.freeMemory()) / (1024 * 1024)
        // Count/heap/time ONLY. No URI, display name, image data, or raw trace.
        Log.i("ATLAS_SCALE", "crash33 phase=$phase synthetic_images=2000 " +
            "elapsed_ms=${SystemClock.elapsedRealtime() - started} heap_used_mib=$usedMiB")
    }
}

/** One disposable, emulator-only MediaStore collection; never a private gallery. */
private class CrashScaleMediaStoreFixtures : TestRule {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val inserted = ArrayList<Uri>(2_000)
    private val folder = "Pictures/ATLAS-CrashScale-33-${System.nanoTime()}/"
    var startedAt: Long = 0L
        private set

    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val emulator = Build.HARDWARE.contains("ranchu") ||
                    Build.HARDWARE.contains("goldfish") ||
                    Build.FINGERPRINT.contains("generic")
                check(emulator) { "Crash-scale fixtures are emulator-only" }
                val choices = PeopleOptInMemory.preferences(context)
                val previousPeople = choices.load()
                val previousVisual = choices.loadVisual()
                val previousPublished = choices.loadPublished()
                listOf(Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                }
                clearGalleryInventoryCacheForTest(context)
                startedAt = SystemClock.elapsedRealtime()
                try {
                    val a = png(Color.rgb(25, 85, 180))
                    val b = png(Color.rgb(180, 65, 40))
                    repeat(2_000) { index -> insert(index, if (index < 1_000) a else b) }
                    val count = context.contentResolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        arrayOf(MediaStore.Images.Media._ID),
                        "${MediaStore.Images.Media.RELATIVE_PATH} = ?",
                        arrayOf(folder), null)?.use { it.count }
                    assertEquals("exactly the synthetic MediaStore library was inserted", 2_000, count)
                    Log.i("ATLAS_SCALE", "crash33 fixture_ready synthetic_images=2000 " +
                        "insert_ms=${SystemClock.elapsedRealtime() - startedAt}")
                    base.evaluate()
                } finally {
                    // Restore original opt-in after the Activity rule finishes;
                    // the fixture never opts a personal library into scanning.
                    try {
                        // We opted in only for this emulator journey, so the app's own
                        // opt-out ends it before its synthetic inventory goes. The saved
                        // choice alone is not enough: the one People host of this process
                        // also remembers it, and every later test of the shard then had its
                        // photos scanned and another card above its search results (#986).
                        if (previousPeople == null) PeopleDiscoveryHost.forApp(context).revoke()
                    } finally {
                        choices.saveVisual(previousVisual)
                        choices.save(previousPeople)
                        choices.savePublished(previousPublished)
                        inserted.asReversed().forEach { uri ->
                            runCatching { context.contentResolver.delete(uri, null, null) }
                        }
                        clearGalleryInventoryCacheForTest(context)
                    }
                }
            }
        }

    private fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return try {
            ByteArrayOutputStream().also {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }.toByteArray()
        } finally { bitmap.recycle() }
    }

    private fun insert(index: Int, bytes: ByteArray) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME,
                "ATLAS_CRASH_SCALE_${index.toString().padStart(4, '0')}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
            "Could not insert synthetic fixture #$index"
        }
        inserted += uri
        requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
        assertTrue("fixture #$index must become visible", context.contentResolver.update(
            uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null, null) > 0)
    }
}
