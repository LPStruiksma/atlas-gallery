package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featureface.AndroidBitmapFaceFrame
import nl.atlas.gallery.featureface.FaceEmbeddedDetection
import nl.atlas.gallery.featureface.FaceFrameReader
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.FacePixelBounds
import nl.atlas.gallery.featureface.embed.FaceEmbeddingPipeline
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.face.AskedFace
import nl.atlas.gallery.featuresearch.face.FaceReferenceChooser
import nl.atlas.gallery.featuresearch.face.FaceSearchHit
import nl.atlas.gallery.featuresearch.face.FaceSearchResultsScreen
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.face.QueryFaceCapture
import nl.atlas.gallery.featuresearch.face.QueryFacePickerScreen
import nl.atlas.gallery.featuresearch.face.QueryFaceSource
import nl.atlas.gallery.featurevisual.search.VisualHit
import nl.atlas.gallery.featurevisual.search.VisualMatchBand
import nl.atlas.gallery.featurevisual.search.VisualQueryResult
import nl.atlas.gallery.featurevisual.search.VisualQueryStatus
import nl.atlas.gallery.featurevisual.search.VisualSearchResultsScreen
import nl.atlas.gallery.featurevisual.search.VisualSearchUiState
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.captureWhole
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.testkit.visibilityProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * BRAND-V13 (#799): the results of a search by face and of Find similar in the Editorial look, every state
 * in light and dark at 100% and 200% text, upright and sideways. Free photos from this test's own assets,
 * in several shapes; the matches are invented. On every frame no word is cut off and everything that takes
 * a tap is at least 48 dp. Evidence: ui-evidence/results-799-*.png.
 */
@RunWith(AndroidJUnit4::class)
class SearchResultPagesLooksTest : SearchResultPages(landscape = false) {
    @Test fun resultsShowWhatWasAskedWithAndPhotosInTheirOwnShape() = inEveryLook {
        show("face-results")
        header("atlas-face-results-sure-header", "Same person, 7 results")
        assertShapes("atlas-face-result-")
        shot()
        show("similar-results")
        header("atlas-visual-search-strong-header", "Very similar, 4 results")
        assertShapes("atlas-visual-hit-")
        shot()
    }

    @Test fun aSearchWithoutResultsSaysWhyAndWhatToDo() = inEveryLook {
        for (state in listOf("face-empty", "face-failed", "similar-empty", "similar-not-indexed")) {
            show(state)
            shot()
        }
    }

    @Test fun waitingChoosingAndAHugeResult() = inEveryLook(fontScales = listOf(1f)) {
        // The line of a page at work comes after a moment, so a quick search never flashes it.
        for ((state, line) in listOf("face-searching" to "Searching your photos on this device…",
            "similar-loading" to "Comparing photos on this device…", "face-choose" to "Search by face")) {
            show(state)
            compose.awaitThat(line) { compose.exists(hasText(line)) }
            shot()
        }
        show("face-pick")
        compose.tap(hasTestTag("atlas-query-face-1"))
        shot()
        show("similar-huge")
        shot()
        compose.onNodeWithTag("atlas-visual-search-grid").performScrollToIndex(HUGE)
        compose.awaitThat("the last of $HUGE results") { compose.exists(hasTestTag("atlas-visual-hit-${HUGE - 1}")) }
        shot("similar-huge-end")
    }

    @Test fun theSearchFieldTakesTheHeadlinesPlace() = inEveryLook(fontScales = listOf(1f)) {
        show("face-results")
        compose.tap(hasTestTag("atlas-search-expand"))
        compose.typeText(hasTestTag(FIELD), "RESULT_1", KeyboardAfter.Shown)
        compose.awaitThat("the matches only") { tiles("atlas-face-result-").size in 1..3 }
        shot("face-search")
    }
}

@RunWith(AndroidJUnit4::class)
class SearchResultPagesSidewaysTest : SearchResultPages(landscape = true) {
    @Test fun resultsAndTheirMessagesFitSideways() = inEveryLook(fontScales = listOf(1f)) {
        for (state in listOf("face-results", "similar-results", "similar-not-indexed")) {
            show(state)
            shot("$state-sideways")
        }
    }
}

abstract class SearchResultPages(landscape: Boolean) {
    protected val compose = createComposeRule()
    private val photos = ResultPhotos()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule(landscape)).around(photos).around(compose)

    private var page by mutableStateOf("")
    private var dark by mutableStateOf(false)
    private var fontScale by mutableStateOf(1f)

    protected fun inEveryLook(fontScales: List<Float> = listOf(1f, 2f), looks: () -> Unit) {
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    key(page) { Page(page) }
                }
            }
        }
        for (theme in listOf(false, true)) for (scale in fontScales) {
            compose.runOnIdle { page = ""; dark = theme; fontScale = scale }
            looks()
        }
    }

    @Composable
    private fun Page(name: String) = when (name) {
        "face-results" -> Faces(FaceSearchState.Results("epoch-1", faces(), PersonKey("synthetic-ada"), "Ada", false))
        "face-empty" -> Faces(FaceSearchState.Empty("epoch-1"))
        "face-failed" -> Faces(FaceSearchState.Failed, "IllegalStateException: the face index was closed")
        "face-searching" -> Faces(FaceSearchState.Searching)
        "face-choose" -> FaceReferenceChooser(photos.records, onChoose = {}, onBack = {})
        "face-pick" -> QueryFacePickerScreen(twoFaces, capture, onFaceChosen = {}, onBack = {})
        "similar-results" -> Similar(VisualSearchUiState.Results(found(similar(), copies = 2)))
        "similar-empty" -> Similar(VisualSearchUiState.Results(found(emptyList(), copies = 1)))
        "similar-not-indexed" -> Similar(VisualSearchUiState.NotIndexed, "The visual index has 0 of 12 photos")
        "similar-loading" -> Similar(VisualSearchUiState.Loading)
        "similar-huge" -> Similar(huge)
        else -> Unit
    }

    @Composable
    private fun Faces(state: FaceSearchState, reason: String? = null) = FaceSearchResultsScreen(state,
        onOpen = { _, _ -> }, onOpenAlbum = { _, _ -> }, onOpenPeople = {}, onBack = {}, searchId = page,
        asked = AskedFace(photos.records[0], photos.bitmaps[0]), reason = reason, onChooseAnother = {})

    @Composable
    private fun Similar(state: VisualSearchUiState, reason: String? = null) = VisualSearchResultsScreen(state,
        poseEnabled = false, onPoseToggle = {}, onOpen = {}, onBack = {},
        thumbnail = { photos.bitmaps[number(it)].asImageBitmap() }, recordOf = { photos.records[number(it)] },
        asked = photos.records[0], reason = reason, onChooseAnother = {})

    /** A photo with two "faces": the left and the right half of it. */
    private val twoFaces = QueryFaceSource(FaceMediaKey("synthetic:two", "1"), "grant")
    private val capture = QueryFaceCapture(FaceFrameReader { _, _ ->
        AndroidBitmapFaceFrame(Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888).also { both ->
            for (n in 0..1) Canvas(both).drawBitmap(photos.bitmaps[n], null, android.graphics.Rect(n * 200, 0, n * 200 + 200, 200), null)
        })
    }, FaceEmbeddingPipeline("yunet-synthetic", "sface-synthetic") {
        List(2) { n -> FaceEmbeddedDetection(FacePixelBounds(n * 200 + 10, 10, n * 200 + 190, 190),
            FloatArray(SFaceModel.DIMENSION).also { it[n] = 1f }) }
    }, { it == twoFaces })

    private fun number(media: VisualMedia) = media.key.substringAfter('-').toInt() % photos.records.size

    private fun faces() = photos.records.drop(1).take(10).mapIndexed { rank, photo ->
        FaceSearchHit(photo, if (rank < 7) FaceMatchTier.SAME_PERSON else FaceMatchTier.PROBABLE, 0.9f - rank * 0.03f,
            emptyList())
    }

    private fun hit(n: Int, frameMs: Long? = null, more: Int = 0): VisualHit {
        fun media(ms: Long?) = VisualMedia("synthetic-$n", "1", ms)
        val band = if (n <= 4) VisualMatchBand.STRONG else VisualMatchBand.RELATED
        return VisualHit(media(frameMs), 0.9f - n * 0.00004f, band,
            secondary = List(more) { VisualHit(media(frameMs?.plus(it + 1_000L)), 0.5f, band) })
    }

    private fun similar() = (1..11).map { if (it == 3) hit(it, frameMs = 65_000L, more = 2) else hit(it) }
    private val huge = VisualSearchUiState.Results(found((1..HUGE).map { hit(it) }, copies = 0))

    private fun found(hits: List<VisualHit>, copies: Int) =
        VisualQueryResult(VisualQueryStatus.OK, hits, copies, HUGE, false, false)

    // ------------------------------------------------------------ what is on screen

    protected fun show(name: String) {
        compose.runOnIdle { page = name }
        val back = when {
            name == "face-pick" -> "atlas-query-face-back"
            name.startsWith("similar") -> "atlas-visual-search-back"
            else -> "atlas-face-search-back"
        }
        compose.awaitThat("the page $name") { compose.exists(hasTestTag(back)) }
    }

    protected fun header(tag: String, says: String) {
        compose.awaitThat(says) { compose.exists(hasTestTag(tag)) }
        compose.onNodeWithTag(tag).assertContentDescriptionEquals(says)
    }

    private fun tagged(prefix: String) = SemanticsMatcher("a tile of $prefix") {
        Regex(Regex.escape(prefix) + "\\d+").matches(it.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
    }

    /** The tiles in view, by number. */
    protected fun tiles(prefix: String): Map<Int, Rect> = compose.onAllNodes(tagged(prefix))
        .fetchSemanticsNodes(atLeastOneRootRequired = false).filter { it.visibilityProblem() == null }
        .associate { it.config[SemanticsProperties.TestTag].removePrefix(prefix).toInt() to it.boundsInRoot }

    /** Every tile in view has the shape of its own photo; the results begin at the second photo. */
    protected fun assertShapes(prefix: String) {
        compose.awaitThat("results") { tiles(prefix).size >= 2 }
        for ((n, tile) in tiles(prefix)) {
            val photo = photos.records[n + 1]
            val shape = photo.widthPixels!!.toFloat() / photo.heightPixels!!
            assertEquals("${photo.name} is $tile", shape, tile.width / tile.height, shape * 0.05f)
        }
    }

    /** Waits for the pictures, checks words and tap targets, and saves the screen. */
    protected fun shot(state: String = page) {
        compose.awaitThat("every picture of $state") {
            listOf("atlas-face-result-", "atlas-visual-hit-", "atlas-face-reference-").all { prefix ->
                tiles(prefix).keys.all { drawn(compose.onNodeWithTag("$prefix$it").captureWhole().asAndroidBitmap()) }
            }
        }
        compose.waitForIdle()
        for (node in compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true).fetchSemanticsNodes()) {
            if (node.visibilityProblem() != null) continue
            val lines = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(lines)
            for (text in lines) assertTrue("$state at $fontScale: ${text.layoutInput.text} is cut off",
                (0 until text.lineCount).none { text.isLineEllipsized(it) })
        }
        val least = 48f * InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        for (node in compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()) {
            if (node.visibilityProblem() != null) continue
            val target = node.touchBoundsInRoot
            assertTrue("$state at $fontScale: ${node.config} takes a tap on $target",
                target.width >= least - 1f && target.height >= least - 1f)
        }
        saveUiEvidence("results-799-$state-${if (dark) "dark" else "light"}${if (fontScale == 2f) "-font200" else ""}.png")
    }

    /** A tile without its picture is one flat colour. */
    private fun drawn(tile: Bitmap) = (1..5).flatMap { x ->
        (1..5).map { y -> tile.getPixel(tile.width * x / 6, tile.height * y / 6) }
    }.distinct().size > 6

    protected companion object {
        const val HUGE = 10_000
        const val FIELD = "atlas-scoped-search-field"
    }
}

