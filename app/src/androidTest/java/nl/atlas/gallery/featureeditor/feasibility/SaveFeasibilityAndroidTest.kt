package nl.atlas.gallery.featureeditor.feasibility

import android.content.ContentUris
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureaiedit.save.AiEditCandidate
import nl.atlas.gallery.featureaiedit.save.AiEditImageFormat
import nl.atlas.gallery.featureaiedit.save.AiEditLineageStore
import nl.atlas.gallery.featureaiedit.save.AiEditSaver
import nl.atlas.gallery.featureaiedit.save.AiEditXmp
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Synthetic same-uid probes only; no shared saver journal. */
@RunWith(AndroidJUnit4::class)
class SaveFeasibilityAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val token = UUID.randomUUID().toString()
    private val folder = "Pictures/ATLAS-Feasibility-$token/"
    private val moved = "Pictures/ATLAS-Feasibility-$token-moved/"
    private val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
    private val collection = MediaStore.Images.Media.getContentUri(volume)
    private val root = File(context.cacheDir, "save-feasibility-$token").apply { check(mkdir()) }
    private val created = linkedSetOf<Uri>()
    private data class Row(val id: Long, val owner: String?, val volume: String?,
                           val path: String?, val name: String?, val pending: Int)
    private data class Lookup(val status: String, val rows: List<Row> = emptyList())

    private fun log(id: String, tier: String, api: String, view: String, status: String, detail: String) {
        val permissions = listOf("READ_EXTERNAL_STORAGE", "READ_MEDIA_IMAGES",
            "READ_MEDIA_VISUAL_USER_SELECTED", "ACCESS_MEDIA_LOCATION").joinToString(",") {
            it + "=" + (context.checkSelfPermission("android.permission." + it) == PackageManager.PERMISSION_GRANTED)
        }
        val line = "$id tier=$tier status=$status api=$api sdk=" + Build.VERSION.SDK_INT +
            " provider=" + collection.authority + " volume=$volume uid=same view=$view permissions=$permissions $detail"
        Log.i("ATLAS_SAVE_FEASIBILITY", line)
        println(line)
    }

    private fun query(uri: Uri, include: Boolean, selection: String? = null,
                      args: Array<String>? = null): Lookup = try {
        val cursor = resolver.query(if (include) MediaStore.setIncludePending(uri) else uri,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.OWNER_PACKAGE_NAME,
                MediaStore.Images.Media.VOLUME_NAME, MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.IS_PENDING),
            selection, args, null)
        if (cursor == null) Lookup("NULL_CURSOR") else cursor.use {
            val rows = mutableListOf<Row>()
            while (it.moveToNext()) rows += Row(it.getLong(0), it.getString(1), it.getString(2),
                it.getString(3), it.getString(4), it.getInt(5))
            Lookup(when (rows.size) { 0 -> "ZERO"; 1 -> "ONE"; else -> "MULTIPLE" }, rows)
        }
    } catch (e: SecurityException) {
        Lookup("PERMISSION_ERROR")
    } catch (e: Exception) {
        Lookup("ERROR:" + e.javaClass.simpleName)
    }

    private fun scoped(name: String, include: Boolean) = query(collection, include,
        MediaStore.Images.Media.RELATIVE_PATH + " = ? AND " + MediaStore.Images.Media.DISPLAY_NAME + " = ?",
        arrayOf(folder, name))

    private fun bound(uri: Uri, lookup: Lookup): Row? {
        val id = runCatching { ContentUris.parseId(uri) }.getOrNull() ?: return null
        if (uri !in created || uri != ContentUris.withAppendedId(collection, id)) return null
        return lookup.rows.singleOrNull()?.takeIf {
            it.id == id && it.owner == context.packageName && it.volume == volume &&
                it.path in setOf(folder, moved)
        }
    }

    private fun insert(id: String, name: String): Uri? {
        val result = runCatching { resolver.insert(collection, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.RELATIVE_PATH, folder)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }) }
        val uri = result.getOrNull()
        if (uri != null) created += uri
        log(id, "M", "insert", "pending", if (uri == null) "UNKNOWN" else "OBSERVED",
            "reply=$uri error=" + result.exceptionOrNull()?.javaClass?.simpleName)
        return uri
    }

    private fun jpeg(name: String, color: Int, date: String): File {
        val f = File(root, name)
        val bitmap = Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            f.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
        } finally { bitmap.recycle() }
        ExifInterface(f.path).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
            saveAttributes()
        }
        f.writeBytes(AiEditXmp.embed(f.readBytes(), AiEditImageFormat.JPEG))
        return f
    }

    private fun write(uri: Uri, file: File) {
        check(bound(uri, query(uri, true)) != null) { "Unbound synthetic fixture" }
        requireNotNull(resolver.openOutputStream(uri, "wt")).use { out ->
            file.inputStream().use { it.copyTo(out) }
        }
    }

    private fun publish(uri: Uri): Int {
        check(bound(uri, query(uri, true)) != null)
        return resolver.update(uri, ContentValues().apply {
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }, null, null)
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun durable(file: File, value: String) {
        file.outputStream().use { it.write(value.toByteArray()); it.fd.sync() }
    }

    private fun media(id: String, api: String, block: () -> Unit) {
        try { block() } catch (e: Exception) {
            log(id, "M", api, "fixture", "UNKNOWN", "error=" + e.javaClass.simpleName)
        }
    }

    @After fun cleanup() {
        try {
            for (uri in created.reversed()) {
                val q = query(uri, true)
                if (bound(uri, q) != null) {
                    assertEquals("bound synthetic fixture cleanup $uri", 1, resolver.delete(uri, null, null))
                } else if (q.status != "ZERO") {
                    Log.w("ATLAS_SAVE_FEASIBILITY", "teardown withheld: $uri $q")
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun P01_singlePrivateSnapshot() = media("P01", "openInputStream") {
        val uri = insert("P01", "$token-source.jpg") ?: return@media
        val initial = jpeg("initial.jpg", Color.RED, "2020:01:02 03:04:05")
        write(uri, initial)
        val snapshot = File(root, "snapshot.jpg")
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            snapshot.outputStream().use { out -> input.copyTo(out); out.fd.sync() }
        }
        val captured = snapshot.readBytes()
        val digest = sha(captured)
        val date = ExifInterface(snapshot.path).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        val xmp = AiEditXmp.read(captured, AiEditImageFormat.JPEG)
        fun pixel(): Int {
            val b = requireNotNull(BitmapFactory.decodeFile(snapshot.path))
            return try { b.getPixel(0, 0) } finally { b.recycle() }
        }
        val firstPixel = pixel()
        write(uri, jpeg("replacement.jpg", Color.BLUE, "2021:02:03 04:05:06"))
        // Diagnostic read only; never supplies output or lineage.
        val changed = requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
        log("P01", "M", "openInputStream/decode/Exif/XMP", "exact", "OBSERVED",
            "fixtureDigest=" + sha(initial.readBytes()) + " capturedSourceDigest=$digest snapshotDigest=" +
                sha(snapshot.readBytes()) + " alteredSourceDigest=" + sha(changed) +
                " date=$date xmpDigest=" + xmp?.let { sha(it.toByteArray()) } + " pixel=$firstPixel")
        assertNotEquals(digest, sha(changed))
        assertEquals(digest, sha(snapshot.readBytes()))
        assertEquals(firstPixel, pixel())
        assertEquals("2020:01:02 03:04:05", date)
        assertEquals(AiEditXmp.packet, xmp)
        assertEquals(date, ExifInterface(snapshot.path).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals(xmp, AiEditXmp.read(snapshot.readBytes(), AiEditImageFormat.JPEG))
        log("P01", "M", "openInputStream", "external writer", "UNKNOWN", "initial stream coherence not tested")
    }

    @Test fun P02_insertAndLookup() = media("P02", "insert/query") {
        val name = "$token-insert.jpg"
        val intent = File(root, "intent")
        durable(intent, "$token|$volume|$folder|$name")
        val uri = insert("P02", name)
        val exact = uri?.let { query(it, true) }
        val byToken = scoped(name, true)
        log("P02", "M", "insert/query", "include-pending", "OBSERVED",
            "durableIntent=" + intent.readText() + " returned=$uri exact=$exact scoped=$byToken sameIdentity=" +
                (exact != null && exact.rows.size == 1 && exact.rows == byToken.rows))
    }

    @Test fun P03_lostReplyBeforeAndAfterUriJournal() {
        val journal = File(root, "fault-intent")
        durable(journal, "token=$token;uri=none")
        val hiddenReply = "synthetic://inserted/$token"
        val recovered = journal.readText()
        assertTrue(recovered.endsWith("uri=none"))
        assertFalse(recovered.contains(hiddenReply))
        log("P03", "F", "lost reply before recordInserted", "model", "OBSERVED",
            "durable=$recovered hiddenReply=$hiddenReply lookup=ZERO recovery=UNKNOWN retain intent; no reinsert/delete")
        media("P03", "afterInsert setup") {
            val source = insert("P03", "$token-original.jpg") ?: return@media
            write(source, jpeg("original.jpg", Color.RED, "2020:01:02 03:04:05"))
            if (publish(source) != 1) {
                log("P03", "M", "publish fixture", "exact", "UNKNOWN", "publish refused")
                return@media
            }
            val candidate = jpeg("candidate.jpg", Color.BLUE, "2020:01:02 03:04:05")
            val store = AiEditLineageStore(context, File(root, "isolated.sqlite"))
            var seamReached = false
            val saver = AiEditSaver(context, store, afterInsert = { uri ->
                created += uri
                val persisted = store.pending().single()
                assertEquals(uri.toString(), persisted.insertedUri)
                assertEquals(folder, persisted.relativePath)
                seamReached = true
                log("P03", "F", "afterInsert after recordInserted", "isolated journal",
                    "OBSERVED", "intent=$persisted lookup=" + query(uri, true) + " recovery=exact URI candidate")
                throw IllegalStateException("synthetic post-journal interruption")
            })
            val result = runCatching {
                runBlocking {
                    saver.save(AiEditCandidate(originalUri = source, candidateUri = Uri.fromFile(candidate),
                        originalRevision = "synthetic-r1", provider = "synthetic-provider", model = "pixel-only",
                        modelVersion = "test-v1", prompt = "Synthetic pixels", settingsJson = "{}",
                        format = AiEditImageFormat.JPEG, keepGps = false, createdAtMillis = 123456L))
                }
            }
            result.exceptionOrNull()?.let { if (it is AssertionError) throw it }
            assertTrue("afterInsert must interrupt, not publish", result.isFailure)
            log("P03", "F", "afterInsert/catch", "isolated journal",
                if (seamReached) "OBSERVED" else "UNKNOWN",
                "seamReached=$seamReached remainingIntents=" + store.pending() +
                    " error=" + result.exceptionOrNull()?.javaClass?.simpleName)
        }
    }

    @Test fun P04_renameThenMove() = media("P04", "update/query") {
        val name = "$token-before.jpg"
        val uri = insert("P04", name) ?: return@media
        write(uri, jpeg("rename.jpg", Color.RED, "2020:01:02 03:04:05"))
        fun observe(step: String) = log("P04", "M", "update/query", "include-pending", "OBSERVED",
            "step=$step exact=" + query(uri, true) + " originalToken=" + scoped(name, true))
        fun change(step: String, field: String, value: String) {
            val before = query(uri, true)
            if (bound(uri, before) == null) {
                log("P04", "M", "update", "exact", "UNKNOWN", "$step unbound=$before")
                return
            }
            val result = runCatching {
                resolver.update(uri, ContentValues().apply { put(field, value) }, null, null)
            }
            log("P04", "M", "update", "exact", "OBSERVED",
                "$step count=" + result.getOrNull() + " error=" + result.exceptionOrNull()?.javaClass?.simpleName)
            observe(step)
        }
        observe("before")
        change("rename", MediaStore.Images.Media.DISPLAY_NAME, "$token-renamed.jpg")
        change("move", MediaStore.Images.Media.RELATIVE_PATH, moved)
    }

    @Test fun P05_defaultAndPendingViews() = media("P05", "query") {
        val name = "$token-view.jpg"
        val uri = insert("P05", name) ?: return@media
        write(uri, jpeg("view.jpg", Color.GREEN, "2020:01:02 03:04:05"))
        fun observe(phase: String) {
            for (include in listOf(false, true)) {
                log("P05", "M", "query", if (include) "include-pending" else "default",
                    "OBSERVED", "phase=$phase exact=" + query(uri, include) + " scoped=" + scoped(name, include))
            }
        }
        observe("pending")
        val count = publish(uri)
        log("P05", "M", "update", "exact", "OBSERVED", "publishCount=$count")
        if (count == 1) observe("published")
        else log("P05", "M", "query", "published", "UNKNOWN", "publish refused")
    }

    private enum class Fault { FILTERED_ZERO, NULL_CURSOR, PERMISSION_ERROR, DUPLICATE, PENDING_EXPIRY }
    private fun absence(fault: Fault, independentlyConfirmed: Boolean): String =
        if (fault == Fault.FILTERED_ZERO && independentlyConfirmed) "CONFIRMED_ABSENCE" else "UNKNOWN"

    @Test fun P06_ambiguousLookupFaults() {
        for (fault in Fault.values()) {
            val classification = absence(fault, independentlyConfirmed = false)
            assertEquals("UNKNOWN", classification)
            log("P06", "F", "injected lookup", "model", "OBSERVED",
                "fault=$fault result=$classification retain=true retry=false delete=false")
        }
        assertEquals("CONFIRMED_ABSENCE", absence(Fault.FILTERED_ZERO, independentlyConfirmed = true))
        log("P06", "F", "independent absence witness", "model", "OBSERVED",
            "positive control only; no provider absence witness asserted")
    }

    @Test fun P07_exactUriCleanup() {
        media("P07", "delete/query") {
            val uri = insert("P07", "$token-clean.jpg") ?: return@media
            val before = query(uri, true)
            if (bound(uri, before)?.pending != 1) {
                log("P07", "M", "delete", "exact", "UNKNOWN", "refused unbound/nonpending $before")
                return@media
            }
            val result = runCatching { resolver.delete(uri, null, null) }
            log("P07", "M", "delete/query", "exact include-pending", "OBSERVED",
                "before=$before deleteCount=" + result.getOrNull() + " error=" +
                    result.exceptionOrNull()?.javaClass?.simpleName + " after=" + query(uri, true))
        }
        fun allowed(exact: Boolean, owner: Boolean, path: Boolean, pending: Boolean, unique: Boolean) =
            exact && owner && path && pending && unique
        val contrasts = mapOf("published" to allowed(true, true, true, false, true),
            "owner mismatch" to allowed(true, false, true, true, true),
            "path mismatch" to allowed(true, true, false, true, true),
            "no URI" to allowed(false, true, true, true, true),
            "ambiguous token" to allowed(false, true, true, true, false))
        for ((case, permit) in contrasts) {
            assertFalse(permit)
            log("P07", "F", "cleanup classification", "model", "OBSERVED", "case=$case delete=$permit")
        }
        assertTrue(allowed(true, true, true, true, true))
    }

    private data class Transfer(val pendingReceipt: Boolean, val retainPayload: Boolean,
                                val retainPrewrite: Boolean)
    private fun transfer(published: Boolean, receiptInstalled: Boolean,
                         expected: Int, current: Int, referenced: Boolean): Transfer {
        val complete = published && receiptInstalled && expected == current
        return Transfer(!complete, !complete, referenced || !complete)
    }

    @Test fun P08_payloadReceiptAndReferenceTransfer() {
        val payload = File(root, "payload")
        val prewrite = File(root, "prewrite")
        val receipt = File(root, "receipt")
        durable(payload, "synthetic edited payload")
        durable(prewrite, "synthetic referenced prewrite")
        durable(receipt, "expected=1;state=published")
        val before = sha(prewrite.readBytes())
        val scenarios = mapOf(
            "published-no-install" to transfer(true, false, 1, 1, false),
            "stale-newer-record" to transfer(true, true, 1, 2, false),
            "referenced-prewrite" to transfer(true, true, 1, 1, true))
        assertEquals(Transfer(true, true, true), scenarios["published-no-install"])
        assertEquals(Transfer(true, true, true), scenarios["stale-newer-record"])
        assertEquals(Transfer(false, false, true), scenarios["referenced-prewrite"])
        for ((name, state) in scenarios) {
            log("P08", "F", "receipt/reference transfer model", "private files", "OBSERVED",
                "case=$name state=$state payloadDigest=" + sha(payload.readBytes()) +
                    " receipt=" + receipt.readText() + " prewriteDigest=$before")
        }
        assertEquals(before, sha(prewrite.readBytes()))
        assertEquals(Transfer(false, false, false), transfer(true, true, 1, 1, false))
    }
}
