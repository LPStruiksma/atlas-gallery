package nl.atlas.gallery.featureidentity.ui

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.PicturesTestStopRule
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.clearGalleryInventoryCacheForTest
import nl.atlas.gallery.featureface.onnx.OnnxFaceDetector
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.visibilityProblem
import nl.atlas.gallery.waitForNode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/*
 * SWAP-P1E (#1298), prerequisite for #1202: a diagnostic baseline of the current "Choose photos"
 * chooser (S8), reached through the real MainActivity, viewer ⋮ > Swap person > Choose photos,
 * with the production AtlasSwapPersonHost.photosToPick() behind it. No fake host.
 *
 * Synthetic MediaStore fixtures only: SyntheticFace cartoon faces (drawn in code), plain colour
 * photos, and one much older face photo marked with a green top band (the "reference" a user
 * would look for). Two layouts separate the two limits live main has (scan the newest 120
 * stills, show at most 36 photos with a face):
 *  - display cap: 125 newer face photos, then the reference;
 *  - scan cap: 100 newest plain photos, 21 face photos (the 21st, 121st newest overall, has a
 *    magenta band), then the reference.
 *
 * The test asserts only fixture facts and that the real entry reaches the real chooser. What the
 * chooser shows is recorded (logcat tag ATLAS_SWAP_P1E, one JSON line, and screenshots), never
 * asserted, so the test stays valid when #1202 changes the chooser. Renders are declared in
 * scripts/ui-evidence.d/1298-swap-p1e-baseline.txt. Report: docs/design/swap-p1-preflight/.
 */

@RunWith(AndroidJUnit4::class)
class SwapChoosePhotosDisplayCapBaselineEvidenceTest :
    SwapChoosePhotosBaseline(scenario = "display-cap", plainNewest = 0, faceNewer = 125)

@RunWith(AndroidJUnit4::class)
class SwapChoosePhotosScanCapBaselineEvidenceTest :
    SwapChoosePhotosBaseline(scenario = "scan-cap", plainNewest = 100, faceNewer = 21)

