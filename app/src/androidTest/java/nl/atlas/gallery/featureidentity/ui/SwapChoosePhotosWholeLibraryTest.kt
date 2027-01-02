package nl.atlas.gallery.featureidentity.ui

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.benchmark.BenchmarkReport
import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.onnx.SyntheticFace
import nl.atlas.gallery.featuregrid.awaitChoreographerFrames
import nl.atlas.gallery.featureidentity.engine.FaceBox
import nl.atlas.gallery.featureidentity.engine.FakeIdentityEditEngine
import nl.atlas.gallery.featureidentity.engine.FakeIdentityEngineConfig
import nl.atlas.gallery.featureidentity.engine.TargetFace
import nl.atlas.gallery.featureidentity.target.TargetFaceSelection
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.hideKeyboard
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.waitForNode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** A node of "Choose photos": the gallery under the flow has the same tags. */
private fun inChooser(what: SemanticsMatcher) = what and hasAnyAncestor(hasTestTag("swap-choose-sheet"))
private fun chooserTile(id: Long) = inChooser(hasTestTag("atlas-timeline-media-$id"))
private fun chosen(count: Int) = hasTestTag("swap-choose-count") and hasText("$count chosen", substring = true)

/**
 * #1202: three photos of one person, each older than the newest 120 photos, chosen in the real
 * MainActivity with the production host: one at the far end of the timeline, one by a word in the
 * search, one through its album. They stay chosen and in order on the way, and nothing of the
 * choice stays on disk once it is discarded. Synthetic faces only (see [ChooserFixtures]).
 */
