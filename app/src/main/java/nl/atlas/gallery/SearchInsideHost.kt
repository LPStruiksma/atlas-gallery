package nl.atlas.gallery

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.SearchFailure
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.face.FaceReference
import nl.atlas.gallery.featuresearch.face.FaceReferencePreparation
import nl.atlas.gallery.featuresearch.face.FaceReferenceProblem
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.face.QueryFaceCaptureState
import nl.atlas.gallery.featuresearch.face.prepareFaceReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featurevisual.search.VisualQuery

/**
 * FIND-2 (#181): the page of a search by face or with a picture inside one screen.
 * It uses the sessions, ports and engines of the search of the whole library; only
 * the photos it hands them differ. [route] and [routePhotos] are MainActivity's own
 * grid ([routePhotos] null while it is being read), [from] is what the app has now.
 */
@Composable
internal fun SearchInsideHost(
    vm: GalleryViewModel,
    inside: SearchInside,
    sessions: RetainedSearch,
    portVersion: Long,
    from: SearchInsideSources,
    route: String,
    routePhotos: List<MediaRecord>?,
    people: List<Pair<SearchPerson, NativeFaceObservationId?>>,
    /** The epoch People's faces are drawn under. */
    faceEpoch: String?,
    forFace: Boolean,
    /** True on the results, false while choosing what to search for. */
    results: Boolean,
    onResults: (Boolean) -> Unit,
    onOpen: (List<MediaRecord>, MediaRecord) -> Unit,
    onPeople: () -> Unit,
    onSettings: () -> Unit,
    /** The search leaves this screen; its question is asked of the whole library. */
    onLibrary: () -> Unit,
    onClose: () -> Unit
) {
    val faceState by sessions.face.state.collectAsState()
    val pictureState by sessions.similar.state.collectAsState()
    val state: Any = if (forFace) faceState else pictureState
    val idle = state === FaceSearchState.Idle || state === FindSimilarState.Idle
    val photos by rememberSearchInsidePhotos(inside, from, route, routePhotos)
    val scope = rememberCoroutineScope()
    val portrait: @Composable (NativeFaceObservationId?) -> Unit = { PersonFaceImage(from.host, faceEpoch, it) }
    fun forget() { if (forFace) sessions.face.clear() else sessions.similar.clear() }
    fun choose() {
        forget()
        onResults(false)
    }

    // The one place a search starts: a question without an answer, and the photos to ask it of.
    val here = photos as? SearchInsidePhotos.Here
    LaunchedEffect(results, idle, here, inside.question) {
        if (!results || !idle || here == null || here.items.isEmpty()) return@LaunchedEffect
        val question = inside.question
        val source = question?.source
        val gone = source != null && withContext(Dispatchers.Default) { from.library.none { it.hasSameUri(source) } }
        if (question == null || gone) {
            inside.dropPhoto()
            onResults(false)
            return@LaunchedEffect
        }
        // Outlives a rotation; a newer search or a closed page wins over it.
        vm.viewModelScope.launch { sessions.ask(question, here.items) }
    }

    if (results) {
        PageBack(preview = false) { choose() }
        val grid = remember(inside, inside.question) {
            LazyGridState(inside.resultsAt.first, inside.resultsAt.second)
        }
        DisposableEffect(grid) { onDispose { inside.resultsAt = grid.place() } }
        val shown = inside.shown(state)
        val similar = state as? FindSimilarState.Results
        SearchInsideResults(
            forFace, inside.place, inside.question, shown,
            answer = screenAnswer(photos, inside.place).takeIf { idle }
                ?: if (forFace) faceAnswer(faceState, sessions.face.failure, inside.place)
                else pictureAnswer(pictureState, sessions.similar.failure, inside.place),
            grid = grid,
            pose = similar?.let { SearchInsidePose(it.poseEnabled, it.shown.pose) },
            notes = searchInsideNotes(state),
            onOrder = { order ->
                inside.order = order
                scope.launch { grid.scrollToItem(0) }
            },
            onPose = { on -> vm.viewModelScope.launch { sessions.similar.setPose(on) } },
            onOpen = { record ->
                scope.launch {
                    // Re-check the grant at the tap, not only at the last frame.
                    val live = withContext(Dispatchers.IO) {
                        if (forFace) sessions.face.revalidate() else sessions.similar.revalidate()
                    }
                    val now = if (forFace) sessions.face.state.value else sessions.similar.state.value
                    if (live && shown != null && inside.shown(now) === shown) onOpen(shown.records, record)
                }
            },
            onAct = { act ->
                when (act) {
                    SearchInsideAct.CHOOSE_FACE, SearchInsideAct.CHOOSE_PICTURE, SearchInsideAct.CANCEL -> choose()
                    SearchInsideAct.AGAIN, SearchInsideAct.REFRESH -> {
                        inside.resultsAt = 0 to 0
                        forget()
                    }
                    SearchInsideAct.PEOPLE -> onPeople()
                    SearchInsideAct.SETTINGS -> onSettings()
                    SearchInsideAct.LIBRARY -> inside.question?.let { question ->
                        vm.viewModelScope.launch { sessions.ask(question, null) }
                        onLibrary()
                    }
                    SearchInsideAct.BACK -> onClose()
                }
            },
            onBack = { choose() },
            portrait = portrait)
        return
    }

    PageBack { onClose() }
    val epoch by produceState<String?>(null, sessions, portVersion) {
        value = withContext(Dispatchers.IO) { sessions.facePort.liveEpoch() } ?: NO_EPOCH
    }
    val grid = remember(inside) { LazyGridState(inside.chooserAt.first, inside.chooserAt.second) }
    DisposableEffect(grid) { onDispose { inside.chooserAt = grid.place() } }
    val answer = screenAnswer(photos, inside.place)
        ?: faceAnswer(FaceSearchState.NotIndexed, "People is off, or has not read this library yet", inside.place)
            .takeIf { forFace && epoch == NO_EPOCH }
    if (answer != null || here == null) {
        SearchInsideResults(forFace, inside.place, null, null, answer, grid, null, emptyList(), {}, {}, {},
            onAct = { act -> if (act == SearchInsideAct.PEOPLE) onPeople() else onClose() },
            onBack = onClose, portrait = portrait)
        return
    }
    // The picked photo as the library has it now: gone, changed (its faces are read again) or the same.
    LaunchedEffect(here) {
        val photo = inside.photo?.takeUnless { it.fromPhonePicker } ?: return@LaunchedEffect
        val now = withContext(Dispatchers.Default) { from.library.firstOrNull { it.hasSameUri(photo) } }
        when {
            now == null -> inside.dropPhoto()
            now.modifiedAtSeconds != photo.modifiedAtSeconds || now.generationModified != photo.generationModified ->
                inside.pick(now)
            else -> inside.photo = now
        }
    }
    val reader = rememberFacesOn(inside.photo.takeIf { forFace }, sessions.facePort, epoch.takeIf { it != NO_EPOCH })
    val found = (reader.faces as? SearchInsideFaces.Found)?.faces.orEmpty()
    LaunchedEffect(reader.faces) { if (found.size == 1) inside.faceIndex = 0 }
    var phoneTrouble by remember { mutableStateOf<String?>(null) }
    fun toTop() { scope.launch { grid.animateScrollToItem(0) } }
    val phone = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            inside.pick(phonePicture(uri.toString()))
            toTop()
        }
    }
    SearchInsideChooser(
        forFace, inside.place, here, inside.photo, reader.faces, inside.faceIndex,
        people = remember(people) {
            people.map { (person, cover) -> SearchInsidePerson(PersonKey(person.key), person.name, cover) }
        },
        person = inside.person, grid = grid,
        ready = if (forFace) inside.person != null || inside.faceIndex in found.indices else inside.photo != null,
        phoneTrouble = phoneTrouble,
        onPhoto = { inside.pick(it); toTop() },
        onFace = { inside.faceIndex = it },
        onPerson = { inside.pick(it); toTop() },
        onPhone = {
            phoneTrouble = null
            try { phone.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            catch (none: ActivityNotFoundException) {
                phoneTrouble = SearchFailure("picture from the phone").also { it.because(none) }.text
            }
        },
        onFacesAgain = reader.again,
        onFind = {
            val person = inside.person
            val photo = inside.photo
            val question = when {
                !forFace -> photo?.let { SearchInsideQuestion.Picture(FindSimilarReference(it)) }
                person != null -> SearchInsideQuestion.Face(FaceReference.Person(person.key, person.cover),
                    person.name, crop = null, cover = person.cover, source = null)
                // Asks the grant again: a face of a photo that is no longer allowed is no question.
                else -> reader.choose(inside.faceIndex)?.let { query ->
                    SearchInsideQuestion.Face(FaceReference.Picked(query), name = null,
                        crop = found[inside.faceIndex].preview, cover = null, source = photo)
                }
            }
            if (question != null) {
                inside.ask(question)
                forget()
                onResults(true)
            }
        },
        onBack = onClose, portrait = portrait)
}