/** Twelve free photos of this test's assets, cut to several shapes, in MediaStore for one test. */
private class ResultPhotos : ExternalResource() {
    val bitmaps = ArrayList<Bitmap>()
    val records = ArrayList<MediaRecord>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val resolver = instrumentation.targetContext.contentResolver

    override fun before() {
        SOURCES.forEachIndexed { n, source ->
            val whole = instrumentation.context.assets.open(source).use { requireNotNull(BitmapFactory.decodeStream(it)) }
            val (across, down) = SHAPES[n % SHAPES.size]
            val height = minOf(whole.height, whole.width * down / across)
            val width = height * across / down
            val photo = Bitmap.createBitmap(whole, (whole.width - width) / 2, (whole.height - height) / 2, width, height)
            val name = "RESULT_%02d.jpg".format(n)
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
            bitmaps += photo
            records += MediaRecord(id = requireNotNull(uri.lastPathSegment).toLong(), uri = uri.toString(), name = name,
                relativePath = FOLDER, sizeBytes = 1L, takenAtMillis = 1_790_000_000_000L - n, isVideo = false,
                widthPixels = width, heightPixels = height)
            requireNotNull(resolver.openOutputStream(uri)).use { check(photo.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
        }
    }

    override fun after() = records.forEach { photo ->
        runCatching { resolver.delete(Uri.parse(photo.uri), null, null) }
            .onFailure { android.util.Log.w("AtlasResults799", "cleanup ${photo.uri}", it) }
    }

    private companion object {
        const val FOLDER = "Pictures/ATLAS-Results-799/"
        val SHAPES = listOf(3 to 2, 2 to 3, 3 to 2, 16 to 9, 3 to 4, 1 to 1, 4 to 3)
        val SOURCES = listOf("same-spot/castle-now", "same-spot/fjord-now", "same-spot/oia-now", "trip-route/p1018",
            "trip-route/p1036", "trip-route/p1039", "trip-route/p1044", "trip-route/p1052", "trip-route/p509",
            "trip-route/p557", "trip-route/p612", "trip-route/p964").map { "$it.jpg" }
    }
}
