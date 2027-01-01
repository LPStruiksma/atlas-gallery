package nl.atlas.gallery

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceSourceSkipped
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.OnnxFaceEmbedder
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featuregrid.SQUARE_GRID_ACTION
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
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
 * SELECT-P1 (#1747), owner report 2026-12-09: on a person's page long-press did
 * nothing and the only selection was ⋮ "Remove from this person" with one
 * action. Now the page uses the SAME selection as Photos, in the REAL
 * MainActivity at the owner's S24+ size: long-press starts it, a tap adds a
 * photo, the Photos top bar ("All", "N selected") and the Photos pill (Share,
 * Delete, Add to album, More) replace the page header and the tab bar, Share
 * hands Android's chooser exactly the chosen photos, Favourite goes through
 * Android's own consent and marks them, "Remove from this person" is one extra
 * action in More, rotation keeps the selection and Back ends it.
 *
 * Invented [SyntheticFace] drawings are written to MediaStore (deleted
 * afterwards) and scanned by a [PeopleDiscoveryHost] over an app-private test
 * database, as in [Hub1CNeedsSplittingJourneyTest].
 */
abstract class PersonPageSelectionJourney(
    private val dark: Boolean,
    private val fontScale: Float
) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val dir = File(target.cacheDir, "select-p1-journey-" + UUID.randomUUID())
    private val inserted = mutableListOf<Uri>()
    private val specs = HashMap<Long, SyntheticFace.Spec>()
    private val stores = mutableListOf<FaceIndexStore>()
    private val optIn = object : PeopleOptInMemory {
        @Volatile var value: PeopleOptIn? = null
        override fun load() = value
        override fun save(value: PeopleOptIn?) { this.value = value }
    }
    private lateinit var host: PeopleDiscoveryHost
    private val mode = when {
        fontScale >= 2f -> "font200"
        dark -> "dark"
        else -> "light"
    }

    private val setup = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
                clearGalleryInventoryCacheForTest(target)
                PeopleScanWorkRuntime.clear()
                try {
                    insertFaces()
                    installHost()
                    base.evaluate()
                } finally {
                    PeopleDiscoveryHost.replaceAppForTest(null)
                    PeopleScanWorkRuntime.clear()
                    stores.forEach { runCatching { it.close() } }
                    dir.deleteRecursively()
                    inserted.forEach { runCatching { target.contentResolver.delete(it, null, null) } }
                }
            }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(setup).around(compose)

    @Test fun personPageSelectsLikePhotos() {
        val ids = openNamedPersonPage()
        assertTrue("the page shows at least 3 fixture photos (${ids.size})", ids.size >= 3)
        val first = ids[0]
        val second = ids[1]

        // 0. #1018: scrolling this page counts frames for the person row; it never did.
        compose.assertGridDragIsCounted("atlas-timeline-grid", "a person's page", person = true)
        if (mode == "light") {
            // Its real-shape rows are another list with its own scroll state.
            compose.pinchToRealShapes()
            compose.assertGridDragIsCounted(REAL_SHAPE_ROWS, "a person's real-shape rows", person = true)
            val actions = compose.onNodeWithTag(REAL_SHAPE_ROWS).fetchSemanticsNode().config[SemanticsActions.CustomActions]
            compose.runOnIdle { actions.first { it.label == SQUARE_GRID_ACTION }.action() }
            // Under a large photo only the first row of squares is on the screen; [first] is brought there below.
            compose.awaitThat("the squares are back", WAIT_MS) {
                ids.any { compose.exists(hasTestTag("atlas-timeline-media-$it"), useUnmergedTree = true) }
            }
        }

        // 1. Long-press starts the Photos selection: its top bar and its pill.
        // Under a large name and photo her first row may begin below the screen.
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-$first"))
        compose.onNodeWithTag("atlas-timeline-media-$first").performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"), WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-selection-bottom-bar"), WAIT_MS)
        compose.onNodeWithTag("atlas-selection-all").assertExists()
        // The old one-action Remove bar is gone from the page.
        assertTrue("no Remove-only bar", !compose.exists(hasTestTag("atlas-person-remove-confirm"),
            useUnmergedTree = true))
        compose.tap(hasTestTag("atlas-timeline-media-$second"))
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("2 selected"), WAIT_MS)
        listOf(first, second).forEach { id ->
            val tag = "atlas-timeline-media-$id"
            compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag(tag))
            compose.onNodeWithTag(tag).assertIsSelected()
        }
        listOf("atlas-selection-share", "atlas-selection-trash", "atlas-selection-transfer",
            "atlas-selection-more").forEach { compose.onNodeWithTag(it).assertExists() }
        compose.waitForIdle()
        saveUiEvidence("person-select-1747-$mode.png")
        if (mode != "light") {
            dismissWithBack(compose, hasTestTag("atlas-selection-bottom-bar"))
            compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
            return
        }

        // 2. "Remove from this person" is one extra action in More.
        compose.tap(hasTestTag("atlas-selection-more"))
        compose.waitForNode(hasTestTag("atlas-selection-remove-from-person"), WAIT_MS,
            useUnmergedTree = true)
        compose.waitForNode(hasTestTag("atlas-selection-more-favourite"), WAIT_MS,
            useUnmergedTree = true)
        compose.waitForIdle()
        saveUiEvidence("person-select-1747-two-selected.png")
        dismissWithBack(compose, hasTestTag("atlas-selection-more-menu"))

        // 3. Rotation (Activity recreation) keeps the selection on this page.
        compose.activityRule.scenario.recreate()
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("2 selected"), WAIT_MS)

        // 4. Share hands Android's chooser exactly the two chosen photos.
        var shared: Intent? = null
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER) return null
                shared = intent
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            compose.tap(hasTestTag("atlas-selection-share"))
            compose.waitUntil(30_000L) { shared != null }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        val send = requireNotNull(shared).let {
            @Suppress("DEPRECATION") it.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        }
        assertEquals(Intent.ACTION_SEND_MULTIPLE, send?.action)
        @Suppress("DEPRECATION")
        val streams = send!!.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        assertEquals(setOf(first, second), streams.map { ContentUris.parseId(it) }.toSet())

        // 5. Favourite goes through Android's own consent and marks both photos.
        if (Build.VERSION.SDK_INT >= 30) {
            compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("2 selected"), WAIT_MS)
            compose.tap(hasTestTag("atlas-selection-more"))
            compose.tap(hasTestTag("atlas-selection-more-favourite"), useUnmergedTree = true)
            allowMediaConsentUnless { favourites(listOf(first, second)) }
            compose.awaitThat("both chosen photos are favourites", WAIT_MS) {
                favourites(listOf(first, second))
            }
            // A granted favourite ends the selection, as in Photos.
            compose.awaitThat("selection ended after Favourite", WAIT_MS) {
                !compose.exists(hasTestTag("atlas-selection-bottom-bar"))
            }
        }

        // 6. Back ends a selection before it leaves the page; ⋮ keeps Remove.
        // The favourite rewrote the two chosen rows; long-press a photo it left alone.
        val third = ids[2]
        compose.waitForNode(hasTestTag("atlas-timeline-media-$third"), WAIT_MS, useUnmergedTree = true)
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag("atlas-timeline-media-$third"))
        compose.onNodeWithTag("atlas-timeline-media-$third").performTouchInput { longClick() }
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("1 selected"), WAIT_MS)
        dismissWithBack(compose, hasTestTag("atlas-selection-bottom-bar"))
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasTestTag("atlas-header-more"))
        compose.waitForNode(hasTestTag("atlas-person-remove"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasTestTag("atlas-person-remove"), useUnmergedTree = true)
        compose.waitForNode(hasTestTag("atlas-selection-count") and hasText("Select items"), WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-selection-bottom-bar"), WAIT_MS)
    }

    /** Scans the fixtures, names their group through the reducer and opens its page. */
    private fun openNamedPersonPage(): List<Long> {
        compose.openPeopleSection(WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
        startDiscovery()
        val epoch = drainScan()
        val state = requireNotNull(host.liveReview(epoch) ?: host.reviewState(epoch))
        val group = state.clusters.unknownClusters.maxBy { it.members.size }
        assertTrue("the synthetic group holds at least 3 photos (${group.members.size})",
            group.members.size >= 3)
        val person = PersonKey("native-" + group.id.anchor.localHex)
        assertTrue("group named through the host reducer",
            host.review(PeopleClusterReviewCommand(state,
                PeopleReviewAction.NameCluster(group.id, person, NAME))))
        val tile = hasTestTag("atlas-native-person-album") and
            hasContentDescription(NAME, substring = true)
        compose.waitForNode(tile, WAIT_MS)
        freshPerformanceSamples()
        compose.tap(tile, timeoutMs = WAIT_MS) {
            compose.exists(hasTestTag("atlas-person-page"), useUnmergedTree = true)
        }
        // #1020: opening a discovered person counts for the Performance page's person row.
        compose.assertEntryIsCounted("action_a10_ms", "a person's page")
        val ids = specs.keys.sorted()
        compose.awaitThat("the person page shows fixture photos", WAIT_MS) {
            ids.count { compose.exists(hasTestTag("atlas-timeline-media-$it"), useUnmergedTree = true) } >= 2
        }
        return ids.filter { compose.exists(hasTestTag("atlas-timeline-media-$it"), useUnmergedTree = true) }
    }

    private fun favourites(ids: List<Long>): Boolean = ids.all { id ->
        target.contentResolver.query(
            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
            arrayOf(MediaStore.MediaColumns.IS_FAVORITE), null, null, null
        )?.use { it.moveToFirst() && it.getInt(0) == 1 } == true
    }

    /** Presses Allow in MediaProvider's consent window, unless [done] already holds. */
    private fun allowMediaConsentUnless(done: () -> Boolean) {
        val automation = interactiveUiAutomation()
        compose.awaitThat("MediaProvider's Favourite consent (or the favourite itself)", WAIT_MS) {
            if (done()) return@awaitThat true
            clearSystemAnrDialogs()
            val roots = automation.windows.mapNotNull { it.root } +
                listOfNotNull(automation.rootInActiveWindow)
            val allow = roots.filter {
                it.packageName?.toString()?.startsWith("com.android.providers.media") == true
            }.firstNotNullOfOrNull { button(it) { label ->
                label.equals("Allow", true) || label.startsWith("Allow ", true) } }
            allow != null && allow.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    private fun button(root: AccessibilityNodeInfo, accept: (String) -> Boolean): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 30) return null
            val label = node.text?.toString()?.trim()
            if (label != null && accept(label)) {
                generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }
                    ?.let { return it }
            }
            return (0 until node.childCount).firstNotNullOfOrNull { walk(node.getChild(it), depth + 1) }
        }
        return walk(root, 0)
    }

    private fun insertFaces() {
        val now = System.currentTimeMillis()
        for (i in 1..PHOTOS) {
            val spec = SyntheticFace.Spec(480, 480, 0.4f + 0.02f * i, 0.5f, 0.8f + 0.01f * i)
            val taken = now - i * 86_400_000L
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_SELECT_P1_$i.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$FOLDER/")
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Could not create synthetic face fixture $i" }
            inserted += uri
            val bitmap = SyntheticFace.bitmap(spec)
            try {
                requireNotNull(target.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { bitmap.recycle() }
            target.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
            specs[ContentUris.parseId(uri)] = spec
        }
    }

    private fun installHost() {
        val file = File(dir.apply { mkdirs() }, "faces.db")
        val context: Context = object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = file
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
            ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, factory)
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                errorHandler: DatabaseErrorHandler?
            ): SQLiteDatabase = SQLiteDatabase.openDatabase(
                file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
        }
        val store = FaceIndexStore(context).also { stores += it }
        host = PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = { true },
            inferenceFactory = {
                FaceEmbeddingPipeline.forOnnx(
                    OnnxFaceDetector.fromAssets(target.assets),
                    OnnxFaceEmbedder.fromAssets(target.assets))
            },
            readerFor = { directory ->
                FaceFrameReader { lease, _ ->
                    val id = Uri.parse(directory.authorizedUri(lease.media)).lastPathSegment
                        ?.toLongOrNull()
                    val spec = id?.let { specs[it] } ?: throw FaceSourceSkipped("NOT_A_FIXTURE")
                    AndroidBitmapFaceFrame(SyntheticFace.bitmap(spec))
                }
            },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            },
            faceCropDecoder = MediaStoreFaceCropDecoder(target.contentResolver),
            optInMemory = optIn
        )
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    private fun startDiscovery() {
        val emptyPage = compose.exists(hasTestTag("atlas-people-empty"), useUnmergedTree = true) &&
            compose.exists(hasText("Discover faces"), useUnmergedTree = true)
        if (emptyPage) {
            compose.tap(hasText("Discover faces"), timeoutMs = WAIT_MS) { scanShown() }
            return
        }
        compose.awaitThat("People scan line with Turn on") {
            compose.exists(hasTestTag("atlas-people-start"), useUnmergedTree = true)
        }
        compose.tap(hasTestTag("atlas-people-start"), timeoutMs = WAIT_MS) { scanShown() }
    }

    private fun scanShown(): Boolean {
        if (compose.exists(hasTestTag("atlas-people-progress-line"), useUnmergedTree = true)) return true
        val empty = compose.exists(hasTestTag("atlas-people-empty"), useUnmergedTree = true)
        return empty && !compose.exists(hasText("Discover faces"), useUnmergedTree = true)
    }

    private fun liveScanEpoch(): String? = PeopleScanWorkRuntime.acquire(target)?.use { it.epoch }

    /** As in [Hub1CNeedsSplittingJourneyTest]: drain until the live epoch reports NO_PENDING. */
    private fun drainScan(): String {
        val deadline = SystemClock.elapsedRealtime() + 60_000L
        var batches = 0
        var moves = 0
        while (true) {
            val before = liveScanEpoch()
            val result = before?.let { runBlocking { runPeopleScanBatch(target) { false } } }
            if (result == null) {
                val left = deadline - SystemClock.elapsedRealtime()
                check(left > 0) { "no scan session within 60 s (epoch moved $moves times)" }
                compose.awaitThat("a scan session within 60 s", left) { liveScanEpoch() != null }
                continue
            }
            if (result.stop == FaceBatchStop.NO_PENDING) {
                val after = liveScanEpoch()
                if (after == before) {
                    compose.waitForIdle()
                    return after
                }
                check(++moves <= 5) { "the gallery kept republishing: epoch moved $moves times" }
                continue
            }
            check(++batches <= 600) { "scan did not finish: ${result.stop}" }
        }
    }

    private companion object {
        const val PHOTOS = 6
        const val NAME = "Fictional Bea"
        const val FOLDER = "ATLAS-SELECT-P1"
        const val WAIT_MS = 60_000L
    }
}

/** The full journey (Share, Favourite, Remove in More, rotation, Back), light theme. */
@RunWith(AndroidJUnit4::class)
class PersonPageSelectionJourneyTest : PersonPageSelectionJourney(dark = false, fontScale = 1f)

/** The person selection frame in the dark theme. */
@RunWith(AndroidJUnit4::class)
class PersonPageSelectionDarkTest : PersonPageSelectionJourney(dark = true, fontScale = 1f)

/** The person selection frame at 200 percent font. */
@RunWith(AndroidJUnit4::class)
class PersonPageSelectionFont200Test : PersonPageSelectionJourney(dark = false, fontScale = 2f)
