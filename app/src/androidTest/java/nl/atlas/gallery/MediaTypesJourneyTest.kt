package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import nl.atlas.gallery.testkit.BackStop
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.backChain
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.recreateMidTask
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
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
 * COLLECT-1 (#576) in the real MainActivity over files that Android itself scanned: a selfie, a
 * panorama, a screenshot, a photo of 100 MB and a video say what they are inside the file; three
 * more only look like it by their name. Each has its row "By type" and its page; Recently added has
 * all of them, survives a rotation and searches; Back walks home. A screenshot deleted outside the
 * app takes its row with it.
 */
@RunWith(AndroidJUnit4::class)
class MediaTypesLightJourneyTest : MediaTypesJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class MediaTypesDarkLargeFontJourneyTest : MediaTypesJourney(dark = true, fontScale = 2f)

abstract class MediaTypesJourney(dark: Boolean, fontScale: Float) {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.None))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark, fontScale))
        .around(Fixtures()).around(compose)

    private val mode = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"
    private val resolver get() = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver

    @Test fun eachTypeHasItsRowAndItsPage() {
        compose.awaitThat("the synthetic media", WAIT_MS) { media().size == NAMES.size }
        openCollections()
        show("selfie")
        evidence("rows")
        for ((type, title, expected) in listOf(
            Triple("video", "Videos", setOf(CLIP)), Triple("screenshot", "Screenshots", setOf(SHOT)),
            Triple("selfie", "Selfies", setOf(SELFIE)), Triple("panorama", "Panoramas", setOf(PANORAMA)),
            Triple("large_file", "Large files", setOf(LARGE)))) {
            open(type, title)
            compose.awaitThat("only what is one of the $title", WAIT_MS) { shown() == expected }
            if (type == "selfie" || type == "large_file") evidence(type)
            compose.backChain(BackStop("Collections at its row", LANDING, row(type)))
        }
        slowMotion()

        open("recently_added", "Recently added")
        compose.awaitThat("the order it opens in") {
            compose.exists(hasTestTag("atlas-photos-sort") and hasContentDescription("Sort: Date added"))
        }
        compose.awaitThat("photos that just came", WAIT_MS) { shown().isNotEmpty() }
        evidence("recent")
        compose.recreateMidTask()
        compose.waitForNode(TITLE and hasText("Recently added"), WAIT_MS)
        compose.awaitThat("the page after a rotation", WAIT_MS) { shown().isNotEmpty() }
        compose.tap(hasTestTag("atlas-search-expand")) { compose.exists(FIELD) }
        compose.typeText(FIELD, "beach576")
        compose.awaitThat("the two photos of a beach", WAIT_MS) { shown() == setOf(NO_PANORAMA, NO_SELFIE) }
        val tile = hasTestTag("atlas-timeline-media-${idOf(NO_SELFIE)}")
        compose.awaitScreenStill("opening a found photo")
        compose.tap(tile, timeoutMs = WAIT_MS) { compose.exists(VIEWER) }
        // While you search, the field stands where the title was.
        compose.backChain(BackStop("the search with its words", FIELD and hasText("beach576"), tile), timeoutMs = WAIT_MS)
        compose.tap(hasTestTag("atlas-search-close")) { !compose.exists(FIELD) }
        compose.backChain(BackStop("Collections at its row", LANDING, row("recently_added")), timeoutMs = WAIT_MS)

        // The only screenshot goes while its page is open: the page stays and says so, the row goes.
        open("screenshot", "Screenshots")
        compose.awaitThat("the screenshot", WAIT_MS) { shown() == setOf(SHOT) }
        assertEquals(1, resolver.delete(uriOf(SHOT), null, null))
        compose.waitForNode(hasTestTag("atlas-type-empty") and hasText("No screenshots"), WAIT_MS)
        assertTrue("still the page", compose.exists(TITLE and hasText("Screenshots")))
        evidence("empty")
        compose.backChain(BackStop("Collections", LANDING))
        compose.awaitThat("no row without a screenshot", WAIT_MS) { runCatching { scrollTo("screenshot") }.isFailure }
        show("video")
    }

    /**
     * Android reads the camera's frame rate out of the file. Its own answer decides what is right
     * here, and the log has it (tag ATLAS_576): 240 is what [captureRate] wrote.
     */
    private fun slowMotion() {
        val fps = resolver.query(uriOf(CLIP), arrayOf(MediaStore.MediaColumns.CAPTURE_FRAMERATE), null, null, null)!!
            .use { it.moveToFirst(); if (it.isNull(0)) null else it.getDouble(0) }
        Log.i("ATLAS_576", "MediaStore capture_framerate of $CLIP: $fps")
        if (fps == null || fps < 120.0) {
            assertTrue("Android says $fps frames per second: no row", runCatching { scrollTo("slow_motion") }.isFailure)
            return
        }
        open("slow_motion", "Slow motion")
        compose.awaitThat("the slow motion video", WAIT_MS) { shown() == setOf(CLIP) }
        compose.backChain(BackStop("Collections at its row", LANDING, row("slow_motion")))
    }

    private fun openCollections() {
        compose.tap(hasTestTag("atlas-nav-albums")) { compose.exists(LANDING) }
        // The files are read in the background; the last thing they give is the panorama.
        compose.awaitThat("the types that need the files", WAIT_MS) {
            runCatching { scrollTo("panorama"); scrollTo("selfie") }.isSuccess &&
                !compose.exists(hasTestTag("atlas-collections-types-reading"))
        }
    }

    private fun scrollTo(type: String) = compose.onNodeWithTag(LIST).performScrollToNode(row(type))

    private fun show(type: String) {
        compose.awaitThat("the row $type", WAIT_MS) { runCatching { scrollTo(type) }.isSuccess }
        compose.liftAboveNavPill(row(type), LIST)
    }

    private fun open(type: String, title: String) {
        show(type)
        compose.tap(row(type), timeoutMs = WAIT_MS) { compose.exists(TITLE and hasText(title)) }
    }

    private fun media(): List<MediaRecord> =
        ViewModelProvider(compose.activity)[GalleryViewModel::class.java].publishedInventory.value.items
            .filter { it.name in NAMES }

    private fun idOf(name: String) = media().single { it.name == name }.id

    private fun uriOf(name: String): Uri = ContentUris.withAppendedId(
        if (name == CLIP) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        idOf(name))

    /** The names of this test's tiles on screen; the emulator can have media of its own. */
    private fun shown(): Set<String> {
        val byId = media().associate { it.id to it.name }
        return compose.onAllNodes(SemanticsMatcher("photo tile") { tileId(it.config.getOrNull(SemanticsProperties.TestTag)) != null },
            useUnmergedTree = true).fetchSemanticsNodes()
            .mapNotNullTo(HashSet()) { byId[tileId(it.config.getOrNull(SemanticsProperties.TestTag))] }
    }

    private fun tileId(tag: String?): Long? =
        tag?.let { Regex("atlas-timeline-media-(\\d+)").matchEntire(it) }?.groupValues?.get(1)?.toLong()

    private fun evidence(state: String) {
        compose.awaitScreenStill("types-576-$state-$mode")
        saveUiEvidence("types-576-$state-$mode.png")
    }

    /** Written before the app starts and deleted afterwards. */
    private class Fixtures : TestRule {
        private val inserted = ArrayList<Uri>()

        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                val instrumentation = InstrumentationRegistry.getInstrumentation()
                val context = instrumentation.targetContext
                listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                    instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
                }
                clearGalleryInventoryCacheForTest(context)
                try {
                    insertAll(context)
                    base.evaluate()
                } finally {
                    inserted.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
                }
            }
        }

        private fun insertAll(context: Context) {
            val now = System.currentTimeMillis()
            NAMES.forEachIndexed { index, name ->
                val hue = index * 47f % 360f
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE,
                        if (name == CLIP) "video/mp4" else if (name == SHOT) "image/png" else "image/jpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, when (name) {
                        CLIP -> "Movies/$FOLDER/"
                        SHOT -> "Pictures/$FOLDER/Screenshots/"
                        else -> "Pictures/$FOLDER/"
                    })
                    put(MediaStore.MediaColumns.DATE_TAKEN, now - (index + 1) * 3_600_000L)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = requireNotNull(context.contentResolver.insert(if (name == CLIP) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "could not add $name" }
                inserted += uri
                val bytes = when (name) {
                    SELFIE -> jpeg(hue, exif("Pixel 7 front camera 2.74mm f/2.2"))
                    NO_SELFIE -> jpeg(hue, exif("Pixel 7 back camera 6.81mm f/1.85"))
                    PANORAMA -> jpeg(hue, photoSphere())
                    CLIP -> clip(context)
                    SHOT -> picture(hue, Bitmap.CompressFormat.PNG)
                    else -> jpeg(hue, null)
                }
                requireNotNull(context.contentResolver.openFileDescriptor(uri, "rw")).use { file ->
                    java.io.FileOutputStream(file.fileDescriptor).use { out ->
                        out.write(bytes)
                        // 100 MB without writing them: the picture stands at the start.
                        if (name == LARGE) android.system.Os.ftruncate(file.fileDescriptor, 100_000_000L)
                    }
                }
                check(context.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    put(MediaStore.MediaColumns.DATE_TAKEN, now - (index + 1) * 3_600_000L)
                }, null, null) == 1) { "could not publish $name" }
            }
        }

        private fun picture(hue: Float, format: Bitmap.CompressFormat): ByteArray = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).run {
                eraseColor(Color.HSVToColor(floatArrayOf(hue, .5f, .8f)))
                compress(format, 90, out)
                recycle()
            }
        }.toByteArray()

        /** A drawing with [segment] where a camera writes it: straight after the start of the file. */
        private fun jpeg(hue: Float, segment: ByteArray?): ByteArray {
            val picture = picture(hue, Bitmap.CompressFormat.JPEG)
            if (segment == null) return picture
            val size = segment.size + 2
            return picture.copyOf(2) + byteArrayOf(0xff.toByte(), 0xe1.toByte(), (size shr 8).toByte(), size.toByte()) +
                segment + picture.copyOfRange(2, picture.size)
        }

        /** EXIF with nothing but the name of the lens. */
        private fun exif(lens: String): ByteArray {
            val name = lens.toByteArray() + 0
            return "Exif\u0000\u0000".toByteArray() + ByteBuffer.allocate(44 + name.size).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("II".toByteArray()).putShort(42).putInt(8)
                putShort(1).putShort(0x8769.toShort()).putShort(4).putInt(1).putInt(26).putInt(0)
                putShort(1).putShort(0xa434.toShort()).putShort(2).putInt(name.size).putInt(44).putInt(0)
                put(name)
            }.array()
        }

        private fun photoSphere() = ("http://ns.adobe.com/xap/1.0/\u0000" +
            "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" +
            "<rdf:Description xmlns:GPano=\"http://ns.google.com/photos/1.0/panorama/\" " +
            "GPano:ProjectionType=\"equirectangular\"/></rdf:RDF></x:xmpmeta>").toByteArray()

        private fun clip(context: Context): ByteArray {
            val file = File.createTempFile("types-576-", ".mp4", context.cacheDir)
            try {
                ViewerVideoChromeJourneyTest().encodeSolidColourVideo(file)
                return captureRate(file.readBytes(), 240f)
            } finally {
                file.delete()
            }
        }

        /**
         * [mp4] with "com.android.capture.fps", as a camera app writes it for slow motion: a copy of the
         * index (moov) with the extra box goes at the end, and the old one becomes free space, so
         * nothing the index points at moves.
         */
        private fun captureRate(mp4: ByteArray, fps: Float): ByteArray {
            var at = 0
            while (String(mp4, at + 4, 4, Charsets.ISO_8859_1) != "moov") {
                val size = ByteBuffer.wrap(mp4).getInt(at)
                check(size >= 8 && at + size < mp4.size) { "box of $size bytes at $at of ${mp4.size}" }
                at += size
            }
            val moov = mp4.copyOfRange(at + 8, at + ByteBuffer.wrap(mp4).getInt(at))
            fun box(type: String, vararg content: ByteArray): ByteArray {
                val all = content.fold(ByteArray(0), ByteArray::plus)
                return ByteBuffer.allocate(8 + all.size).putInt(8 + all.size).put(type.toByteArray()).put(all).array()
            }
            fun ints(vararg values: Int) = ByteBuffer.allocate(4 * values.size).apply { values.forEach(::putInt) }.array()
            val key = "com.android.capture.fps".toByteArray()
            val meta = box("meta",
                box("hdlr", ints(0, 0), "mdta".toByteArray(), ints(0, 0, 0), ByteArray(1)),
                box("keys", ints(0, 1, key.size + 8), "mdta".toByteArray(), key),
                box("ilst", ints(24 + 4, 1), box("data", ints(23, 0, fps.toRawBits()))))
            val old = mp4.copyOf()
            "free".toByteArray().copyInto(old, at + 4)
            return old + box("moov", moov, meta)
        }
    }

    private companion object {
        const val FOLDER = "ATLAS-Types-576"
        const val WAIT_MS = 60_000L
        const val LIST = "atlas-collections-list"
        val LANDING = hasTestTag("atlas-collections-landing")
        val TITLE = hasTestTag("atlas-header-title")
        val FIELD = hasTestTag("atlas-scoped-search-field")
        val VIEWER = hasTestTag("atlas-viewer")
        fun row(type: String) = hasTestTag("atlas-collections-type-$type")

        const val SELFIE = "IMG_types576_1.jpg"
        const val PANORAMA = "IMG_types576_2.jpg"
        const val LARGE = "IMG_types576_3.jpg"
        const val CLIP = "VID_types576_4.mp4"
        const val SHOT = "Screenshot_types576_5.png"
        /** These say something with their name only. */
        const val NO_SELFIE = "selfie_beach576.jpg"
        const val NO_PANORAMA = "PANO_beach576.jpg"
        const val NO_SCREENSHOT = "Screenshot_types576_8.jpg"
        val NAMES = listOf(SELFIE, PANORAMA, LARGE, CLIP, SHOT, NO_SELFIE, NO_PANORAMA, NO_SCREENSHOT)
    }
}
