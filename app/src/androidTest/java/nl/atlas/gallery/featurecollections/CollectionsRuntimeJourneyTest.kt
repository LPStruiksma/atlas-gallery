package nl.atlas.gallery.featurecollections

import android.Manifest
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.GalleryProviderSnapshotChanged
import nl.atlas.gallery.GalleryRepository
import nl.atlas.gallery.MediaRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ORG-1 (#1567) on a real MediaProvider with generated media only. Two photos
 * written by the shell (so Atlas does not own them) go into an album; one is
 * moved to another folder by the shell, the other is deleted and later put
 * back at its old path. The album follows the moved photo, counts the deleted
 * one as not here, and shows it again once it is back. No file is copied by
 * Atlas. The deleted-then-restored path stands in for Trash, whose restore
 * needs a user consent dialog. Evidence lines carry tag ATLAS_COLLECTIONS.
 */
@RunWith(AndroidJUnit4::class)
class CollectionsRuntimeJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun populatedV1KeepsMembershipsOnUpgrade() = upgrade(1)

    @Test fun populatedV2KeepsLivingAlbumDataOnUpgrade() = upgrade(2)

    private fun upgrade(version: Int) {
        val name = "org-fix-$version-${UUID.randomUUID()}.db"
        try {
            context.openOrCreateDatabase(name, 0, null).use { db ->
                db.execSQL("""CREATE TABLE collections(id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE,
                    kind INTEGER NOT NULL, title TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)""")
                db.execSQL("""CREATE TABLE refs(id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE,
                    is_video INTEGER NOT NULL, volume TEXT NOT NULL, media_id INTEGER NOT NULL, provider_version TEXT,
                    relative_path TEXT NOT NULL, display_name TEXT NOT NULL, size_bytes INTEGER NOT NULL,
                    taken_at INTEGER NOT NULL, taken_is_capture INTEGER NOT NULL, width INTEGER NOT NULL,
                    height INTEGER NOT NULL, duration INTEGER NOT NULL, fp_algorithm TEXT, fp_view TEXT, fp_size INTEGER,
                    fp_sha256 TEXT, state TEXT NOT NULL, reason TEXT)""")
                db.execSQL("CREATE UNIQUE INDEX refs_row ON refs(volume, media_id) WHERE state='LIVE'")
                db.execSQL("""CREATE TABLE members(collection_id INTEGER REFERENCES collections(id) ON DELETE CASCADE,
                    ref_id INTEGER REFERENCES refs(id) ON DELETE CASCADE, added_at INTEGER NOT NULL,
                    PRIMARY KEY(collection_id, ref_id)) WITHOUT ROWID""")
                db.execSQL("INSERT INTO collections VALUES(3,'album-003',1,'Trip',11,22),(4,'album-004',1,'Best',12,23)")
                db.execSQL("""INSERT INTO refs VALUES(7,'photo-007',0,'external_primary',9,'provider-a','Pictures/',
                    'test.jpg',1024,44,0,48,32,0,NULL,NULL,NULL,NULL,'LIVE',NULL)""")
                db.execSQL("INSERT INTO members VALUES(3,7,18),(4,7,19)")
                if (version == 2) seedLiving(db)
                db.version = version
            }
            CollectionLedger(context, name).use { ledger ->
                assertEquals(4, ledger.readableDatabase.version)
                assertEquals(listOf(
                    AtlasCollection(3, "album-003", CollectionKind.LIST, "Trip", 11, 22),
                    AtlasCollection(4, "album-004", CollectionKind.LIST, "Best", 12, 23)
                ), ledger.collections().sortedBy { it.id }.take(2))
                val ref = ledger.refs().single()
                assertEquals(7L, ref.id)
                assertEquals("photo-007", ref.ref.uid)
                assertEquals(44L, ref.ref.signature.takenAtMillis)
                assertEquals("provider-a", ref.ref.row.providerVersion)
                assertEquals(MediaRefState.MISSING, ref.state)
                assertTrue(ref.ref.binding == null)
                assertEquals(listOf(CollectionMember(ref, 18)), ledger.members(3))
                assertEquals(listOf(CollectionMember(ref, 19)), ledger.members(4))
                if (version == 2) {
                    assertEquals("living-005", ledger.collection(5)!!.uid)
                    assertEquals(31L, ledger.livingRule(5)!!.changedAtMillis)
                    assertEquals(listOf(CollectionMember(ref, 32)), ledger.exclusions(5))
                    ledger.readableDatabase.rawQuery("SELECT first_seen_at FROM living_seen", null).use {
                        assertTrue(it.moveToFirst())
                        assertEquals(33L, it.getLong(0))
                    }
                } else assertTrue(ledger.livingRules().isEmpty())
                Log.i("ATLAS_COLLECTIONS", "upgrade=$version->4 counts=${ledger.counts()} reason=${ref.reason}")
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun seedLiving(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE living_rules(collection_id INTEGER PRIMARY KEY, rule TEXT, changed_at INTEGER, baseline_pending INTEGER)")
        db.execSQL("CREATE TABLE exclusions(collection_id INTEGER, ref_id INTEGER, excluded_at INTEGER, PRIMARY KEY(collection_id,ref_id)) WITHOUT ROWID")
        db.execSQL("CREATE TABLE living_seen(collection_id INTEGER, volume TEXT, media_id INTEGER, first_seen_at INTEGER, baseline INTEGER, PRIMARY KEY(collection_id,volume,media_id)) WITHOUT ROWID")
        db.execSQL("INSERT INTO collections VALUES(5,'living-005',2,'Living',13,24)")
        db.execSQL("INSERT INTO living_rules VALUES(5,'{}',31,0)")
        db.execSQL("INSERT INTO exclusions VALUES(5,7,32)")
        db.execSQL("INSERT INTO living_seen VALUES(5,'external_primary',9,33,1)")
    }

    @Test fun ledgerMergePublishesTheOldestRefAndUndoSurvivesReopen() = runBlocking {
        for (permission in listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)) {
            if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        }
        val suffix = UUID.randomUUID().toString()
        val name = "org-merge-$suffix.db"
        val path = "/sdcard/Pictures/org-merge-$suffix.jpg"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val environment = AndroidCollectionsEnvironment(context, name)
        val runtime = CollectionsRuntime(environment, scope, pauseMillis = 0)
        try {
            val bytes = jpeg(Color.BLUE, "2021:03:04 05:06:01")
            shell("mkdir -p /sdcard/Pictures")
            write(path, bytes)
            scan(path)
            val repository = GalleryRepository(context)
            val photo = settledLoad(repository).single { it.name == File(path).name }
            val records = listOf(photo)
            val access = MediaCatalogueScope(setOf(photo.volumeName), fullAccess = true)
            val catalogue = CollectionsCatalogue(records, 1, records, access)
            val shared: Long
            val removed: Long
            val oldest: StoredMediaRef
            val undo: List<Pair<Long, Long>>
            CollectionLedger(context, name).use { ledger ->
                val sample = checkNotNull(environment.fingerprint(photo, environment.currentView()) {})
                shared = ledger.createList("Shared", 1).id
                removed = ledger.createList("Removed", 1).id
                ledger.add(shared, records, 50)
                oldest = ledger.refs().single()
                assertTrue(ledger.setFingerprint(oldest.id, sample))
                ledger.applyResolutions(listOf(oldest), MediaRefResolver.resolve(listOf(oldest.ref), emptyList(), access))
                ledger.add(shared, records, 20)
                val losing = ledger.add(removed, records, 10).refIds
                assertTrue(ledger.setFingerprint(losing.single(), sample))
                undo = ledger.membershipsOf(removed, losing)
                assertEquals(1, ledger.remove(removed, losing, 60))
                assertEquals(2, ledger.counts().refs)
                // Reopen the populated schema 3 layout through the runtime.
                ledger.writableDatabase.execSQL("DROP TABLE ref_aliases")
                ledger.writableDatabase.version = 3
            }
            runtime.refresh(catalogue)
            val merged = runtime.snapshot.value!!
            assertEquals(LedgerCounts(2, 1, 1, 0), merged.counts)
            assertEquals(listOf(oldest.id), merged.views.getValue(shared).refIds)
            assertEquals(0, merged.views.getValue(removed).total)
            assertEquals(1, runtime.edit { it.readd(removed, undo, 70) }!!)
            repeat(2) {
                val snapshot = runtime.snapshot.value!!
                assertEquals(LedgerCounts(2, 1, 2, 0), snapshot.counts)
                for (view in snapshot.views.values) {
                    assertEquals(listOf(oldest.id), view.refIds)
                    assertEquals(records, view.records)
                }
                CollectionLedger(context, name).use { ledger ->
                    assertEquals(snapshot.counts, ledger.counts())
                    val exported = ledger.exportManifest(80)
                    assertEquals(oldest.ref.uid, exported.refs.single().uid)
                    assertEquals(listOf(20L, 10L).map { ManifestItem(oldest.ref.uid, it) },
                        exported.collections.map { it.items.single() })
                    assertEquals(0, ledger.readd(removed, undo, 90))
                }
                runtime.refresh(catalogue)
            }
            runtime.awaitBackground()
            assertEquals(bytes.size.toLong(), settledLoad(repository).single { it.name == photo.name }.sizeBytes)
        } finally {
            runtime.close()
            scope.cancel()
            shell("rm -f $path")
            scan(path)
            context.deleteDatabase(name)
        }
    }

    @Test fun anAlbumFollowsAMoveAndADeleteAndRestore() = runBlocking {
        for (permission in listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)) {
            if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        }
        val suffix = UUID.randomUUID().toString().take(8)
        val ledgerName = "atlas_collections_org1_$suffix.db"
        val folder = "/sdcard/Pictures/ORG1-$suffix"
        val moved = "/sdcard/Pictures/ORG1-$suffix-moved"
        val first = "$folder/org1-a-$suffix.jpg"
        val second = "$folder/org1-b-$suffix.jpg"
        val firstMoved = "$moved/org1-a-$suffix.jpg"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val environment = AndroidCollectionsEnvironment(context, ledgerName)
        val runtime = CollectionsRuntime(environment, scope, pauseMillis = 0)
        val repository = GalleryRepository(context)
        try {
            shell("mkdir -p $folder")
            shell("mkdir -p $moved")
            val secondBytes = jpeg(Color.RED, "2021:03:04 05:06:07")
            write(first, jpeg(Color.BLUE, "2021:03:04 05:06:01"))
            write(second, secondBytes)
            scan(first, second)

            val start = settledLoad(repository)
            val a = start.single { it.name == File(first).name }
            val b = start.single { it.name == File(second).name }
            CollectionLedger(context, ledgerName).use { ledger ->
                val album = ledger.createList("ORG-1 journey", 1)
                assertEquals(2, ledger.add(album.id, listOf(a, b), 2).added)
            }
            val scope1 = MediaCatalogueScope(mountedMediaVolumes(context), fullAccess = true)
            runtime.refresh(CollectionsCatalogue(start, 1, start, scope1))
            runtime.awaitBackground()
            assertEquals("both members fingerprinted in the background", 0, runtime.diagnostics().withoutFingerprint)
            evidence("start", start, runtime)

            // Simulate a reset and selected-photo catalogue over real, readable generated URIs.
            val selected = listOf(a.copy(providerVersion = "reset"))
            val limited = scope1.copy(fullAccess = false)
            for ((access, unavailable) in listOf(
                limited.copy(mountedVolumes = emptySet()) to 2, limited to 1
            )) {
                runtime.refresh(CollectionsCatalogue(selected, 1, selected, access))
                val immediate = runtime.snapshot.value!!.views.values.single()
                assertEquals(unavailable, immediate.inaccessible)
                assertEquals(2 - unavailable, immediate.records.size)
                runtime.awaitBackground()
                assertEquals(immediate, runtime.snapshot.value!!.views.values.single())
                evidence("synthetic-reset-selected-$unavailable", selected, runtime)
            }

            shell("mv $first $firstMoved")
            shell("rm -f $second")
            scan(first, firstMoved, second)
            val after = settledLoad(repository)
            runtime.refresh(CollectionsCatalogue(after, 2, after, scope1))
            runtime.awaitBackground()
            val view = runtime.snapshot.value!!.views.values.single()
            evidence("after-move-and-delete", after, runtime)
            assertEquals(listOf(File(firstMoved).name), view.records.map { it.name })
            assertTrue("moved photo shown from its new folder: ${view.records.map { it.relativePath }}",
                view.records.single().relativePath.contains("ORG1-$suffix-moved"))
            assertEquals(1, view.missing + view.needsChoice)

            write(second, secondBytes)
            scan(second)
            val back = settledLoad(repository)
            runtime.refresh(CollectionsCatalogue(back, 3, back, scope1))
            runtime.awaitBackground()
            val restored = runtime.snapshot.value!!.views.values.single()
            evidence("after-restore", back, runtime)
            assertEquals(setOf(File(firstMoved).name, File(second).name), restored.records.map { it.name }.toSet())
            assertEquals(0, restored.missing + restored.needsChoice + restored.inaccessible)
            assertEquals("no extra file was written by Atlas", 2, back.count { it.name.endsWith("-$suffix.jpg") })
        } finally {
            runtime.close()
            scope.cancel()
            shell("rm -rf $folder $moved")
            scan(first, second, firstMoved)
            context.deleteDatabase(ledgerName)
        }
    }

    /**
     * The test itself writes, moves and deletes files, and the media scanner
     * keeps touching those rows for a moment, so a scan may see the provider
     * move under it and refuse itself (GalleryProviderSnapshotChanged, PR #1600
     * run, job 147078881624). Scan again; each scan takes real time. Each
     * refusal is logged with its reason.
     */
    private fun settledLoad(repository: GalleryRepository): List<MediaRecord> {
        repeat(SCAN_RETRIES) { attempt ->
            try {
                return repository.load()
            } catch (changed: GalleryProviderSnapshotChanged) {
                Log.i("ATLAS_COLLECTIONS", "scan refused attempt=${attempt + 1}: $changed", changed)
            }
        }
        return repository.load()
    }

    private fun evidence(step: String, catalogue: List<MediaRecord>, runtime: CollectionsRuntime) {
        val d = runtime.diagnostics()
        Log.i("ATLAS_COLLECTIONS", "step=$step catalogue=${catalogue.size} resolve_ms=${d.lastResolveMillis} " +
            "refs=${d.refs} memberships=${d.memberships} unresolved=${d.unresolved} " +
            "fingerprints=${d.fingerprintsTaken} failures=${d.fingerprintFailures} replaced=${d.replacedFound}")
    }

    private fun jpeg(color: Int, taken: String): ByteArray {
        val temp = File.createTempFile("org1-", ".jpg", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(color)
                temp.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            } finally { bitmap.recycle() }
            ExifInterface(temp.absolutePath).apply {
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, taken)
                saveAttributes()
            }
            return temp.readBytes()
        } finally { temp.delete() }
    }

    private fun write(path: String, bytes: ByteArray) { shell("dd of=$path", bytes) }

    private fun scan(vararg paths: String) {
        val done = CountDownLatch(paths.size)
        MediaScannerConnection.scanFile(context, paths, null) { _, _ -> done.countDown() }
        assertTrue("media scanner did not finish", done.await(30, TimeUnit.SECONDS))
    }

    private fun shell(command: String, input: ByteArray? = null): String {
        val pipes = instrumentation.uiAutomation.executeShellCommandRwe(command)
        val stdout: String
        val stderr: String
        ParcelFileDescriptor.AutoCloseInputStream(pipes[0]).use { out ->
            ParcelFileDescriptor.AutoCloseInputStream(pipes[2]).use { err ->
                ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use { stdin -> if (input != null) stdin.write(input) }
                stdout = out.bufferedReader().readText()
                stderr = err.bufferedReader().readText()
            }
        }
        Log.i("ATLAS_COLLECTIONS", "shell command=$command stdout=$stdout stderr=$stderr")
        if (input == null) assertTrue("shell failed: $command; stderr=$stderr", stderr.isBlank())
        return stdout
    }

    private companion object { const val SCAN_RETRIES = 8 }
}