abstract class SwapChoosePhotosBaseline(
    private val scenario: String,
    plainNewest: Int,
    faceNewer: Int
) {
    private val fixtures = ChooserFixtures(scenario, plainNewest, faceNewer)
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(PicturesTestStopRule("SMALL"))
        .around(DisplayPrefsRule(dark = false, fontScale = 1f))
        .around(fixtures)
        .around(compose)

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * Real thumbnails decode after Compose reports idle (run 46385182187 captured a blank grid),
     * so wait for drawn content first: [tiles] waits until a fully visible chooser tile has real
     * pixels, then the whole screen must hold still. An empty chooser is captured as it is.
     */
    private fun shot(name: String, tiles: Boolean = false) {
        compose.waitForIdle()
        // Only tiles already fully on screen are captured: capturing a clipped one would scroll the grid.
        if (tiles) compose.awaitThat("a chooser tile drawn with its photo before $name", timeoutMs = 30_000L) { anyTileDrawn() }
        compose.awaitScreenStill(name)
        saveUiEvidence("p1e-$scenario-$name.png")
    }

    /**
     * Records whether [action] succeeded as `<key>Ok`, and on failure its full stack trace as
     * `<key>Error`, so an expected out-of-range refusal is told apart from a broken probe.
     */
    private fun probe(into: JSONObject, key: String, action: () -> Unit) {
        val result = runCatching(action)
        into.put("${key}Ok", result.isSuccess)
        result.exceptionOrNull()?.let { into.put("${key}Error", android.util.Log.getStackTraceString(it)) }
    }

    private fun anyTileDrawn(): Boolean {
        val tiles = compose.onAllNodes(hasTestTag("swap-choose-photo"))
        return tiles.fetchSemanticsNodes().withIndex().filter { it.value.visibilityProblem() == null }.any { (i, _) ->
            runCatching { drawn(tiles[i].captureWhole().asAndroidBitmap()) }.getOrDefault(false)
        }
    }

    /**
     * More than a flat fill in the tile's centre (away from the corner selection circle): a drawn
     * synthetic face has background, skin, hair and eye colours there; an undrawn tile has one.
     */
    private fun drawn(bitmap: android.graphics.Bitmap): Boolean {
        val colours = HashSet<Int>()
        val w = bitmap.width
        val h = bitmap.height
        for (y in h / 4 until h * 3 / 4 step maxOf(1, h / 24))
            for (x in w / 4 until w * 3 / 4 step maxOf(1, w / 24)) colours += bitmap.getPixel(x, y) and 0xE0E0E0
        return colours.size >= 3
    }

    private fun tile(uri: Uri) = hasTestTag("atlas-timeline-media-${ContentUris.parseId(uri)}")

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** The JPEGs photosToPick() wrote for this session (it clears the folder on every call). */
    private fun pickFiles(): List<File> =
        File(context.cacheDir, "atlas-identity-entry").listFiles().orEmpty()
            .mapNotNull { File(it, "pick").takeIf(File::isDirectory) }
            .flatMap { it.listFiles().orEmpty().filter { f -> f.name.endsWith(".jpg") } }
            .sortedBy { it.name.substringBefore('.').toIntOrNull() ?: Int.MAX_VALUE }

    private fun collect(node: SemanticsNode, out: JSONArray) {
        val c = node.config
        val parts = listOfNotNull(
            c.getOrNull(SemanticsProperties.TestTag)?.let { "tag=$it" },
            c.getOrNull(SemanticsProperties.Text)?.joinToString()?.let { "text=$it" },
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()?.let { "desc=$it" },
            c.getOrNull(SemanticsProperties.EditableText)?.let { "editable=$it" }
        )
        // The 36 photo tiles carry only their tag; keep one line per distinct entry.
        if (parts.isNotEmpty()) {
            val line = parts.joinToString(" ")
            if ((0 until out.length()).none { out.getString(it) == line }) out.put(line)
        }
        node.children.forEach { collect(it, out) }
    }

    @Test fun chooserBaseline() {
        val report = fixtures.report
        compose.waitForNode(hasTestTag("atlas-nav-photos"))

        // Real entry: viewer ⋮ > Swap person (IDS-11), on whichever fixture photo the timeline
        // shows first (its order depends on the Pictures sort, which this probe does not change).
        val rows = fixtures.newer + fixtures.reference
        var shown: Uri? = null
        compose.awaitThat("a fixture photo in the timeline", timeoutMs = 60_000L) {
            shown = rows.firstOrNull { compose.exists(tile(it)) }
            shown != null
        }
        report.put("viewerSource", if (shown == fixtures.reference) "reference" else "newer#${fixtures.newer.indexOf(shown!!)}")
        compose.tap(tile(shown!!))
        compose.waitForNode(hasTestTag("atlas-viewer-more"), 30_000L)
        compose.tap(hasTestTag("atlas-viewer-more"))
        compose.waitForNode(hasTestTag("atlas-viewer-swap-person"), 20_000L)
        compose.tap(hasTestTag("atlas-viewer-swap-person"))
        compose.waitForNode(hasTestTag("swap-person-flow"), 30_000L)
        compose.waitForNode(hasTestTag("swap-choose-photos"), 60_000L)
        shot("person-sheet")

        // S8 "Choose photos" from the person sheet.
        val opened = SystemClock.uptimeMillis()
        compose.tap(hasTestTag("swap-choose-photos"))
        compose.waitForNode(hasTestTag("swap-choose-sheet"), 30_000L)
        val chooser = JSONObject()
        var loaded = true
        try {
            compose.awaitThat("chooser photos to appear", timeoutMs = 240_000L) {
                compose.exists(hasTestTag("swap-choose-photo"))
            }
        } catch (e: AssertionError) {
            // A contradiction to the expected cap is recorded, not forced: an empty chooser is a result.
            loaded = false
            chooser.put("loadError", e.message)
        }
        chooser.put("photosAppeared", loaded)
        chooser.put("loadMillis", SystemClock.uptimeMillis() - opened)
        assertTrue("the real chooser sheet is open", compose.exists(hasTestTag("swap-choose-sheet")))
        shot("chooser-top", tiles = loaded)

        val files = pickFiles()
        chooser.put("pickFiles", files.size)
        val markers = files.map { fixtureMarker(it) }
        chooser.put("referenceShown", markers.any { it == "green" })
        chooser.put("photo121Shown", markers.any { it == "magenta" })
        chooser.put("markerPositions", JSONArray(markers.mapIndexedNotNull { i, m -> m?.let { "$i:$it" } }))

        val texts = JSONArray()
        collect(compose.onNodeWithTag("swap-choose-sheet", useUnmergedTree = true).fetchSemanticsNode(), texts)
        chooser.put("sheetEntries", texts)
        val all = (0 until texts.length()).joinToString("\n") { texts.getString(it) }.lowercase()
        chooser.put("hasSearch", "search" in all)
        chooser.put("hasSort", "sort" in all)
        chooser.put("hasAlbums", "album" in all)
        chooser.put("hasDateOrYear", Regex("\\b(19|20)\\d\\d\\b|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec").containsMatchIn(all))

        // Grid size, read from the grid itself: the last index scrolls, one past it does not.
        val grid = compose.onNodeWithTag("swap-choose-grid")
        if (files.isNotEmpty()) {
            probe(chooser, "scrollToLast") { grid.performScrollToIndex(files.size - 1) }
        }
        shot("chooser-end", tiles = loaded && files.isNotEmpty())
        probe(chooser, "scrollPastLast") { grid.performScrollToIndex(files.size) }
        report.put("chooser", chooser)
        // The date order the host sorted by, read again now (a media rescan could change it).
        report.put("fixtureOrderAtChooser", fixtures.orderStillHolds(context))
        // Logcat cuts each entry at about 4 KB, which cut the scroll stack traces in run 47060144264,
        // so the record goes out in numbered parts that join back into the whole JSON line.
        val parts = report.toString().chunked(LOG_PART_CHARS)
        parts.forEachIndexed { i, part -> Log.i(TAG, "part ${i + 1}/${parts.size} $part") }

        // Close: the app removes its own session folder; the fixture rule removes the rows.
        back()
        back()
    }

    /** Which band colour, if any, the photo carries in its top rows (JPEG-tolerant). */
    private fun fixtureMarker(file: File): String? {
        val b = BitmapFactory.decodeFile(file.path) ?: return null
        try {
            var r = 0; var g = 0; var bl = 0; var n = 0
            val y = (b.height * 0.02f).toInt().coerceIn(0, b.height - 1)
            for (x in b.width / 4 until b.width * 3 / 4 step 8) {
                val p = b.getPixel(x, y); r += Color.red(p); g += Color.green(p); bl += Color.blue(p); n++
            }
            if (n == 0) return null
            r /= n; g /= n; bl /= n
            return when {
                g > 140 && r < 90 && bl < 90 -> "green"
                r > 150 && bl > 150 && g < 90 -> "magenta"
                else -> null
            }
        } finally { b.recycle() }
    }

    companion object {
        const val TAG = "ATLAS_SWAP_P1E"
        const val LOG_PART_CHARS = 3_000
    }
}