private const val NO_EPOCH = "\u0000none"

private fun LazyGridState.place(): Pair<Int, Int> = firstVisibleItemIndex to firstVisibleItemScrollOffset

/** Asks [question] of [photos], or of the whole library when that is null. */
private suspend fun RetainedSearch.ask(question: SearchInsideQuestion, photos: List<MediaRecord>?) = when (question) {
    is SearchInsideQuestion.Face -> face.search(question.reference, photos)
    is SearchInsideQuestion.Picture ->
        if (photos == null) similar.search(question.reference)
        else similar.search(question.reference, VisualQuery.MAX_LIMIT, photos)
}

/** The page while the screen itself has nothing to look through; null when it has. */
internal fun screenAnswer(photos: SearchInsidePhotos, place: SearchInsidePlace): SearchInsideAnswer? = when (photos) {
    SearchInsidePhotos.Reading -> SearchInsideAnswer("reading", "Reading photos", busy = true)
    SearchInsidePhotos.Gone -> SearchInsideAnswer("gone", "Not available any more", "${place.name} is no longer open",
        listOf(SearchInsideAct.BACK), showsQuestion = false)
    is SearchInsidePhotos.Here -> if (photos.items.isNotEmpty()) null else
        SearchInsideAnswer("no-photos", "No photos to search in ${place.phrase}", acts = listOf(SearchInsideAct.BACK))
}

