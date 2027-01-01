package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.FaceSourceSkipped
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.OnnxFaceEmbedder
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurevisual.ImageEmbedder
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import nl.atlas.gallery.testkit.BusyLibrary
import nl.atlas.gallery.testkit.Recreate
import nl.atlas.gallery.testkit.awaitSteady
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.captureTimeoutViewport
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.visibilityProblem
import nl.atlas.gallery.testkit.leaveAndReturn
import nl.atlas.gallery.testkit.recreateMidTask
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #620 (goal #31): returning to ATLAS from recent apps must not look like a
 * rebuild. One process, the real MainActivity, the real MediaStore observer
 * and gallery publication, the real People host over an app-private test
 * database. Backgrounding is ON_PAUSE + ON_STOP and back (what the recents
 * switcher does to a live process); the cold-process case is #602 and
 * [PeopleForceStopRelaunchTest].
 *
 * Cases:
 *  (a) recents round trip with no provider change: the same gallery
 *      publication, face epoch, visual epoch and named person, zero restage;
 *  (b) one insert, then one delete, while backgrounded: People, the visual
 *      opt-in, Albums and Pictures stay readable the whole time, and only the
 *      changed row is queued (no face or visual catalogue restage);
 *  (c) a true Android photo-grant revoke. Revoking a runtime permission kills
 *      the app process, so it cannot share one instrumentation run: the
 *      `atlasGrantLossPhase` seed / verify / cleanup methods below are driven
 *      like the #31 force-stop phases, with `adb shell pm revoke` between seed
 *      and verify. Without that argument they skip.
 *
 * Invented PNGs only, on an emulator. Logs carry counts, epoch changes and
 * phases (tag ATLAS_RESUME620), never media IDs, names, faces or vectors.
 */
