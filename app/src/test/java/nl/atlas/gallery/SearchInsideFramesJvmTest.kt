package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.UnknownFaceBox
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featureorganization.GalleryBatchSelection
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.face.FaceReference
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.face.QueryFace
import nl.atlas.gallery.featuresearch.face.QueryFaceChoice
import nl.atlas.gallery.featuresearch.face.faceResultsSort
import nl.atlas.gallery.featuresearch.visual.FindSimilarProblem
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featuresearch.visual.similarResultsSort
import nl.atlas.gallery.featurevisual.search.VisualPoseState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FIND-2 (#181): frames C to H of the approved brief on the app's own pages, light and
 * dark. Record only. Pictures and faces are drawn here; nobody in them exists.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchInsideFramesJvmTest {
    @get:Rule(order = -2) val drain = DrainMainLooperRule()
    @get:Rule val compose = createComposeRule()

    private fun item(id: Long, video: Boolean = false) = MediaRecord(id, "content://media/external/images/media/$id",
        "p$id.jpg", "Pictures/Harbour/", 42L, 1_700_000_000_000L - id * 86_400_000L, video)

    private val photos = (1L..21L).map { item(it, video = it % 7 == 0L) }
    private val here = SearchInsidePhotos.Here(photos, photos.filter { !it.isVideo })
    private val harbour = SearchInsidePlace("Harbour", "Album order")

    /** A synthetic picture: its own hue, a lighter sky and a darker ground. */
    private val picture: SearchInsidePreview = { media, modifier, _ -> SearchPagesShell.Tile(media, modifier) }

    private fun face(seed: Int): Bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).also { bitmap ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        Canvas(bitmap).apply {
            drawColor(android.graphics.Color.HSVToColor(floatArrayOf(seed * 83f % 360f, 0.25f, 0.8f)))
            paint.color = android.graphics.Color.HSVToColor(floatArrayOf(28f, 0.35f + seed % 3 * 0.12f, 0.9f - seed % 4 * 0.14f))
            drawCircle(96f, 104f, 58f, paint)
            paint.color = android.graphics.Color.HSVToColor(floatArrayOf(seed * 40f % 60f, 0.6f, 0.3f))
            drawArc(38f, 40f, 154f, 150f, 180f, 180f, true, paint)
            drawCircle(76f, 112f, 6f, paint)
            drawCircle(116f, 112f, 6f, paint)
        }
    }

    private val portraits = HashMap<String, Bitmap>()
    private val portrait: @Composable (NativeFaceObservationId?) -> Unit = { cover ->
        val bitmap = portraits.getOrPut(cover?.localHex.orEmpty()) { face(cover?.localHex?.takeLast(2)?.toInt(16) ?: 0) }
        Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize())
    }

    private fun person(n: Int, name: String) =
        SearchInsidePerson(PersonKey("p$n"), name, NativeFaceObservationId("%032x".format(n)))
    private val few = listOf("Ada", "Bo", "Mila", "Daan", "Sanne de Vries-Jansen").mapIndexed(::person)
    private val many = (0 until 70).map { person(it, listOf("Ada", "Bo", "Mila", "Daan", "Noor", "Finn")[it % 6] + " ${it + 1}") }

    private fun found(count: Int) = SearchInsideFaces.Found(List(count) { n ->
        QueryFaceChoice(QueryFace(FloatArray(SFaceModel.DIMENSION) { 1f }, "m", UnknownFaceBox(0.1f, 0.1f, 0.5f, 0.5f)), face(n + 3))
    })

    private fun frame(name: String, fontScale: Float = 1f, content: @Composable () -> Unit) {
        var dark by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AtlasGalleryTheme(dark = dark) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
                }
            }
        }
        for (mode in listOf("light", "dark")) {
            // The clock stands still here, so nothing else tells the composition about the change.
            compose.runOnUiThread { Snapshot.withMutableSnapshot { dark = mode == "dark" } }
            // Past the short wait before a loading sphere is shown.
            compose.mainClock.advanceTimeBy(1_000L)
            compose.waitForIdle()
            val file = File(JVM_SCREENSHOT_DIR, "find-2-181-$name-$mode.png")
            check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
            compose.onRoot().captureRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            assertTrue("${file.name} written", file.length() > 0)
            // A light frame under a dark name would prove nothing.
            val page = BitmapFactory.decodeFile(file.path).getPixel(2, 2)
            assertEquals("${file.name} is $mode", mode == "dark", android.graphics.Color.luminance(page) < 0.5f)
        }
    }

    @Composable
    private fun Choose(
        forFace: Boolean, photo: MediaRecord? = null, faces: SearchInsideFaces = SearchInsideFaces.NoPhoto,
        index: Int = -1, people: List<SearchInsidePerson> = few, person: SearchInsidePerson? = null,
        ready: Boolean = false, place: SearchInsidePlace = harbour
    ) = SearchInsideChooser(forFace, place, here, photo, faces, index, people, person, LazyGridState(), ready,
        onPhoto = {}, onFace = {}, onPerson = {}, onPhone = {}, onFacesAgain = {}, onFind = {}, onBack = {},
        portrait = portrait, preview = picture)

    private fun shown(ranked: Boolean) = SearchInsideShown(listOf(3L, 7L, 1L, 12L, 9L, 14L, 5L, 18L)
        .let { ids -> if (ranked) ids else ids.sorted() }
        .map { id -> SearchInsideTile(photos[id.toInt() - 1], sure = id !in listOf(14L, 5L, 18L),
            frameMs = if (id % 7 == 0L) id * 6_000L + 12_000L else null) }, ranked)

    private fun askedFace(name: String? = null) = SearchInsideQuestion.Face(
        FaceReference.Person(PersonKey("p0"), few[0].cover), name, face(4).takeIf { name == null }, few[0].cover, null)
    private val askedPicture = SearchInsideQuestion.Picture(FindSimilarReference(photos[2]))

    @Composable
    private fun Results(
        forFace: Boolean, question: SearchInsideQuestion?, ranked: Boolean = true,
        answer: SearchInsideAnswer? = null, pose: SearchInsidePose? = null, notes: List<String> = emptyList(),
        place: SearchInsidePlace = harbour, showsSource: Boolean = true, chosen: Set<Long>? = null
    ) {
        val sort = rememberGridSort(insideSort(if (forFace) faceResultsSort else similarResultsSort, place.orderName),
            "frame").also { if (!ranked) it.choose(MediaSortSelection(PAGE_ORDER, SortDirection.DESCENDING)) }
        val shown = remember { shown(ranked) }
        val selection = chosen?.let { ids -> ResultsSelection(shown.records, 1L, allowed = { true }, onChange = {},
            current = { GalleryBatchSelection.of(shown.records, 1L, ids.mapTo(HashSet()) { photos[it.toInt() - 1].uri }) }) }
        SearchInsideResults(forFace, place, question, shown.takeIf { answer == null }, sort, answer,
            remember { LazyGridState() }, pose, notes, showsSource, selection, onAct = {}, onBack = {},
            portrait = portrait, preview = picture)
    }

    @Test fun faceNothingChosen() = frame("face-choose") { Choose(true) }
    @Test fun faceOfAPhoto() = frame("face-photo") { Choose(true, photos[2], found(3), 1, ready = true) }
    @Test fun faceOfAPerson() = frame("face-person") { Choose(true, person = few[2], ready = true) }
    @Test fun faceNoneFound() = frame("face-none") { Choose(true, photos[2], SearchInsideFaces.None) }
    @Test fun faceTrouble() = frame("face-trouble") { Choose(true, photos[2], SearchInsideFaces.Trouble(
        "The faces in this photo can’t be read", "FileNotFoundException: open failed: ENOENT", again = true)) }
    @Test fun faceSeventyPeople() = frame("face-70-people") { Choose(true, people = many) }
    @Test fun faceOfAPhotoAt200Percent() = frame("face-photo-font200", 2f) { Choose(true, photos[2], found(3), 1, ready = true) }
    @Test fun pictureChosen() = frame("picture-photo") { Choose(false, photos[2], ready = true) }
    @Test fun pictureNothingChosen() = frame("picture-choose") { Choose(false) }
    @Test fun pictureAt200Percent() = frame("picture-photo-font200", 2f) { Choose(false, photos[2], ready = true) }

    @Test fun faceResults() = frame("face-results") { Results(true, askedFace("Ada")) }
    @Test fun faceResultsInTheAlbumsOrder() = frame("face-results-album-order") {
        Results(true, askedFace(), ranked = false) }
    @Test fun faceResultsSelecting() = frame("face-results-selecting") {
        Results(true, askedFace("Ada"), chosen = setOf(3, 1, 12)) }
    @Test fun faceResultsSelectingInTheAlbumsOrderAt200Percent() = frame("face-results-selecting-font200", 2f) {
        Results(true, askedFace("Ada"), ranked = false, chosen = setOf(1, 5)) }
    @Test fun faceResultsOnceTheAskedPhotoIsGone() = frame("face-results-photo-gone") {
        Results(true, askedFace(), showsSource = false) }
    @Test fun faceResultsAt200Percent() = frame("face-results-font200", 2f) { Results(true, askedFace("Ada")) }
    @Test fun faceResultsInPeople() = frame("face-results-people") {
        Results(true, askedFace("Ada"), place = SearchInsidePlace("these people", "Pictures order", "“sanne”")) }
    @Test fun pictureResults() = frame("picture-results") { Results(false, askedPicture,
        pose = SearchInsidePose(false, VisualPoseState.OFF), notes = listOf("1 copy of this picture is left out.")) }
    @Test fun pictureResultsWithoutABody() = frame("picture-results-no-body") { Results(false, askedPicture,
        pose = SearchInsidePose(true, VisualPoseState.NO_BODY)) }

    @Test fun finding() = frame("finding") { Results(true, askedFace("Ada"),
        answer = faceAnswer(FaceSearchState.Searching, null, harbour)) }
    @Test fun noMatches() = frame("no-matches") { Results(true, askedFace(), answer = faceAnswer(FaceSearchState.Empty("e"), null,
        SearchInsidePlace("Harbour", "Album order", "“beach”"))) }
    @Test fun noMatchesAt200Percent() = frame("no-matches-font200", 2f) { Results(true, askedFace(),
        answer = faceAnswer(FaceSearchState.Empty("e"), null, harbour)) }
    @Test fun indexOff() = frame("picture-off") { Results(false, askedPicture, answer = pictureAnswer(
        FindSimilarState.NotSearchable(FindSimilarProblem.INDEX_OFF),
        "The visual search index is off, or has not read this library yet", harbour)) }
    @Test fun failed() = frame("failed") { Results(true, askedFace(), answer = faceAnswer(FaceSearchState.Failed,
        "SQLiteDiskIOException: disk I/O error (code 1802)", harbour)) }
    @Test fun cleared() = frame("cleared") { Results(true, askedFace(), answer = faceAnswer(FaceSearchState.Revoked,
        "Photo access changed, or People was turned off, after the search", harbour)) }

    @Test @Config(sdk = [35], qualifiers = LANDSCAPE)
    fun faceOfAPhotoInLandscape() = frame("face-photo-landscape") {
        Choose(true, photos[2], found(3), 1, ready = true, place = SearchInsidePlace("Harbour", "Album order", "“beach”"))
    }
    @Test @Config(sdk = [35], qualifiers = LANDSCAPE)
    fun faceResultsInLandscape() = frame("face-results-landscape") { Results(true, askedFace("Ada")) }
    @Test @Config(sdk = [35], qualifiers = LANDSCAPE)
    fun faceResultsSelectingInLandscape() = frame("face-results-selecting-landscape") {
        Results(true, askedFace("Ada"), chosen = setOf(3, 7)) }

    private companion object {
        const val LANDSCAPE = "w780dp-h360dp-land-420dpi"
    }
}