/** What the results leave out, in plain lines. */
internal fun searchInsideNotes(state: Any): List<String> = when (state) {
    is FindSimilarState.Results -> listOfNotNull(
        when (val copies = state.semantic.nearDuplicates) {
            0 -> null
            1 -> "1 copy of this picture is left out."
            else -> "$copies copies of this picture are left out."
        },
        "Showing the best ${state.hits.size} matches.".takeIf { state.semantic.truncated })
    is FaceSearchState.Results -> listOfNotNull(
        "Your library has more matches than one search can rank. The weakest are left out.".takeIf { state.truncated })
    else -> emptyList()
}

/** The photos of the screen as the app has them now; read again after every change of the library. */
@Composable
internal fun rememberSearchInsidePhotos(
    inside: SearchInside, from: SearchInsideSources, route: String, routePhotos: List<MediaRecord>?
): State<SearchInsidePhotos> {
    // By identity: these lists can hold 150,000 records each.
    val now = remember { arrayOf(from) }
    if (!now[0].sameAs(from)) now[0] = from
    return produceState<SearchInsidePhotos>(SearchInsidePhotos.Reading, inside, now[0], route,
        routePhotos?.let(::CatalogSourceKey)) {
        val known = inside.known?.takeIf { it.second === from.library }?.first
        val items = when {
            inside.again == null -> if (inside.route == route) routePhotos else {
                value = SearchInsidePhotos.Gone
                return@produceState
            }
            known != null -> known
            else -> {
                // Never the photos of the library before this one.
                value = SearchInsidePhotos.Reading
                inside.again.invoke(from)?.also { inside.known = it to from.library }
            }
        }
        value = if (items == null) SearchInsidePhotos.Reading else withContext(Dispatchers.Default) {
            SearchInsidePhotos.Here(items, items.filter { !it.isVideo })
        }
    }
}

