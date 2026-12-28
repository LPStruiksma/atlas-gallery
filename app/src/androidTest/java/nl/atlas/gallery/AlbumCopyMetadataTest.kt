package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureorganization.AlbumTransferStep
import nl.atlas.gallery.featureorganization.AlbumTransferTarget
import nl.atlas.gallery.featureorganization.MediaStoreAlbumTransfer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * COPY-1 regression (#1185). Real API35 MediaProvider and the
 * production transfer function; no real photos or permission bypass in the copy.
 * The shell creates sources so ATLAS is not their owner. Assert the observed
 * denied/granted location behavior and the preserved displayed date. A missing
 * permission grant is explicitly reported, never counted as granted-path proof.
 */
@RunWith(AndroidJUnit4::class)
class AlbumCopyMetadataTest {
    @Test fun copyForeignPhotoGpsAndUndatedTimelineDate() =
        AlbumCopyMetadataFixture().copyForeignPhotoGpsAndUndatedTimelineDate(expectedGrant = false)
}

/** Only the isolated CI invocation after a successful explicit runtime request. */
@MediaLocationProbeOnly
@RunWith(AndroidJUnit4::class)
class GrantedAlbumCopyMetadataTest {
    @Test fun copyForeignPhotoGpsAndUndatedTimelineDate() =
        AlbumCopyMetadataFixture().copyForeignPhotoGpsAndUndatedTimelineDate(expectedGrant = true)
}

private class AlbumCopyMetadataFixture {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    fun copyForeignPhotoGpsAndUndatedTimelineDate(expectedGrant: Boolean) = runBlocking {
        val supported = Build.VERSION.SDK_INT == 35 &&
            (Build.HARDWARE.contains("ranchu", true) || Build.HARDWARE.contains("goldfish", true)) &&
            (Build.FINGERPRINT.contains("generic", true) || Build.PRODUCT.contains("sdk", true))
        if (expectedGrant) {
            assertTrue("Isolated granted proof requires an API35 synthetic emulator", supported)
        } else {
            assumeTrue("COPY-1 synthetic shell fixture requires an API35 emulator", supported)
        }
        val rawGrantState = shell("dumpsys package ${context.packageName}")
        rawGrantState.chunked(700).forEachIndexed { index, chunk ->
            Log.i("ATLAS_PERF10", "COPY-1 post-install package state [$index] $chunk")
        }
        assertEquals("Location grant must match the isolated test premise",
            if (expectedGrant) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION))
        if (expectedGrant) {
            assertEquals("Explicit full-access probe must leave full photo access granted",
                PackageManager.PERMISSION_GRANTED,
                context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES))
        } else if (context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.READ_MEDIA_IMAGES)
        }
        val suffix = UUID.randomUUID().toString()
        val target = AlbumTransferTarget(MediaStore.VOLUME_EXTERNAL_PRIMARY,
            "Pictures/ATLAS-COPY1-$suffix/", "COPY1")
        val sources = mutableListOf<Uri>()
        val paths = mutableListOf<String>()
        val temp = File.createTempFile("copy1-", ".jpg", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
            val jpeg: ByteArray
            val png: ByteArray
            try {
                bitmap.eraseColor(Color.BLUE)
                temp.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
                ExifInterface(temp.absolutePath).apply {
                    setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2020:01:02 03:04:05")
                    setAttribute(ExifInterface.TAG_GPS_LATITUDE, "52/1,21/1,0/1")
                    setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                    setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "4/1,54/1,0/1")
                    setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
                    saveAttributes()
                }
                jpeg = temp.readBytes()
                png = java.io.ByteArrayOutputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    it.toByteArray()
                }
            } finally { bitmap.recycle() }
            val originalGps = gps(jpeg)
            assertNotNull("JPEG fixture must contain GPS", originalGps)
            assertNull("PNG fixture must have no date",
                ExifInterface(ByteArrayInputStream(png)).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))

            val jpgName = "copy1-$suffix.jpg"
            val pngName = "copy1-$suffix.png"
            for ((name, bytes) in listOf(jpgName to jpeg, pngName to png)) {
                val path = "/sdcard/DCIM/Camera/$name"
                paths += path
                // UiAutomation executes a command directly; nested sh -c quoting
                // did not create the fixture on the first API35 run. Feed dd raw
                // bytes through its stdin and verify the actual file before scanning.
                shell("mkdir -p /sdcard/DCIM/Camera")
                shell("dd of=$path", bytes)
                shell("touch -t 202001020304.05 $path")
                assertArrayEquals("Shell source bytes must match the generated fixture", bytes,
                    Base64.decode(shell("base64 $path"), Base64.DEFAULT))
                val uri = scan(path)
                sources += uri
                val owner = shell("content query --uri $uri --projection owner_package_name")
                assertTrue("Expected a visible foreign owner row: $owner",
                    owner.contains("owner_package_name=") && !owner.contains("owner_package_name=${context.packageName}"))
            }

            val jpgSource = record(sources[0])
            val pngSource = record(sources[1])
            assertEquals("Undated source must really use its old modified time",
                MediaDateSource.MODIFIED, pngSource.dateSource)
            assertTrue("Fixture should predate 2021: ${pngSource.takenAtMillis}",
                pngSource.takenAtMillis in 1_577_836_800_000L..1_609_459_200_000L)
            val locationGranted = context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
            assertEquals("Location grant must remain unchanged at copy time", expectedGrant, locationGranted)
            if (expectedGrant) {
                val originalBytes = requireNotNull(
                    resolver.openInputStream(MediaStore.setRequireOriginal(sources[0]))
                ) { "Explicitly authorized original JPEG stream was null" }.use { it.readBytes() }
                assertEquals("Foreign original read must retain exact GPS", originalGps, gps(originalBytes))
                assertArrayEquals("Foreign original read must return the source bytes", jpeg, originalBytes)
                Log.i("ATLAS_PERF10", "COPY-1 isolated original read GPS=${gps(originalBytes)} bytes=${originalBytes.size}")
            }
            val jpgResult = MediaStoreAlbumTransfer.copy(context, AlbumTransferStep(jpgSource, jpgName), target)
            val pngResult = MediaStoreAlbumTransfer.copy(context, AlbumTransferStep(pngSource, pngName), target)
            val jpgOk = jpgResult.published
            val pngOk = pngResult.published
            val jpgCopy = findCopy(target, jpgName)
            val pngCopy = findCopy(target, pngName)
            val copiedJpeg = jpgCopy?.let { uri ->
                requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
            }
            val copiedGps = copiedJpeg?.let { gps(it) }
            val copiedDate = pngCopy?.let { record(it) }
            val copiedJpgDate = jpgCopy?.let { record(it) }
            Log.i("ATLAS_PERF10", "COPY-1 JPEG sourceDate=${jpgSource.takenAtMillis} sourceBasis=${jpgSource.dateSource} sourceModified=${jpgSource.modifiedAtSeconds} copyDate=${copiedJpgDate?.takenAtMillis} copyBasis=${copiedJpgDate?.dateSource} copyModified=${copiedJpgDate?.modifiedAtSeconds}")
            val gpsLost = jpgCopy != null && copiedGps != originalGps
            val dateChanged = copiedDate?.let { it.takenAtMillis != pngSource.takenAtMillis }
            // Existing CI captures the synthetic MediaStore diagnostics channel.
            // Prefix distinguishes these observations from PERF-10 timing samples.
            Log.i("ATLAS_PERF10", "COPY-1 gpsCopySucceeded=$jpgOk gpsLost=$gpsLost " +
                "originalGps=$originalGps copiedGps=$copiedGps " +
                "pngCopySucceeded=$pngOk dateChanged=$dateChanged " +
                "sourceDate=${pngSource.takenAtMillis} sourceBasis=${pngSource.dateSource} " +
                "copyDate=${copiedDate?.takenAtMillis} copyBasis=${copiedDate?.dateSource} " +
                "locationGranted=$locationGranted locationUnavailable=${jpgResult.locationUnavailable}")
            assertTrue("JPEG copy should publish; gpsLost=$gpsLost result=$jpgResult", jpgOk && jpgCopy != null)
            assertTrue("PNG copy should publish; dateChanged=$dateChanged result=$pngResult", pngOk && pngCopy != null)
            val destinationNames = requireNotNull(resolver.query(images, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(target.relativePath), null)).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            assertEquals("Exactly one copy per source", listOf(jpgName, pngName), destinationNames.sorted())
            assertEquals("Preserve displayed timeline date", pngSource.takenAtMillis, copiedDate?.takenAtMillis)
            assertEquals("Preserve old modified time, not an invented capture date",
                MediaDateSource.MODIFIED, copiedDate?.dateSource)
            assertEquals("Keep the original JPEG displayed date", jpgSource.takenAtMillis, copiedJpgDate?.takenAtMillis)
            if (locationGranted) {
                assertEquals("Authorized copy must retain source GPS", originalGps, copiedGps)
                assertArrayEquals("Authorized copy must preserve the original JPEG bytes", jpeg, copiedJpeg)
                assertFalse("Authorized copy must not warn", jpgResult.locationUnavailable)
            } else {
                assertTrue("Without location grant the foreign JPEG is redacted", gpsLost)
                assertTrue("Successful redacted copy must report missing location", jpgResult.locationUnavailable)
                Log.i("ATLAS_PERF10", "COPY-1 denied-path proof; granted path is a separate required instrumentation class")
            }
            assertArrayEquals(jpeg, Base64.decode(shell("base64 ${paths[0]}"), Base64.DEFAULT))
            assertArrayEquals(png, Base64.decode(shell("base64 ${paths[1]}"), Base64.DEFAULT))
        } finally {
            // Only our uniquely named destination rows and source fixture paths.
            resolver.query(images, arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(target.relativePath), null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    resolver.delete(ContentUris.withAppendedId(images, cursor.getLong(0)), null, null)
                }
            }
            sources.forEach { shell("content delete --uri $it") }
            paths.forEach { shell("rm -f $it") }
            temp.delete()
        }
    }

    private fun shell(command: String, input: ByteArray? = null): String {
        // API35 fixture only. Rwe returns stdout, stdin, stderr in that order.
        val pipes = instrumentation.uiAutomation.executeShellCommandRwe(command)
        val stdout: String
        val stderr: String
        ParcelFileDescriptor.AutoCloseInputStream(pipes[0]).use { out ->
            ParcelFileDescriptor.AutoCloseInputStream(pipes[2]).use { err ->
                ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use { stdin ->
                    if (input != null) stdin.write(input)
                }
                stdout = out.bufferedReader().readText()
                stderr = err.bufferedReader().readText()
            }
        }
        // dd prints its transfer statistics on stderr even on success.
        // Its output is verified byte-for-byte by the caller instead.
        Log.i("ATLAS_PERF10", "COPY-1 shell command=$command stdout=$stdout stderr=$stderr")
        if (input == null) assertTrue("Shell command failed: $command; stdout=$stdout; stderr=$stderr", stderr.isBlank())
        return stdout
    }

    private fun scan(path: String): Uri {
        val done = CountDownLatch(1)
        var scanned: Uri? = null
        MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, uri ->
            scanned = uri
            done.countDown()
        }
        assertTrue("Media scanner did not complete for synthetic fixture", done.await(30, TimeUnit.SECONDS))
        return ContentUris.withAppendedId(images, ContentUris.parseId(requireNotNull(scanned)))
    }

    private fun gps(bytes: ByteArray): List<Float>? {
        val coordinates = FloatArray(2)
        return if (ExifInterface(ByteArrayInputStream(bytes)).getLatLong(coordinates)) coordinates.toList() else null
    }

    private fun record(uri: Uri): MediaRecord {
        val fields = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_ADDED)
        return requireNotNull(resolver.query(uri, fields, null, null, null)).use { cursor ->
            assertTrue("MediaStore row must be visible", cursor.moveToFirst())
            val name = cursor.getString(0)
            val modified = cursor.getLong(4)
            val date = resolveMediaDate(cursor.getLong(3), name, modified, cursor.getLong(5))
            // Mirror GalleryRepository: takenAtMillis is the resolved timeline
            // date, not necessarily the raw DATE_TAKEN provider value.
            MediaRecord(ContentUris.parseId(uri), uri.toString(), name, cursor.getString(1),
                cursor.getLong(2), date.millis, false, modifiedAtSeconds = modified,
                volumeName = MediaStore.VOLUME_EXTERNAL_PRIMARY, dateSource = date.source)
        }
    }

    private fun findCopy(target: AlbumTransferTarget, name: String): Uri? =
        resolver.query(images, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(target.relativePath, name), null)?.use {
            if (it.moveToFirst()) ContentUris.withAppendedId(images, it.getLong(0)) else null
        }
}
