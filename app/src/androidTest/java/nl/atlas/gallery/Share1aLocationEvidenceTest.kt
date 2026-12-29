package nl.atlas.gallery

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuredesign.AtlasDarkRoute
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureshare.ShareDerivativeProvider
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.HangWatchdogRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32

/*
 * SHARE-1A (#1123): "Remove location" on the viewer's Share, with synthetic MediaStore media
 * (no personal photos, no network), at S24+ size per theme and font size.
 *
 * Proven here, on the real build:
 * - Share on a still opens the sheet with removal Off; Off sends the original single-item
 *   MediaStore URI only when Share is tapped (one class checks the Off intent).
 * - A PNG whose eXIf chunk carries GPS latitude/longitude: turning removal On reaches Ready;
 *   Share starts exactly one chooser whose stream is the isolated provider's URI (never
 *   MediaStore). The bytes read back through that URI carry no eXIf/tEXt/zTXt/iTXt chunk, no
 *   "GPS" marker and no ExifInterface lat/long, while the original still reads its GPS and its
 *   bytes are unchanged. The viewer stays on the same photo.
 * - A PNG without metadata reads "No location found" (the remembered On choice is reused).
 * - A GIF reads "can't be removed safely" with no Share button: the sanitizer declines the
 *   unrecognized container, and nothing starts. (JPEG and HEIC/HEIF are proven by JVM tests.)
 * Renders: off, ready, nolocation, unsupported per theme and font size here; preparing, failed,
 * unknown and every phase in landscape from Share1aStates*EvidenceTest (#2094), all declared in
 * scripts/ui-evidence.d/1123-share-1a.txt.
 * Not proven: a real recipient app, TalkBack traversal, the provider's expiry (provider tests).
 */

@RunWith(AndroidJUnit4::class)
class Share1aLocationLight100EvidenceTest : Share1aLocationJourney(dark = false, fontScale = 1f, checkOff = true)

@RunWith(AndroidJUnit4::class)
class Share1aLocationDark100EvidenceTest : Share1aLocationJourney(dark = true, fontScale = 1f, checkOff = false)

@RunWith(AndroidJUnit4::class)
class Share1aLocationLight200EvidenceTest : Share1aLocationJourney(dark = false, fontScale = 2f, checkOff = false)

@RunWith(AndroidJUnit4::class)
class Share1aLocationDark200EvidenceTest : Share1aLocationJourney(dark = true, fontScale = 2f, checkOff = false)

