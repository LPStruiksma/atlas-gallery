package nl.atlas.gallery

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Random
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurealbums.HiddenMediaScreen
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.UnknownFaceBox
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.search.FaceSearchCorpus
import nl.atlas.gallery.featurepeople.cluster.ClusterReviewFacts
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.featurepersistence.IndexedMedia
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.face.FaceSearchRoute
import nl.atlas.gallery.featuresearch.face.FaceSearchSession
import nl.atlas.gallery.featuresearch.face.FaceSearchStep
import nl.atlas.gallery.featuresearch.face.QueryFace
import nl.atlas.gallery.featuresearch.face.QueryFaceCapture
import nl.atlas.gallery.featuresearch.face.QueryFaceSource
import nl.atlas.gallery.featuresearch.visual.FindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarRoute
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.featuresearch.visual.FindSimilarStep
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.StoryPlaybackState
import nl.atlas.gallery.featurevisual.search.VisualVectorSource
import nl.atlas.gallery.featurevisual.store.VisualIndexedVector
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.featurevisual.store.VisualVectorCursor
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.visibilityProblem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * SORT-1R (#177): face results, Find similar, Stories and Hidden on the shared order line, with
 * real MediaStore photos that this test makes and removes. Each screen opens in its own order,
 * takes another one, hands the viewer the list as the grid shows it, keeps the choice after
 * leaving, and a new search is back on Relevance. The vectors and stories are invented.
 * Evidence: ui-evidence/sort-177-*.png, here in light and below in dark at 200% font.
 */
@RunWith(AndroidJUnit4::class)
class ResultsSortJourneyTest : ResultsSortLooks(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class ResultsSortDarkFont200JourneyTest : ResultsSortLooks(dark = true, fontScale = 2f)

abstract class ResultsSortLooks(private val dark: Boolean, fontScale: Float) {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(DisplayPrefsRule(dark, fontScale)).around(compose)

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val look = (if (dark) "dark" else "light") + if (fontScale == 2f) "-font200" else ""
    private val nonce = UUID.randomUUID().toString().take(8)
    private val created = mutableListOf<Uri>()
    private lateinit var photos: List<MediaRecord>

    /** Which screen is up; "" stands for the viewer, or for having left. */
    private var page by mutableStateOf("")
    private val opened = ArrayList<Pair<List<MediaRecord>, MediaRecord>>()

    /** All tests of a shard share the app's files: start and leave every screen on its default. */
    @Before @After fun forgetOrders() {
        val prefs = context.applicationContext.getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)
        val own = prefs.all.keys.filter { key -> SCREENS.any { key.startsWith("$it.") } }
        assertTrue("$own cleared", prefs.edit().apply { own.forEach(::remove) }.commit())
    }

    @Before fun insertPhotos() {
        // Photo n is the nth newest; relevance is 1..6, so no other key gives the same order.
        val widths = listOf(120, 300, 60, 240, 180, 270)
        val days = listOf(4, 2, 6, 1, 5, 3)
        photos = widths.mapIndexed { i, width -> insertPhoto(i + 1, width, System.currentTimeMillis() - days[i] * DAY) }
    }

    @After fun removeOwnRows() {
        created.forEach { uri ->
            runCatching { resolver.delete(uri, null, null) }
                .onFailure { android.util.Log.w("AtlasSort", "cleanup $uri", it) }
        }
    }

    private fun hue(n: Int) = n * 55f % 360f

    /** The flat colour of the top of photo [n]; no other photo has it. */
    private fun sky(n: Int) = Color.HSVToColor(floatArrayOf(hue(n), 0.25f, 0.95f))

    /** A soft landscape in the photo's own colour, with noise so that a wider photo is a larger file. */
    private fun insertPhoto(n: Int, width: Int, taken: Long): MediaRecord {
        val name = "SORT177-$nonce-${NAMES[n - 1]}.png"
        val uri = requireNotNull(resolver.insert(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-Sort177/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        created += uri
        val height = width * 3 / 4
        val hue = hue(n)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).apply {
                drawColor(sky(n))
                drawCircle(width * 0.7f, height * 0.3f, height * 0.14f,
                    Paint().apply { color = Color.HSVToColor(floatArrayOf(hue + 30f, 0.1f, 1f)) })
                drawRect(0f, height * 0.6f, width.toFloat(), height.toFloat(),
                    Paint().apply { color = Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.55f)) })
            }
            val random = Random(width.toLong())
            for (y in height * 6 / 10 until height) for (x in 0 until width) {
                val shade = random.nextInt(24)
                val c = bitmap.getPixel(x, y)
                bitmap.setPixel(x, y, Color.rgb(Color.red(c) + shade, Color.green(c) + shade, Color.blue(c) + shade))
            }
            requireNotNull(resolver.openOutputStream(uri)).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "PNG of $name was not written" }
            }
        } finally {
            bitmap.recycle()
        }
        assertEquals(1, resolver.update(uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null))
        val bytes = requireNotNull(resolver.openFileDescriptor(uri, "r")).use { it.statSize }
        return MediaRecord(id = requireNotNull(uri.lastPathSegment).toLong(), uri = uri.toString(), name = name,
            relativePath = "Pictures/ATLAS-Sort177/", sizeBytes = bytes, takenAtMillis = taken, isVideo = false,
            modifiedAtSeconds = taken / 1_000L, volumeName = "external_primary", widthPixels = width,
            heightPixels = height)
    }

    // ------------------------------------------------------------ the sessions, on invented vectors

    /** Photo 1 matches best, photo 6 least; all are clear matches. */
    private fun likeness(n: Int, size: Int) = FloatArray(size).also {
        val c = 0.96f - n * 0.03f
        it[0] = c
        it[n] = sqrt(1f - c * c)
    }

    private val library get() = photos.associateBy { it.uri }

    private val facePort = object : FaceSearchPort {
        override fun liveEpoch() = "epoch-1"
        override fun scopeCurrent(epoch: String) = epoch == "epoch-1"
        override fun corpus(epoch: String) = FaceSearchCorpus.Builder(SFaceModel.EMBEDDER_VERSION).apply {
            for (n in 1..photos.size) add(NativeFaceObservationId("%032x".format(n)),
                IndexedMedia("atlas-face-media-v1:%064x".format(n), "rev$n"), IndexedFaceBox(0.1f, 0.1f, 0.3f, 0.4f),
                null, likeness(n, SFaceModel.DIMENSION))
        }.build(ClusterReviewFacts.NONE, clustersPublished = true)
        override fun authorizedUri(epoch: String, media: IndexedMedia) =
            photos[media.revision.removePrefix("rev").toInt() - 1].uri
        override fun personName(epoch: String, person: PersonKey): String? = null
        override fun queryCapture(epoch: String): QueryFaceCapture? = null
        override fun querySource(epoch: String, photo: MediaRecord): QueryFaceSource? = null
        override fun indexedFaceCount(epoch: String, photo: MediaRecord) = 1
    }
    private val faces = FaceSearchSession(facePort, records = { uris -> library.filterKeys { it in uris } })

    private fun findFace() = runBlocking {
        faces.search(QueryFace(FloatArray(SFaceModel.DIMENSION).also { it[0] = 1f },
            SFaceModel.EMBEDDER_VERSION, UnknownFaceBox(0.2f, 0.2f, 0.4f, 0.5f)))
    }

    private val similarPort = object : FindSimilarPort {
        override val modelVersion = "siglip-test:1"
        private fun media(n: Int) = VisualMedia("atlas-face-media-v1:%064x".format(n), "rev$n", null)
        override fun liveScope() = "scope-1"
        override fun scopeCurrent(scope: String) = scope == "scope-1"
        override fun source(scope: String) = object : VisualVectorSource {
            override val modelVersion = "siglip-test:1"
            override fun page(after: VisualVectorCursor?, limit: Int) = (1..photos.size).map(::media)
                .filter { after == null || it.key > after.mediaKey }.take(limit).map { m ->
                    VisualIndexedVector(m, modelVersion, likeness(m.revision.removePrefix("rev").toInt(), 64),
                        VisualVectorCursor("e1", modelVersion, m.key, m.frameMs))
                }
            override fun lookup(media: VisualMedia): FloatArray? = null
        }
        override fun media(scope: String, record: MediaRecord): VisualMedia? = null
        override fun authorizedUri(scope: String, media: VisualMedia) =
            photos[media.revision.removePrefix("rev").toInt() - 1].uri
        override fun embed(reference: FindSimilarReference) = FloatArray(64).also { it[0] = 1f }
        override fun referencePose(reference: FindSimilarReference): FloatArray? = null
        override fun candidatePose(media: VisualMedia, uri: String): FloatArray? = null
    }
    private val similar = FindSimilarSession(similarPort, records = { uris -> library.filterKeys { it in uris } })

    private fun findSimilar() = runBlocking {
        similar.search(FindSimilarReference(photos[0].copy(id = 999_999L, uri = "content://media/none/images/media/1")))
    }

    // ------------------------------------------------------------ what is on screen

    private fun show() = compose.setContent {
        AtlasEvidenceHarness(dark = dark) {
            val open = { items: List<MediaRecord>, record: MediaRecord -> opened += items to record; page = "" }
            when (page) {
                "face_results" -> FaceSearchRoute(facePort, 0L, faces, FaceSearchStep.Results, emptyList(),
                    onStep = {}, onOpen = open, onOpenAlbum = { _, _ -> }, onOpenPeople = {}, onClose = { page = "" })
                "find_similar" -> FindSimilarRoute(similar, 0L, FindSimilarStep.Results, emptyList(), onStep = {},
                    onOpen = { items, record, _ -> open(items, record) }, onOpenSettings = {}, onClose = { page = "" },
                    thumbnail = { record ->
                        withContext(Dispatchers.IO) {
                            resolver.loadThumbnail(Uri.parse(record.uri), Size(256, 256), null).asImageBitmap()
                        }
                    })
                "stories" -> AtlasStoriesScreen(StoryDeck("grant", "revision", stories()), "grant", "revision",
                    onBack = { page = "" }, onOpenMedia = {}, playback = playback)
                "hidden" -> HiddenMediaScreen(photos.sortedByDescending { it.takenAtMillis }, onOpen = {},
                    onUnhide = { _, _ -> }, onClose = { page = "" }, onOpenIn = open,
                    // As the host draws them; the tag is this test's, a hidden tile says no name.
                    tileRenderer = { record, modifier ->
                        MediaPreview(record, modifier.testTag("sort-177-hidden-${record.id}"), ContentScale.Crop, 256)
                    })
            }
        }
    }

    private val playback = StoryPlaybackState()
    private fun stories() = listOf("Harbour" to 3, "Birthday" to 1, "Weekend" to 4, "Attic" to 6).map { (title, n) ->
        StoryCard("manual:$title", title, "Your collection", StoryKind.MANUAL,
            listOf(StoryMedia(photos[n - 1].uri, photos[n - 1].takenAtMillis)))
    }

    private fun read(what: String, value: (SemanticsConfiguration) -> String?): List<String> =
        compose.onAllNodes(SemanticsMatcher(what) { value(it.config) != null }, useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .mapNotNull { value(it.config) }

    private fun assertLine(text: String) {
        compose.onNodeWithTag("atlas-photos-sort").assertContentDescriptionEquals("Sort: $text")
    }

    private fun open(screen: String, line: String) {
        compose.runOnIdle { page = screen }
        compose.awaitThat("$screen with its order line") { compose.exists(hasTestTag("atlas-photos-sort")) }
        assertLine(line)
    }

    private fun pick(key: String) {
        compose.tap(hasTestTag("atlas-photos-sort"))
        compose.awaitThat("the order menu with $key") { compose.exists(hasTestTag("atlas-media-sort-$key")) }
        compose.tap(hasTestTag("atlas-media-sort-$key"))
        compose.awaitThat("the order menu to close") { !compose.exists(hasTestTag("atlas-photos-sort-menu")) }
    }

    /** The tapped photo, and the list the viewer got, as photo numbers. */
    private fun assertOpened(first: Int, order: List<Int>) {
        compose.awaitThat("the viewer") { page == "" }
        val (items, record) = opened.last()
        fun number(it: MediaRecord) = photos.indexOfFirst { photo -> photo.uri == it.uri } + 1
        assertEquals(first, number(record))
        assertEquals("the viewer pages in the grid's order", order, items.map(::number))
    }

    /**
     * Waits until the tiles in view really show the photos of [order], read from the sky each one
     * draws. So the grid is in its new order and every picture is loaded, not only the order line.
     */
    private fun awaitDrawn(screen: String, tile: Regex, order: List<Int>, least: Int = 2) {
        var drawn = emptyList<Int?>()
        try {
            compose.awaitThat("$screen to draw the photos $order") {
                val inView = compose.onAllNodes(SemanticsMatcher("a tile of $screen") { node ->
                    tile.matches(node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }.orEmpty())
                }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
                    .filter { it.visibilityProblem() == null } // the last row may be cut off
                    .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
                if (inView.size < least) return@awaitThat false
                val pixels = compose.onRoot().captureWhole().asAndroidBitmap()
                drawn = inView.map { node ->
                    val at = node.boundsInRoot
                    // On the left: a very similar photo says so in its right corner.
                    val x = if (tile === SIMILAR) at.left + at.width / 8f else at.center.x
                    val shown = pixels.getPixel(x.toInt(), (at.top + at.height / 10f).toInt())
                    (1..photos.size).firstOrNull { n -> alike(shown, sky(n)) }
                }
                drawn == order.take(drawn.size)
            }
        } catch (timeout: AssertionError) {
            throw AssertionError("$screen drew the photos $drawn, not $order: ${timeout.message}", timeout)
        }
    }

    /** A thumbnail is scaled and may be compressed, so its colour is not exact. */
    private fun alike(a: Int, b: Int) = abs(Color.red(a) - Color.red(b)) <= 14 &&
        abs(Color.green(a) - Color.green(b)) <= 14 && abs(Color.blue(a) - Color.blue(b)) <= 14

    private fun shot(state: String) {
        compose.waitForIdle()
        saveUiEvidence("sort-177-$state-$look.png")
    }

    @Test fun everyScreenSortsOpensInThatOrderAndKeepsItsChoice() {
        val bySize = (1..photos.size).sortedByDescending { photos[it - 1].sizeBytes }
        assertEquals("a wider photo is a larger file", listOf(2, 6, 4, 5, 1, 3), bySize)
        val newest = (1..photos.size).sortedByDescending { photos[it - 1].takenAtMillis }
        findFace()
        findSimilar()
        show()

        // Search by face.
        open("face_results", "Relevance")
        val ranked = (1..photos.size).toList()
        compose.awaitThat("six faces") { compose.exists(hasTestTag("atlas-face-result-5")) }
        awaitDrawn("face results", FACE, ranked)
        shot("face-relevance")
        pick("size")
        val first = hasTestTag("atlas-face-result-0") and
            hasContentDescription("Same person: ${photos[bySize[0] - 1].name}")
        compose.awaitThat("the largest face photo first") { compose.exists(first) }
        assertLine("Size, largest first")
        awaitDrawn("face results by size", FACE, bySize)
        shot("face-size")
        compose.tap(first)
        assertOpened(bySize[0], bySize)
        open("face_results", "Size, largest first")
        compose.runOnIdle { page = "" }
        findFace()
        open("face_results", "Relevance")
        pick("size")

        // Find similar.
        compose.runOnIdle { page = "" }
        open("find_similar", "Relevance")
        compose.awaitThat("six results") { compose.exists(hasTestTag("atlas-visual-hit-5")) }
        awaitDrawn("Find similar", SIMILAR, ranked)
        shot("similar-relevance")
        compose.tap(hasTestTag("atlas-visual-hit-0"))
        assertOpened(1, ranked)
        open("find_similar", "Relevance")
        pick("date_created")
        compose.awaitThat("no pose switch in a date order") {
            !compose.exists(hasTestTag("atlas-visual-search-pose-toggle"))
        }
        assertLine("Date taken, newest first")
        awaitDrawn("Find similar by date", SIMILAR, newest)
        shot("similar-date")
        compose.tap(hasTestTag("atlas-visual-hit-0"))
        assertOpened(newest[0], newest)
        open("find_similar", "Date taken, newest first")

        // Stories.
        fun titles() = read("a story title") { config ->
            config.getOrElseNullable(SemanticsProperties.Text) { null }?.singleOrNull()?.text
                ?.takeIf { text -> text in listOf("Harbour", "Birthday", "Weekend", "Attic") }
        }
        open("stories", "Suggested")
        compose.awaitThat("the stories as planned") { titles().take(2) == listOf("Harbour", "Birthday") }
        awaitDrawn("Stories", STORY, listOf(3, 1, 4, 6), least = 1) // the first is large (#792)
        shot("stories-suggested")
        pick("file_name")
        compose.tap(hasTestTag("atlas-photos-sort-direction"))
        compose.awaitThat("the stories A to Z") { titles().take(2) == listOf("Attic", "Birthday") }
        assertLine("Name, A to Z")
        awaitDrawn("Stories by name", STORY, listOf(6, 1, 3, 4))
        shot("stories-name")
        compose.runOnIdle { page = "" }
        open("stories", "Name, A to Z")

        // Hidden.
        open("hidden", "Date taken, newest first")
        awaitDrawn("Hidden", HIDDEN, newest)
        shot("hidden-date")
        pick("size")
        assertLine("Size, largest first")
        val largest = photos[bySize[0] - 1]
        awaitDrawn("Hidden by size", HIDDEN, bySize)
        shot("hidden-size")
        compose.tap(hasTestTag("sort-177-hidden-${largest.id}"), useUnmergedTree = true)
        assertOpened(bySize[0], bySize)
        open("hidden", "Size, largest first")

        // On disk, one choice per screen, so a new process reads the same ones.
        val stored = File(context.dataDir, "shared_prefs/$MEDIA_SORT_PREFS.xml")
        compose.awaitThat("the four choices in $stored") {
            stored.exists() && stored.readText().let { xml ->
                listOf("face_results" to "SIZE", "find_similar" to "DATE_CREATED", "stories" to "FILE_NAME",
                    "hidden" to "SIZE").all { (screen, key) -> "name=\"$screen.key\">$key<" in xml }
            }
        }
    }

    private companion object {
        const val DAY = 86_400_000L
        val SCREENS = listOf("face_results", "find_similar", "stories", "hidden")
        val FACE = Regex("atlas-face-result-\\d+")
        val SIMILAR = Regex("atlas-visual-hit-\\d+")
        val STORY = Regex("atlas-story-manual")
        val HIDDEN = Regex("sort-177-hidden-\\d+")
        val NAMES = listOf("delta", "bravo", "foxtrot", "alpha", "echo", "charlie")
    }
}