@RunWith(AndroidJUnit4::class)
class PeopleVisualResumeRetentionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val phase: String? =
        InstrumentationRegistry.getArguments().getString("atlasGrantLossPhase")
    private val root = File(target.noBackupFilesDir,
        if (phase == null) "atlas-ci-resume620" else "atlas-ci-grantloss620")
    private val prefsName =
        if (phase == null) "atlas-ci-resume620-opt-in" else "atlas-ci-grantloss620-opt-in"
    private val choices = PeopleOptInMemory.preferences(object : ContextWrapper(target) {
        override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences =
            target.getSharedPreferences(prefsName, mode)
    })
    private val specs = HashMap<Long, SyntheticFace.Spec>()
    /** Every MediaStore row this run wrote; all are deleted in the finally. */
    private val disposable = mutableListOf<Uri>()
    private var faces: FaceIndexStore? = null
    private var visual: VisualIndexStore? = null
    private var host: PeopleDiscoveryHost? = null

    private val emulatorOnly = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue("#620 writes disposable synthetic media only on emulators",
                    Build.HARDWARE.contains("ranchu", true) ||
                        Build.HARDWARE.contains("goldfish", true) ||
                        Build.FINGERPRINT.contains("generic", true) ||
                        Build.FINGERPRINT.contains("emulator", true))
                base.evaluate()
            }
        }
    }

    private val prepare = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val largeLibrary = description.methodName == "peopleAndUnknownFirstRowsOnLargeLibrary"
                val resumeTest = phase == null && (largeLibrary || description.methodName in setOf(
                    "recentsResumeKeepsPeopleVisualAndLibrary",
                    "leaveAndRotateKeepsPeopleAndPreviews",
                    "busyLibraryKeepsPeopleAndPreviews"))
                val grantPhase = phase != null && description.methodName == mapOf(
                    "seed" to "grantLossSeed", "verify" to "grantLossVerify",
                    "cleanup" to "grantLossCleanup")[phase]
                if (!resumeTest && !grantPhase) {
                    base.evaluate() // the method skips itself without touching fixtures
                    return
                }
                // Alone in a shard (a carried-forward run) no earlier test has
                // granted photo access. The grant-loss phases get theirs from CI.
                if (resumeTest) {
                    listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                        .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
                }
                // Each active phase owns its worker registration. The app
                // singleton and the worker provider are independent globals.
                PeopleScanWorkRuntime.clear()
                try {
                    when {
                        resumeTest -> {
                            assertTrue("a stale fixture directory could not be removed", root.deleteRecursively())
                            clearChoices()
                            insertFaceFixtures(FOLDER)
                            installHost(largeLibrary)
                        }
                        phase == "seed" -> {
                            assertTrue("The grant-loss seed must start empty", !root.exists())
                            insertFaceFixtures(GRANT_FOLDER)
                            installHost()
                        }
                        phase == "verify" -> installHost()
                    }
                    base.evaluate()
                } finally {
                    // The inner Activity rule has torn down Compose and its
                    // jobs. Our scheduler never enqueues work; explicit batches
                    // are joined synchronously. Do not pause/revoke the persisted
                    // grant-loss seed: the next process needs its saved opt-in.
                    PeopleScanWorkRuntime.clear()
                    PeopleDiscoveryHost.replaceAppForTest(null)
                    try {
                        faces?.close()
                    } finally {
                        try {
                            visual?.close()
                        } finally {
                            if (resumeTest) {
                                disposable.forEach {
                                    runCatching { target.contentResolver.delete(it, null, null) }
                                        .onFailure { error -> Log.e(TAG, "fixture media cleanup failed", error) }
                                }
                                clearChoices()
                                assertTrue("resume fixture directory removed", root.deleteRecursively())
                            }
                            assertTrue("resume fixture cleanup left a worker provider",
                                !PeopleScanWorkRuntime.installed())
                        }
                    }
                }
            }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(emulatorOnly)
        .around(S24DisplayRule()).around(prepare).around(compose)

    private fun spec(i: Int) = SyntheticFace.Spec(
        480, 480, 0.4f + 0.02f * i, 0.5f, 0.8f + 0.01f * i)

    private fun clearChoices() {
        target.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun insertFaceFixtures(folder: String) {
        assertTrue(readGalleryMediaGrant(target).images)
        root.mkdirs()
        for (i in 1..PHOTOS) {
            val uri = insertPng(folder, "IMG_RESUME620_$i.png",
                System.currentTimeMillis() - i * 86_400_000L) { SyntheticFace.bitmap(spec(i)) }
            specs[ContentUris.parseId(uri)] = spec(i)
        }
        assertEquals(PHOTOS, specs.size)
    }

    /** A plain invented PNG with no face; it scans as a skip. */
    private fun insertPlain(name: String, takenAt: Long): Uri =
        insertPng(FOLDER, name, takenAt) {
            Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(40, 120, 200))
            }
        }

    private fun insertPng(folder: String, name: String, takenAt: Long, draw: () -> Bitmap): Uri {
        val resolver = target.contentResolver
        val uri = requireNotNull(resolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/$folder/")
                put(MediaStore.Images.Media.DATE_TAKEN, takenAt)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        if (phase == null) disposable += uri
        val bitmap = draw()
        try {
            requireNotNull(resolver.openOutputStream(uri)).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
        assertEquals(1, resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null))
        return uri
    }

    private fun dbContext(file: File): Context = object : ContextWrapper(target) {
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

    private fun installHost(largeLibrary: Boolean = false) {
        root.mkdirs()
        val faceStore = FaceIndexStore(dbContext(File(root, "faces.db")))
        faces = faceStore
        val visualStore = VisualIndexStore(dbContext(File(root, "visual.db")))
        visual = visualStore
        host = PeopleDiscoveryHost(
            store = faceStore,
            faceCropDecoder = if (largeLibrary) MediaStoreFaceCropDecoder(target.contentResolver)
                else FaceCropDecoder { _, _ -> null },
            visualStore = visualStore,
            optInMemory = choices,
            photoGrantCurrent = { readGalleryMediaGrant(target).images },
            photoGrantToken = { galleryPhotoGrantToken(target) },
            inferenceFactory = {
                FaceEmbeddingPipeline.forOnnx(
                    OnnxFaceDetector.fromAssets(target.assets, scoreThreshold = 0.6f),
                    OnnxFaceEmbedder.fromAssets(target.assets))
            },
            readerFor = { directory ->
                FaceFrameReader { lease, _ ->
                    val id = Uri.parse(directory.authorizedUri(lease.media))
                        .lastPathSegment?.toLongOrNull()
                    if (largeLibrary && id != null && id >= FILLER_ID) {
                        // Run the real detector on a plain image for every synthetic filler claim.
                        return@FaceFrameReader AndroidBitmapFaceFrame(
                            Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888).apply {
                                eraseColor(Color.rgb(40, 120, 200))
                            })
                    }
                    val drawing = id?.let { specs[it] }
                        ?: throw FaceSourceSkipped("NOT_A_FIXTURE")
                    AndroidBitmapFaceFrame(SyntheticFace.bitmap(drawing))
                }
            },
            power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
            scheduler = object : PeopleScanScheduling {
                override fun start() = Unit
                override fun next() = Unit
                override fun later() = Unit
                override fun cancel() = Unit
            },
            visualEmbedderFactory = {
                object : ImageEmbedder {
                    override val modelVersion = MODEL
                    override val dimension = 8
                    override fun embed(bitmap: Bitmap): FloatArray =
                        FloatArray(8) { 0.35355338f }
                    override fun close() = Unit
                }
            },
            visualDecoderFor = { directory ->
                { media ->
                    val id = Uri.parse(directory.authorizedUri(FaceMediaKey(media.key, media.revision)))
                        .lastPathSegment?.toLongOrNull()
                    id?.let { specs[it] }?.let { SyntheticFace.bitmap(it) }
                }
            },
            visualModelVersion = MODEL,
            visualDimension = 8
        )
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    private val vm: GalleryViewModel
        get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    /** Aggregates only: what a restage would change. */
    private data class Snapshot(
        val galleryEpoch: Long,
        val galleryIncremental: Boolean,
        val galleryRows: Int,
        val faceEpoch: String?,
        val faceQueued: Int,
        val faceProcessed: Int,
        /** Processed plus skipped (a non-face photo is a typed skip). */
        val faceDone: Int,
        val faceTotal: Int,
        val visualEpoch: String?,
        val visualQueued: Int,
        val visualDone: Int,
        val visualTotal: Int,
        val named: Boolean
    )

    private fun snapshot(): Snapshot {
        val pub = vm.publishedInventory.value
        val faceEpoch = faces?.activeEpoch()
        val progress = faceEpoch?.let { faces?.progress(it) }
        val visualEpoch = choices.loadPublishedVisual()?.epoch
        val visualProgress = visualEpoch?.let { runCatching { visual?.progress(it) }.getOrNull() }
        val named = faceEpoch?.let { host?.reviewState(it)?.names?.values?.contains(NAME) } == true
        return Snapshot(
            galleryEpoch = pub.epoch, galleryIncremental = pub.incremental,
            galleryRows = pub.items.size,
            faceEpoch = faceEpoch,
            faceQueued = (progress?.pending ?: 0) + (progress?.running ?: 0),
            faceProcessed = progress?.processed ?: 0,
            faceDone = progress?.let { it.processed + it.failed } ?: 0,
            faceTotal = progress?.let { it.pending + it.running + it.processed + it.failed } ?: 0,
            visualEpoch = visualEpoch,
            visualQueued = (visualProgress?.queued ?: 0) + (visualProgress?.running ?: 0),
            visualDone = visualProgress?.done ?: 0,
            visualTotal = visualProgress?.total ?: 0,
            named = named
        )
    }

    private fun log(event: String, s: Snapshot, extra: String = "") {
        Log.i(TAG, "event=$event gallery_rows=${s.galleryRows} " +
            "gallery_incremental=${s.galleryIncremental} face_queued=${s.faceQueued} " +
            "face_processed=${s.faceProcessed} face_done=${s.faceDone} face_total=${s.faceTotal} " +
            "visual_queued=${s.visualQueued} visual_done=${s.visualDone} " +
            "visual_total=${s.visualTotal} named=${s.named} $extra".trim())
    }

    /** Opt in through the real People tab, scan, name the synthetic person, visual on. */
    private fun seedNamedPeopleAndVisual(): String {
        compose.awaitThat("Photos tab", timeoutMs = 60_000L) { has("atlas-nav-photos") }
        compose.runOnUiThread { vm.refresh() }
        compose.awaitThat("synthetic photos in gallery", timeoutMs = 60_000L) {
            vm.publishedInventory.value.items.count { it.id in specs } == PHOTOS
        }
        compose.openPeopleSection()
        compose.awaitThat("People tab", timeoutMs = 60_000L) { has("atlas-people-home") }
        compose.awaitThat("Discover faces", timeoutMs = 60_000L) {
            compose.onAllNodesWithText("Discover faces").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText("Discover faces").onFirst().performClick()
        val epoch = drainScan()
        val scanner = requireNotNull(host)
        val review = requireNotNull(scanner.reviewState(epoch))
        val group = review.clusters.unknownClusters.maxBy { it.members.size }
        val person = PersonKey("native-" + group.id.anchor.localHex)
        assertTrue("named identity persisted through the real host reducer",
            scanner.review(PeopleClusterReviewCommand(review,
                PeopleReviewAction.NameCluster(group.id, person, NAME))))
        assertTrue("visual toggle activates with synthetic fixture", scanner.setVisualIndex(true))
        assertNotNull(choices.loadPublishedVisual())
        drainScan()
        compose.awaitThat("named People tile", timeoutMs = 60_000L) { has("atlas-native-person-album") }
        return epoch
    }

    /** Runs bounded batches until faces and the visual queue are both empty. */
    private fun drainScan(): String {
        var drained: String? = null
        var batches = 0
        val fixtureStore = requireNotNull(faces)
        val fixtureHost = requireNotNull(host)
        // Discover faces starts on Dispatchers.IO. Wait for THIS host's
        // committed epoch and actual provider acquisition before any batch.
        // A non-null predecessor provider is not readiness.
        compose.awaitThat("synthetic face and visual scans drained in current fixture epoch",
            timeoutMs = 120_000L) {
            val before = committedPeopleFixtureWorkerEpoch(target, fixtureStore, fixtureHost)
                ?: return@awaitThat false
            check(++batches <= 2_000) { "scan failed to reach a stable epoch" }
            if (batches == 1) Log.i(TAG, "event=worker_fixture_ready " +
                "pid=${android.os.Process.myPid()} committed_epoch_match=true " +
                "elapsed_ms=${SystemClock.elapsedRealtime()}")
            val result = runBlocking { runPeopleScanBatch(target) { false } }
            if (result?.stop == FaceBatchStop.NO_PENDING &&
                committedPeopleFixtureWorkerEpoch(target, fixtureStore, fixtureHost) == before) {
                val progress = faces?.progress(before)
                val visualEpoch = choices.loadPublishedVisual()?.epoch
                val visualQueued = visualEpoch?.let { visual?.progress(it) }
                    ?.let { it.queued + it.running } ?: 0
                if (progress != null && progress.processed >= PHOTOS && visualQueued == 0)
                    drained = before
            }
            drained != null
        }
        return requireNotNull(drained)
    }

    /** Waits until no gallery publication happened for [quietMs]. */
    private fun awaitGalleryQuiet(quietMs: Long = 2_000L) {
        var epoch = vm.publishedInventory.value.epoch
        var since = SystemClock.elapsedRealtime()
        compose.awaitThat("no gallery publication for $quietMs ms", timeoutMs = 30_000L) {
            val now = vm.publishedInventory.value.epoch
            if (now != epoch || vm.busy.value) {
                epoch = now; since = SystemClock.elapsedRealtime()
                false
            } else SystemClock.elapsedRealtime() - since >= quietMs
        }
    }

    private fun background() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    }

    private fun foreground() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    /**
     * From the moment ON_RESUME returns until [settled], sample what People,
     * the visual panel and the library can read. Returns readable gaps.
     */
    private class Gaps {
        var samples = 0
        var peopleUnreadable = 0
        var namedMissing = 0
        var visualOptInOff = 0
        var visualTotalUnknown = 0
        var libraryEmpty = 0
        var faceEpochChanges = 0
        override fun toString() = "samples=$samples people_unreadable=$peopleUnreadable " +
            "named_missing=$namedMissing visual_optin_off=$visualOptInOff " +
            "visual_total_unknown=$visualTotalUnknown library_empty=$libraryEmpty " +
            "face_epoch_changes=$faceEpochChanges"
    }

    private fun sampleUntil(label: String, timeoutMs: Long, settled: (Snapshot) -> Boolean): Pair<Snapshot, Gaps> {
        val gaps = Gaps()
        var lastEpoch: String? = faces?.activeEpoch()
        var last: Snapshot? = null
        compose.awaitThat(label, timeoutMs) {
            val s = snapshot()
            gaps.samples++
            if (s.faceEpoch == null) gaps.peopleUnreadable++
            if (!s.named) gaps.namedMissing++
            if (s.faceEpoch != null && s.faceEpoch != lastEpoch) gaps.faceEpochChanges++
            lastEpoch = s.faceEpoch ?: lastEpoch
            val status = host?.visualStatus(s.faceEpoch)
            if (status?.enabled != true) gaps.visualOptInOff++
            if (status?.total == null) gaps.visualTotalUnknown++
            if (vm.publishedInventory.value.items.count { it.id in specs } < PHOTOS) gaps.libraryEmpty++
            last = s
            settled(s)
        }
        return requireNotNull(last) to gaps
    }

    /** First frame after resume on People: never "No people" or "Discover faces". */
    private fun assertPeopleFirstFrame(label: String): Long {
        val started = SystemClock.elapsedRealtime()
        val seen = linkedSetOf<String>()
        try {
            compose.awaitThat("$label: named People after resume", FIRST_PEOPLE_MS) {
                if (has("atlas-people-empty")) seen += "No people"
                if (compose.onAllNodesWithText("Discover faces").fetchSemanticsNodes()
                        .isNotEmpty()) seen += "Discover faces"
                has("atlas-native-person-album")
            }
        } catch (error: AssertionError) {
            throw AssertionError("$label: named People not shown within $FIRST_PEOPLE_MS ms; " +
                "states seen: $seen", error)
        }
        assertTrue("$label: People showed a not-started state: $seen", seen.isEmpty())
        return SystemClock.elapsedRealtime() - started
    }

    private fun assertLibraryReadable(label: String) {
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        compose.awaitThat("$label Photos grid", timeoutMs = 60_000L) { has("atlas-timeline-grid") }
        compose.onNodeWithTag("atlas-first-scan").assertDoesNotExist()
        compose.openAlbumsSection()
        compose.awaitThat("$label Albums first frame", timeoutMs = 60_000L) { has("atlas-album-card") }
        compose.openPeopleSection()
        compose.awaitThat("$label People again", timeoutMs = 60_000L) { has("atlas-native-person-album") }
    }

    @Test fun recentsResumeKeepsPeopleVisualAndLibrary() {
        assumeTrue("grant-loss phases run only their own methods", phase == null)
        seedNamedPeopleAndVisual()
        awaitGalleryQuiet()
        val seeded = snapshot()
        // A plain photo that case (b) deletes while backgrounded.
        val doomed = insertPlain("IMG_RESUME620_FILLER.png", System.currentTimeMillis() - 400_000_000L)
        val doomedId = ContentUris.parseId(doomed)
        compose.awaitThat("filler photo published", timeoutMs = 60_000L) {
            vm.publishedInventory.value.items.any { it.id == doomedId }
        }
        // It joins both catalogues as a skipped row (no face, not a fixture).
        // Wait for the People host's own publication of it, not only the
        // gallery's: drainScan alone can finish on the previous epoch, and
        // the late filler publication then looked like a restage in (a)
        // (run 44634551934, shard 0).
        compose.awaitThat("filler staged in the face and visual catalogues", timeoutMs = 60_000L) {
            val now = snapshot()
            now.faceTotal == seeded.faceTotal + 1 && now.visualTotal == seeded.visualTotal + 1
        }
        drainScan()
        awaitGalleryQuiet()
        val base = snapshot()
        log("baseline", base)
        assertTrue("baseline named person", base.named)
        assertTrue("baseline face scan complete", base.faceProcessed >= PHOTOS)
        assertTrue("baseline visual complete", base.visualDone >= PHOTOS)
        assertTrue("baseline visual opt-in", choices.loadVisual())

        // (a) Recents round trip, nothing changed in MediaStore.
        background()
        foreground()
        val firstA = assertPeopleFirstFrame("(a)")
        awaitGalleryQuiet()
        val (a, gapsA) = sampleUntil("(a)", 5_000L) { true }
        log("resume_unchanged", a, "first_named_ms=$firstA gallery_publications=" +
            "${a.galleryEpoch - base.galleryEpoch} $gapsA")
        assertTrue("(a) a resume with no provider change must not run a full gallery rescan " +
            "(publications=${a.galleryEpoch - base.galleryEpoch})",
            a.galleryEpoch == base.galleryEpoch || a.galleryIncremental)
        assertEquals("(a) gallery rows", base.galleryRows, a.galleryRows)
        assertEquals("(a) the face catalogue must not restage", base.faceEpoch, a.faceEpoch)
        assertEquals("(a) no face row requeued", base.faceQueued, a.faceQueued)
        assertEquals("(a) face processed rows", base.faceProcessed, a.faceProcessed)
        assertEquals("(a) face done rows", base.faceDone, a.faceDone)
        assertEquals("(a) the visual catalogue must not restage", base.visualEpoch, a.visualEpoch)
        assertEquals("(a) visual done rows", base.visualDone, a.visualDone)
        assertTrue("(a) named person", a.named)
        assertLibraryReadable("(a)")

        // (b1) One insert while backgrounded.
        background()
        val added = insertPlain("IMG_RESUME620_ADDED.png", System.currentTimeMillis())
        val addedId = ContentUris.parseId(added)
        foreground()
        val firstB1 = assertPeopleFirstFrame("(b1)")
        val (b1, gapsB1) = sampleUntil("(b1) insert reaches People", 30_000L) {
            it.faceTotal == base.faceTotal + 1 && it.visualTotal == base.visualTotal + 1 &&
                vm.publishedInventory.value.items.any { r -> r.id == addedId }
        }
        log("resume_insert", b1, "first_named_ms=$firstB1 gallery_publications=" +
            "${b1.galleryEpoch - a.galleryEpoch} $gapsB1")
        assertEquals("(b1) People must stay readable while the insert publishes", 0,
            gapsB1.peopleUnreadable)
        assertEquals("(b1) the named person must stay readable", 0, gapsB1.namedMissing)
        assertEquals("(b1) the visual opt-in must stay on", 0, gapsB1.visualOptInOff)
        assertEquals("(b1) the visual status total must stay readable", 0,
            gapsB1.visualTotalUnknown)
        assertEquals("(b1) Pictures must keep every fixture", 0, gapsB1.libraryEmpty)
        assertEquals("(b1) only the inserted face row is queued, no restage",
            base.faceQueued + 1, b1.faceQueued)
        assertEquals("(b1) processed face rows survive", base.faceProcessed, b1.faceProcessed)
        assertEquals("(b1) done face rows survive", base.faceDone, b1.faceDone)
        assertEquals("(b1) only the inserted visual row is queued",
            base.visualQueued + 1, b1.visualQueued)
        assertEquals("(b1) visual rows survive", base.visualDone, b1.visualDone)
        assertLibraryReadable("(b1)")
        drainScan()
        val afterB1 = snapshot()

        // (b2) One delete while backgrounded.
        background()
        assertEquals(1, target.contentResolver.delete(doomed, null, null))
        disposable.remove(doomed)
        foreground()
        val firstB2 = assertPeopleFirstFrame("(b2)")
        val (b2, gapsB2) = sampleUntil("(b2) delete reaches People", 30_000L) {
            it.faceTotal == afterB1.faceTotal - 1 && it.visualTotal == afterB1.visualTotal - 1 &&
                vm.publishedInventory.value.items.none { r -> r.id == doomedId }
        }
        log("resume_delete", b2, "first_named_ms=$firstB2 gallery_publications=" +
            "${b2.galleryEpoch - afterB1.galleryEpoch} $gapsB2")
        assertEquals("(b2) People must stay readable while the delete publishes", 0,
            gapsB2.peopleUnreadable)
        assertEquals("(b2) the named person must stay readable", 0, gapsB2.namedMissing)
        assertEquals("(b2) the visual opt-in must stay on", 0, gapsB2.visualOptInOff)
        assertEquals("(b2) the visual status total must stay readable", 0,
            gapsB2.visualTotalUnknown)
        assertEquals("(b2) Pictures must keep every fixture", 0, gapsB2.libraryEmpty)
        assertEquals("(b2) a delete queues no face row", afterB1.faceQueued, b2.faceQueued)
        assertEquals("(b2) processed face rows survive", afterB1.faceProcessed, b2.faceProcessed)
        assertEquals("(b2) only the deleted face row goes", afterB1.faceDone - 1, b2.faceDone)
        assertEquals("(b2) a delete queues no visual row", afterB1.visualQueued, b2.visualQueued)
        assertEquals("(b2) only the deleted visual row goes", afterB1.visualDone - 1, b2.visualDone)
        assertLibraryReadable("(b2)")
    }

    /**
     * REAL-USE-1 (#1925), autodev#2281: the owner left People and came back,
     * or turned the phone, and the person previews were gone or slow. People
     * and a person page are left with Home and come back from the launcher,
     * and the real MainActivity is recreated by rotation. Each time the named
     * person and drawn previews (pixels, not just nodes) must be there.
     *
     * This journey does not prove the busy-library case:
     * [busyLibraryKeepsPeopleAndPreviews] (#1805) covers People while the
     * library churns.
     */
    @Test fun leaveAndRotateKeepsPeopleAndPreviews() {
        assumeTrue("grant-loss phases run only their own methods", phase == null)
        seedNamedPeopleAndVisual()
        awaitGalleryQuiet()
        leaveAndRotateJourney(busy = null)
    }

    private fun leaveAndRotateJourney(busy: BusyLibrary?) {
        if (busy != null) {
            compose.awaitThat(busy, "the busy library is writing", 60_000L) { busy.mediaStoreWrites >= 20 }
        }
        compose.openPeopleSection()
        assertPeoplePreviews("People", busy)

        // A person page, left with Home and back from the launcher.
        compose.awaitSteady(hasTestTag("atlas-native-person-album"))
        compose.tap(hasTestTag("atlas-native-person-album"))
        assertPersonPagePreviews("person page", busy)
        val leftPerson = compose.leaveAndReturn()
        log("real_use_leave_person", snapshot(), "$leftPerson ${busy?.report() ?: "library idle"}")
        assertPersonPagePreviews("person page after leave and return", busy)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

        // The People list, left and back, then rotated (a new MainActivity).
        assertPeoplePreviews("People after Back", busy)
        val leftPeople = compose.leaveAndReturn()
        assertPeopleFirstFrame("(real-use leave) $leftPeople")
        assertPeoplePreviews("People after leave and return", busy)
        val rotated = compose.recreateMidTask(Recreate.ROTATION)
        log("real_use_rotate_people", snapshot(), "$rotated ${busy?.report() ?: "library idle"}")
        assertPeopleFirstFrame("(real-use rotation) $rotated")
        assertPeoplePreviews("People after rotation", busy)
        compose.awaitSteady(hasTestTag("atlas-native-person-album"))
        compose.tap(hasTestTag("atlas-native-person-album"))
        assertPersonPagePreviews("person page after rotation", busy)
    }

    /** [awaitThat] with the busy library's report on a timeout when one runs. */
    private fun awaitPreview(busy: BusyLibrary?, label: String, condition: () -> Boolean) {
        if (busy != null) compose.awaitThat(busy, label, 30_000L, condition)
        else compose.awaitThat(label, 30_000L, condition)
    }

    private val fixturePreview = hasContentDescription("IMG_RESUME620_", substring = true)

    /** The named person's recent-photo strip shows at least one drawn fixture. */
    private fun assertPeoplePreviews(label: String, busy: BusyLibrary?) {
        try {
            awaitPreview(busy, "$label: named person with a drawn preview") {
                has("atlas-native-person-album") && anyDrawn(fixturePreview)
            }
        } catch (timeout: AssertionError) {
            throw AssertionError("${timeout.message}; ${captureFailureReport()}", timeout)
        }
    }

    /** The person page is open and shows at least one drawn fixture tile. */
    private fun assertPersonPagePreviews(label: String, busy: BusyLibrary?) {
        try {
            awaitPreview(busy, "$label: person page with a drawn photo") {
                has("atlas-person-page") && specs.keys.any { id ->
                    anyDrawn(hasTestTag("atlas-timeline-media-$id"))
                }
            }
        } catch (timeout: AssertionError) {
            throw AssertionError("${timeout.message}; ${captureFailureReport()}", timeout)
        }
    }

    /** A node matching [matcher] that is whole on screen and not one flat colour (a drawn face). */
    /** The last capture refusal per preview, kept whole for the timeout message and the log. */
    private val captureFailures = linkedMapOf<String, String>()

    private fun anyDrawn(matcher: androidx.compose.ui.test.SemanticsMatcher): Boolean {
        val nodes = compose.onAllNodes(matcher, useUnmergedTree = true)
        val count = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size
        return (0 until count).any { drawn(nodes[it], "${matcher.description}[$it]") }
    }

    /**
     * Whether the node shows a drawn face (three or more colours on an 8x8
     * sample). A capture that throws (cut off, gone mid-capture) is retried by
     * the caller's wait; its full exception is logged and kept for the timeout.
     */
    private fun drawn(node: SemanticsNodeInteraction, what: String): Boolean = try {
        val pixels = node.captureWhole().toPixelMap()
        val colours = HashSet<Int>()
        for (y in 0 until pixels.height step maxOf(1, pixels.height / 8))
            for (x in 0 until pixels.width step maxOf(1, pixels.width / 8))
                colours += pixels[x, y].hashCode()
        captureFailures.remove(what)
        colours.size >= 3
    } catch (failure: Throwable) {
        val trace = android.util.Log.getStackTraceString(failure)
        if (captureFailures[what] != trace) android.util.Log.w(TAG, "preview capture $what failed: $trace")
        captureFailures[what] = trace
        false
    }

    private fun captureFailureReport(): String =
        if (captureFailures.isEmpty()) "no capture failures"
        else "capture failures: " + captureFailures.entries.joinToString(" || ") { (k, v) -> "$k: $v" }

    /**
     * #2478 / #1805. Only the six newest rows need real PNGs. Give the
     * remaining catalogue rows distinct, volume-correct MediaStore keys.
     * The fixture reader supplies their plain pixels on demand.
     */
    private fun seedLargePeopleLibrary(): String {
        compose.awaitThat("Pictures with all six portraits", 60_000L) {
            has("atlas-timeline-grid") && vm.publishedInventory.value.items.count { it.id in specs } == PHOTOS
        }
        awaitGalleryQuiet()
        val gallery = vm
        val current = gallery.publishedInventory.value
        val portraits = current.items.filter { it.id in specs }
        assertEquals(PHOTOS, portraits.size)
        val oldest = portraits.minBy { it.takenAtMillis }
        val prefix = oldest.uri.substringBeforeLast('/')
        val rows = List(150_000) { index ->
            if (index < PHOTOS) portraits[index] else {
                val id = FILLER_ID + index
                oldest.copy(id = id, uri = "$prefix/$id", name = "FILLER.png",
                    takenAtMillis = oldest.takenAtMillis - index * 1_000L)
            }
        }
        val publication = GalleryPublishedInventory(current.epoch + 1, rows, readGalleryMediaGrant(target))
        // Use the ViewModel's publication fence without inserting 150k files
        // or writing the synthetic catalogue to the on-disk gallery cache.
        val publish = GalleryViewModel::class.java.getDeclaredMethod(
            "publish", GalleryPublishedInventory::class.java).apply { isAccessible = true }
        compose.runOnUiThread { publish.invoke(gallery, publication) }
        compose.waitForIdle()
        val scanner = requireNotNull(host)
        val store = requireNotNull(faces)
        scanner.start(publication.epoch.toString(), MediaRecordFaceView(rows))
        val epoch = requireNotNull(committedPeopleFixtureWorkerEpoch(target, store, scanner))
        assertEquals(rows.size, requireNotNull(store.progress(epoch)).pending)

        // As in PeopleNavJourneyTest, answer the first claims with deterministic
        // embeddings. Two named pairs and one reviewable pair, without visiting
        // either timed destination or relying on detector similarity.
        repeat(PHOTOS) { index ->
            val lease = requireNotNull(store.claim(epoch))
            val vector = FloatArray(SFaceModel.DIMENSION) { if (it == index / 2) 1f else 0f }
            check(store.completeEmbeddings(lease, listOf(IndexedFaceBox(0.25f, 0.2f, 0.75f, 0.8f)),
                listOf(vector), SFaceModel.EMBEDDER_VERSION))
        }
        check(store.materializeClusters(epoch))
        repeat(2) { index ->
            val state = requireNotNull(scanner.reviewState(epoch))
            val group = state.clusters.unknownClusters.first()
            val person = PersonKey("native-" + group.id.anchor.localHex)
            check(scanner.review(PeopleClusterReviewCommand(state,
                PeopleReviewAction.NameCluster(group.id, person, if (index == 0) NAME else "$NAME Two"))))
        }
        val review = requireNotNull(scanner.reviewState(epoch))
        assertEquals(2, review.names.size)
        assertEquals(2, review.clusters.unknownClusters.single().members.size)
        log("people_open_fixture", snapshot(), "named_people=2 unknown_faces=2 png=6x480x480")
        return epoch
    }

    @Test fun secondAlbumCannotMaskAMissingFirstCover() {
        assumeTrue(phase == null)
        val portrait = SyntheticFace.bitmap(spec(1)).asImageBitmap()
        val showFirst = androidx.compose.runtime.mutableStateOf(true)
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                Row {
                    repeat(2) { index ->
                        Box(Modifier.size(80.dp).testTag("atlas-native-person-album")) {
                            if (index == 1 || showFirst.value) Image(portrait, "IMG_RESUME620_$index.png")
                        }
                    }
                }
            }
        }
        assertNull(firstPortrait(false))
        compose.runOnIdle { showFirst.value = false }
        val failure = assertThrows(AssertionError::class.java) {
            requirePortrait("people_scanning", 1, probe = { firstPortrait(false, this) }, diagnose = { _, _ -> })
        }
        assertTrue(failure.message.orEmpty().contains("sample=1 reason=missing_fixture"))
    }

    @Test fun scanSampleFailsOnBlankCaptureOrCaptureTimeout() {
        assumeTrue(phase == null)
        val blank = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val timeout = AssertionError("Failed waiting for PixelCopy: injected")
        val diagnostic = IllegalStateException("diagnostic capture failed")
        for (cause in listOf(null, timeout)) {
            var polls = 0
            val failure = assertThrows(AssertionError::class.java) {
                compose.awaitThat("one retention sample") {
                    polls++
                    requirePortrait("people_scanning", 3, probe = {
                        if (cause != null) {
                            stage = "capture"
                            throw cause
                        }
                        inspect(blank)
                    }, diagnose = { _, _ -> throw diagnostic })
                    true
                }
            }
            assertEquals(1, polls)
            assertTrue(failure.message.orEmpty().contains("step=people_scanning sample=3"))
            assertTrue(failure.message.orEmpty().contains(
                if (cause == null) "blank_capture" else "capture_exception"))
            assertSame(cause, failure.cause)
            assertSame(diagnostic, failure.suppressed.single())
        }
    }

    private class PortraitSample {
        var geometry = "no tile"
        var capture: Bitmap? = null
        var pixel = "unavailable"
        var stage = "semantics"

        fun inspect(bitmap: Bitmap): String? {
            capture = bitmap
            stage = "pixels"
            val x = bitmap.width / 2
            val y = bitmap.height / 2
            val centre = bitmap.getPixel(x, y)
            pixel = "${bitmap.width}x${bitmap.height} centre=($x,$y) argb=${Integer.toHexString(centre)}"
            if (bitmap.getPixel(0, 0) == centre) {
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                if (pixels.all { it == centre }) return "blank_capture"
            }
            return if (Color.red(centre) - Color.blue(centre) > 40 && Color.blue(centre) > 80) null
                else "unexpected_pixel"
        }
    }

    private fun firstPortrait(unknown: Boolean, sample: PortraitSample = PortraitSample()): String? {
        // Select the row before looking for a fixture. A later album's photo
        // must never stand in for the first album's missing cover.
        val row = if (unknown) hasTestTag("atlas-group-face-1") and
            hasAnyAncestor(hasTestTag("atlas-unknown-faces-page"))
        else hasTestTag("atlas-native-person-album")
        val first = compose.onAllNodes(row, useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()
            ?: return "missing_row"
        fun geometry(node: SemanticsNode) =
            "id=${node.id} placed=${node.layoutInfo.isPlaced} size=${node.size} bounds=${node.boundsInRoot}"
        sample.geometry = "row=${geometry(first)}"
        val fixture = if (unknown) hasTestTag("atlas-face-crop") else fixturePreview
        fun find(node: SemanticsNode): SemanticsNode? =
            if (fixture.matches(node)) node else node.children.firstNotNullOfOrNull { find(it) }
        val image = compose.runOnUiThread { find(first) } ?: run {
            val crop = compose.runOnUiThread {
                hasAnyDescendant(hasTestTag("atlas-face-crop")).matches(first)
            }
            return "missing_fixture crop=$crop"
        }
        // The decoded Unknown crop bleeds 3 dp beyond its tile. Check the tile.
        val tile = if (unknown) first else image
        sample.geometry += " image=${geometry(image)}"
        if (!tile.layoutInfo.isPlaced) return "unplaced"
        tile.visibilityProblem()?.let { return "clipped $it" }
        sample.stage = "capture"
        val targetTile = SemanticsMatcher("same portrait tile") { it.id == tile.id }
        return sample.inspect(compose.onNode(targetTile, useUnmergedTree = true)
            .captureWhole().asAndroidBitmap())
    }

    // awaitThat treats a slow PixelCopy as another poll. Once drawn, every
    // sample is mandatory, including a capture that timed out.
    private fun requirePortrait(
        step: String, index: Int, probe: PortraitSample.() -> String?,
        diagnose: (PortraitSample, AssertionError) -> Unit
    ) {
        val sample = PortraitSample()
        val result = runCatching { sample.probe() }
        val cause = result.exceptionOrNull()
        val reason = result.getOrElse { "${sample.stage}_exception" } ?: return
        val failure = AssertionError("event=portrait_failure step=$step sample=$index reason=$reason " +
            "${sample.geometry} pixel=${sample.pixel}", cause)
        try {
            diagnose(sample, failure)
        } catch (secondary: Throwable) {
            failure.addSuppressed(secondary)
        }
        throw failure
    }

    // The shard retains per-test logcat. Keep failed samples out of the
    // declared return PNGs and identify a later viewport as context only.
    private fun logPortraitCapture(key: String, sample: PortraitSample) {
        val source = if (sample.capture == null) "followup_viewport" else "sample_tile"
        val bitmap = sample.capture ?: compose.onRoot().captureTimeoutViewport().asAndroidBitmap()
        val png = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, png)) { "PNG compression failed for $source" }
        val bytes = png.toByteArray()
        val parts = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP).chunked(3000)
        parts.forEachIndexed { index, part ->
            val written = Log.i(TAG, "event=portrait_png $key source=$source bytes=${bytes.size} " +
                "part=${index + 1}/${parts.size} $part")
            check(written > 0) { "logcat write failed: $written at part ${index + 1}/${parts.size}" }
        }
    }

    // Saved as declared evidence files, not logcat lines: logd dropped the end
    // of the second capture and the event line after it.
    private fun saveReturn(name: String) {
        val png = ByteArrayOutputStream()
        check(compose.onRoot().captureWhole().asAndroidBitmap()
            .compress(Bitmap.CompressFormat.PNG, 100, png))
        writeUiEvidenceFile(uiEvidenceDisplayName(name), png.toByteArray())
    }

    @Test fun peopleAndUnknownFirstRowsOnLargeLibrary() {
        assumeTrue(phase == null)
        val epoch = seedLargePeopleLibrary()
        val scanner = requireNotNull(host)
        val store = requireNotNull(faces)
        val grant = requireNotNull(galleryPhotoGrantToken(target))
        val batches = AtomicInteger()
        val times = linkedMapOf<String, Long>()
        val marker = "people_open_start ${SystemClock.elapsedRealtime()}"
        Log.i(TAG, marker)

        fun open(unknown: Boolean, visit: String) {
            val label = (if (unknown) "unknown" else "people") + "_$visit"
            val entry = if (unknown) hasTestTag("atlas-people-review") and hasClickAction()
                else hasTestTag("atlas-collections-category-people")
            if (!unknown) {
                compose.tap(hasTestTag("atlas-nav-albums")) { has("atlas-collections-landing") }
                compose.onNodeWithTag("atlas-collections-list").performScrollToNode(entry)
                compose.liftAboveNavPill(entry, "atlas-collections-list")
            }
            compose.awaitThat("$label entry", 60_000L) { compose.exists(entry) }
            val budget = if (visit == "first") 1_000L else 100L
            // Time the navigation callback itself, excluding entry lookup and scrolling.
            var start = 0L
            compose.onNode(entry).performSemanticsAction(SemanticsActions.OnClick) { click ->
                start = SystemClock.elapsedRealtime()
                check(click())
            }
            // Wall-clock upper bound including Compose synchronization and
            // pixel readback. A page tag or a loading arc cannot end the wait.
            compose.awaitThat("$label first drawn portrait", 60_000L) { firstPortrait(unknown) == null }
            val elapsed = SystemClock.elapsedRealtime() - start
            times[label] = elapsed
            Log.i(TAG, "event=first_photo step=$label elapsedMs=$elapsed budgetMs=$budget " +
                "withinBudget=${elapsed <= budget}")
            if (visit == "scanning") {
                val version = scanner.changes.value
                val before = batches.get()
                var samples = 0
                compose.awaitThat("$label remains drawn across a scan refresh", 60_000L) {
                    val loading = if (unknown) "atlas-review-scope-pending" else "atlas-people-restoring"
                    requirePortrait(label, samples, probe = {
                        firstPortrait(unknown, this) ?: run {
                            stage = "loading"
                            if (has(loading)) "returned_to_loading $loading" else null
                        }
                    }, diagnose = { sample, failure ->
                        val key = "step=$label sample=$samples"
                        Log.e(TAG, "event=scan_state $key version=$version->${scanner.changes.value} " +
                            "batches=$before->${batches.get()} epoch=$epoch")
                        runCatching { logPortraitCapture(key, sample) }.onFailure(failure::addSuppressed)
                        runCatching {
                            val held = compose.runOnUiThread {
                                ViewModelProvider(compose.activity)[PeopleDisplayModel::class.java].frame
                            }
                            Log.e(TAG, "event=scan_snapshot $key held_people=${held?.roster?.people?.size} " +
                                "held_strips=${held?.strips?.size} ${snapshot()}")
                        }.onFailure(failure::addSuppressed)
                        failure.stackTraceToString().chunked(900).forEach { Log.e(TAG, it) }
                    })
                    samples++
                    samples >= 3 && scanner.changes.value > version && batches.get() > before
                }
                Log.i(TAG, "event=retained step=$label samples=$samples batches=${batches.get()}")
                saveReturn(if (unknown) "unknown-scan-return.png" else "people-scan-return.png")
            }
            assertEquals(grant, galleryPhotoGrantToken(target))
            assertEquals(150_000, vm.publishedInventory.value.items.size)
            assertEquals(epoch, store.activeEpoch())
        }

        fun visitBoth(visit: String) {
            open(false, visit)
            open(true, visit)
        }
        fun pictures() {
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.awaitThat("back from Unknown faces") { has("atlas-people-home") }
            compose.tap(hasTestTag("atlas-nav-photos")) { has("atlas-timeline-grid") }
        }
        visitBoth("first")
        pictures()
        visitBoth("pictures")
        pictures()
        runBlocking {
            val scan = launch(Dispatchers.IO) {
                while (isActive) {
                    val result = runPeopleScanBatch(target) { !isActive }
                    if (result != null && result.stepsAttempted > 0) batches.incrementAndGet()
                    else delay(100)
                }
            }
            try {
                compose.awaitThat("worker consuming the 150k catalogue", 60_000L) {
                    batches.get() > 0 && requireNotNull(store.progress(epoch)).pending < 150_000 - PHOTOS
                }
                visitBoth("scanning")
            } finally {
                scan.cancelAndJoin()
            }
        }
        val slowest = times.maxBy { it.value }
        Log.i(TAG, "event=slowest step=${slowest.key} elapsedMs=${slowest.value} parent=1805")
        // The shard prints this test's tag. Include production timings from
        // this process and journey only, even when the suite log rotates later.
        val command = "logcat -d --pid=${android.os.Process.myPid()} -v raw -s $TAG:I AtlasPerf:I"
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().useLines { lines ->
            lines.dropWhile { it != marker }.filter {
                it.startsWith("people.nativeStrips ") || it.startsWith("people.reviewPage ")
            }.forEach { Log.i(TAG, "AtlasPerf $it") }
        }
    }

    @Test fun busyLibraryKeepsPeopleAndPreviews() {
        assumeTrue(phase == null)
        seedNamedPeopleAndVisual()
        awaitGalleryQuiet()
        val preview = hasContentDescription("IMG_RESUME620_", substring = true) and
            hasAnyAncestor(hasTestTag("atlas-native-person-album"))
        fun hasPreview() = compose.onAllNodes(preview, useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
        // Raw state for a failure: aggregates, epochs and screen tags only.
        fun state(): String {
            val held = ViewModelProvider(compose.activity)[PeopleDisplayModel::class.java].frame
            val status = host?.status(vm.publishedInventory.value.epoch.toString())
            return "${snapshot()} held_epoch=${held?.roster?.permissionEpoch} " +
                "held_people=${held?.roster?.people?.size} held_strips=${held?.strips?.size} " +
                "status_people_epoch=${status?.people?.permissionEpoch} " +
                "status_pending=${status?.peoplePending} status_phase=${status?.ui?.phase} " +
                "status_display=${status?.displayEpoch} " +
                "restoring=${has("atlas-people-restoring")} screen=${has("atlas-people-screen")}"
        }
        fun checkFrame() {
            if (!has("atlas-native-person-album")) fail("named person disappeared: ${state()}")
            if (!hasPreview()) fail("named person's strip disappeared: ${state()}")
            if (compose.onAllNodesWithText("No photo previews").fetchSemanticsNodes().isNotEmpty())
                fail("No photo previews shown: ${state()}")
        }
        fun awaitDrawnPreview() {
            compose.awaitThat("synthetic face drawn in the named strip") {
                checkFrame()
                val bitmap = compose.onAllNodes(preview, useUnmergedTree = true)
                    .onFirst().captureWhole().asAndroidBitmap()
                // The invented portrait has a warm centre. A neutral loading
                // tile has the same semantics, but cannot satisfy this check.
                val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                Color.red(pixel) - Color.blue(pixel) > 40
            }
        }
        compose.awaitThat("seeded People strip") { hasPreview() }
        awaitDrawnPreview()
        val baseline = vm.publishedInventory.value.epoch
        compose.tap(hasTestTag("atlas-nav-photos")) { has("atlas-timeline-grid") }
        runBlocking {
            val returning = CompletableDeferred<Unit>()
            val writes = launch(Dispatchers.IO) {
                val rows = ArrayDeque<Uri>()
                repeat(120) { i ->
                    rows.addLast(insertPlain("BUSY_$i.png", System.currentTimeMillis()))
                    if (i % 20 == 19) delay(250)
                }
                returning.await()
                repeat(20) { i ->
                    val old = rows.removeFirst()
                    assertEquals(1, target.contentResolver.delete(old, null, null))
                    disposable.remove(old)
                    rows.addLast(insertPlain("CHURN_$i.png", System.currentTimeMillis()))
                    delay(250)
                }
            }
            compose.awaitThat("new publication with work queued", 60_000L) {
                val store = requireNotNull(faces)
                vm.publishedInventory.value.epoch > baseline &&
                    (store.activeEpoch()?.let { store.progress(it)?.pending } ?: 0) > 0
            }
            compose.tap(hasTestTag("atlas-nav-albums")) { has("atlas-collections-landing") }
            returning.complete(Unit)
            val scan = launch(Dispatchers.IO) {
                do {
                    val result = runPeopleScanBatch(target) { false }
                    if (result == null || result.stepsAttempted == 0) delay(100)
                } while (writes.isActive)
            }
            compose.openCollectionsCategory("people", hasTestTag("atlas-people-screen"))
            awaitDrawnPreview()
            val png = ByteArrayOutputStream()
            check(compose.onRoot().captureWhole().asAndroidBitmap()
                .compress(Bitmap.CompressFormat.PNG, 100, png))
            writeUiEvidenceFile(uiEvidenceDisplayName("people-busy-return.png"), png.toByteArray())
            compose.activityRule.scenario.recreate()
            compose.awaitThat("People after recreation") { has("atlas-people-screen") }
            awaitDrawnPreview()
            compose.awaitThat("library churn and scan complete", 60_000L) {
                checkFrame()
                writes.isCompleted && scan.isCompleted
            }
        }
        // The last churn write still publishes after the writer ends. Its
        // restage runs in a non-cancellable IO block that outlives the
        // Activity and reinstalls the worker provider after the fixture's
        // clear() (run 50715067954, shard 3: "cleanup left a worker
        // provider"; its logcat shows publication_done published=true 47 ms
        // after the failure, each restage taking 2.2-2.5 s). No gallery
        // publication for longer than one restage, then drain under its epoch.
        awaitGalleryQuiet(quietMs = 5_000L)
        drainScan()
        checkFrame()
    }

    // (c) True Android grant loss across `adb shell pm revoke` (see class doc).

    @Test fun grantLossSeed() {
        assumeTrue(phase == "seed")
        seedNamedPeopleAndVisual()
        log("grant_seed", snapshot())
    }

    @Test fun grantLossVerify() {
        assumeTrue(phase == "verify")
        assertTrue("the verify phase needs the photo grant revoked",
            !readGalleryMediaGrant(target).images)
        // The app itself must notice the revoke on launch: the opt-in and both
        // published scopes go, so a later re-grant cannot silently revive them.
        // revoke() clears the opt-in, the face scope, the visual scope and
        // the visual opt-in in separate commits on the host's thread; wait for
        // all of them (run 44650410219 read between the second and the third).
        compose.awaitThat("the launch under a revoked grant drops the People opt-in, " +
            "its published face and visual scopes and the visual opt-in", timeoutMs = 15_000L) {
            assertTrue("a revoked grant showed a named person", !has("atlas-native-person-album"))
            choices.load() == null && choices.loadPublished() == null &&
                choices.loadPublishedVisual() == null && !choices.loadVisual()
        }
        compose.waitForIdle()
        assertTrue("a revoked grant showed a named person", !has("atlas-native-person-album"))
        assertTrue("no photo may stay visible after revoke",
            vm.publishedInventory.value.items.none { !it.isVideo })
        assertNull("no face catalogue may stay readable", faces?.activeEpoch())
        Log.i(TAG, "event=grant_verify hidden=true")
    }

    @Test fun grantLossCleanup() {
        assumeTrue(phase == "cleanup")
        val matches = GalleryRepository(target).load().filter {
            it.relativePath == "Pictures/$GRANT_FOLDER/" && it.name.startsWith("IMG_RESUME620_")
        }
        matches.forEach { row ->
            assertEquals("only the exact invented fixture may be deleted", 1,
                target.contentResolver.delete(Uri.parse(row.uri), null, null))
        }
        clearChoices()
        root.deleteRecursively()
    }

    private fun has(tag: String): Boolean =
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val TAG = "ATLAS_RESUME620"
        const val PHOTOS = 6
        const val FILLER_ID = 4_000_000_000L
        const val FIRST_PEOPLE_MS = 8_000L
        const val FOLDER = "ATLAS-Resume620"
        const val GRANT_FOLDER = "ATLAS-GrantLoss620"
        const val NAME = "Synthetic Resume Person"
        const val MODEL = "ci-resume620-visual-v1"
    }
}
