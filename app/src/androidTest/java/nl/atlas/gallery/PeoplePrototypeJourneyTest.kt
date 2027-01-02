package nl.atlas.gallery

import android.Manifest
import android.util.Log
import android.os.SystemClock
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToNode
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
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.featurepersistence.HiddenMediaStore
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * #600, the People prototype acceptance journey in the REAL MainActivity at
 * the owner's S24+ size. Six invented [SyntheticFace] drawings of one
 * identity are written to MediaStore (deleted afterwards); the app's own
 * People tab, review, person page and Search drive a [PeopleDiscoveryHost]
 * with the bundled YuNet + SFace models over an app-private test database.
 *
 * Hard assertion (Lukas 11-11): one identity with N≥5 photos is ONE People
 * tile holding all N photos, never one tile per face. Then: name it, open the
 * person, find it by name in Search, survive an Activity + host restart, and
 * hide everything when photo access is lost.
 *
 * Only the six fixtures are decoded: any other emulator media (e.g. earlier
 * UI evidence) is skipped by the reader, so no other picture can add a group.
 * Scan batches run in the test (no WorkManager), exactly as the worker would.
 */
@RunWith(AndroidJUnit4::class)
class PeoplePrototypeJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val dir = File(target.cacheDir, "people-prototype-" + UUID.randomUUID())
    private val inserted = mutableListOf<Uri>()
    /** MediaStore id -> the face drawn into that file. */
    private val specs = HashMap<Long, SyntheticFace.Spec>()
    @Volatile private var granted = true
    private val stores = mutableListOf<FaceIndexStore>()
    /** The "Group faces into people" choice survives a restart, like the app's preferences. */
    private val optIn = object : PeopleOptInMemory {
        @Volatile var value: PeopleOptIn? = null
        override fun load() = value
        override fun save(value: PeopleOptIn?) { this.value = value }
    }
    private lateinit var host: PeopleDiscoveryHost
    private lateinit var store: FaceIndexStore

    private val setup = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
                clearGalleryInventoryCacheForTest(target)
                // No earlier test's host may serve a scan session here.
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

    /**
     * #411: a failed run used to end with the keyboard open, and on the CI
     * emulator the next tests then never got a keyboard (diagnostic
     * 44326214186, shard 1). Close it while the activity is still alive.
     */
    private val closeKeyboard = object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } finally {
                    runCatching { compose.hideKeyboard() }
                }
            }
        }
    }

    private val display = TestRule { base, description ->
        when (description.methodName) {
            "hiddenCoverLight" -> DisplayPrefsRule(false).apply(base, description)
            "hiddenCoverDark" -> DisplayPrefsRule(true).apply(base, description)
            else -> base
        }
    }

    // #424: a person names the group on the keyboard, so the name step runs
    // with the fixed test keyboard up (docs/testing/EMULATOR_TESTS.md).
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(display).around(setup).around(compose).around(closeKeyboard)

    private fun insertFaces() {
        val now = System.currentTimeMillis()
        for (i in 1..PHOTOS) {
            // One identity: the same drawn face, framed a little differently each time.
            val spec = SyntheticFace.Spec(480, 480, 0.4f + 0.02f * i, 0.5f, 0.8f + 0.01f * i)
            val taken = now - i * 86_400_000L
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_PEOPLE_PROTOTYPE_$i.png")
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

    /** A fresh host object over the same app-private test database: a process restart. */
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
        store = FaceIndexStore(context).also { stores += it }
        host = PeopleDiscoveryHost(
            store = store,
            photoGrantCurrent = { granted },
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

    private fun scanAndName(theme: String? = null): Pair<String, PersonKey> {
        // 1. People: explicit opt-in, then the scan runs to the end.
        openPeople()
        assertNull("no face session before opt-in", runBlocking { runPeopleScanBatch(target) { false } })
        startDiscovery()
        val epoch1 = drainScan()
        assertEquals("all $PHOTOS fixtures scanned", PHOTOS, store.progress(epoch1)!!.processed)

        // 2. THE assertion: one identity, N≥5 photos -> exactly one tile holding them all.
        val home = requireNotNull(store.peopleHome(epoch1))
        assertEquals("one identity must be ONE group, not one per face: ${home.unnamed}",
            1, home.unnamed.size)
        assertTrue("the group holds every photo (${home.unnamed[0].faceCount})",
            home.unnamed[0].faceCount >= PHOTOS)
        compose.waitForNode(hasTestTag("atlas-people-unnamed"), WAIT_MS, useUnmergedTree = true)
        compose.waitForIdle()
        assertEquals("People shows one tile for the one identity", 1,
            compose.onAllNodesWithTag("atlas-people-unnamed").fetchSemanticsNodes().size)
        compose.awaitScreenStill("prototype-people-unnamed")
        if (theme == null) saveUiEvidence("prototype-people-unnamed.png")

        // #1646: open the specific unnamed group's person page, then name it.
        compose.tap(hasTestTag("atlas-people-unnamed"))
        compose.waitForNode(hasTestTag("atlas-person-page"), WAIT_MS, useUnmergedTree = true)
        compose.tap(hasTestTag("atlas-person-name"))
        compose.waitForNode(hasTestTag("atlas-person-name-field"), WAIT_MS, useUnmergedTree = true)
        compose.typeText(hasTestTag("atlas-person-name-field"), NAME, KeyboardAfter.Shown)
        compose.tap(hasTestTag("atlas-person-name-save") and isEnabled())
        compose.awaitThat("the name is stored", WAIT_MS) {
            store.peopleReview(epoch1)?.names?.containsValue(NAME) == true
        }
        compose.hideKeyboard()
        val person: PersonKey = store.peopleReview(epoch1)!!.names.entries.single { it.value == NAME }.key
        assertEquals("every photo of the identity belongs to the named person",
            specs.size, store.personMedia(epoch1, person).size)
        // ONE-6A (#1806): the shared page header's back arrow, fixed above the list.
        compose.tap(hasTestTag("atlas-header-back"))
        compose.waitForNode(hasTestTag("atlas-native-person-album"), WAIT_MS, useUnmergedTree = true)
        assertEquals("one named tile", 1,
            compose.onAllNodesWithTag("atlas-native-person-album").fetchSemanticsNodes().size)
        assertTrue("no unnamed tile left over",
            compose.onAllNodesWithTag("atlas-people-unnamed").fetchSemanticsNodes().isEmpty())
        compose.awaitScreenStill("prototype-people-named")
        if (theme == null) saveUiEvidence("prototype-people-named.png")

        return epoch1 to person
    }

    @Test fun hiddenCoverLight() = hiddenCover("light")
    @Test fun hiddenCoverDark() = hiddenCover("dark")

    private fun hiddenCover(theme: String) {
        val (epoch, person) = scanAndName(theme)
        val before = requireNotNull(store.peopleHome(epoch)).people.getValue(person)
        val key = store.faceMedia(epoch, listOf(before.coverFaceUid)).getValue(before.coverFaceUid).key
        val id = specs.keys.single { key in hiddenFaceMediaKeys(setOf("external_primary/$it")) }
        val tile = hasTestTag("atlas-timeline-media-$id")
        fun capture(stage: String, hidden: Boolean) {
            compose.awaitThat("People cover and count $stage", WAIT_MS) {
                val row = host.liveHomePeople(store.activeEpoch())?.people?.get(person)
                row != null && row.mediaCount == (if (hidden) PHOTOS - 1 else PHOTOS) &&
                    (row.coverFaceUid != before.coverFaceUid) == hidden &&
                    compose.exists(hasTestTag("atlas-native-person-album"))
            }
            compose.awaitScreenStill("people-891-$stage-$theme")
            saveUiEvidence("people-891-$stage-$theme.png")
        }
        capture("before", false)
        try {
            compose.tap(hasTestTag("atlas-nav-photos"))
            compose.waitForNode(hasTestTag("atlas-timeline-grid"), WAIT_MS)
            compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(tile)
            compose.tap(tile)
            compose.tap(hasTestTag("atlas-viewer-more"))
            compose.tap(hasTestTag("atlas-viewer-hide"))
            compose.waitForNode(hasTestTag("atlas-hidden-result-undo"), WAIT_MS)
            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForNode(hasTestTag("atlas-timeline-grid"), WAIT_MS)
            openPeople()
            capture("hidden", true)

            compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForNode(hasTestTag("atlas-collections-list"), WAIT_MS)
            val hiddenRow = hasTestTag("atlas-albums-hidden-row")
            compose.onNodeWithTag("atlas-collections-list").performScrollToNode(hiddenRow)
            // The rows by type above it come in a moment later, and the list runs under the pill.
            compose.awaitScreenStill("the Hidden row")
            compose.liftAboveNavPill(hiddenRow, "atlas-collections-list")
            compose.tap(hiddenRow)
            compose.waitForNode(hasTestTag("atlas-hidden-tile"), WAIT_MS)
            compose.onNodeWithTag("atlas-hidden-tile").performTouchInput { longClick() }
            compose.tap(hasTestTag("atlas-hidden-unhide"))
            compose.waitForNode(hasTestTag("atlas-hidden-empty"), WAIT_MS)
            compose.tap(hasTestTag("atlas-header-back"))
            compose.openCollectionsCategory("people", hasTestTag("atlas-people-home"), WAIT_MS)
            capture("restored", false)
        } finally {
            HiddenMediaStore(target).use { check(it.unhide(listOf("external_primary/$id"))) }
        }
    }

    @Test fun oneIdentityIsOneTileThenNamedFoundAndKeptAcrossRestart() {
        val (epoch1, person) = scanAndName()
        // 3b. #39: a scan adds a face. Until the next publication the cluster
        // generation is dirty, exactly as completeEmbeddings leaves it after
        // a photo (dirty=1, pending+1). People keeps the last published person,
        // also when the screen reads its status anew (a recreated Activity).
        store.writableDatabase.execSQL(
            "UPDATE cluster_generation SET dirty=1, pending=pending+1 WHERE singleton=1")
        assertNotNull("People home is served while new faces wait", store.peopleHome(epoch1))
        compose.activityRule.scenario.recreate()
        compose.awaitWindowSettled()
        openPeople()
        compose.waitForNode(hasTestTag("atlas-native-person-album"), WAIT_MS, useUnmergedTree = true)
        compose.waitForNode(hasText(NAME, substring = true), WAIT_MS, useUnmergedTree = true)
        assertEquals("the named person stays during the scan", 1,
            compose.onAllNodesWithTag("atlas-native-person-album").fetchSemanticsNodes().size)
        compose.awaitScreenStill("people-39-during-scan")
        saveUiEvidence("people-39-during-scan.png")

        // 4. The person page shows all of the identity's photos.
        compose.tap(hasTestTag("atlas-native-person-album"))
        compose.waitForNode(hasText(NAME, substring = true), WAIT_MS, useUnmergedTree = true)
        compose.awaitThat("person page shows all $PHOTOS photos", WAIT_MS) { fixtureTilesShown() == specs.keys }
        compose.awaitScreenStill("prototype-person-page")
        saveUiEvidence("prototype-person-page.png")
        compose.tap(hasTestTag("atlas-header-back"))
        compose.waitForNode(hasTestTag("atlas-native-person-album"), WAIT_MS, useUnmergedTree = true)

        // 5. Search by the name finds exactly those photos.
        compose.openGlobalSearch()
        compose.typeText(hasTestTag("atlas-search-field"), NAME.take(4))
        compose.waitForNode(hasTestTag("atlas-search-person-suggestion"), WAIT_MS, useUnmergedTree = true)
        compose.tap(firstOf(hasTestTag("atlas-search-person-suggestion")))
        compose.waitForNode(hasTestTag("atlas-search-person-chip"), WAIT_MS, useUnmergedTree = true)
        compose.awaitThat("Search by name shows the person's photos", WAIT_MS) { fixtureTilesShown() == specs.keys }
        compose.awaitScreenStill("prototype-search-named")
        saveUiEvidence("prototype-search-named.png")

        // 6. Restart: a new host object over the same database, a recreated Activity.
        val before = host
        val oldStore = store
        PeopleScanWorkRuntime.clear()
        installHost()
        assertNotEquals(before, host)
        compose.activityRule.scenario.recreate()
        compose.awaitWindowSettled()
        oldStore.close()
        openPeople()
        val epoch2 = drainUntilKept(person)
        assertNotEquals("a restart serves a new epoch", epoch1, epoch2)
        assertEquals("the person keeps all $PHOTOS photos after restart",
            PHOTOS, store.personMedia(epoch2, person).size)
        compose.waitForNode(hasTestTag("atlas-native-person-album"), WAIT_MS, useUnmergedTree = true)
        compose.waitForNode(hasText(NAME, substring = true), WAIT_MS, useUnmergedTree = true)
        assertEquals("still one person after restart", 1,
            compose.onAllNodesWithTag("atlas-native-person-album").fetchSemanticsNodes().size)
        compose.awaitScreenStill("prototype-people-restarted")
        saveUiEvidence("prototype-people-restarted.png")

        // 7. Photo access lost: the next gallery publication revokes and People hides everyone.
        granted = false
        runBlocking(kotlinx.coroutines.Dispatchers.IO) { host.onGalleryPublication("revoked") { emptyList() } }
        compose.awaitThat("People hidden after revoke", WAIT_MS) {
            compose.onAllNodesWithTag("atlas-native-person-album").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithTag("atlas-people-unnamed").fetchSemanticsNodes().isEmpty()
        }
        assertNull("no scan session without access", runBlocking { runPeopleScanBatch(target) { false } })
        granted = true
    }

    /**
     * #643: "Group faces into people" is the empty page's one button; when the grid
     * already shows people (e.g. imported profiles left by another test) it
     * sits in People ⋮ instead. One tap, no retry: the tap must show the scan
     * running. A tap that People drops while it recomposes is a product
     * finding (#442), not something to retry.
     */
    private fun startDiscovery() {
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
        val emptyPage = compose.exists(hasTestTag("atlas-people-empty"), useUnmergedTree = true) &&
            compose.exists(hasText("Group faces into people"), useUnmergedTree = true)
        if (emptyPage) {
            compose.tap(firstOf(hasText("Group faces into people")), timeoutMs = WAIT_MS) { scanShown() }
            return
        }
        // ONE-6A (#1806): with people on the page, Turn on sits on the scan line.
        compose.awaitThat("People scan line with Turn on") {
            compose.exists(hasTestTag("atlas-people-start"), useUnmergedTree = true)
        }
        compose.tap(hasTestTag("atlas-people-start"), timeoutMs = WAIT_MS) { scanShown() }
    }

    /** The scan has left idle: its progress line shows, or "Group faces into people" is gone from the empty page. */
    private fun scanShown(): Boolean {
        if (compose.exists(hasTestTag("atlas-people-progress-line"), useUnmergedTree = true)) return true
        val empty = compose.exists(hasTestTag("atlas-people-empty"), useUnmergedTree = true)
        return empty && !compose.exists(hasText("Group faces into people"), useUnmergedTree = true)
    }

    private fun openPeople() {
        compose.openPeopleSection(WAIT_MS)
        compose.waitForNode(hasTestTag("atlas-people-home"), WAIT_MS, useUnmergedTree = true)
    }

    /**
     * Runs scan batches, as the worker would, until nothing is pending in the
     * live epoch; returns that epoch.
     *
     * #658: the Activity may publish the gallery again at any moment (a late
     * MediaStore refresh after the fixture inserts, or the Activity's own
     * second pass after a recreate). The host then moves to a new epoch:
     * while it publishes, `acquire` returns null, and afterwards the new epoch
     * has its own pending photos. "Done" therefore means a batch reported
     * NO_PENDING for the same epoch that is still live after it, never just
     * "the last batch had nothing to do". The 60 s bound and the batch cap
     * stay as strict as before.
     */
    private fun drainScan(): String {
        val deadline = SystemClock.elapsedRealtime() + 60_000L
        var batches = 0
        var moves = 0
        while (true) {
            val before = liveScanEpoch()
            val result = before?.let { runBlocking { runPeopleScanBatch(target) { false } } }
            if (result == null) {
                // The host is still publishing the gallery to its new epoch.
                val left = deadline - SystemClock.elapsedRealtime()
                check(left > 0) { "no scan session within 60 s (epoch moved $moves times)" }
                compose.awaitThat("a scan session within 60 s (epoch moved $moves times)", left) {
                    liveScanEpoch() != null
                }
                continue
            }
            if (result.stop == FaceBatchStop.NO_PENDING) {
                val after = liveScanEpoch()
                if (after == before) {
                    compose.waitForIdle()
                    return after
                }
                // A new publication arrived during or after the batch: drain it too.
                // A publication loop would be an app bug, not something to wait out.
                check(++moves <= 5) { "the gallery kept republishing: epoch moved $moves times" }
                Log.i("ATLAS_TEST", "drainScan: epoch moved during the drain ($moves)")
                continue
            }
            check(++batches <= 600) { "scan did not finish: ${result.stop}" }
        }
    }

    /**
     * #658: after a restart the Activity publishes the gallery more than once
     * (first without, then with the evidence screenshots saved earlier), so
     * the epoch one [drainScan] returns can be replaced a moment later and
     * its rows dropped. Drains again until the drained live epoch still
     * serves [person]'s photos. A person really lost across the restart
     * still fails: no new epoch arrives, or the live epoch stays put with
     * fewer photos.
     */
    private fun drainUntilKept(person: PersonKey): String {
        var epoch = drainScan()
        repeat(5) {
            if (store.personMedia(epoch, person).size == PHOTOS) return epoch
            Log.i("ATLAS_TEST", "drainUntilKept: epoch $epoch lacks the person, draining again")
            val lacking = epoch
            compose.awaitThat("a new gallery publication after epoch $lacking, which lacks " +
                "the person's photos", WAIT_MS) { liveScanEpoch() != lacking }
            epoch = drainScan()
        }
        return epoch
    }

    /** The epoch a worker would scan right now, or null while the host is publishing. */
    private fun liveScanEpoch(): String? = PeopleScanWorkRuntime.acquire(target)?.use { it.epoch }

    /** MediaStore ids of the fixture photos currently laid out as grid tiles. */
    private fun fixtureTilesShown(): Set<Long> =
        compose.onAllNodes(SemanticsMatcher("media tile") { node ->
            tileId(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()) != null
        }, useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNull { tileId(it.config[SemanticsProperties.TestTag]) }
            .filter { it in specs }.toSet()

    private fun tileId(tag: String): Long? = when {
        tag.startsWith("atlas-timeline-media-") -> tag.removePrefix("atlas-timeline-media-").toLongOrNull()
        tag.startsWith("atlas-grid-media-") -> tag.removePrefix("atlas-grid-media-")
            .substringBefore('-').toLongOrNull()
        else -> null
    }

    /** Matches only the first node [matcher] finds now, for a tap on one of several. */
    private fun firstOf(matcher: SemanticsMatcher): SemanticsMatcher {
        compose.awaitThat("${matcher.description} to exist") { compose.exists(matcher) }
        val id = compose.onAllNodes(matcher).fetchSemanticsNodes().first().id
        return SemanticsMatcher("first of ${matcher.description}") { it.id == id }
    }

    private companion object {
        const val PHOTOS = 6
        const val NAME = "Synthetic Ada"
        const val FOLDER = "ATLAS-People-Prototype"
        /** Scans, decodes and MediaStore work run on real time on a slow emulator. */
        const val WAIT_MS = 60_000L
    }
}