abstract class Share1aLocationJourney(
    private val dark: Boolean, private val fontScale: Float, private val checkOff: Boolean,
) {
    private val fixtures = Share1aFixtures()
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    private val suffix get() = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    private fun shot(name: String, waitFor: String) {
        compose.waitForNode(hasTestTag(waitFor), 30_000L)
        compose.awaitScreenStill("share-1123-$name-$suffix")
        saveUiEvidence("share-1123-$name-$suffix.png") { compose.waitForNode(hasTestTag(waitFor), 30_000L) }
    }

    private fun sheetOpen() = compose.exists(hasTestTag("atlas-share-location-sheet"))

    private fun openSheet(withMore: Boolean = true) {
        // More joins the bar once MediaStore has answered for a PNG, and makes Share narrower.
        if (withMore) compose.waitForNode(hasTestTag("atlas-viewer-more"))
        compose.tap(hasTestTag("atlas-share-media")) { sheetOpen() }
    }

    private fun cancelSheet() {
        compose.tap(hasTestTag("atlas-share-location-cancel")) { !sheetOpen() }
    }

    /** Taps [tag] and returns every chooser start it causes; the monitor answers each one. */
    private fun startsFrom(tag: String, expect: Int): List<Intent> {
        val seen = mutableListOf<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER && intent.action != Intent.ACTION_SEND) return null
                synchronized(seen) { seen += Intent(intent) }
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(monitor)
        try {
            compose.tap(hasTestTag(tag))
            if (expect > 0) compose.awaitThat("$expect chooser start(s) from $tag", 15_000L) {
                synchronized(seen) { seen.size >= expect }
            } else {
                // Cancel: wait for the sheet to close while the monitor still listens.
                compose.awaitThat("the sheet to close after $tag", 10_000L) { !sheetOpen() }
                compose.waitForIdle()
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        return synchronized(seen) { seen.toList() }
    }

    private fun streamOf(chooser: Intent): Uri {
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = requireNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)) { "chooser without EXTRA_INTENT" }
        assertEquals(Intent.ACTION_SEND, send.action)
        @Suppress("DEPRECATION")
        val stream = requireNotNull(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)) { "send without EXTRA_STREAM" }
        assertEquals("read grant only", Intent.FLAG_GRANT_READ_URI_PERMISSION,
            send.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION))
        val clip = requireNotNull(send.clipData) { "send without ClipData" }
        assertEquals(1, clip.itemCount)
        assertEquals(stream, clip.getItemAt(0).uri)
        return stream
    }

    @Test fun removeLocationOnShare() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("atlas_share_location", Context.MODE_PRIVATE).edit().clear().commit()
        val records = listOf(fixtures.gpsPng, fixtures.plainPng, fixtures.gif).mapIndexed { i, f ->
            MediaRecord(ContentUris.parseId(f.uri), f.uri.toString(), f.name, "Pictures/ATLAS-SHARE-1123/",
                1L, System.currentTimeMillis() - (i + 1) * 60_000L, isVideo = false)
        }
        var start by mutableStateOf(records[0].uri)
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                AtlasDarkRoute(pageColor = androidx.compose.ui.graphics.Color.Transparent) {
                    key(start) {
                        GalleryViewer(items = records, startUri = start, access = ViewerAccess.LIBRARY, onBack = {})
                    }
                }
            }
        }
        compose.waitForNode(hasTestTag("atlas-viewer-top-chrome"))
        val originalBefore = readOriginal(context, fixtures.gpsPng.uri)
        assertNotNull("fixture original carries GPS", exifLatLong(originalBefore))

        // Off: the sheet opens with removal Off, the original is offered only on an explicit Share.
        openSheet()
        shot("off", "atlas-share-location-status-off")
        if (checkOff) {
            val starts = startsFrom("atlas-share-location-share", expect = 1)
            assertEquals(1, starts.size)
            val stream = streamOf(starts.single())
            assertEquals("Off sends the original MediaStore row", "media", stream.authority)
            assertEquals(ContentUris.parseId(fixtures.gpsPng.uri), ContentUris.parseId(stream))
            compose.awaitThat("sheet closes after an Off share", 10_000L) { !sheetOpen() }
            openSheet()
        }

        // On: verified copy without location, served only by the isolated provider.
        compose.tap(hasTestTag("atlas-share-remove-location")) {
            compose.exists(hasTestTag("atlas-share-location-status-ready"))
        }
        shot("ready", "atlas-share-location-status-ready")
        val starts = startsFrom("atlas-share-location-share", expect = 1)
        assertEquals("exactly one chooser start", 1, starts.size)
        val shared = streamOf(starts.single())
        assertEquals("On never offers MediaStore", ShareDerivativeProvider.authority(context), shared.authority)
        val bytes = requireNotNull(context.contentResolver.openInputStream(shared)) { "provider stream $shared" }
            .use { it.readBytes() }
        assertTrue("shared copy is a PNG", bytes.size > 8 && bytes[1] == 'P'.code.toByte())
        val chunks = pngChunkTypes(bytes)
        for (carrier in listOf("eXIf", "tEXt", "zTXt", "iTXt")) assertFalse("shared copy has no $carrier ($chunks)", carrier in chunks)
        assertFalse("no GPS marker in the shared bytes", String(bytes, Charsets.ISO_8859_1).contains("GPS"))
        assertNull("no lat/long in the shared copy", exifLatLong(bytes))
        assertArrayEquals("original bytes unchanged", originalBefore, readOriginal(context, fixtures.gpsPng.uri))
        assertNotNull("original still carries its GPS", exifLatLong(readOriginal(context, fixtures.gpsPng.uri)))
        compose.awaitThat("sheet closes after the chooser starts", 10_000L) { !sheetOpen() }
        assertTrue("same photo after sharing", compose.exists(hasTestTag("atlas-viewer-top-chrome")))

        // A PNG without metadata: the remembered On choice reads "No location found".
        start = records[1].uri
        compose.waitForNode(hasTestTag("atlas-viewer-top-chrome"))
        openSheet()
        shot("nolocation", "atlas-share-location-status-no_location")
        cancelSheet()

        // A GIF: the sanitizer declines it, so no Share and nothing starts.
        start = records[2].uri
        compose.waitForNode(hasTestTag("atlas-viewer-top-chrome"))
        openSheet(withMore = false) // a GIF is offered neither as wallpaper nor to copy
        shot("unsupported", "atlas-share-location-status-unsupported")
        assertFalse("no Share while unsupported", compose.exists(hasTestTag("atlas-share-location-share")))
        assertTrue("no chooser from Cancel", startsFrom("atlas-share-location-cancel", expect = 0).isEmpty())
        compose.awaitThat("Cancel closes the sheet", 10_000L) { !sheetOpen() }
    }

    // ATLAS inserted the fixture, so it owns the row and MediaStore never redacts it for ATLAS.
    // No ACCESS_MEDIA_LOCATION grant: it would stick for the rest of the shard and break
    // ViewerGpsRedactionTest's premise, and revoking it kills the instrumented process.
    private fun readOriginal(context: Context, uri: Uri): ByteArray =
        requireNotNull(context.contentResolver.openInputStream(uri)) { "original $uri" }
            .use { it.readBytes() }

    private fun exifLatLong(bytes: ByteArray): FloatArray? = runCatching {
        val out = FloatArray(2)
        if (ExifInterface(bytes.inputStream()).getLatLong(out)) out else null
    }.getOrNull()

    private fun pngChunkTypes(b: ByteArray): List<String> {
        val out = mutableListOf<String>()
        var p = 8
        while (p + 8 <= b.size) {
            val n = ByteBuffer.wrap(b, p, 4).int
            out += String(b, p + 4, 4, Charsets.US_ASCII)
            p += 12 + n
        }
        return out
    }
}