@RunWith(AndroidJUnit4::class)
class SwapChoosePhotosWholeLibraryTest {
    private val fixtures = ChooserFixtures("whole-library", plainNewest = 20, faceNewer = 110, older = listOf(
        OlderPhoto("lantern-evening.jpg", 1_095, 3, Color.rgb(240, 160, 0)),
        OlderPhoto("p1202-boat.jpg", 1_460, 5, Color.rgb(200, 60, 160), "Pictures/ATLAS-Harbour-1202/")))
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark = false, fontScale = 1f)).around(fixtures).around(compose)

    private fun shot(name: String) {
        compose.awaitScreenStill(name)
        saveUiEvidence("swap1202-$name.png")
    }

    private fun pickFiles(): Int {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return SwapSourceFiles.root(context.cacheDir).walkTopDown().count { it.isFile && it.parentFile?.name == "pick" }
    }

    /** How many photos the page puts side by side, by its own words, and how wide the photo [id] is. */
    private fun columnsAndWidth(id: Long): Pair<String, Int> = compose.onNode(inChooser(hasTestTag("atlas-timeline-grid")))
        .fetchSemanticsNode().config[SemanticsProperties.StateDescription] to compose.onNode(chooserTile(id)).fetchSemanticsNode().size.width

    private fun choose(uri: Uri, count: Int) =
        compose.tap(chooserTile(ContentUris.parseId(uri)), timeoutMs = 30_000L) { compose.exists(chosen(count)) }

    @Test fun threeOlderPhotosByScrollSearchAndAlbum() {
        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        var source: SemanticsMatcher? = null
        compose.awaitThat("a fixture photo in the timeline", timeoutMs = 60_000L) {
            source = fixtures.newer.map { hasTestTag("atlas-timeline-media-${ContentUris.parseId(it)}") }.firstOrNull { compose.exists(it) }
            source != null
        }
        compose.tap(source!!)
        compose.waitForNode(hasTestTag("atlas-viewer-more"), 30_000L)
        compose.tap(hasTestTag("atlas-viewer-more"))
        compose.waitForNode(hasTestTag("atlas-viewer-swap-person"), 20_000L)
        compose.tap(hasTestTag("atlas-viewer-swap-person"))
        compose.waitForNode(hasTestTag("swap-choose-photos"), 60_000L)
        compose.tap(hasTestTag("swap-choose-photos"))
        val newest = ContentUris.parseId(fixtures.newer.first())
        compose.awaitThat("the newest photo on top", timeoutMs = 60_000L) { compose.exists(chooserTile(newest)) }
        assertEquals("nothing is prepared before a tap", 0, pickFiles())

        // One: at the far end of the timeline.
        compose.onNode(inChooser(hasTestTag("atlas-timeline-date-scrub")))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.awaitThat("the end of the timeline") { !compose.exists(chooserTile(newest)) }
        compose.onNode(inChooser(hasTestTag("atlas-timeline-grid")))
            .performScrollToNode(hasTestTag("atlas-timeline-media-${ContentUris.parseId(fixtures.reference)}"))
        choose(fixtures.reference, 1)
        shot("deep-scroll")
        val (columns, width) = columnsAndWidth(ContentUris.parseId(fixtures.reference))

        // Two: by a word.
        compose.tap(inChooser(hasTestTag("atlas-search-expand")))
        compose.typeText(inChooser(hasTestTag("atlas-scoped-search-field")), "lantern", KeyboardAfter.Shown)
        val lantern = chooserTile(ContentUris.parseId(fixtures.olderUris[0]))
        compose.awaitThat("only the lantern") {
            compose.exists(lantern) && !compose.exists(chooserTile(ContentUris.parseId(fixtures.reference)))
        }
        shot("search-keyboard")
        // #2722: the keyboard takes rows, never the size of a photo.
        val (columnsThen, widthThen) = columnsAndWidth(ContentUris.parseId(fixtures.olderUris[0]))
        val page = compose.onNode(inChooser(hasTestTag("swap-choose-grid"))).fetchSemanticsNode().size
        println("ATLAS_2722 keyboard shown, page $page: $columnsThen of $widthThen px; before: $columns of $width px")
        assertEquals(columns, columnsThen)
        assertEquals(width.toFloat(), widthThen.toFloat(), 1f) // What is left of the width goes to the first columns.
        compose.hideKeyboard()
        choose(fixtures.olderUris[0], 2)

        // Three: through its album.
        compose.tap(hasTestTag("swap-choose-albums-tab"))
        compose.waitForNode(inChooser(hasText("ATLAS-Swap-P1E-1298", substring = true)), 20_000L)
        shot("albums")
        compose.tap(inChooser(hasTestTag("atlas-search-expand")))
        compose.typeText(inChooser(hasTestTag("atlas-scoped-search-field")), "Harbour")
        // Not the words in the search field: the album under them.
        compose.tap(inChooser(hasText("ATLAS-Harbour-1202", substring = true)))
        compose.waitForNode(chooserTile(ContentUris.parseId(fixtures.olderUris[1])), 20_000L)
        choose(fixtures.olderUris[1], 3)
        shot("album-open")
        assertEquals("one file for each chosen photo", 3, pickFiles())

        // On with all three.
        compose.tap(hasTestTag("swap-choose-next")) { compose.exists(hasTestTag("swap-name-page")) }
        compose.hideKeyboard()
        shot("three-older-named")
        compose.tap(hasTestTag("swap-name-back")) { !compose.exists(hasTestTag("swap-name-page")) }
        assertTrue("still chosen", compose.exists(chosen(3)))

        // A photo that is no longer chosen takes its file along; the others go when the choice is discarded.
        compose.tap(chooserTile(ContentUris.parseId(fixtures.olderUris[1]))) { compose.exists(chosen(2)) }
        compose.awaitThat("the file of that photo to go") { pickFiles() == 2 }
        compose.tap(hasTestTag("swap-choose-album-back")) { !compose.exists(hasTestTag("swap-choose-album-back")) }
        // The album list still has its search open, over the page's own Back.
        compose.tap(inChooser(hasTestTag("atlas-search-close"))) { compose.exists(hasTestTag("swap-choose-close")) }
        compose.tap(hasTestTag("swap-choose-close")) { compose.exists(hasTestTag("swap-choose-discard")) }
        shot("leave")
        compose.tap(hasTestTag("swap-choose-discard")) { !compose.exists(hasTestTag("swap-choose-sheet")) }
        compose.awaitThat("every prepared file to go") { pickFiles() == 0 }
    }
}

/**
 * #1202: the chooser over 150,000 photos: how long each step takes, its frames during a throw and
 * the memory it holds. 64 drawn pictures stand behind the records. An emulator says what grows with
 * the library, not how fast a phone is: times are reported (logcat tag ATLAS_SCALE), not judged.
 */
