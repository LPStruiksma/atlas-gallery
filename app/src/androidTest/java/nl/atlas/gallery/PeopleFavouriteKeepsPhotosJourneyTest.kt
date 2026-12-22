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
 * #1765: favouriting photos must not make them vanish from their person. In the
 * real MainActivity, over an isolated app-private FaceIndexStore with the bundled
 * YuNet + SFace models and [SyntheticFace] drawings (no real person or photo):
 * name a person with six photos, open their page ("6 photos"), favourite two of
 * the photos in MediaStore (which moves their generation), let People republish
 * its catalogue, and the page still shows six photos, no photo is queued for a
 * rescan and every confirmed face is kept, also after the store is reopened.
 */
@RunWith(AndroidJUnit4::class)
class PeopleFavouriteKeepsPhotosJourneyTest : PeopleFavouriteKeepsPhotosJourney(dark = false, fontScale = 1f)

abstract class PeopleFavouriteKeepsPhotosJourney(private val dark: Boolean, private val fontScale: Float) {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"
    private val specs = HashMap<Long, SyntheticFace.Spec>()
    private val ids = mutableListOf<Long>()
    private val names = HashMap<Long, String>()
    private lateinit var store: FaceIndexStore
    private lateinit var storeContext: Context
    private lateinit var host: PeopleDiscoveryHost

    /** Six cartoon faces of one invented person, dated ahead so they lead Pictures. */
    private val fixtures = object : TestRule {
        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                    .forEach { instrumentation.uiAutomation.grantRuntimePermission(target.packageName, it) }
                clearGalleryInventoryCacheForTest(target)
                delete()
                var primary: Throwable? = null
                try {
                    insert()
                    base.evaluate()
                } catch (failure: Throwable) {
                    primary = failure
                    throw failure
                } finally {
                    try { delete() } catch (cleanup: Throwable) {
                        if (primary == null) throw cleanup
                        else primary.addSuppressed(cleanup)
                    }
                }
            }
        }
    }

    private val isolatedHost = object : TestRule {
        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                val dir = File(target.cacheDir, "people-fav-1765-" + UUID.randomUUID()).apply { mkdirs() }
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
                storeContext = context
                store = FaceIndexStore(storeContext)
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

    @Test fun favouritingTwoPhotosKeepsAllSixInTheirPerson() {
        scanAndNameOnePerson()
        openPersonPage()
        shown("six photos before", hasText("6 photos"))
        saveUiEvidence("people-fav-1765-$suffix-before.png")

        // Stay on the person page through the favourites: Back presses here can
        // leave the app (#1765, run 50690716544).
        val before = generations()
        val revisionsBefore = catalogRevisions()
        assertTrue(revisionsBefore.size >= 6)
        val queuedBefore = queuedPhotos()
        for (id in ids.take(2)) favourite(id)
        val after = generations()
        assertTrue("favouriting must move MediaStore's generation (else this proves nothing)",
            ids.take(2).all { after.getValue(it) > before.getValue(it) })
        assertEquals("the other photos are untouched", before.filterKeys { it !in ids.take(2) },
            after.filterKeys { it !in ids.take(2) })

        // The gallery inventory refreshes on the MediaStore change and People
        // republishes its catalogue: exactly the two favourited rows get a new revision.
        compose.awaitThat("People republished the two favourites", 90_000L) {
            catalogRevisions().entries.count { it.value != revisionsBefore[it.key] } == 2
        }
        // Without full photo access every library change starts People again, so
        // the session can be away for a moment after the republish.
        var live: String? = null
        compose.awaitThat("People has a readable session after the favourites", 90_000L) {
            live = liveEpoch()?.takeIf { store.peopleReview(it) != null }
            live != null
        }
        val epoch = checkNotNull(live)
        assertEquals("no photo may be queued for a rescan", queuedBefore, queuedPhotos())
        assertEquals("every confirmed face is kept", 6,
            requireNotNull(store.peopleReview(epoch)).clusters.reviews.confirmed.size)

        // A new publication closes the Details person page (run 50976359805),
        // so open it again from a freshly opened photo.
        reopenPersonPage()
        shown("six photos after favouriting", hasText("6 photos"))
        saveUiEvidence("people-fav-1765-$suffix-after.png")

        // Reopening a helper intentionally makes the previous permission epoch
        // dormant: onOpen must not expose face data before Android grants are
        // checked again. The synthetic grant is still live, so explicitly
        // revive it before proving that the six confirmed faces persisted.
        store.close()
        store = FaceIndexStore(storeContext)
        assertEquals("reopened store must initially deny stale permission reads",
            null, store.peopleReview(epoch))
        assertEquals("reopened store must have no active epoch", null, store.activeEpoch())
        for (permission in listOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)) {
            check(target.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                "Synthetic media permission was revoked before helper reopen: $permission"
            }
        }
        assertEquals("the authorised dormant epoch must survive helper reopen",
            epoch, store.reviveDormantEpoch())
        assertEquals("no photos are queued after reauthorisation", queuedBefore, queuedPhotos())
        assertEquals("confirmed faces survive a fresh database helper", 6,
            requireNotNull(store.peopleReview(epoch)).clusters.reviews.confirmed.size)
    }

    private fun openPersonPage() {
        shown("Pictures navigation", hasTestTag("atlas-nav-photos"))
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
        compose.onNodeWithTag("atlas-details-person-1").performClick()
        shown("person page layer", hasTestTag("atlas-details-layer-person"))
        compose.waitForIdle()
    }

    private fun reopenPersonPage() {
        // The viewer opened before the favourites holds the old publication, so
        // its Details opens nothing (#2181). Close it, one Back per open layer,
        // each waited for, and open the photo again.
        compose.waitForIdle()
        for (layer in listOf("atlas-details-layer-person", "atlas-viewer-details", "atlas-viewer")) {
            if (!compose.exists(hasTestTag(layer))) continue
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            gone(layer, hasTestTag(layer))
        }
        openPersonPage()
    }

    private fun favourite(id: Long) {
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
        check(target.contentResolver.update(uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, 1) }, null, null) == 1) {
            "Could not favourite synthetic photo $id"
        }
    }

    private fun generations(): Map<Long, Long> = buildMap {
        target.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.GENERATION_MODIFIED),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(FOLDER), null)!!.use { c ->
            while (c.moveToNext()) put(c.getLong(0), c.getLong(1))
        }
    }

    private fun catalogRevisions(): Map<String, String> = buildMap {
        store.readableDatabase.rawQuery("SELECT media_key,revision FROM catalog", null).use { c ->
            while (c.moveToNext()) put(c.getString(0), c.getString(1))
        }
    }

    private fun queuedPhotos(): Int =
        store.readableDatabase.rawQuery("SELECT COUNT(*) FROM catalog WHERE state!='processed'", null)
            .use { check(it.moveToFirst()); it.getInt(0) }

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
            val name = "IMG_peoplefav1765_$i.png"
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
        // Propagate provider exceptions; fixture setup and teardown must not
        // silently leave synthetic MediaStore rows behind for another test.
        target.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(FOLDER))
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
        const val FOLDER = "Pictures/ATLAS-People-Fav-1765/"
        const val PERSON_NAME = "Synthetic Ada"
    }
}
