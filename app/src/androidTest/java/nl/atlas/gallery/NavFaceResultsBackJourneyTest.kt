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
import androidx.compose.ui.test.performScrollToIndex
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
import nl.atlas.gallery.testkit.awaitThat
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
class _UnusedLightJourneyTest : DetailsPersonBackJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class _UnusedDarkJourneyTest : DetailsPersonBackJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class _UnusedDark200JourneyTest : DetailsPersonBackJourney(dark = true, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class NavFaceResultsBackJourneyTest : DetailsPersonBackJourney(dark = false, fontScale = 1f)

abstract class DetailsPersonBackJourney(private val dark: Boolean, private val fontScale: Float) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"
    private val specs = HashMap<Long, SyntheticFace.Spec>()
    private val ids = mutableListOf<Long>()
    private val names = HashMap<Long, String>()
    private lateinit var store: FaceIndexStore
    private lateinit var host: PeopleDiscoveryHost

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

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(isolatedHost).around(compose)

    @Test fun personFromDetailsThenBackReturnsToTheSamePhotoWithDetailsOpen() {
        scanAndNameOnePerson()

        // Pictures → the first fixture photo → Details.
        compose.tap(hasTestTag("atlas-nav-photos"))
        val first = ids.first()
        shown("fixture in Pictures", hasTestTag("atlas-timeline-media-$first"))
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag("atlas-timeline-media-$first"))
        compose.onNodeWithTag("atlas-timeline-media-$first").performClick()
        shown("viewer", hasTestTag("atlas-viewer-details-open"))
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        shown("Details", hasTestTag("atlas-viewer-details"))
        shown("the named person in Details", hasText(PERSON_NAME))
        compose.onNodeWithTag("atlas-details-people").performScrollTo()
        compose.waitForIdle()
        saveUiEvidence("details-people-1802-$suffix-person-row.png")

        // Tap the person: their page opens ABOVE the photo.
        compose.onNodeWithTag("atlas-details-person-1").performClick()
        shown("person page layer", hasTestTag("atlas-details-layer-person"))
        compose.waitForIdle()
        saveUiEvidence("details-people-1802-$suffix-person-page.png")

        // Back: the same photo, Details still open (not Collections).
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        gone("person page layer", hasTestTag("atlas-details-layer-person"))
        shown("Details after Back", hasTestTag("atlas-viewer-details"))
        shown("Details of the same photo",
            hasTestTag("atlas-details-value-Name") and hasText(names.getValue(first)))
        assertTrue("Back must not leave the viewer for Collections",
            compose.exists(hasTestTag("atlas-viewer")))
    }

    /**
     * NAV-1B (#1884): real host route, real indexed synthetic faces and the
     * saved NAV-1 stack. Return to the *same* results grid and tile, then
     * open a photo and return again. No mock route replaces MainActivity.
     */
    @Test fun faceResultsPersonBackKeepsResultsAndPhotoReturn() {
        scanAndNameOnePerson()
        compose.tap(hasTestTag("atlas-nav-photos"))
        val first = ids.first()
        shown("reference photo", hasTestTag("atlas-timeline-media-$first"))
        compose.onNodeWithTag("atlas-timeline-grid")
            .performScrollToNode(hasTestTag("atlas-timeline-media-$first"))
        compose.onNodeWithTag("atlas-timeline-media-$first").performClick()
        shown("viewer", hasTestTag("atlas-viewer"))
        shown("indexed Find this person action", hasTestTag("atlas-viewer-find-person"))
        compose.tap(hasTestTag("atlas-viewer-find-person"))
        shown("face picker", hasTestTag("atlas-query-face-picker"))
        shown("face picker confirmation", hasTestTag("atlas-query-face-confirm"))
        compose.tap(hasTestTag("atlas-query-face-confirm"))
        shown("face results grid", hasTestTag("atlas-face-results-grid"))
        shown("person album entry", hasTestTag("atlas-face-results-album"))

        // Scroll the actual ranked results, not a synthetic Compose-only grid.
        // A visible result tile is the anchor restored by Back.
        compose.onNodeWithTag("atlas-face-results-grid")
            .performScrollToIndex(2)
        shown("ranked result before opening person", hasTestTag("atlas-face-result-0"))
        saveUiEvidence("nav-1884-face-results-before-person.png")
        compose.tap(hasTestTag("atlas-face-results-album"))
        shown("confirmed person page", hasText(PERSON_NAME))
        saveUiEvidence("nav-1884-face-results-person.png")

        systemBack()
        shown("results restored after person Back", hasTestTag("atlas-face-results-grid"))
        shown("ranked result restored", hasTestTag("atlas-face-result-0"))
        saveUiEvidence("nav-1884-face-results-after-person-back.png")

        compose.tap(hasTestTag("atlas-face-result-0"))
        shown("photo from restored results", hasTestTag("atlas-viewer"))
        saveUiEvidence("nav-1884-face-results-photo.png")
        systemBack()
        shown("same results after photo Back", hasTestTag("atlas-face-results-grid"))
        shown("same ranked result after photo Back", hasTestTag("atlas-face-result-0"))
    }

    private fun systemBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun scanAndNameOnePerson() {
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
        for (i in 1..6) {
            val spec = SyntheticFace.Spec(480, 480, 0.4f + 0.02f * i, 0.5f, 0.8f + 0.01f * i)
            val taken = noon - i * 60_000L
            val name = "IMG_details1802_person_$i.png"
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER)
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
        runCatching {
            target.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(FOLDER))
        }
    }

    private fun shown(what: String, matcher: SemanticsMatcher) {
        compose.awaitThat(what, 60_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun gone(what: String, matcher: SemanticsMatcher) {
        compose.awaitThat("$what gone", 30_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    private companion object {
        const val FOLDER = "Pictures/ATLAS-Details-Person-1802/"
        const val PERSON_NAME = "Synthetic Ada"
    }
}
