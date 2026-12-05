package nl.atlas.gallery

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.ViewTreeObserver
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Locale
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.FaceBatchBudget
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceScanBatchPolicy
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.FaceDiscoveryPhase
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurevisual.store.VisualIndexStore
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #1379 (goal #31): automated persistence acceptance benchmark on synthetic fixtures.
 *
 * Reuses [PeopleForceStopRelaunchTest] for the isolated synthetic host/DB/MediaStore
 * fixture setup, [PeopleVisualResumeRetentionTest]'s recents background/foreground
 * lifecycle transitions, [ColdStartCheckpointBenchmarkTest]'s checkpoint usability
 * contract ([coldDeltaCheckpointUsable]), and [PerformanceAggregates] / [ColdStartClock]
 * for nearest-rank count/p50/p90 timings.
 *
 * Driven across real `adb shell am force-stop nl.atlas.gallery` process boundaries by
 * `scripts/ci_android_upgrade_emulator.sh`:
 *  1. `seed`: seeds synthetic face + pending photos so People groups are formed and both
 *     face and visual scans are genuinely partway (`processed > 0 && pending > 0`,
 *     `visualDone > 0 && visualQueued > 0`).
 *  2. `forceStop` (5 cycles): real `am force-stop` + relaunch, asserting readable Photos
 *     and Albums first frames, identical People group count, face and visual scan progress
 *     continuing from where it left off (never from zero), and Settings never showing
 *     "Face scanning: Unavailable".
 *  3. `warmResume` (5 cycles): backgrounds (`CREATED`) and foregrounds (`RESUMED`) the app
 *     5 times with the same assertions, emits count/p50/p90 summaries under `ATLAS_PERSIST31`
 *     and `ATLAS_SCALE`, and enforces the 1.5x `docs/perf/BASELINE.md` cold-start median
 *     budget when a baseline is recorded (recording numbers only while `#1360` is pending).
 *  4. `cleanup`: deletes only this test's synthetic MediaStore rows, preferences, and files.
 *
 * Ordinary `connectedDebugAndroidTest` skips these host-driven phases. Logs contain only
 * synthetic counts, epochs, durations, and percentiles — never real photos, faces, or names.
 */