private val GIF_1X1: ByteArray = android.util.Base64.decode(
    "R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7", android.util.Base64.DEFAULT,
)

/** Synthetic MediaStore media: a PNG with GPS in eXIf, a plain PNG and a GIF (declined as an unrecognized container). */
internal class Share1aFixtures : TestRule {
    data class Fixture(val uri: Uri, val name: String)
    lateinit var gpsPng: Fixture
    lateinit var plainPng: Fixture
    lateinit var gif: Fixture
    private val created = mutableListOf<Uri>()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
            clearGalleryInventoryCacheForTest(context)
            try {
                val now = System.currentTimeMillis()
                gpsPng = insert(context, "IMG_SHARE_1123_GPS.png", "image/png", now - 60_000L,
                    withExif(compress(context, 0, Bitmap.CompressFormat.PNG), gpsExif()))
                plainPng = insert(context, "IMG_SHARE_1123_PLAIN.png", "image/png", now - 120_000L,
                    compress(context, 1, Bitmap.CompressFormat.PNG))
                // A container the sanitizer never supports (JPEG and HEIC/HEIF now are, SHARE-1A-J/H).
                gif = insert(context, "IMG_SHARE_1123_ANIMATION.gif", "image/gif", now - 180_000L, GIF_1X1)
                base.evaluate()
            } finally {
                created.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
            }
        }
    }

    private fun insert(context: Context, name: String, mime: String, taken: Long, bytes: ByteArray): Fixture {
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-SHARE-1123/")
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "Could not create synthetic fixture $name" }
        created += uri
        requireNotNull(resolver.openOutputStream(uri)) { "No output stream for $uri" }.use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return Fixture(uri, name)
    }

    private fun compress(context: Context, i: Int, format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        try {
            val canvas = android.graphics.Canvas(bitmap)
            canvas.drawColor(Color.HSVToColor(floatArrayOf(30f + i * 90f, .22f, .92f)))
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.HSVToColor(floatArrayOf(30f + i * 90f, .55f, .55f))
            }
            canvas.drawCircle(450f, 520f, 300f, paint)
            canvas.drawRect(0f, 900f, 900f, 1200f, paint)
            return ByteArrayOutputStream().also { bitmap.compress(format, 92, it) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    /** Big-endian TIFF: IFD0 with GPSInfo -> GPS IFD with 52°22'N 4°53'E (synthetic). */
    private fun gpsExif(): ByteArray {
        val b = ByteBuffer.allocate(128)
        b.put("MM".toByteArray()).putShort(42).putInt(8)
        b.putShort(1) // IFD0
        b.putShort(0x8825.toShort()).putShort(4).putInt(1).putInt(26)
        b.putInt(0)
        b.putShort(4) // GPS IFD at 26
        b.putShort(1).putShort(2).putInt(2).put('N'.code.toByte()).put(0).putShort(0)
        b.putShort(2).putShort(5).putInt(3).putInt(80)
        b.putShort(3).putShort(2).putInt(2).put('E'.code.toByte()).put(0).putShort(0)
        b.putShort(4).putShort(5).putInt(3).putInt(104)
        b.putInt(0)
        listOf(52, 22, 0).forEach { b.putInt(it).putInt(1) } // 80
        listOf(4, 53, 0).forEach { b.putInt(it).putInt(1) } // 104
        return b.array()
    }

    /** Inserts an eXIf chunk right after IHDR (8-byte signature + 25-byte IHDR). */
    private fun withExif(png: ByteArray, exif: ByteArray): ByteArray {
        val type = "eXIf".toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(type); update(exif) }.value.toInt()
        val chunk = ByteBuffer.allocate(12 + exif.size).putInt(exif.size).put(type).put(exif).putInt(crc).array()
        return png.copyOfRange(0, 33) + chunk + png.copyOfRange(33, png.size)
    }
}

