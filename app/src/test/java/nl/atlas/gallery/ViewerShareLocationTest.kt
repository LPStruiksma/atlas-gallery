package nl.atlas.gallery

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import nl.atlas.gallery.featureshare.ShareDerivativeProvider
import nl.atlas.gallery.featureshare.ShareDerivativeStore
import nl.atlas.gallery.featureshare.ShareLocationSanitizer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32

/** SHARE-1A (#1123) viewer integration over synthetic media only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ViewerShareLocationTest {
    private lateinit var root: File
    @Before fun setup() { root = Files.createTempDirectory("share1a").toFile() }
    @After fun cleanup() { root.deleteRecursively() }

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private class Synthetic(val bytes: ByteArray, val mime: String) : ShareLocationSanitizer.Source {
        override fun identity() = ShareLocationSanitizer.Identity(
            "content://media/external/images/media/7", 7, bytes.size.toLong(), 11, 3, mime, true)
        override fun open() = ByteArrayInputStream(bytes)
    }

    private fun store() = ShareDerivativeStore(File(root, "provider"), { 1_000L }, { 1 }, { })

    /** Sanitize with removal On, then publish exactly as the sheet does; return the served bytes. */
    private fun sharedBytes(input: ByteArray, mime: String): Pair<ShareLocationPhase?, ByteArray> {
        val result = ShareLocationSanitizer(File(root, "sanitize")).sanitize(Synthetic(input, mime))
        val verified = result as ShareLocationSanitizer.Result.Verified
        val store = store()
        var served: ByteArray? = null
        val dispatch = ShareLocationModel.publishVerified(verified) { m, size, src ->
            val stage = (store.stage(m, size) as ShareDerivativeStore.StageResult.Staged).stage
            assertNull(store.write(stage, src))
            val committed = store.commit(stage) as ShareDerivativeStore.CommitResult.Published
            served = store.resolve(committed.token)!!.file.readBytes()
            ShareDerivativeProvider.Companion.PublishResult.Published(
                ShareDerivativeProvider.uriFor(context, committed.token), committed.mime, committed.size)
        }
        assertTrue(dispatch is ShareLocationModel.Dispatch.Ready)
        // The private sanitizer copy is deleted once handed to the provider.
        assertFalse(verified.handle.file.exists())
        return ShareLocationModel.phaseFor(result) to served!!
    }

    @Test fun removalOnSharesPngBytesWithNoGpsAndOriginalUntouched() {
        val input = png(chunk("IHDR", byteArrayOf(0,0,0,1,0,0,0,1,8,2,0,0,0)),
            chunk("eXIf", exifWithGps()), chunk("tEXt", "GPSLatitude\u000052.3676".toByteArray()),
            chunk("IDAT", byteArrayOf(1,2,3)), chunk("IEND", byteArrayOf()))
        val original = input.copyOf()
        val (phase, out) = sharedBytes(input, "image/png")
        assertEquals(ShareLocationPhase.READY, phase)
        assertNoGps(out)
        assertTrue(String(out, Charsets.ISO_8859_1).contains("IDAT"))
        assertArrayEquals("original bytes are byte-identical", original, input)
    }

    @Test fun removalOnSharesWebpBytesWithNoGps() {
        val input = webp(riff("EXIF", exifWithGps()), riff("XMP ", "<exif:GPSLatitude>52</exif:GPSLatitude>".toByteArray()),
            riff("VP8 ", byteArrayOf(9,8,7,6)))
        val (phase, out) = sharedBytes(input, "image/webp")
        assertEquals(ShareLocationPhase.READY, phase)
        assertNoGps(out)
    }

    @Test fun verifiedWithoutKnownCarrierIsNoLocationAndStillDispatchesDerivative() {
        val input = png(chunk("IHDR", byteArrayOf(0,0,0,1,0,0,0,1,8,2,0,0,0)),
            chunk("IDAT", byteArrayOf(1,2,3)), chunk("IEND", byteArrayOf()))
        assertEquals(ShareLocationPhase.NO_LOCATION, sharedBytes(input, "image/png").first)
    }

    @Test fun phasesFailClosedAndPickTheRightAction() {
        val m = ShareLocationModel
        assertEquals(ShareLocationPhase.UNKNOWN, m.phaseFor(ShareLocationSanitizer.Result.Stale))
        assertEquals(ShareLocationPhase.UNKNOWN, m.phaseFor(ShareLocationSanitizer.Result.Declined(
            ShareLocationSanitizer.Format.UNKNOWN, "source identity/provenance is unavailable")))
        assertEquals(ShareLocationPhase.UNSUPPORTED, m.phaseFor(ShareLocationSanitizer.Result.Declined(
            ShareLocationSanitizer.Format.JPEG, "JPEG declined")))
        assertEquals(ShareLocationPhase.UNSUPPORTED, m.phaseFor(ShareLocationSanitizer.Result.Oversize))
        assertEquals(ShareLocationPhase.FAILED, m.phaseFor(ShareLocationSanitizer.Result.Failed("x")))
        assertNull(m.phaseFor(ShareLocationSanitizer.Result.Canceled))
        // Real JPEG with GPS is declined by the sanitizer: unsupported, never shared.
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()) + exifWithGps()
        assertEquals(ShareLocationPhase.UNSUPPORTED,
            m.phaseFor(ShareLocationSanitizer(File(root, "s")).sanitize(Synthetic(jpeg, "image/jpeg"))))

        assertEquals(ShareLocationAction.NONE, m.action(ShareLocationPhase.PREPARING))
        assertEquals(ShareLocationAction.NONE, m.action(ShareLocationPhase.UNSUPPORTED))
        assertEquals(ShareLocationAction.RETRY, m.action(ShareLocationPhase.FAILED))
        assertEquals(ShareLocationAction.RETRY, m.action(ShareLocationPhase.UNKNOWN))
        for (p in listOf(ShareLocationPhase.OFF, ShareLocationPhase.READY, ShareLocationPhase.NO_LOCATION))
            assertEquals(ShareLocationAction.SHARE, m.action(p))
        for (p in ShareLocationPhase.entries) assertTrue(m.status(p).isNotBlank())
    }

    @Test fun refusedPublishNeverFallsBackAndDeletesPrivateCopy() {
        val input = png(chunk("IHDR", byteArrayOf(0,0,0,1,0,0,0,1,8,2,0,0,0)),
            chunk("IDAT", byteArrayOf(1)), chunk("IEND", byteArrayOf()))
        val v = ShareLocationSanitizer(File(root, "s")).sanitize(Synthetic(input, "image/png"))
            as ShareLocationSanitizer.Result.Verified
        val d = ShareLocationModel.publishVerified(v) { _, _, _ ->
            ShareDerivativeProvider.Companion.PublishResult.StorageFailure("full") }
        assertTrue(d is ShareLocationModel.Dispatch.Refused)
        assertFalse(v.handle.file.exists())
    }

    @Test fun toggleIsOffInitiallyAndRemembered() {
        assertFalse(ShareLocationModel.rememberedRemove(context))
        ShareLocationModel.rememberRemove(context, true)
        assertTrue(ShareLocationModel.rememberedRemove(context))
        ShareLocationModel.rememberRemove(context, false)
        assertFalse(ShareLocationModel.rememberedRemove(context))
    }

    @Test fun derivativeIntentIsReadOnlyProviderUriAndRejectsOriginals() {
        val derived = ShareDerivativeProvider.uriFor(context, "A".repeat(22))
        val intent = ViewerShareHandoff.makeDerivativeSendIntent(context, derived, "image/png")!!
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("image/png", intent.type)
        assertEquals(derived, intent.clipData!!.getItemAt(0).uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertNull(ViewerShareHandoff.makeDerivativeSendIntent(
            context, Uri.parse("content://media/external/images/media/7"), "image/png"))
        assertNull(ViewerShareHandoff.makeDerivativeSendIntent(context, derived, "video/mp4"))
    }

    @Test fun videoAndOffHandoffsKeepTheOriginalSingleItem() {
        val video = MediaRecord(5, "content://media/external/video/media/5", "v.mp4", "DCIM/", 10, 1, true)
        assertEquals("video/*", ViewerShareHandoff.makeSendIntent(video)!!.type)
        val photo = MediaRecord(7, "content://media/external/images/media/7", "p.png", "DCIM/", 10, 1, false)
        assertEquals(Uri.parse(photo.uri), ViewerShareHandoff.makeSendIntent(photo)!!.clipData!!.getItemAt(0).uri)
    }

    private fun assertNoGps(out: ByteArray) {
        val text = String(out, Charsets.ISO_8859_1)
        for (needle in listOf("GPS", "Exif", "EXIF", "eXIf", "XMP", "52.3676", "\u0088%"))
            assertFalse("shared bytes contain $needle", text.contains(needle))
    }

    /** Minimal TIFF/EXIF with a GPS IFD pointer tag (0x8825) and the ASCII "GPS" marker. */
    private fun exifWithGps(): ByteArray =
        "Exif\u0000\u0000MM\u0000*\u0000\u0000\u0000\u0008\u0000\u0001\u0088%\u0000\u0004\u0000\u0000\u0000\u0001\u0000\u0000\u0000\u001aGPS52.3676"
            .toByteArray(Charsets.ISO_8859_1)

    private fun png(vararg chunks: ByteArray) =
        byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10) + chunks.fold(byteArrayOf()) { a, b -> a + b }
    private fun chunk(type: String, data: ByteArray): ByteArray {
        val t = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(t); update(data) }.value.toInt()
        return be(data.size) + t + data + be(crc)
    }
    private fun be(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
    private fun le(n: Int) = byteArrayOf(n.toByte(), (n ushr 8).toByte(), (n ushr 16).toByte(), (n ushr 24).toByte())
    private fun riff(type: String, data: ByteArray): ByteArray =
        type.toByteArray(Charsets.US_ASCII) + le(data.size) + data + (if (data.size % 2 == 1) byteArrayOf(0) else byteArrayOf())
    private fun webp(vararg chunks: ByteArray): ByteArray {
        val body = chunks.fold(byteArrayOf()) { a, b -> a + b }
        return "RIFF".toByteArray() + le(body.size + 4) + "WEBP".toByteArray() + body
    }

    /** Codex r4909581512: the reason behind a non-verified phase is kept whole, never a generic label. */
    @Test fun diagnosticKeepsTheSpecificReasonAndIdentityFailure() {
        val failed = ShareLocationSanitizer.Result.Failed("java.io.IOException: read broke\n\tat Example.read(Example.kt:1)")
        assertEquals("Failed: java.io.IOException: read broke\n\tat Example.read(Example.kt:1)", ShareLocationModel.diagnostic(failed))
        val declined = ShareLocationSanitizer.Result.Declined(ShareLocationSanitizer.Format.JPEG, "JPEG declined: reason")
        assertEquals("Declined JPEG: JPEG declined: reason", ShareLocationModel.diagnostic(declined))
        assertEquals("Stale: source identity changed while reading", ShareLocationModel.diagnostic(ShareLocationSanitizer.Result.Stale))
        val withQuery = ShareLocationModel.diagnostic(declined, SecurityException("no access to row 7"))!!
        assertTrue(withQuery, withQuery.contains("identity query failed: java.lang.SecurityException: no access to row 7"))
        assertTrue(withQuery, withQuery.contains("\tat "))
        assertNull(ShareLocationModel.diagnostic(ShareLocationSanitizer.Result.Canceled))
    }

    @Test fun publishFailureRefusesWithItsRecordAndDeletesThePrivateCopy() {
        val input = png(chunk("IHDR", byteArrayOf(0,0,0,1,0,0,0,1,8,2,0,0,0)), chunk("IDAT", byteArrayOf(1,2,3)), chunk("IEND", byteArrayOf()))
        val verified = ShareLocationSanitizer(File(root, "sanitize")).sanitize(Synthetic(input, "image/png"))
            as ShareLocationSanitizer.Result.Verified
        val dispatch = ShareLocationModel.publishVerified(verified) { _, _, _ -> throw java.io.IOException("disk full") }
        assertTrue(dispatch is ShareLocationModel.Dispatch.Refused)
        assertTrue((dispatch as ShareLocationModel.Dispatch.Refused).reason.startsWith("java.io.IOException: disk full"))
        assertFalse(verified.handle.file.exists())
    }
}