@RunWith(AndroidJUnit4::class)
class PersistenceAcceptanceBenchmarkTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val root = File(target.noBackupFilesDir, "atlas-ci-accept1379")
    private val stateFile = File(root, "seed-state.json")
    private val inventoryFile = File(target.noBackupFilesDir, GALLERY_INVENTORY_CACHE_FILE)
    private val prefsName = "atlas-ci-accept1379-opt-in"
    private val choices = PeopleForceStopRelaunchTest.isolatedOptInMemory(target, prefsName)

    private val specs = HashMap<Long, SyntheticFace.Spec>()
    private val plainPhotoIds = HashSet<Long>()
    private val visualEmbeddedInStep = AtomicInteger(0)
    private var faces: FaceIndexStore? = null
    private var visual: VisualIndexStore? = null
    private var host: PeopleDiscoveryHost? = null

    private val coldStartClock = ColdStartClock(
        processStartElapsedMs = { Process.getStartElapsedRealtime() },
        nowElapsedMs = { SystemClock.elapsedRealtime() }
    )

    private val prepare = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val phase = InstrumentationRegistry.getArguments().getString(ARG_PHASE)
                if (phase !in setOf("seed", "forceStop", "warmResume", "cleanup")) {
                    base.evaluate()
                    return
                }
                try {
                    PeopleForceStopRelaunchTest.assertIsolatedEmulator(
                        "Only an isolated emulator may execute #1379 acceptance phases"
                    )
                    when (phase) {
                        "seed" -> {
                            assertTrue("The #1379 seed fixture must start empty", !root.exists())
                            insertInitialFaceFixtures()
                            installHost()
                        }
                        "forceStop", "warmResume" -> {
                            loadFixtureIdsFromState()
                            installHost()
                        }
                    }
                    base.evaluate()
                } finally {
                    PeopleDiscoveryHost.replaceAppForTest(null)
                    PeopleScanWorkRuntime.clear()
                    runCatching { faces?.close() }
                    runCatching { visual?.close() }
                }
            }
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain
        .outerRule(KeyboardRule(TestKeyboard.None))
        .around(S24DisplayRule())
        .around(prepare)
        .around(compose)

    private val vm: GalleryViewModel
        get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]

    private data class PersistedState(
        val facePhotoIndices: Map<Long, Int>,
        val plainPhotoIds: List<Long>,
        val lastPid: Int,
        val peopleNamed: Int,
        val peopleUnnamed: Int,
        val peopleTotalGroups: Int,
        val faceEpoch: String,
        val faceProcessed: Int,
        val faceDone: Int,
        val facePending: Int,
        val visualEpoch: String,
        val visualIndexed: Int,
        val visualDone: Int,
        val visualQueued: Int,
        val photosColdMs: List<Double>,
        val albumsColdMs: List<Double>,
        val peopleColdMs: List<Double>
    )

    private fun readState(): PersistedState {
        assertTrue("Missing #1379 seed state at ${stateFile.path}", stateFile.isFile)
        val obj = JSONObject(stateFile.readText())
        val faceMap = HashMap<Long, Int>()
        val facesObj = obj.getJSONObject("facePhotoIndices")
        val keys = facesObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            faceMap[k.toLong()] = facesObj.getInt(k)
        }
        val plain = obj.getJSONArray("plainPhotoIds").let { arr ->
            List(arr.length()) { arr.getLong(it) }
        }
        fun doubles(name: String): List<Double> =
            obj.getJSONArray(name).let { arr -> List(arr.length()) { arr.getDouble(it) } }
        return PersistedState(
            facePhotoIndices = faceMap,
            plainPhotoIds = plain,
            lastPid = obj.getInt("lastPid"),
            peopleNamed = obj.getInt("peopleNamed"),
            peopleUnnamed = obj.getInt("peopleUnnamed"),
            peopleTotalGroups = obj.getInt("peopleTotalGroups"),
            faceEpoch = obj.getString("faceEpoch"),
            faceProcessed = obj.getInt("faceProcessed"),
            faceDone = obj.getInt("faceDone"),
            facePending = obj.getInt("facePending"),
            visualEpoch = obj.getString("visualEpoch"),
            visualIndexed = obj.getInt("visualIndexed"),
            visualDone = obj.getInt("visualDone"),
            visualQueued = obj.getInt("visualQueued"),
            photosColdMs = doubles("photosColdMs"),
            albumsColdMs = doubles("albumsColdMs"),
            peopleColdMs = doubles("peopleColdMs")
        )
    }

    private fun writeState(state: PersistedState) {
        root.mkdirs()
        val facesObj = JSONObject()
        state.facePhotoIndices.forEach { (id, idx) -> facesObj.put(id.toString(), idx) }
        val obj = JSONObject()
            .put("facePhotoIndices", facesObj)
            .put("plainPhotoIds", JSONArray(state.plainPhotoIds))
            .put("lastPid", state.lastPid)
            .put("peopleNamed", state.peopleNamed)
            .put("peopleUnnamed", state.peopleUnnamed)
            .put("peopleTotalGroups", state.peopleTotalGroups)
            .put("faceEpoch", state.faceEpoch)
            .put("faceProcessed", state.faceProcessed)
            .put("faceDone", state.faceDone)
            .put("facePending", state.facePending)
            .put("visualEpoch", state.visualEpoch)
            .put("visualIndexed", state.visualIndexed)
            .put("visualDone", state.visualDone)
            .put("visualQueued", state.visualQueued)
            .put("photosColdMs", JSONArray(state.photosColdMs))
            .put("albumsColdMs", JSONArray(state.albumsColdMs))
            .put("peopleColdMs", JSONArray(state.peopleColdMs))
        stateFile.writeText(obj.toString())
    }

    private fun insertInitialFaceFixtures() {
        assertTrue("Android photo grant required before seeding", readGalleryMediaGrant(target).images)
        root.mkdirs()
        val baseTime = System.currentTimeMillis()
        for (i in 1..SCANNED_PHOTOS) {
            val spec = PeopleForceStopRelaunchTest.syntheticFaceSpec(i)
            val uri = PeopleForceStopRelaunchTest.insertSyntheticPng(
                target = target,
                folder = FOLDER,
                name = "${FACE_PREFIX}$i.png",
                takenAtMs = baseTime - i * 86_400_000L
            ) { SyntheticFace.bitmap(spec) }
            specs[ContentUris.parseId(uri)] = spec
        }
        assertEquals(SCANNED_PHOTOS, specs.size)
    }

    private fun insertPendingFixtures(): List<Long> {
        val baseTime = System.currentTimeMillis() - 100 * 86_400_000L
        val inserted = ArrayList<Long>(PENDING_PHOTOS)
        for (i in 1..PENDING_PHOTOS) {
            val uri = PeopleForceStopRelaunchTest.insertSyntheticPng(
                target = target,
                folder = FOLDER,
                name = "${PENDING_PREFIX}$i.png",
                takenAtMs = baseTime - i * 60_000L
            ) { PeopleForceStopRelaunchTest.plainSyntheticBitmap() }
            val id = ContentUris.parseId(uri)
            plainPhotoIds += id
            inserted += id
        }
        assertEquals(PENDING_PHOTOS, inserted.size)
        return inserted
    }

    private fun loadFixtureIdsFromState() {
        assertTrue("Android photo grant must survive force-stop", readGalleryMediaGrant(target).images)
        val state = readState()
        state.facePhotoIndices.forEach { (id, idx) ->
            specs[id] = PeopleForceStopRelaunchTest.syntheticFaceSpec(idx)
        }
        plainPhotoIds.addAll(state.plainPhotoIds)
        assertEquals(SCANNED_PHOTOS, specs.size)
        assertEquals(PENDING_PHOTOS, plainPhotoIds.size)
    }

    private fun installHost() {
        val bundle = PeopleForceStopRelaunchTest.buildSyntheticPeopleHost(
            target = target,
            root = root,
            choices = choices,
            specs = specs,
            visualModelVersion = MODEL,
            plainPhotoIds = plainPhotoIds,
            onVisualEmbed = { visualEmbeddedInStep.incrementAndGet() }
        )
        faces = bundle.faces
        visual = bundle.visual
        host = bundle.host
        PeopleDiscoveryHost.replaceAppForTest(host)
    }

    private fun verifyMediaStoreFixturesSurvived() {
        val records = GalleryRepository(target).load().filter {
            it.relativePath == "Pictures/$FOLDER/" &&
                (it.name.startsWith(FACE_PREFIX) || it.name.startsWith(PENDING_PREFIX))
        }
        assertEquals(
            "All synthetic MediaStore fixtures must survive across cycles",
            SCANNED_PHOTOS + PENDING_PHOTOS,
            records.size
        )
    }

    private fun drainInitialSeedScan(): String {
        var drained: String? = null
        var batches = 0
        compose.awaitThat("initial synthetic face and visual seed scan drained", timeoutMs = 120_000L) {
            check(++batches <= 2_000) { "initial seed scan failed to reach a stable epoch" }
            val before = PeopleScanWorkRuntime.acquire(target)?.use { it.epoch }
            val result = runBlocking { runPeopleScanBatch(target) { false } }
            if (before != null && result?.stop == FaceBatchStop.NO_PENDING &&
                PeopleScanWorkRuntime.acquire(target)?.use { it.epoch } == before
            ) {
                val progress = faces?.progress(before)
                val visualEpoch = choices.loadPublishedVisual()?.epoch
                val visualQueued = visualEpoch?.let { visual?.progress(it) }
                    ?.let { it.queued + it.running } ?: 0
                if (progress != null && progress.processed >= SCANNED_PHOTOS && visualQueued == 0) {
                    drained = before
                }
            }
            drained != null
        }
        return requireNotNull(drained)
    }

    @Test
    fun seedPartwayState() {
        assumeTrue(InstrumentationRegistry.getArguments().getString(ARG_PHASE) == "seed")
        compose.awaitThat("Photos tab visible during seed", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-nav-photos"))
        }
        compose.runOnUiThread { vm.refresh() }
        compose.awaitThat("initial six synthetic face photos in gallery", timeoutMs = 60_000L) {
            vm.publishedInventory.value.items.count { it.id in specs } == SCANNED_PHOTOS
        }

        // Opt in through the real People UI, form groups, name one, and turn visual index on.
        compose.openPeopleSection()
        compose.awaitThat("People home visible", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-people-home"))
        }
        compose.tap(hasText("Discover faces"))
        val scanner = requireNotNull(host)
        val initialEpoch = drainInitialSeedScan()
        val review = requireNotNull(scanner.reviewState(initialEpoch))
        val group = review.clusters.unknownClusters.maxBy { it.members.size }
        val person = PersonKey("native-" + group.id.anchor.localHex)
        assertTrue(
            "named synthetic person persisted through real host reducer",
            scanner.review(
                PeopleClusterReviewCommand(
                    review,
                    PeopleReviewAction.NameCluster(group.id, person, NAME)
                )
            )
        )
        assertTrue("visual index opt-in enabled", scanner.setVisualIndex(true))
        assertNotNull("visual publication recorded", choices.loadPublishedVisual())
        drainInitialSeedScan()
        compose.awaitThat("named People tile visible after seed", timeoutMs = 60_000L) {
            compose.exists(hasTestTag("atlas-native-person-album"))
        }

        // Now add pending synthetic photos so both face and visual scans are genuinely partway.
        val pendingIds = insertPendingFixtures()
        val allFixtureIds = specs.keys + pendingIds
        compose.runOnUiThread { vm.refresh() }
        compose.awaitThat("all 18 synthetic photos published to gallery", timeoutMs = 60_000L) {
            vm.publishedInventory.value.items.count { it.id in allFixtureIds } ==
                SCANNED_PHOTOS + PENDING_PHOTOS
        }
        // Verify the cached inventory file carries a usable cold-start checkpoint (reusing #602).
        compose.awaitThat("cached gallery inventory with usable checkpoint persisted", timeoutMs = 30_000L) {
            val snap = GalleryInventoryCacheFile(inventoryFile).read() ?: return@awaitThat false
            val checkpoint = snap.checkpoint ?: return@awaitThat false
            snap.items.count { it.id in allFixtureIds } == SCANNED_PHOTOS + PENDING_PHOTOS &&
                coldDeltaCheckpointUsable(checkpoint)
        }

        // Wait until the host finishes publishing both the partway queues and the People home summary.
        var settledFaceEpoch: String? = null
        var settledFaceProgress: nl.atlas.gallery.featurepersistence.IndexedFaceProgress? = null
        var settledVisualEpoch: String? = null
        var settledVisualProgress: nl.atlas.gallery.featurevisual.store.VisualIndexProgress? = null
        var settledHome: nl.atlas.gallery.featurepeopleui.PeopleHomeSummary? = null
        compose.awaitThat("pending photos staged and People home summary settled", timeoutMs = 60_000L) {
            val fe = faces?.activeEpoch() ?: return@awaitThat false
            val fp = faces?.progress(fe) ?: return@awaitThat false
            val ve = choices.loadPublishedVisual()?.epoch ?: return@awaitThat false
            val vp = runCatching { visual?.progress(ve) }.getOrNull() ?: return@awaitThat false
            val home = scanner.liveHomePeople(fe) ?: return@awaitThat false
            val rev = scanner.reviewState(fe) ?: return@awaitThat false
            if (fp.processed >= SCANNED_PHOTOS && fp.pending >= PENDING_PHOTOS &&
                vp.done >= SCANNED_PHOTOS && vp.queued >= PENDING_PHOTOS &&
                home.people.isNotEmpty() && rev.names.values.contains(NAME)
            ) {
                settledFaceEpoch = fe
                settledFaceProgress = fp
                settledVisualEpoch = ve
                settledVisualProgress = vp
                settledHome = home
                true
            } else {
                false
            }
        }

        val faceEpoch = requireNotNull(settledFaceEpoch)
        val faceProgress = requireNotNull(settledFaceProgress)
        val visualEpoch = requireNotNull(settledVisualEpoch)
        val visualProgress = requireNotNull(settledVisualProgress)
        val home = requireNotNull(settledHome)
        assertTrue("at least one named People group must be formed in seed", home.people.isNotEmpty())
        assertTrue(
            "face scan must be partway at end of seed (processed=${faceProgress.processed}, pending=${faceProgress.pending})",
            faceProgress.processed >= SCANNED_PHOTOS && faceProgress.pending >= PENDING_PHOTOS
        )
        assertTrue(
            "visual scan must be partway at end of seed (done=${visualProgress.done}, queued=${visualProgress.queued})",
            visualProgress.done >= SCANNED_PHOTOS && visualProgress.queued >= PENDING_PHOTOS
        )

        val faceIndices = HashMap<Long, Int>()
        val records = GalleryRepository(target).load().filter {
            it.relativePath == "Pictures/$FOLDER/" && it.name.startsWith(FACE_PREFIX)
        }
        for (record in records) {
            val idx = record.name.removePrefix(FACE_PREFIX).removeSuffix(".png").toIntOrNull() ?: continue
            faceIndices[record.id] = idx
        }
        assertEquals(SCANNED_PHOTOS, faceIndices.size)

        val state = PersistedState(
            facePhotoIndices = faceIndices,
            plainPhotoIds = pendingIds,
            lastPid = Process.myPid(),
            peopleNamed = home.people.size,
            peopleUnnamed = home.unnamed.size,
            peopleTotalGroups = home.people.size + home.unnamed.size,
            faceEpoch = faceEpoch,
            faceProcessed = faceProgress.processed,
            faceDone = faceProgress.processed + faceProgress.failed,
            facePending = faceProgress.pending,
            visualEpoch = visualEpoch,
            visualIndexed = visualProgress.indexed,
            visualDone = visualProgress.done,
            visualQueued = visualProgress.queued,
            photosColdMs = emptyList(),
            albumsColdMs = emptyList(),
            peopleColdMs = emptyList()
        )
        writeState(state)
        Log.i(
            TAG,
            "event=seed pid=${state.lastPid} people_named=${state.peopleNamed} " +
                "people_unnamed=${state.peopleUnnamed} people_groups=${state.peopleTotalGroups} " +
                "face_processed=${state.faceProcessed} face_pending=${state.facePending} " +
                "visual_done=${state.visualDone} visual_queued=${state.visualQueued}"
        )
    }

    @Test
    fun verifyForceStopCycle() {
        assumeTrue(InstrumentationRegistry.getArguments().getString(ARG_PHASE) == "forceStop")
        val cycle = InstrumentationRegistry.getArguments().getString(ARG_CYCLE)?.toIntOrNull()
            ?: error("Missing $ARG_CYCLE argument")
        assertTrue("Cycle out of bounds: $cycle", cycle in 1..CYCLES)

        val prior = readState()
        val pid = Process.myPid()
        assertNotEquals(
            "Force-stop cycle $cycle must execute in a fresh OS process (reused pid=$pid)",
            prior.lastPid,
            pid
        )
        assertEquals(
            "Expected ${cycle - 1} prior cold samples before cycle $cycle",
            cycle - 1,
            prior.photosColdMs.size
        )

        // 1. Photos readable first frame (cold start from OS process start via ColdStartClock).
        compose.awaitThat("Photos readable first frame after force-stop cycle $cycle", timeoutMs = 30_000L) {
            compose.exists(hasTestTag("atlas-timeline-grid")) &&
                !compose.exists(hasTestTag("atlas-first-scan"))
        }
        val photosColdMs = requireNotNull(coldStartClock.elapsedMs()) {
            "ColdStartClock returned null on force-stop cycle $cycle"
        }
        assertTrue("Cold Photos timing must be positive (got $photosColdMs)", photosColdMs > 0.0)
        assertFalse(
            "Cold Photos frame must not show first-scan spinner",
            compose.exists(hasTestTag("atlas-first-scan"))
        )

        // 2. Albums readable first frame.
        val albumsColdMs = measureAlbumsFirstFrame("cold cycle $cycle")

        // 3. People group count, Settings != Unavailable, and face/visual partway continuation.
        val (peopleColdMs, updated) = verifyPeopleSettingsAndAdvance(
            mode = "cold",
            cycle = cycle,
            prior = prior,
            pid = pid
        )

        verifyMediaStoreFixturesSurvived()

        val saved = updated.copy(
            lastPid = pid,
            photosColdMs = prior.photosColdMs + photosColdMs,
            albumsColdMs = prior.albumsColdMs + albumsColdMs,
            peopleColdMs = prior.peopleColdMs + peopleColdMs
        )
        writeState(saved)
        Log.i(
            TAG,
            "sample mode=cold cycle=$cycle pid=$pid " +
                "photos_ms=${fmt(photosColdMs)} albums_ms=${fmt(albumsColdMs)} people_ms=${fmt(peopleColdMs)} " +
                "people_groups=${saved.peopleTotalGroups} " +
                "face_processed=${prior.faceProcessed}->${saved.faceProcessed} face_pending=${saved.facePending} " +
                "visual_done=${prior.visualDone}->${saved.visualDone} visual_queued=${saved.visualQueued}"
        )
    }

    @Test
    fun verifyWarmResumeCyclesAndSummary() {
        assumeTrue(InstrumentationRegistry.getArguments().getString(ARG_PHASE) == "warmResume")
        var state = readState()
        assertEquals(
            "All $CYCLES force-stop cycles must complete before warm resume summary",
            CYCLES,
            state.photosColdMs.size
        )
        assertEquals(CYCLES, state.albumsColdMs.size)
        assertEquals(CYCLES, state.peopleColdMs.size)

        val pid = Process.myPid()
        // Wait for initial Photos grid before beginning the 5 background/foreground cycles.
        compose.awaitThat("Photos grid ready before warm resume cycles", timeoutMs = 30_000L) {
            compose.exists(hasTestTag("atlas-timeline-grid")) &&
                !compose.exists(hasTestTag("atlas-first-scan"))
        }

        val photosWarm = ArrayList<Double>(CYCLES)
        val albumsWarm = ArrayList<Double>(CYCLES)
        val peopleWarm = ArrayList<Double>(CYCLES)

        for (cycle in 1..CYCLES) {
            // Ensure we start every background/foreground cycle on Photos (and reset Collections to Albums).
            if (!compose.exists(hasTestTag("atlas-timeline-grid"))) {
                compose.tap(hasTestTag("atlas-nav-photos")) {
                    compose.exists(hasTestTag("atlas-timeline-grid"))
                }
            }

            // Real Activity stop/start recents round trip (reusing PeopleVisualResumeRetentionTest pattern).
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            val warmStart = SystemClock.elapsedRealtime()
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

            compose.awaitThat("Photos readable first frame after warm resume cycle $cycle", timeoutMs = 30_000L) {
                compose.exists(hasTestTag("atlas-timeline-grid")) &&
                    !compose.exists(hasTestTag("atlas-first-scan"))
            }
            val photosMs = (SystemClock.elapsedRealtime() - warmStart).coerceAtLeast(1L).toDouble()
            assertFalse(
                "Warm Photos frame must not show first-scan spinner (cycle $cycle)",
                compose.exists(hasTestTag("atlas-first-scan"))
            )

            val albumsMs = measureAlbumsFirstFrame("warm cycle $cycle")
            val (peopleMs, nextState) = verifyPeopleSettingsAndAdvance(
                mode = "warm",
                cycle = cycle,
                prior = state,
                pid = pid
            )

            photosWarm += photosMs
            albumsWarm += albumsMs
            peopleWarm += peopleMs

            Log.i(
                TAG,
                "sample mode=warm cycle=$cycle pid=$pid " +
                    "photos_ms=${fmt(photosMs)} albums_ms=${fmt(albumsMs)} people_ms=${fmt(peopleMs)} " +
                    "people_groups=${nextState.peopleTotalGroups} " +
                    "face_processed=${state.faceProcessed}->${nextState.faceProcessed} face_pending=${nextState.facePending} " +
                    "visual_done=${state.visualDone}->${nextState.visualDone} visual_queued=${nextState.visualQueued}"
            )
            state = nextState

            // Return Collections to Albums section and then back to Photos for the next warm cycle.
            if (compose.exists(hasTestTag("atlas-collections-albums"))) {
                compose.tap(hasTestTag("atlas-collections-albums")) {
                    compose.exists(hasTestTag("atlas-collections-albums") and isSelected())
                }
            }
            compose.tap(hasTestTag("atlas-nav-photos")) {
                compose.exists(hasTestTag("atlas-timeline-grid"))
            }
        }

        // Record count, median (p50) and p90 using PerformanceAggregates.
        val coldPhotosSummary = summarize(state.photosColdMs)
        val coldAlbumsSummary = summarize(state.albumsColdMs)
        val coldPeopleSummary = summarize(state.peopleColdMs)
        val warmPhotosSummary = summarize(photosWarm)
        val warmAlbumsSummary = summarize(albumsWarm)
        val warmPeopleSummary = summarize(peopleWarm)

        val head = InstrumentationRegistry.getArguments().getString(ARG_HEAD)?.ifBlank { "unknown" } ?: "unknown"
        val model = Build.MODEL.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val api = Build.VERSION.SDK_INT

        emitAggregate("cold", "photos_ms", coldPhotosSummary, model, api, head)
        emitAggregate("cold", "albums_ms", coldAlbumsSummary, model, api, head)
        emitAggregate("cold", "people_ms", coldPeopleSummary, model, api, head)
        emitAggregate("warm", "photos_ms", warmPhotosSummary, model, api, head)
        emitAggregate("warm", "albums_ms", warmAlbumsSummary, model, api, head)
        emitAggregate("warm", "people_ms", warmPeopleSummary, model, api, head)

        Log.i(
            "ATLAS_SCALE",
            "event=persist31_summary n=$CYCLES " +
                "cold_photos_p50_ms=${fmt(coldPhotosSummary.p50!!)} cold_photos_p90_ms=${fmt(coldPhotosSummary.p90!!)} " +
                "cold_albums_p50_ms=${fmt(coldAlbumsSummary.p50!!)} cold_albums_p90_ms=${fmt(coldAlbumsSummary.p90!!)} " +
                "cold_people_p50_ms=${fmt(coldPeopleSummary.p50!!)} cold_people_p90_ms=${fmt(coldPeopleSummary.p90!!)} " +
                "warm_photos_p50_ms=${fmt(warmPhotosSummary.p50!!)} warm_photos_p90_ms=${fmt(warmPhotosSummary.p90!!)} " +
                "warm_albums_p50_ms=${fmt(warmAlbumsSummary.p50!!)} warm_albums_p90_ms=${fmt(warmAlbumsSummary.p90!!)} " +
                "warm_people_p50_ms=${fmt(warmPeopleSummary.p50!!)} warm_people_p90_ms=${fmt(warmPeopleSummary.p90!!)} " +
                "emulator=$model api=$api head=$head"
        )

        // Budget gate: fail when cold-start median > 1.5x BASELINE.md emulator median.
        // Until #1360 records a numeric emulator baseline, record the numbers and fail only on state assertions.
        val rawBaseline = InstrumentationRegistry.getArguments().getString(ARG_BASELINE_COLD_P50_MS)?.trim()
        val baselineColdP50 = parseBaselineMs(rawBaseline)
        val measuredColdP50 = requireNotNull(coldPhotosSummary.p50)
        if (baselineColdP50 == null) {
            Log.i(
                TAG,
                "budget baseline_cold_p50_ms=pending_1360 measured_cold_p50_ms=${fmt(measuredColdP50)} " +
                    "multiplier=$COLD_BUDGET_MULTIPLIER status=baseline_pending raw_arg=${rawBaseline ?: "unset"}"
            )
        } else {
            val budgetLimit = baselineColdP50 * COLD_BUDGET_MULTIPLIER
            val within = measuredColdP50 <= budgetLimit
            Log.i(
                TAG,
                "budget baseline_cold_p50_ms=${fmt(baselineColdP50)} measured_cold_p50_ms=${fmt(measuredColdP50)} " +
                    "multiplier=$COLD_BUDGET_MULTIPLIER limit_ms=${fmt(budgetLimit)} " +
                    "status=${if (within) "PASS" else "EXCEEDED"}"
            )
            assertTrue(
                "Cold-start Photos median ${fmt(measuredColdP50)} ms exceeded ${COLD_BUDGET_MULTIPLIER}x " +
                    "BASELINE.md emulator median ${fmt(baselineColdP50)} ms (limit ${fmt(budgetLimit)} ms)",
                within
            )
        }
    }

    @Test
    fun cleanupPersistenceAcceptance() {
        assumeTrue(InstrumentationRegistry.getArguments().getString(ARG_PHASE) == "cleanup")
        val matches = GalleryRepository(target).load().filter {
            it.relativePath == "Pictures/$FOLDER/" &&
                (it.name.startsWith(FACE_PREFIX) || it.name.startsWith(PENDING_PREFIX))
        }
        matches.forEach { row ->
            assertEquals(
                "Only exact #1379 synthetic fixtures may be deleted",
                1,
                target.contentResolver.delete(android.net.Uri.parse(row.uri), null, null)
            )
        }
        assertTrue(
            target.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
        )
        root.deleteRecursively()
    }

    private fun measureAlbumsFirstFrame(label: String): Double {
        val started = SystemClock.elapsedRealtime()
        compose.openAlbumsSection()
        compose.awaitThat("Albums readable first frame ($label)", timeoutMs = 30_000L) {
            compose.exists(hasTestTag("atlas-album-card"))
        }
        return (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L).toDouble()
    }

    private fun verifyPeopleSettingsAndAdvance(
        mode: String,
        cycle: Int,
        prior: PersistedState,
        pid: Int
    ): Pair<Double, PersistedState> {
        val label = "$mode cycle $cycle"
        assertNotNull("$label: People opt-in must persist", choices.load())
        assertTrue("$label: Visual index opt-in must persist", choices.loadVisual())

        val peopleStart = SystemClock.elapsedRealtime()
        val seenNotStarted = Collections.synchronizedSet(LinkedHashSet<String>())
        val peopleFrames = AtomicInteger(0)
        val peopleHome = hasTestTag("atlas-people-home")
        val peopleEmpty = hasTestTag("atlas-people-empty")
        val discoverFaces = hasText("Discover faces")
        fun inspectFrame(node: SemanticsNode) {
            if (peopleHome.matches(node)) peopleFrames.incrementAndGet()
            if (peopleEmpty.matches(node)) seenNotStarted += "No people"
            if (discoverFaces.matches(node)) seenNotStarted += "Discover faces"
            node.children.forEach(::inspectFrame)
        }
        // Capture the existing Compose view roots before any navigation. Read their
        // live semantics on the UI thread immediately before each actual draw; unlike
        // synchronized test queries this cannot skip the intermediate navigation frame.
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { it.root as? ViewRootForTest }.distinct()
        assertTrue("$label: no Compose root to observe before People navigation", roots.isNotEmpty())
        val observers = roots.map { root ->
            root to ViewTreeObserver.OnPreDrawListener {
                inspectFrame(root.semanticsOwner.unmergedRootSemanticsNode)
                true
            }
        }
        instrumentation.runOnMainSync {
            observers.forEach { (root, listener) ->
                root.view.viewTreeObserver.addOnPreDrawListener(listener)
            }
        }
        try {
            compose.openPeopleSection()
            compose.awaitThat("$label: named People tile visible without empty flash", timeoutMs = FIRST_PEOPLE_MS) {
                if (compose.exists(peopleEmpty)) seenNotStarted += "No people"
                if (compose.exists(discoverFaces)) seenNotStarted += "Discover faces"
                peopleFrames.get() > 0 && compose.exists(hasTestTag("atlas-native-person-album"))
            }
        } catch (error: Throwable) {
            throw AssertionError(
                "$label: named People not shown within $FIRST_PEOPLE_MS ms; states seen=${synchronized(seenNotStarted) { seenNotStarted.toList() }}",
                error
            )
        } finally {
            instrumentation.runOnMainSync {
                observers.forEach { (root, listener) ->
                    root.view.viewTreeObserver.removeOnPreDrawListener(listener)
                }
            }
        }
        val peopleMs = (SystemClock.elapsedRealtime() - peopleStart).coerceAtLeast(1L).toDouble()
        assertTrue("$label: People showed a not-started state: $seenNotStarted", seenNotStarted.isEmpty())

        // Settings check: Face scanning must never show "Unavailable" or "Restoring…".
        compose.tap(hasTestTag("atlas-header-more")) {
            compose.exists(hasTestTag("atlas-library-status"))
        }
        compose.tap(hasTestTag("atlas-library-status")) {
            compose.exists(hasTestTag("atlas-settings-screen"))
        }
        assertTrue(
            "$label: Settings Face scanning row must be visible",
            compose.exists(hasTestTag("atlas-settings-face-scanning"))
        )
        assertTrue(
            "$label: Settings Visual search index row must be visible",
            compose.exists(hasTestTag("atlas-people-visual-index"))
        )
        assertTrue(
            "$label: Settings must never show \"Face scanning: Unavailable\"",
            compose.onAllNodesWithText("Unavailable", substring = true).fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            "$label: Settings must not still be restoring after People rendered",
            compose.onAllNodesWithText("Restoring…", substring = true).fetchSemanticsNodes().isEmpty()
        )
        compose.tap(hasTestTag("atlas-header-back")) {
            !compose.exists(hasTestTag("atlas-settings-screen"))
        }

        val scanner = requireNotNull(host)
        val galleryGrant = vm.publishedInventory.value.epoch.toString()
        val status = scanner.status(galleryGrant)
        assertNotEquals(
            "$label: PeopleDiscoveryHost status must never be UNAVAILABLE",
            FaceDiscoveryPhase.UNAVAILABLE,
            status.ui.phase
        )

        var epochRef: String? = null
        var homeRef: nl.atlas.gallery.featurepeopleui.PeopleHomeSummary? = null
        var reviewRef: nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState? = null
        var faceBeforeRef: nl.atlas.gallery.featurepersistence.IndexedFaceProgress? = null
        var visualEpochRef: String? = null
        var visualBeforeRef: nl.atlas.gallery.featurevisual.store.VisualIndexProgress? = null
        compose.awaitThat("$label: settled People home and scan progress", timeoutMs = 15_000L) {
            val fe = faces?.activeEpoch() ?: return@awaitThat false
            val h = scanner.liveHomePeople(fe) ?: return@awaitThat false
            val r = scanner.reviewState(fe) ?: return@awaitThat false
            val fp = faces?.progress(fe) ?: return@awaitThat false
            val ve = choices.loadPublishedVisual()?.epoch ?: return@awaitThat false
            val vp = runCatching { visual?.progress(ve) }.getOrNull() ?: return@awaitThat false
            epochRef = fe
            homeRef = h
            reviewRef = r
            faceBeforeRef = fp
            visualEpochRef = ve
            visualBeforeRef = vp
            true
        }

        val epoch = requireNotNull(epochRef)
        val home = requireNotNull(homeRef)
        val review = requireNotNull(reviewRef)
        val faceBefore = requireNotNull(faceBeforeRef)
        val visualEpoch = requireNotNull(visualEpochRef)
        val visualBefore = requireNotNull(visualBeforeRef)

        assertTrue("$label: confirmed synthetic person lost", review.names.values.contains(NAME))
        assertEquals("$label: named People count changed", prior.peopleNamed, home.people.size)
        assertEquals("$label: unnamed People group count changed", prior.peopleUnnamed, home.unnamed.size)
        assertEquals(
            "$label: total People group count changed",
            prior.peopleTotalGroups,
            home.people.size + home.unnamed.size
        )

        val visualStatusBefore = requireNotNull(scanner.visualStatus(epoch)) { "$label: visual status missing" }
        assertTrue("$label: visual index must remain enabled", visualStatusBefore.enabled)

        assertTrue(
            "$label: face scan restarted or regressed (before=${faceBefore.processed}, expected>=${prior.faceProcessed})",
            faceBefore.processed >= prior.faceProcessed && faceBefore.processed > 0
        )
        assertTrue(
            "$label: face scan must still have partway pending work (pending=${faceBefore.pending})",
            faceBefore.pending > 0
        )
        assertTrue(
            "$label: visual scan restarted or regressed (before=${visualBefore.done}, expected>=${prior.visualDone})",
            visualBefore.done >= prior.visualDone && visualBefore.done > 0
        )
        assertTrue(
            "$label: visual scan must still have partway queued work (queued=${visualBefore.queued})",
            visualBefore.queued > 0
        )

        // Advance one face item and one visual item through the real scan runtime to prove continuation.
        stepOneFaceAndOneVisual(label)

        var afterEpochRef: String? = null
        var afterVisualEpochRef: String? = null
        var faceAfterRef: nl.atlas.gallery.featurepersistence.IndexedFaceProgress? = null
        var visualAfterRef: nl.atlas.gallery.featurevisual.store.VisualIndexProgress? = null
        var homeAfterRef: nl.atlas.gallery.featurepeopleui.PeopleHomeSummary? = null
        compose.awaitThat("$label: settled People home and scan progress after step", timeoutMs = 15_000L) {
            val fe = faces?.activeEpoch() ?: return@awaitThat false
            val h = scanner.liveHomePeople(fe) ?: return@awaitThat false
            val fp = faces?.progress(fe) ?: return@awaitThat false
            val ve = choices.loadPublishedVisual()?.epoch ?: return@awaitThat false
            val vp = runCatching { visual?.progress(ve) }.getOrNull() ?: return@awaitThat false
            afterEpochRef = fe
            afterVisualEpochRef = ve
            faceAfterRef = fp
            visualAfterRef = vp
            homeAfterRef = h
            true
        }

        val afterEpoch = requireNotNull(afterEpochRef)
        val afterVisualEpoch = requireNotNull(afterVisualEpochRef)
        val faceAfter = requireNotNull(faceAfterRef)
        val visualAfter = requireNotNull(visualAfterRef)
        val homeAfter = requireNotNull(homeAfterRef)

        assertEquals(
            "$label: face scan did not continue from prior progress " +
                "(before=${faceBefore.processed}, after=${faceAfter.processed})",
            faceBefore.processed + 1,
            faceAfter.processed
        )
        assertEquals(
            "$label: face pending count did not decrement by 1 " +
                "(before=${faceBefore.pending}, after=${faceAfter.pending})",
            faceBefore.pending - 1,
            faceAfter.pending
        )
        assertEquals(
            "$label: visual scan did not continue from prior progress " +
                "(before=${visualBefore.done}, after=${visualAfter.done})",
            visualBefore.done + 1,
            visualAfter.done
        )
        assertEquals(
            "$label: visual queued count did not decrement by 1 " +
                "(before=${visualBefore.queued}, after=${visualAfter.queued})",
            visualBefore.queued - 1,
            visualAfter.queued
        )
        assertEquals("$label: named People count changed after step", prior.peopleNamed, homeAfter.people.size)
        assertEquals("$label: unnamed People group count changed after step", prior.peopleUnnamed, homeAfter.unnamed.size)

        val next = prior.copy(
            lastPid = pid,
            faceEpoch = afterEpoch,
            faceProcessed = faceAfter.processed,
            faceDone = faceAfter.processed + faceAfter.failed,
            facePending = faceAfter.pending,
            visualEpoch = afterVisualEpoch,
            visualIndexed = visualAfter.indexed,
            visualDone = visualAfter.done,
            visualQueued = visualAfter.queued
        )
        return peopleMs to next
    }

    private fun stepOneFaceAndOneVisual(label: String) {
        var faceStepped = false
        var visualStepped = false
        compose.awaitThat("$label: PeopleScanWorkRuntime session ready to advance 1 photo", timeoutMs = 30_000L) {
            val session = PeopleScanWorkRuntime.acquire(target) ?: return@awaitThat false
            session.use { s ->
                val faceResult = if (!faceStepped) {
                    FaceScanBatchPolicy(
                        clockElapsedMs = { SystemClock.elapsedRealtime() },
                        step = { s.engine.scanOne(s.epoch) }
                    ).run(FaceBatchBudget(maxPhotos = 1, maxElapsedMs = 15_000L)).also {
                        if (it.photosIndexed == 1) faceStepped = true
                    }
                } else {
                    nl.atlas.gallery.featureface.FaceBatchResult(0, 0, 0, FaceBatchStop.HELD)
                }
                val visualResult = if (!visualStepped) {
                    visualEmbeddedInStep.set(0)
                    s.visualStage?.run { visualEmbeddedInStep.get() < 1 }?.also {
                        if (it.indexed + it.skipped == 1) visualStepped = true
                    }
                } else {
                    null
                }
                s.afterBatch(faceResult, visualResult)
            }
            faceStepped && visualStepped
        }
    }

    private fun summarize(samples: List<Double>): PerformanceAggregates.Summary {
        assertEquals("Expected exactly $CYCLES timing samples", CYCLES, samples.size)
        val aggregates = PerformanceAggregates(capacity = CYCLES)
        samples.forEach { value ->
            assertTrue("Recorded timing must be finite and positive (got $value)", aggregates.record("cold_start_ms", value))
        }
        val summary = aggregates.snapshot("cold_start_ms")
        assertEquals(CYCLES, summary.count)
        assertNotNull(summary.p50)
        assertNotNull(summary.p90)
        return summary
    }

    private fun emitAggregate(
        mode: String,
        metric: String,
        summary: PerformanceAggregates.Summary,
        model: String,
        api: Int,
        head: String
    ) {
        Log.i(
            TAG,
            "aggregate mode=$mode metric=$metric n=${summary.count} " +
                "p50_ms=${fmt(summary.p50!!)} p90_ms=${fmt(summary.p90!!)} " +
                "emulator=$model api=$api head=$head"
        )
    }

    private fun parseBaselineMs(raw: String?): Double? {
        if (raw.isNullOrBlank() || raw.equals("pending", ignoreCase = true)) return null
        val parsed = raw.toDoubleOrNull() ?: return null
        return parsed.takeIf { it.isFinite() && it > 0.0 }
    }

    private fun fmt(value: Double): String = String.format(Locale.US, "%.1f", value)

    private companion object {
        const val TAG = "ATLAS_PERSIST31"
        const val ARG_PHASE = "atlasAccept31Phase"
        const val ARG_CYCLE = "atlasAccept31Cycle"
        const val ARG_BASELINE_COLD_P50_MS = "atlasAccept31BaselineColdP50Ms"
        const val ARG_HEAD = "atlasAccept31Head"
        const val CYCLES = 5
        const val SCANNED_PHOTOS = 6
        const val PENDING_PHOTOS = 12
        const val FIRST_PEOPLE_MS = 15_000L
        const val COLD_BUDGET_MULTIPLIER = 1.5
        const val FOLDER = "ATLAS-Accept1379"
        const val FACE_PREFIX = "IMG_ACCEPT31_FACE_"
        const val PENDING_PREFIX = "IMG_ACCEPT31_PENDING_"
        const val NAME = "Synthetic Acceptance Person"
        const val MODEL = "ci-accept1379-visual-v1"
    }
}