/*
 * SHARE-1A-R (#2094): every phase of the same sheet over the dark viewer route, portrait and
 * landscape, 100 % and 200 % text. The sheet is stateless, so the phase is set directly here;
 * the journey above proves the real transitions. On failed, unknown and unsupported the alert
 * must hold focus as soon as it appears.
 */
@RunWith(AndroidJUnit4::class)
class Share1aStatesPortraitLight100EvidenceTest : Share1aStatesJourney(false, 1f, false)

@RunWith(AndroidJUnit4::class)
class Share1aStatesPortraitDark200EvidenceTest : Share1aStatesJourney(true, 2f, false)

@RunWith(AndroidJUnit4::class)
class Share1aStatesPortraitDark100EvidenceTest : Share1aStatesJourney(true, 1f, false)

@RunWith(AndroidJUnit4::class)
class Share1aStatesPortraitLight200EvidenceTest : Share1aStatesJourney(false, 2f, false)

@RunWith(AndroidJUnit4::class)
class Share1aStatesLandscapeLight100EvidenceTest : Share1aStatesJourney(false, 1f, true)

@RunWith(AndroidJUnit4::class)
class Share1aStatesLandscapeDark100EvidenceTest : Share1aStatesJourney(true, 1f, true)

@RunWith(AndroidJUnit4::class)
class Share1aStatesLandscapeLight200EvidenceTest : Share1aStatesJourney(false, 2f, true)

@RunWith(AndroidJUnit4::class)
class Share1aStatesLandscapeDark200EvidenceTest : Share1aStatesJourney(true, 2f, true)

abstract class Share1aStatesJourney(
    private val dark: Boolean, private val fontScale: Float, private val landscape: Boolean,
) {
    private val fixtures = Share1aFixtures()
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(HangWatchdogRule()).around(S24DisplayRule(landscape))
        .around(DisplayPrefsRule(dark, fontScale)).around(fixtures).around(compose)

    private val suffix get() =
        "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}${if (landscape) "-landscape" else ""}"

    /** Portrait adds the phases the journey can't reach; landscape renders all seven. */
    private val phases get() = if (landscape) ShareLocationPhase.entries.toList()
        else listOf(ShareLocationPhase.PREPARING, ShareLocationPhase.FAILED, ShareLocationPhase.UNKNOWN)

    private fun nameOf(p: ShareLocationPhase) = if (p == ShareLocationPhase.NO_LOCATION) "nolocation" else p.name.lowercase()

    @Test fun everyPhaseRendersAndAlertsTakeFocus() {
        val f = fixtures.gpsPng
        val record = MediaRecord(ContentUris.parseId(f.uri), f.uri.toString(), f.name, "Pictures/ATLAS-SHARE-1123/",
            1L, System.currentTimeMillis() - 60_000L, isVideo = false)
        var phase by mutableStateOf(phases.first())
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                AtlasDarkRoute(pageColor = androidx.compose.ui.graphics.Color.Transparent) {
                    GalleryViewer(items = listOf(record), startUri = record.uri, access = ViewerAccess.LIBRARY, onBack = {})
                    ShareLocationSheetDialog(onDismiss = {}) {
                        ShareLocationSheetContent(
                            media = record, phase = phase, remove = phase != ShareLocationPhase.OFF,
                            dispatching = false,
                            shareEnabled = ShareLocationModel.action(phase) == ShareLocationAction.SHARE,
                            onToggle = {}, onCancel = {}, onShare = {}, onRetry = {},
                        )
                    }
                }
            }
        }
        for (p in phases) {
            phase = p
            val tag = "atlas-share-location-status-${p.name.lowercase()}"
            compose.waitForNode(hasTestTag(tag), 30_000L)
            val metrics = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics
            assertEquals("orientation (${metrics.widthPixels}x${metrics.heightPixels})", landscape,
                metrics.widthPixels > metrics.heightPixels)
            if (ShareLocationModel.isError(p)) {
                compose.awaitThat("the $p alert holds focus", 10_000L) {
                    compose.onAllNodes(hasTestTag(tag) and SemanticsMatcher.expectValue(SemanticsProperties.Focused, true))
                        .fetchSemanticsNodes().isNotEmpty()
                }
            }
            val badge = compose.exists(hasTestTag("atlas-share-location-badge"), useUnmergedTree = true)
            assertEquals("badge only while Remove location can't be flipped ($p)", !ShareLocationModel.toggleable(p), badge)
            assertEquals("Share only when it may dispatch ($p)",
                p != ShareLocationPhase.UNSUPPORTED && ShareLocationModel.action(p) != ShareLocationAction.RETRY,
                compose.exists(hasTestTag("atlas-share-location-share")))
            val name = "share-1123-${nameOf(p)}-$suffix"
            compose.awaitScreenStill(name)
            saveUiEvidence("$name.png") { compose.waitForNode(hasTestTag(tag), 30_000L) }
        }
    }
}
