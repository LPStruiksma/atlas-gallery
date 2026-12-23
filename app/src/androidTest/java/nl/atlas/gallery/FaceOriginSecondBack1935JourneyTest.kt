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
import android.view.KeyEvent
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
 * #1935: real MainActivity and two physical Back key events from a synthetic
 * person's album. The second Back is not enough on its own: the viewer must
 * show the unique original MediaStore fixture, verified via Details.
 */
@RunWith(AndroidJUnit4::class)
class FaceOriginSecondBackLight1935JourneyTest : FaceOriginSecondBack1935Journey(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class FaceOriginSecondBackDark1935JourneyTest : FaceOriginSecondBack1935Journey(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class FaceOriginSecondBack1935JourneyTest : FaceOriginSecondBack1935Journey(dark = true, fontScale = 2f)

abstract class FaceOriginSecondBack1935Journey(private val dark: Boolean, private val fontScale: Float) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"
    private val specs = HashMap<Long, SyntheticFace.Spec>()
    private val ids = mutableListOf<Long>()
    private val ownedUris = mutableListOf<Uri>()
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
                try { insert(); base.evaluate() } finally {
                    ownedUris.forEach { target.contentResolver.delete(it, null, null) }
                }
            }
        }
    }

    private val isolatedHost = object : TestRule {
        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                val dir = File(target.cacheDir, "face-origin-back-1935-" + UUID.randomUUID()).apply { mkdirs() }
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

    protected val compose = createAndroidComposeRule<MainActivity>()

    /** ROT-1b (#1944) turns the phone here; the plain journeys go straight on. */
    protected open fun atFaceResults() = Unit

    /** Only the plain journeys publish the declared screenshots (scripts/ui-evidence.d). */
    protected open val savesEvidence: Boolean get() = true

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(isolatedHost).around(compose)

    @Test fun twoHardwareBackPressesReturnFromTheAlbumToTheOriginalPicture() {
        scanAndNameOnePerson()
        compose.tap(hasTestTag("atlas-nav-photos"))
        val first = ids.first()
        val start = hasTestTag("atlas-timeline-media-$first")
        shown("original fixture in Pictures", start)
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(start)
        compose.onNodeWithTag("atlas-timeline-media-$first").performClick()
        shown("Find this person on the original viewer", hasTestTag("atlas-viewer-find-person"))
        compose.onNodeWithTag("atlas-viewer-find-person").performClick()
        confirmOriginalFace()
        shown("face results", hasTestTag("atlas-face-results-grid"))
        atFaceResults()
        shown("matching person's album action", hasTestTag("atlas-face-results-album"))
        compose.onNodeWithTag("atlas-face-results-album").performClick()
        shown("person album", hasTestTag("atlas-person-album-count"))
        gone("face results behind album", hasTestTag("atlas-face-results-grid"))

        pressHardwareBack()
        shown("first Back returns to face results", hasTestTag("atlas-face-results-grid"))
        gone("person album after first Back", hasTestTag("atlas-person-album-count"))
        compose.waitForIdle()
        if (savesEvidence) saveUiEvidence("face-origin-back-1935-$suffix-face-results-after-first-back.png")

        pressHardwareBack()
        val detailsButton = hasTestTag("atlas-viewer-details-open")
        shown("second Back reopens the photo viewer, not Pictures", detailsButton)
        gone("face results after second Back", hasTestTag("atlas-face-results-grid"))
        gone("Pictures timeline after second Back", hasTestTag("atlas-timeline-grid"))
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        shown("Details after second Back", hasTestTag("atlas-viewer-details"))
        val name = hasTestTag("atlas-details-value-Name")
        val original = name and hasText(names.getValue(first))
        shown("Details must identify the exact originating photo", original)
        assertEquals("exactly one Name row", 1,
            compose.onAllNodes(name, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("exactly one original Name row", 1,
            compose.onAllNodes(original, useUnmergedTree = true).fetchSemanticsNodes().size)
        names.values.filter { it != names.getValue(first) }.forEach { wrong ->
            assertTrue("Wrong fixture Name must not appear: $wrong",
                compose.onAllNodes(name and hasText(wrong), useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty())
        }
        compose.waitForIdle()
        if (savesEvidence) saveUiEvidence("face-origin-back-1935-$suffix-original-details-after-second-back.png")
    }

    // The established face picker may return Busy while the shared test
    // runtime is settling. Retry only that explicit state; other failures
    // are reported as the actual state and cannot satisfy this journey.
    private fun confirmOriginalFace() {
        val confirm = "atlas-query-face-confirm"
        val busy = "atlas-query-face-busy"
        val terminals = listOf(confirm, busy, "atlas-query-face-empty",
            "atlas-query-face-failure", "atlas-query-face-unavailable")
        repeat(3) { attempt ->
            compose.awaitThat("terminal original-face picker", 30_000L) {
                terminals.any { compose.exists(hasTestTag(it)) }
            }
            val seen = terminals.filter { compose.exists(hasTestTag(it)) }
            if (confirm in seen) {
                compose.onNodeWithTag(confirm).performClick()
                return
            }
            check(busy in seen && attempt < 2) { "Original face picker state: $seen" }
            compose.tap(hasText("Try again"))
        }
    }

    private fun pressHardwareBack() {
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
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
            val name = "IMG_face_origin_1935_${UUID.randomUUID()}_$i.png"
            val uri = requireNotNull(target.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER)
                    put(MediaStore.Images.Media.DATE_TAKEN, taken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Could not create synthetic face fixture $i" }
            ownedUris += uri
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

    protected fun shown(what: String, matcher: SemanticsMatcher) {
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
        const val FOLDER = "Pictures/ATLAS-Face-Origin-1935/"
        const val PERSON_NAME = "Synthetic Origin Fixture"
    }
}
