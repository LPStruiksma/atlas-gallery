package nl.atlas.gallery

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.MediaRecordFaceView
import nl.atlas.gallery.featureface.OnDeviceFaceLocator
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.toDurableFaceKey
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import nl.atlas.gallery.featureface.work.PeopleScanWorkRuntime
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.FaceIndexStore
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.io.File

/**
 * Benchmark-only isolated People host, adapted from the existing People
 * prototype and PERF-11C witnesses. Place inside the emulator-only owned
 * fixture rule and outside the Activity rule. No real face is decoded and
 * no app-private production People database is opened or reset.
 */
internal class BenchmarkNamedPeople : TestRule {
    private lateinit var store: FaceIndexStore
    private lateinit var host: PeopleDiscoveryHost
    private var seeded = false
    private val name = "Synthetic Bench Person"
    private val person = PersonKey("bench-1241-person")

    override fun apply(base: Statement, description: Description): Statement =
        object : Statement() {
            override fun evaluate() {
                val target = InstrumentationRegistry.getInstrumentation().targetContext
                val dir = java.nio.file.Files.createTempDirectory(target.cacheDir.toPath(), "bench-1241-people-").toFile()
                var opened: FaceIndexStore? = null
                var failure: Throwable? = null
                try {
                    val file = File(dir, "faces.db")
                    val context = object : ContextWrapper(target) {
                        override fun getDatabasePath(name: String): File = file
                        override fun openOrCreateDatabase(name: String, mode: Int,
                            factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
                            SQLiteDatabase.openOrCreateDatabase(file, factory)
                        override fun openOrCreateDatabase(name: String, mode: Int,
                            factory: SQLiteDatabase.CursorFactory?,
                            errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
                            SQLiteDatabase.openDatabase(file.path, factory,
                                SQLiteDatabase.CREATE_IF_NECESSARY, errorHandler)
                    }
                    store = FaceIndexStore(context).also { opened = it }
                    host = PeopleDiscoveryHost(
                        store = store,
                        photoGrantCurrent = { readGalleryMediaGrant(target).images },
                        inferenceFactory = { OnDeviceFaceLocator { emptyList() } },
                        readerFor = { FaceFrameReader { _, _ -> error("Benchmark never scans a face") } },
                        power = { PeoplePowerState(charging = false, batteryNotLow = true, storageNotLow = true) },
                        scheduler = object : PeopleScanScheduling {
                            override fun start() = Unit
                            override fun next() = Unit
                            override fun later() = Unit
                            override fun cancel() = Unit
                        }
                    )
                    PeopleScanWorkRuntime.clear()
                    PeopleDiscoveryHost.replaceAppForTest(host)
                    base.evaluate()
                } catch (error: Throwable) {
                    failure = error
                    throw error
                } finally {
                    seeded = false
                    var cleanupFailure: Throwable? = null
                    fun cleanup(block: () -> Unit) {
                        try { block() } catch (error: Throwable) {
                            val original = cleanupFailure
                            if (original == null) cleanupFailure = error else original.addSuppressed(error)
                        }
                    }
                    cleanup { PeopleDiscoveryHost.replaceAppForTest(null) }
                    cleanup { PeopleScanWorkRuntime.clear() }
                    cleanup { opened?.close() }
                    cleanup { check(dir.deleteRecursively()) { "Benchmark People cleanup failed: $dir" } }
                    cleanupFailure?.let { error ->
                        val original = failure
                        if (original == null) throw error else original.addSuppressed(error)
                    }
                }
            }
        }

    /**
     * Call once, off main, using the actual completed grant publication's
     * epoch (the same token MainActivity uses) and its full inventory.
     * Stage the production catalogue but seed confirmed memberships ONLY
     * for the benchmark rule's exact owned photos, not the video or any
     * unrelated emulator rows. The synthetic embeddings are not model output.
     */
    fun seed(galleryGrant: String, items: List<MediaRecord>,
             ownedIds: Set<Long>): PerformanceSuiteTest.NamedPerson {
        check(!seeded) { "Benchmark People fixture was already seeded" }
        val photos = BenchmarkSelection.ownedPhotos(items, ownedIds, PerformanceSuiteTest.PHOTO_COUNT)
        host.start(galleryGrant, MediaRecordFaceView(items))
        val epoch = checkNotNull(host.displayEpoch(galleryGrant))
        check(host.serves(galleryGrant)) { "Benchmark People publication is not live" }

        val db = store.writableDatabase
        val revisions = HashMap<String, String>()
        db.rawQuery("SELECT media_key,revision FROM catalog", null).use { c ->
            while (c.moveToNext()) revisions[c.getString(0)] = c.getString(1)
        }
        db.beginTransaction()
        try {
            db.execSQL("INSERT INTO people_names(person_key,name) VALUES(?,?)",
                arrayOf("bench-1241-person", name))
            photos.forEachIndexed { index, photo ->
                val key = photo.toFaceVisibleMedia(editorRevision = 0L).toDurableFaceKey().canonicalMediaKey
                val revision = checkNotNull(revisions[key]) { "Owned benchmark photo ${photo.id} not staged" }
                val uid = "%032x".format(index + 1)
                db.execSQL("UPDATE catalog SET state='processed',taken_ms=? WHERE media_key=?",
                    arrayOf<Any?>(photo.takenAtMillis, key))
                db.execSQL("INSERT INTO faces(media_key,ordinal,face_uid,l,t,r,b) VALUES(?,0,?,0.1,0.1,0.5,0.5)",
                    arrayOf(key, uid))
                db.execSQL("INSERT INTO embeddings(face_uid,source_revision,model_version,vector) VALUES(?,?,?,X'00')",
                    arrayOf(uid, revision, SFaceModel.EMBEDDER_VERSION))
                db.execSQL("INSERT INTO people_confirmed(face_uid,person_key) VALUES(?,?)",
                    arrayOf(uid, "bench-1241-person"))
            }
            db.execSQL("UPDATE cluster_generation SET dirty=0,pending=0 WHERE singleton=1")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        // Paused discovery retains the published name and membership and
        // signals the real Compose binding; no background scan races timings.
        host.pause()
        check(store.peopleHome(epoch)?.people?.get(person)?.name == name) {
            "Benchmark named person is missing from the People home"
        }
        val expected = photos.map { it.uri }.toSet()
        check(host.personAlbumUris(galleryGrant, person) == expected) {
            "Benchmark named person did not resolve exactly the owned photo URIs"
        }
        seeded = true
        return PerformanceSuiteTest.NamedPerson(name, photos.map { it.id }.toSet())
    }
}