@RunWith(AndroidJUnit4::class)
class SwapChoosePhotos150kTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(S24DisplayRule()).around(compose)

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val box = FaceBox(60, 50, 130, 145)

    private fun library(): List<MediaRecord> {
        val dir = File(context.cacheDir, "swap-1202").apply { mkdirs() }
        val files = List(DISTINCT) { i ->
            File(dir, "$i.jpg").also { file ->
                val drawn = SyntheticFace.bitmap(SyntheticFace.Spec(192, 192, .42f + i % 5 * .04f, .5f, .8f + i % 4 * .06f))
                file.outputStream().use { drawn.compress(Bitmap.CompressFormat.JPEG, 88, it) }
                drawn.recycle()
            }.let { Uri.fromFile(it).toString() to it.length() }
        }
        return List(COUNT) { i ->
            val (uri, size) = files[i % DISTINCT]
            MediaRecord(i + 1L, "$uri?n=$i", if (i == COUNT - 7) "lantern.jpg" else "IMG_$i.jpg",
                if (i % 50 == 0) "Pictures/Harbour/" else "DCIM/Camera/", size + i % 1_000,
                1_790_000_000_000L - i / 20 * 86_400_000L - i * 1_000L, isVideo = false, widthPixels = 192, heightPixels = 192)
        }
    }

    private inner class Host(val media: List<MediaRecord>) : SwapPersonHost {
        private val face = SwapFace(EditImage(Uri.parse(media[0].uri).path!!, 192, 192, ImageFormat.JPEG), box)
        private val person = SwapPersonChoice("%032x".format(1), "Noor", 200, 0, listOf(SwapLook("cur", "Current")), face)
        private val theirs = (0 until COUNT step 500).mapTo(HashSet()) { media[it].uri }
        @Volatile var prepared = 0
        override fun people() = listOf(person)
        override fun references(profileId: String, lookId: String?) = SwapReferences.TooFew(2)
        override fun findFaces(): TargetFaceSelection = TargetFaceSelection.NoFace
        override fun usableFaces() = emptyList<TargetFace>()
        override fun setupStatus() = SwapSetupStatus.Ready
        override fun download(onProgress: (Float) -> Unit) = true
        override fun photosToPick() = SwapPhotoCatalogue.of(media)
        override fun personPhotoUris(profileId: String) = theirs
        override fun preparePick(photo: SwapPickPhoto): SwapPickPhoto {
            prepared++
            return photo.copy(image = EditImage(Uri.parse(photo.media.uri).path!!, 192, 192, ImageFormat.JPEG), faces = listOf(box))
        }
        override fun matchFace(photo: SwapPickPhoto, chosen: List<Pair<SwapPickPhoto, FaceBox>>): Int? = null
        override fun createProfile(faces: List<Pair<SwapPickPhoto, FaceBox>>, name: String?) = person
        override fun addReferences(profileId: String, faces: List<Pair<SwapPickPhoto, FaceBox>>) {}
        override fun referencePhotos(profileId: String) = emptyList<SwapReferencePhoto>()
        override fun removeReference(profileId: String, referenceId: String) {}
        override fun forget(profileId: String) {}
        override fun markUsed(profileId: String) {}
    }

    /** Draw time of every frame of the window, in ms. */
    private class Frames(private val window: Window) : AutoCloseable {
        private val thread = HandlerThread("frames-1202").apply { start() }
        private val samples = Collections.synchronizedList(ArrayList<Double>())
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            samples += metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0
        }
        init { window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }
        fun stats(): JSONObject {
            awaitChoreographerFrames(12) // The last frames are reported a little later.
            window.removeOnFrameMetricsAvailableListener(listener)
            val ms = synchronized(samples) { samples.toDoubleArray() }
            return JSONObject().put("frames", ms.size)
                .put("median_ms", BenchmarkReport.round1(BenchmarkReport.percentile(ms, 50.0)))
                .put("p90_ms", BenchmarkReport.round1(BenchmarkReport.percentile(ms, 90.0)))
                .put("p99_ms", BenchmarkReport.round1(BenchmarkReport.percentile(ms, 99.0)))
                .put("max_ms", BenchmarkReport.round1(ms.maxOrNull() ?: -1.0))
        }
        override fun close() { thread.quitSafely() }
    }

    private fun heapMb(): Double {
        repeat(3) { Runtime.getRuntime().gc(); System.runFinalization() }
        return BenchmarkReport.round1(Runtime.getRuntime().run { totalMemory() - freeMemory() } / 1_048_576.0)
    }

    @Test fun browsing150kPhotos() {
        val report = JSONObject().put("unit", "1202-swap-chooser").put("schema", 1)
            .put("inputs", "$COUNT synthetic records, $DISTINCT distinct images, 1080x2340")
            .put("emulator", BenchmarkReport.isEmulator())
        val host = Host(library())
        val worker = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
        var state by mutableStateOf(SwapPersonUiState())
        val work = File(context.cacheDir, "swap-1202-work")
        val source = EditImage(Uri.parse(host.media[0].uri).path!!, 192, 192, ImageFormat.JPEG)
        val machine = SwapPersonMachine(host, FakeIdentityEditEngine(FakeIdentityEngineConfig()), source, work,
            SwapPersonSaver { _, _, _, _, _, _ -> }, FolderVersionKeeper(File(work, "kept")),
            worker = { worker.execute(it) }, main = { main.post(it) }, onState = { state = it }, sessionSeed = { 7L })
        fun timed(name: String, step: () -> Unit, reached: () -> Boolean) {
            val from = SystemClock.uptimeMillis()
            step()
            compose.awaitThat(name, timeoutMs = 60_000L, condition = reached)
            report.put("${name}_ms", SystemClock.uptimeMillis() - from)
        }
        fun tile(index: Int) = chooserTile(index + 1L)
        fun shot(name: String) { compose.awaitScreenStill(name); saveUiEvidence("swap1202-150k-$name.png") }
        try {
            compose.setContent { AtlasGalleryTheme(dark = false) { SwapPersonFlow(state, source, machine, onFinished = {}, onView = {}) } }
            compose.runOnUiThread { machine.start() }
            compose.waitForNode(hasTestTag("swap-person-tile"))
            // Too few photos of Noor: the way to "Choose photos" that puts hers first.
            compose.tap(hasTestTag("swap-person-tile")) { state.person != null && state.busy == null }
            report.put("heap_before_mb", heapMb())

            timed("open", { compose.runOnUiThread { machine.choosePhotos(state.person!!.profileId) } }) {
                compose.exists(tile(0)) && compose.exists(inChooser(hasTestTag("swap-choose-person-strip")))
            }
            report.put("heap_open_mb", heapMb())
            shot("people-first")

            // Every frame of six throws is drawn and timed.
            Frames(compose.activity.window).use { frames ->
                compose.mainClock.autoAdvance = false
                try {
                    repeat(6) {
                        compose.onNode(inChooser(hasTestTag("atlas-timeline-grid"))).performTouchInput { swipeUp(durationMillis = 120) }
                        repeat(75) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
                    }
                } finally { compose.mainClock.autoAdvance = true }
                report.put("fling", frames.stats().also { assertTrue("frames were recorded", it.getInt("frames") > 0) })
            }

            fun scrubTo(part: Float) = compose.onNode(inChooser(hasTestTag("atlas-timeline-date-scrub")))
                .performSemanticsAction(SemanticsActions.SetProgress) { it(part) }
            timed("last_photo", { scrubTo(1f) }) { compose.exists(tile(COUNT - 1)) }
            assertEquals("no faces are looked for while browsing", 0, host.prepared)
            // Not the very last one: the thumb of the date line lies over it here.
            timed("choose", { compose.tap(tile(COUNT - 3)) }) { compose.exists(chosen(1)) }

            // The line with the order left with the photos: it is there again at the top.
            timed("first_photo", { scrubTo(0f) }) { compose.exists(tile(0)) && compose.exists(inChooser(hasTestTag("atlas-photos-sort-direction"))) }
            timed("oldest_first", { compose.tap(inChooser(hasTestTag("atlas-photos-sort-direction"))) }) {
                compose.exists(tile(COUNT - 1)) && compose.exists(tile(COUNT - 2)) && !compose.exists(tile(0))
            }
            compose.tap(inChooser(hasTestTag("atlas-search-expand")))
            timed("search", { compose.typeText(inChooser(hasTestTag("atlas-scoped-search-field")), "lantern", KeyboardAfter.Shown) }) {
                compose.exists(tile(COUNT - 7)) && !compose.exists(tile(COUNT - 1))
            }
            shot("search")
            compose.hideKeyboard()
            timed("choose_found", { compose.tap(tile(COUNT - 7)) }) { compose.exists(chosen(2)) }

            timed("albums", { compose.tap(hasTestTag("swap-choose-albums-tab")) }) { compose.exists(inChooser(hasText("Harbour"))) }
            // Oldest first: the last photo of every fifty is on top.
            timed("open_album", { compose.tap(inChooser(hasText("Harbour"))) }) { compose.exists(tile(COUNT - 50)) }
            timed("choose_in_album", { compose.tap(tile(COUNT - 50)) }) { compose.exists(chosen(3)) }
            assertEquals("one face search for each tap", 3, host.prepared)
            report.put("heap_end_mb", heapMb()).put("native_heap_end_mb",
                BenchmarkReport.round1(Debug.getNativeHeapAllocatedSize() / 1_048_576.0))
            compose.runOnIdle {
                assertTrue("the gallery's own records", state.pick!!.photos.records[0] === host.media[0])
                machine.closeSheet()
            }
            compose.tap(hasTestTag("swap-choose-discard")) { !compose.exists(hasTestTag("swap-choose-sheet")) }
            report.put("heap_left_mb", heapMb())
        } finally {
            // Kept also when a later step fails.
            println("${BenchmarkReport.TAG} 1202-swap-chooser json $report")
            Log.i(BenchmarkReport.TAG, "1202-swap-chooser json $report")
            compose.runOnUiThread { machine.release() }
            worker.shutdown()
            work.deleteRecursively()
            File(context.cacheDir, "swap-1202").deleteRecursively()
        }
    }

    private companion object {
        const val COUNT = 150_000
        const val DISTINCT = 64
    }
}
