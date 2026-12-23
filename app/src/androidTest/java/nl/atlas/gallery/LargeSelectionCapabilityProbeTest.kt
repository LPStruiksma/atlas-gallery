package nl.atlas.gallery

import android.Manifest
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featureorganization.BatchSelectionAction
import nl.atlas.gallery.featureorganization.BatchShareLimit
import nl.atlas.gallery.featureorganization.BatchTransferGate
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featureorganization.MAX_BATCH_SHARE_BYTES
import nl.atlas.gallery.featureorganization.batchShareBytes
import nl.atlas.gallery.featureorganization.batchShareIntent
import nl.atlas.gallery.featureorganization.batchShareLimit
import nl.atlas.gallery.featureorganization.gateBatchTransfer
import nl.atlas.gallery.featureorganization.planBatchSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * LIMIT-1A checkpoint: current policy and provider request construction are
 * separate observations. Never send a PendingIntent or grant another app access.
 * No operation/consent/transport success is implied by request creation.
 */
@RunWith(AndroidJUnit4::class)
class LargeSelectionCapabilityProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val counts = listOf(200, 201, 500, 501, 1000, 2000, 2001, 5000)
    private val fixture = mutableListOf<Uri>()
    private val nonce = UUID.randomUUID().toString()

    @Test fun currentSelectionPolicyBoundaries() {
        val actions = setOf(BatchSelectionAction.TRASH, BatchSelectionAction.SHARE,
            BatchSelectionAction.FAVORITE, BatchSelectionAction.COPY, BatchSelectionAction.MOVE)
        val source = (1..5000).map { i ->
            MediaRecord(i.toLong(), "content://atlas.synthetic/limit1290/$i",
                "fixture-$i.png", "Fiction/LIMIT1290/", 1L, 1L, false)
        }
        for (n in counts) {
            val selection = requireNotNull(GalleryBatchSelection.of(source, 1L,
                source.take(n).map { it.uri }.toSet()))
            assertEquals(n, selection.count)
            val state = selection.uiState(source, 1L, true, false)
            val plan = planBatchSelection(state, actions)
            val transfer = gateBatchTransfer(selection, false, true, true)
            record("policy n=$n enabled=${plan.actions} presented=${plan.presentedActions} transfer=$transfer")
            // #1196: only Share keeps a limit; the others go in as many rounds as they need.
            assertEquals(if (n <= 500) actions else actions - BatchSelectionAction.SHARE, plan.actions.toSet())
            assertEquals(BatchTransferGate.PROCEED, transfer)
            assertTrue(plan.presentedActions.containsAll(actions))
        }
    }

    /**
     * The largest share Atlas offers, as the message Android really carries: the
     * share sheet with the items twice in it. Measured on this image, not
     * estimated; the direct share of LIMIT-1A failed above about 515 KB. No share
     * is sent, so this proves the size only, not a share sheet or a receiving app.
     */
    @Test fun theLargestShareFitsTheMeasuredMessageSize() {
        val largest = Long.MAX_VALUE.toString() // as long as a MediaStore id can get
        for (n in listOf(1, 100, 500)) {
            val uris = (0 until n).map {
                "${MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)}/$largest" }
            val chooser = Intent.createChooser(batchShareIntent(uris, anyVideo = false, anyPhoto = true), null)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val parcel = Parcel.obtain()
            val bytes = try {
                parcel.writeParcelable(chooser, 0)
                parcel.dataSize()
            } finally { parcel.recycle() }
            record("share n=$n chooserParcelBytes=$bytes estimate=${batchShareBytes(uris)}")
            assertEquals(BatchShareLimit.NONE, batchShareLimit(uris))
            assertTrue("the estimate ${batchShareBytes(uris)} is below the real $bytes at n=$n",
                n == 1 || batchShareBytes(uris) >= bytes)
            assertTrue("$n items take $bytes bytes", bytes <= MAX_BATCH_SHARE_BYTES)
        }
    }

    @Test fun ownSyntheticRequestConstructionMatrix() {
        assumeTrue("LIMIT1290 disposable emulator only",
            (Build.HARDWARE.contains("ranchu", true) || Build.HARDWARE.contains("goldfish", true)) &&
                (Build.FINGERPRINT.contains("generic", true) || Build.PRODUCT.contains("sdk", true)))
        record("api=${Build.VERSION.SDK_INT} target=${context.applicationInfo.targetSdkVersion} " +
            "fingerprint=${Build.FINGERPRINT} product=${Build.PRODUCT} hardware=${Build.HARDWARE} " +
            "package=${context.packageName} uid=${Process.myUid()} testPackage=${instrumentation.context.packageName}")
        listOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            .forEach { record("grant $it=${context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED}") }
        if (Build.VERSION.SDK_INT < 30) {
            record("request APIs unavailable below 30")
            return
        }
        var primary: Throwable? = null
        try {
            val png = syntheticPng()
            val sentinel = insert("sentinel", png)
            val uris = mutableListOf<Uri>()
            for (n in counts) {
                while (uris.size < n) uris += insert("item-${uris.size}", png)
                check(uris.toSet().size == n && sentinel !in uris)
                checkActive(sentinel)
                val requestUris = uris.toList()
                construct("trash", n) { MediaStore.createTrashRequest(resolver, requestUris, true) }
                checkActive(sentinel)
                construct("favorite", n) { MediaStore.createFavoriteRequest(resolver, requestUris, true) }
                checkActive(sentinel)
                construct("write", n) { MediaStore.createWriteRequest(resolver, requestUris) }
                checkActive(sentinel)
                // No request was launched; all rows must remain active and not favorited.
                requestUris.forEach(::checkActive)
                record("n=$n postQuery activeNotFavorited=$n sentinel=active; native consent=NOT_RUN operation=NOT_RUN")
            }
        } catch (t: Throwable) {
            primary = t
            record("fixture/matrix failure created=${fixture.size}\n${t.stackTraceToString()}")
            throw t
        } finally {
            val failures = mutableListOf<Throwable>()
            fixture.asReversed().forEach { uri ->
                try {
                    assertEquals("exact fixture cleanup $uri", 1, resolver.delete(uri, null, null))
                } catch (t: Throwable) {
                    failures += t
                    record("cleanup failure uri=$uri\n${t.stackTraceToString()}")
                }
            }
            record("cleanup attempted=${fixture.size} failed=${failures.size}")
            if (failures.isNotEmpty()) {
                val cleanup = AssertionError("Synthetic exact-URI cleanup failed")
                failures.forEach(cleanup::addSuppressed)
                if (primary != null) primary.addSuppressed(cleanup) else throw cleanup
            }
        }
        record("native approval/cancel, other-app grants, independent share delivery and copy/move outcomes UNVERIFIED")
    }

    private fun syntheticPng(): ByteArray {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(Color.rgb(38, 57, 201))
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    private fun insert(label: String, png: ByteArray): Uri {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val name = "LIMIT1290-$nonce-$label.png"
        val uri = requireNotNull(resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-LIMIT1290/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "insert returned null for $name" }
        fixture += uri // retain immediately, including failed writes
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(png) }
        assertEquals("publish $uri", 1, resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null))
        assertTrue("fixture bytes $uri", requireNotNull(resolver.openInputStream(uri)).use {
            it.readBytes().contentEquals(png)
        })
        checkActive(uri)
        return uri
    }

    private fun checkActive(uri: Uri) {
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME, MediaStore.MediaColumns.IS_PENDING,
            MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.IS_FAVORITE)
        requireNotNull(resolver.query(uri, projection, null, null, null)).use { c ->
            check(c.count == 1 && c.moveToFirst()) { "fixture missing $uri rows=${c.count}" }
            val row = projection.indices.joinToString { i -> "${projection[i]}=${c.getString(i)}" }
            check(c.getString(0).startsWith("LIMIT1290-$nonce-") &&
                c.getString(1) == context.packageName &&
                (2..4).all { !c.isNull(it) && c.getInt(it) == 0 }) {
                "unexpected fixture state $uri $row"
            }
        }
    }

    private fun construct(operation: String, n: Int, create: () -> PendingIntent) {
        val pending = try {
            create()
        } catch (e: Exception) {
            record("operation=$operation n=$n construction=ERROR launch=NOT_LAUNCHED\n${e.stackTraceToString()}")
            return
        }
        // MediaProvider owns the token; neither send nor cancel it. Let the local reference go out of scope.
        record("operation=$operation n=$n construction=RETURNED " +
            "creator=${pending.creatorPackage} creatorUid=${pending.creatorUid} launch=NOT_LAUNCHED")
    }

    private fun record(message: String) {
        // Full synthetic record in instrumentation stream, no truncation.
        println("ATLAS_LIMIT1290 $message")
        message.chunked(3000).forEach { Log.i("ATLAS_LIMIT1290", it) }
        instrumentation.sendStatus(2, Bundle().apply {
            putString("stream", "ATLAS_LIMIT1290 $message\n")
        })
    }
}
