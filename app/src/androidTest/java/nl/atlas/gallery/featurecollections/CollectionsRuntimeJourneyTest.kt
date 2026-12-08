package nl.atlas.gallery.featurecollections

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.os.ParcelFileDescriptor
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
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
     * run, job 147078881624). Briefly pace retries to let the asynchronous
     * provider updates settle; preserve the repository's snapshot guard.
     * Each refusal is logged with its reason.
     */
    private suspend fun settledLoad(repository: GalleryRepository): List<MediaRecord> {
        repeat(SCAN_RETRIES) { attempt ->
            try {
                return repository.load()
            } catch (changed: GalleryProviderSnapshotChanged) {
                Log.i("ATLAS_COLLECTIONS", "scan refused attempt=${attempt + 1}: $changed", changed)
                if (attempt < SCAN_RETRIES - 1) delay(SCAN_RETRY_DELAY_MS)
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

    private companion object {
        const val SCAN_RETRIES = 8
        const val SCAN_RETRY_DELAY_MS = 150L
    }
}