/**
 * Synthetic MediaStore rows, newest first: [plainNewest] plain photos, [faceNewer] face photos,
 * then one face photo two years older (green band). The 121st newest row, if it is a face, has a
 * magenta band. Only these rows are removed afterwards; the shared media grants stay as they were.
 */
private class ChooserFixtures(
    private val scenario: String,
    private val plainNewest: Int,
    private val faceNewer: Int
) : TestRule {
    lateinit var newer: List<Uri>
    lateinit var reference: Uri
    val report = JSONObject()
    private val created = mutableListOf<Uri>()

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
            clearGalleryInventoryCacheForTest(context)
            val detector = OnnxFaceDetector.fromAssets(context.assets)
            try {
                val now = System.currentTimeMillis()
                val faces = JSONArray()
                newer = List(plainNewest + faceNewer) { i ->
                    val taken = now - (i + 1) * 60_000L
                    if (i < plainNewest) plain(context, i, taken)
                    else face(context, "p1e-face-$i.jpg", i, taken, if (i == WINDOW) MAGENTA else null) { bitmap ->
                        faces.put(detector.detectFaces(bitmap).count { it.width >= 12f && it.height >= 12f })
                    }
                }
                val refTaken = now - REFERENCE_AGE_MS
                var referenceFaces = 0
                reference = face(context, "p1e-reference.jpg", 7, refTaken, GREEN) { bitmap ->
                    referenceFaces = detector.detectFaces(bitmap).count { it.width >= 12f && it.height >= 12f }
                }
                record(context, faces, referenceFaces, refTaken)
                base.evaluate()
            } finally {
                runCatching { detector.close() }
                created.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
            }
        }
    }

    fun orderStillHolds(context: Context): Boolean = idsNewestFirst(context) == (newer + reference).map(ContentUris::parseId)

    private fun idsNewestFirst(context: Context): List<Long> {
        val ordered = ArrayList<Long>()
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(PATH),
            "${MediaStore.MediaColumns.DATE_TAKEN} DESC")?.use { c -> while (c.moveToNext()) ordered += c.getLong(0) }
        return ordered
    }

    /** Fixture provenance, asserted: count, date order, and an eligible reference with one face. */
    private fun record(context: Context, faces: JSONArray, referenceFaces: Int, refTaken: Long) {
        val resolver = context.contentResolver
        val ordered = idsNewestFirst(context)
        val expected = (newer + reference).map(ContentUris::parseId)
        assertEquals("fixture rows, newest first by date taken", expected, ordered)

        val header = resolver.openInputStream(reference)!!.use {
            SwapPersonMediaCheck.readUpTo(it, SwapPersonEligibility.HEADER_BYTES)
        }
        val eligible = SwapPersonEligibility.eligible(false, reference.scheme, reference.authority,
            resolver.getType(reference), header)
        assertTrue("the older reference passes the Swap person still-photo guard", eligible)
        assertEquals("the older reference has one detectable face", 1, referenceFaces)

        var gallery = 0
        var newerThanReference = 0
        resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns.DATE_TAKEN),
            null, null, null)?.use { c ->
            while (c.moveToNext()) {
                gallery++
                if (!c.isNull(0) && c.getLong(0) > refTaken) newerThanReference++
            }
        }
        report.put("scenario", scenario)
        report.put("fixture", JSONObject().apply {
            put("path", PATH)
            put("plainNewest", plainNewest)
            put("faceNewer", faceNewer)
            put("faceDetectionsPerNewerFacePhoto", faces)
            put("referenceAgeDays", REFERENCE_AGE_MS / 86_400_000L)
            put("referenceFaces", referenceFaces)
            put("referenceEligible", eligible)
            put("rowsNewestFirstVerified", ordered.size)
            put("galleryImagesTotal", gallery)
            put("galleryImagesNewerThanReference", newerThanReference)
            put("magentaAtNewestRank", if (WINDOW >= plainNewest && WINDOW < plainNewest + faceNewer) WINDOW + 1 else null)
        })
    }

    private fun plain(context: Context, i: Int, taken: Long): Uri {
        val bitmap = Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.HSVToColor(floatArrayOf(190f + (i % 6) * 12f, .35f, .55f + (i % 4) * .08f)))
        return try { insertJpeg(context, "p1e-plain-$i.jpg", taken, bitmap) } finally { bitmap.recycle() }
    }

    private fun face(context: Context, name: String, i: Int, taken: Long, band: Int?, inspect: (Bitmap) -> Unit): Uri {
        val spec = SyntheticFace.Spec(480, 480, 0.44f + (i % 7) * 0.02f, 0.5f, 0.82f + (i % 5) * 0.04f)
        val bitmap = SyntheticFace.bitmap(spec)
        return try {
            if (band != null) Canvas(bitmap).drawRect(0f, 0f, 480f, 24f, Paint().apply { color = band })
            inspect(bitmap)
            insertJpeg(context, name, taken, bitmap)
        } finally { bitmap.recycle() }
    }

    /**
     * A JPEG with EXIF DateTimeOriginal (UTC, with its offset) equal to [taken], like a camera
     * photo, so a later media rescan derives the same date taken instead of clearing it.
     */
    private fun insertJpeg(context: Context, name: String, taken: Long, bitmap: Bitmap): Uri {
        val temp = File(context.cacheDir, "p1e-" + UUID.randomUUID() + ".jpg")
        try {
            temp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            ExifInterface(temp.path).apply {
                val stamp = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(taken))
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, stamp)
                setAttribute(ExifInterface.TAG_DATETIME, stamp)
                setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+00:00")
                setAttribute(ExifInterface.TAG_OFFSET_TIME, "+00:00")
                saveAttributes()
            }
            return insert(context, name, taken) { out -> temp.inputStream().use { it.copyTo(out) } }
        } finally { temp.delete() }
    }

    private fun insert(context: Context, name: String, taken: Long, write: (java.io.OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, PATH)
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        })) { "Could not create synthetic fixture" }
        created += uri
        requireNotNull(resolver.openOutputStream(uri)).use(write)
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
            put(MediaStore.MediaColumns.DATE_TAKEN, taken)
        }, null, null)
        return uri
    }

    companion object {
        const val PATH = "Pictures/ATLAS-Swap-P1E-1298/"
        /** Zero-based newest rank 120 = the 121st newest still; live main scans 120 (MAX_PICK_SCAN). */
        const val WINDOW = 120
        const val REFERENCE_AGE_MS = 730L * 86_400_000L
        val GREEN = Color.rgb(0, 200, 0)
        val MAGENTA = Color.rgb(220, 0, 220)
    }
}
