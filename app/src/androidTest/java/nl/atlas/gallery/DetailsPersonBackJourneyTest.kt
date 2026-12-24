package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceBatchStop
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.OnnxFaceEmbedder
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featureface.work.runPeopleScanBatch
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.BackStop
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.backChain
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * The owner's report (2026-12-10 00:50Z), end to end in the real MainActivity:
 * Pictures → photo → swipe-up Details → tap the person → their page opens →
 * Back → the SAME photo with Details still open (it used to land in
 * Collections). People runs on an isolated app-private FaceIndexStore with the
 * bundled YuNet + SFace models over [SyntheticFace] drawings this test writes
 * to MediaStore and deletes. No real person or photo is used.
 * Renders: Details with the named person, and the person page over the photo,
 * light 100 %, dark 100 % and dark 200 %.
 */
@RunWith(AndroidJUnit4::class)
class DetailsPersonBackLightJourneyTest : DetailsPersonBackJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class DetailsPersonBackDarkJourneyTest : DetailsPersonBackJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class DetailsPersonBackDark200JourneyTest : DetailsPersonBackJourney(dark = true, fontScale = 2f)

/**
 * Six drawn faces of one invented person in MediaStore and an isolated People
 * index over them, under the real MainActivity. With [photoGrantToken] People
 * keeps its catalogue while the library changes, as on a phone with full photo
 * access; without it every library change starts People again.
 */