/** The faces on the picked photo, read by People's own detector. */
internal class FacesOnPhoto(
    val faces: SearchInsideFaces, val again: () -> Unit,
    val choose: (Int) -> nl.atlas.gallery.featuresearch.face.QueryFace?
)

@Composable
private fun rememberFacesOn(photo: MediaRecord?, port: FaceSearchPort, epoch: String?): FacesOnPhoto {
    val of = photo?.let(::CatalogSourceKey)
    var tries by remember(of) { mutableIntStateOf(0) }
    val prepared by produceState<FaceReferencePreparation>(FaceReferencePreparation.Loading, port, epoch, of, tries) {
        value = FaceReferencePreparation.Loading
        if (photo != null && epoch != null)
            value = withContext(Dispatchers.IO) { prepareFaceReference(port, epoch, photo) }
    }
    val ready = prepared as? FaceReferencePreparation.Ready
    LaunchedEffect(ready) { ready?.let { it.capture.capture(it.source) } }
    DisposableEffect(ready) { onDispose { ready?.capture?.clear() } }
    val nothing = remember { MutableStateFlow<QueryFaceCaptureState>(QueryFaceCaptureState.Idle) }
    val captured by (ready?.capture?.state ?: nothing).collectAsState()
    val faces = remember(of, prepared, captured) {
        val trouble = prepared as? FaceReferencePreparation.Unavailable
        when {
            photo == null -> SearchInsideFaces.NoPhoto
            trouble != null -> SearchInsideFaces.Trouble(faceProblemWords(trouble.problem), trouble.reason,
                again = trouble.problem != FaceReferenceProblem.NOT_IN_CATALOGUE)
            ready == null -> SearchInsideFaces.Looking
            else -> facesOf(captured, ready)
        }
    }
    return FacesOnPhoto(faces, { tries++ }, { index -> ready?.capture?.choose(index) })
}

private fun facesOf(captured: QueryFaceCaptureState, ready: FaceReferencePreparation.Ready): SearchInsideFaces {
    val why = ready.capture.failure
    return when (captured) {
        QueryFaceCaptureState.Idle, is QueryFaceCaptureState.Loading -> SearchInsideFaces.Looking
        is QueryFaceCaptureState.Empty -> SearchInsideFaces.None
        // The state of the photo picked before this one says nothing about this one.
        is QueryFaceCaptureState.Ready -> if (captured.source != ready.source) SearchInsideFaces.Looking
            else SearchInsideFaces.Found(captured.faces)
        is QueryFaceCaptureState.Busy ->
            SearchInsideFaces.Trouble("People is reading faces now", why, again = true)
        is QueryFaceCaptureState.Unavailable ->
            SearchInsideFaces.Trouble("This photo is no longer available", why, again = true)
        is QueryFaceCaptureState.Failure ->
            SearchInsideFaces.Trouble("The faces in this photo can’t be read", why, again = true)
    }
}

private fun faceProblemWords(problem: FaceReferenceProblem): String = when (problem) {
    FaceReferenceProblem.NOT_INDEXED -> "People is off, or photo access changed"
    FaceReferenceProblem.NOT_IN_CATALOGUE -> "People has not scanned this photo yet"
    FaceReferenceProblem.MODELS_NOT_READY -> "People has not loaded its face models yet"
    FaceReferenceProblem.FAILED -> "The faces in this photo can’t be read"
}