abstract class SyntheticPersonDetailsJourney(private val dark: Boolean, private val fontScale: Float,
    private val photoGrantToken: String? = null) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val target: Context = instrumentation.targetContext
    private val specs = HashMap<Long, SyntheticFace.Spec>()
    protected val ids = mutableListOf<Long>()
    protected val names = HashMap<Long, String>()
    private lateinit var store: FaceIndexStore
    private lateinit var host: PeopleDiscoveryHost

    /** How many pictures, which folder and which drawing each 1-based one is; FIND-COMBO-3 (#1920) uses two folders. */
    protected open val pictures: Int = 6
    protected open fun folderOf(i: Int): String = FOLDER
    protected open fun specOf(i: Int): SyntheticFace.Spec =
        SyntheticFace.Spec(480, 480, 0.4f + 0.02f * i, 0.5f, 0.8f + 0.01f * i)

    /** Six cartoon faces of one invented person, dated ahead so they lead Pictures. */
    private val fixtures = object : TestRule {
        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
                clearGalleryInventoryCacheForTest(target)
                delete()
                try { insert(); base.evaluate() } finally { delete() }
            }
        }
    }

    private val isolatedHost = object : TestRule {
        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                val dir = File(target.cacheDir, "details-person-1802-" + UUID.randomUUID()).apply { mkdirs() }
                val file = File(dir, "faces.db")
                val context = object : ContextWrapper(target) {
                    override fun getDatabasePath(name: String): File = file
                    override fun openOrCreateDatabase(name: String, mode: Int,
                        factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
                        SQLiteDatabase.openOrCreateDatabase(file, factory)
                    override fun openOrCreateDatabase(name: String, mode: Int,
                        factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
                        SQLiteDatabase.openDatabase(file.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
                }
                PeopleScanWorkRuntime.clear()
                store = FaceIndexStore(context)
                host = PeopleDiscoveryHost(
                    store = store,
                    photoGrantCurrent = { true },
                    photoGrantToken = { photoGrantToken },
                    optInMemory = if (photoGrantToken == null) PeopleOptInMemory.NONE
                        else PeopleCatalogueCarryOverTest.Memory(),
                    inferenceFactory = {
                        FaceEmbeddingPipeline.forOnnx(
                            OnnxFaceDetector.fromAssets(target.assets, scoreThreshold = 0.6f),
                            OnnxFaceEmbedder.fromAssets(target.assets))
                    },
                    // Draw the fixture's face again from its spec; nothing else is decoded.
                    readerFor = { directory ->
                        FaceFrameReader { lease, _ ->
                            val id = ContentUris.parseId(Uri.parse(directory.authorizedUri(lease.media)))
                            AndroidBitmapFaceFrame(SyntheticFace.bitmap(specs.getValue(id)))
                        }
                    },
                    power = { PeoplePowerState(true, batteryNotLow = true, storageNotLow = true) },
                    scheduler = object : PeopleScanScheduling {
                        override fun start() = Unit
                        override fun next() = Unit
                        override fun later() = Unit
                        override fun cancel() = Unit
                    },
                    faceCropDecoder = MediaStoreFaceCropDecoder(target.contentResolver)
                )
                PeopleDiscoveryHost.replaceAppForTest(host)
                try { base.evaluate() } finally {
                    PeopleDiscoveryHost.replaceAppForTest(null)
                    PeopleScanWorkRuntime.clear()
                    store.close()
                    dir.deleteRecursively()
                }
            }
        }
    }

    protected val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(isolatedHost).around(compose)

    protected fun scanAndNameOnePerson() {
        compose.openPeopleSection()
        compose.waitForNode(hasTestTag("atlas-people-home"))
        if (compose.exists(hasText("Discover faces"))) {
            compose.tap(hasText("Discover faces"))
        } else {
            compose.tap(hasTestTag("atlas-header-more"))
            compose.waitForNode(hasTestTag("atlas-people-start"))
            compose.tap(hasTestTag("atlas-people-start"))
        }
        compose.awaitThat("People scan session", 60_000L) { liveEpoch() != null }
        var epoch: String? = null
        for (batch in 0 until 600) {
            val live = liveEpoch()
            val outcome = live?.let { runBlocking { runPeopleScanBatch(target) { false } } }
            if (outcome?.stop == FaceBatchStop.NO_PENDING && liveEpoch() == live &&
                store.peopleReview(requireNotNull(live))?.clusters?.unknownClusters?.isNotEmpty() == true) {
                epoch = live
                break
            }
            if (outcome == null) compose.awaitThat("published People scan", 60_000L) { liveEpoch() != null }
        }
        val scope = checkNotNull(epoch) { "Synthetic People scan published no group" }
        val group = requireNotNull(store.peopleReview(scope)).clusters.unknownClusters
            .maxBy { it.members.size }
        val anchor = group.id.anchor.localHex
        check(host.nameUnknownCluster(PhotoPerson.Unnamed(scope, anchor, anchor), PERSON_NAME)) {
            "Naming the synthetic group failed"
        }
    }

    private fun liveEpoch(): String? = PeopleScanWorkRuntime.acquire(target)?.use { it.epoch }

    private fun insert() {
        val noon = java.time.LocalDate.now().plusDays(4).atTime(12, 0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        for (i in 1..pictures) {
            val spec = specOf(i)
            val taken = noon - i * 60_000L
            val name = "IMG_details1802_person_$i.png"
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, folderOf(i))
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Could not create synthetic face fixture $i" }
            val bitmap: Bitmap = SyntheticFace.bitmap(spec)
            try {
                requireNotNull(target.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { bitmap.recycle() }
            target.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
            val id = ContentUris.parseId(uri)
            specs[id] = spec
            ids += id
            names[id] = name
        }
    }

    private fun delete() {
        for (folder in (1..pictures).map(::folderOf).toSet()) runCatching {
            target.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(folder))
        }
    }

    protected fun shown(what: String, matcher: SemanticsMatcher) {
        compose.awaitThat(what, 60_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    protected fun gone(what: String, matcher: SemanticsMatcher) {
        compose.awaitThat("$what gone", 30_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    companion object {
        const val FOLDER = "Pictures/ATLAS-Details-Person-1802/"
        const val PERSON_NAME = "Synthetic Ada"
    }
}

abstract class DetailsPersonBackJourney(dark: Boolean, fontScale: Float) :
    SyntheticPersonDetailsJourney(dark, fontScale) {
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    @Test fun personFromDetailsThenBackReturnsToTheSamePhotoWithDetailsOpen() {
        scanAndNameOnePerson()

        // Pictures → the first fixture photo → Details.
        compose.tap(hasTestTag("atlas-nav-photos"))
        val first = ids.first()
        shown("fixture in Pictures", hasTestTag("atlas-timeline-media-$first"))
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag("atlas-timeline-media-$first"))
        compose.onNodeWithTag("atlas-timeline-media-$first").performClick()
        compose.openViewerDetails()
        shown("the named person in Details", hasText(PERSON_NAME))
        compose.onNodeWithTag("atlas-details-people").performScrollTo()
        compose.waitForIdle()
        saveUiEvidence("details-people-1802-$suffix-person-row.png")

        // Tap the person: their page opens ABOVE the photo.
        freshPerformanceSamples()
        compose.onNodeWithTag("atlas-details-person-1").performClick()
        shown("person page layer", hasTestTag("atlas-details-layer-person"))
        // #1020: every way to a person's page counts for the Performance page's person row.
        compose.assertEntryIsCounted("action_a10_ms", "a person from Details")
        compose.waitForIdle()
        saveUiEvidence("details-people-1802-$suffix-person-page.png")

        // Back: the same photo, Details still open (not Collections). A real
        // Back key (REAL-USE-1 #1925), as the owner pressed it.
        compose.backChain(BackStop("Details of the same photo", hasTestTag("atlas-viewer-details"),
            hasTestTag("atlas-details-value-Name") and hasText(names.getValue(first))))
        gone("person page layer", hasTestTag("atlas-details-layer-person"))
        assertTrue("Back must not leave the viewer for Collections",
            compose.exists(hasTestTag("atlas-viewer")))

        // REAL-USE-1 (#1925), autodev#2282 on the emulator (NAV-1 left it
        // JVM-only): Find this person → results → their album → Back →
        // results (→ Back → the photo it started from: #1935).
        // #142: it stays in the top row with the sheet open.
        shown("Find this person", hasTestTag("atlas-viewer-find-person"))
        compose.tap(hasTestTag("atlas-viewer-find-person"))
        // One face: Atlas asks to confirm it first (run 48887254449: "One face
        // detected. Confirm it to search.").
        shown("face picker or results", hasTestTag("atlas-query-face-confirm") or
            hasTestTag("atlas-face-results-grid"))
        if (compose.exists(hasTestTag("atlas-query-face-confirm"))) {
            compose.tap(hasTestTag("atlas-query-face-confirm"))
        }
        shown("face results", hasTestTag("atlas-face-results-grid"))
        freshPerformanceSamples()
        compose.tap(hasTestTag("atlas-face-results-album"))
        gone("face results", hasTestTag("atlas-face-results-grid"))
        compose.assertEntryIsCounted("action_a10_ms", "a person from Find this person")
        saveUiEvidence("real-use-1925-find-person-album-$suffix.png")
        // The next Back should land on the photo Find this person started from;
        // on main it lands on Pictures (#1935, red in every variant on PR #1930).
        // Its fix unit adds that stop here, so this PR does not merge red.
        compose.backChain(BackStop("face results", hasTestTag("atlas-face-results-grid")))
    }
}
