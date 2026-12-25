package nl.atlas.gallery

import android.app.Application
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.face.FaceSearchSession
import nl.atlas.gallery.featuresearch.face.FaceSearchStep
import nl.atlas.gallery.featuresearch.visual.AppFindSimilarPort
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession

/**
 * ROT-1b (#1944): search by face and Find similar through a rotation.
 *
 * The two sessions live in the Activity-retained [GalleryViewModel] ([RotationRoutes.results]),
 * so a running search finishes and its results stay when Android replaces the Activity. They
 * hold the application, never an Activity, and are never saved: process death still forgets
 * them. The open step and its origin ride the back stack ([NavPageState]).
 */
internal class RetainedSearch(
    /** The face-discovery owner these ports ask; another owner gets its own sessions. */
    val host: Any,
    val facePort: FaceSearchPort,
    val face: FaceSearchSession,
    val similar: FindSimilarSession
) {
    /** Blocking (IO): results follow the library, or go when photo access or face discovery did. */
    fun revalidate() {
        face.revalidate()
        similar.revalidate()
    }

    /** A new Activity draws the kept results at the place they had. */
    fun rehostGrids() {
        face.rehostResultsGrid()
        similar.rehostResultsGrid()
    }

    fun clear() {
        face.clear()
        similar.clear()
    }
}

/**
 * The sessions of this ViewModel. Every call they make reads the live Android grant, the
 * current publication and the live Hidden set, so nothing depends on the frame of an
 * Activity that is gone.
 */
internal fun GalleryViewModel.retainedSearch(host: PeopleDiscoveryHost): RetainedSearch {
    rotation.results?.let { kept ->
        if (kept.host === host) return kept
        kept.clear()
    }
    val app = getApplication<Application>()
    val access = { readGalleryMediaGrant(app).takeIf { publishedInventory.value.showable(it) } }
    val facePort = host.faceSearchPort(access) {
        val grant = readGalleryMediaGrant(app)
        publishedInventory.value.takeIf { it.showable(grant) }?.epoch?.toString()
    }
    val similarPort = AppFindSimilarPort(app, facePort) { epoch -> visualSearchSource(host, epoch) }
    return RetainedSearch(host, facePort, FaceSearchSession(facePort, ::searchRows, library = ::searchedLibrary),
        FindSimilarSession(similarPort, ::searchRows, library = ::searchedLibrary)).also { rotation.results = it }
}

/** On IO: the photos behind [uris] that ATLAS may show now; one pass over the permission-gated, unhidden list. */
internal fun GalleryViewModel.searchRows(uris: Set<String>): Map<String, MediaRecord> {
    val hidden = hiddenLive.keys.value ?: return emptyMap()
    return publishedInventory.value.displayItems(readGalleryMediaGrant(getApplication()))
        .filter { it.uri in uris && HiddenMedia.isVisibleToAtlas(it, hidden) }
        .associateBy { it.uri }
}

/** Another library, Hidden set or access is another value; the lists themselves are compared by identity. */
internal fun GalleryViewModel.searchedLibrary(): Any =
    Triple(CatalogSourceKey(publishedInventory.value.items), hiddenLive.keys.value?.let(::CatalogSourceKey),
        readGalleryMediaGrant(getApplication()).takeIf { publishedInventory.value.showable(it) })

/**
 * A tap on [record] in found photos may open the viewer on [items], the list as its grid shows it: they
 * are still the results ([holds]) and none was hidden since. It runs on the main thread, so it goes
 * through the list and never compares photos with each other (#177: 5,000 results froze that tap).
 */
internal fun mayOpenResults(
    items: List<MediaRecord>, record: MediaRecord, hidden: Set<String>, holds: (List<MediaRecord>) -> Boolean
): Boolean = items.any { it.uri == record.uri } &&
    items.all { HiddenMedia.isVisibleToAtlas(it, hidden) } && holds(items)

/** Why an open search ended by itself: what it was opened on against what is there now. */
internal fun RotationRoutes.logSearchClosed(
    at: String, grants: GalleryMediaGrant, published: GalleryPublishedInventory
) {
    val gate = resultGate ?: return
    Log.i("ATLAS_SEARCH", "search closed at=$at opened_grant=${gate.grants} opened_epoch=${gate.epoch} " +
        "grant=$grants epoch=${published.epoch} from_cache=${published.fromCache} " +
        "showable=${published.showable(grants)}")
}

/** Closes both search steps on every stack entry and forgets their results. */
internal fun GalleryViewModel.closeRetainedSearch() {
    settleNav()
    navBase.value = navBase.value.mapEntries { it.withoutSearch() }
    rotation.clearResults()
}

/** Closes "Whose face?" for a photo whose [HiddenMedia] key was hidden just now; the chooser under it stays. */
internal fun GalleryViewModel.closeFacePickersOf(hidden: Collection<String>) {
    settleNav()
    navBase.value = navBase.value.mapEntries { entry ->
        val pick = entry.faceStep as? FaceSearchStep.PickFace
        when {
            pick == null || HiddenMedia.keyOf(pick.photo) !in hidden -> entry
            pick.fromChooser -> entry.copy(faceStep = FaceSearchStep.ChooseReference)
            else -> entry.copy(faceStep = null, faceOrigin = null)
        }
    }
}

/**
 * Keeps [RotationRoutes.resultGate] equal to the grant and publication the open search was
 * last checked on, which is what the next Activity compares ([GalleryViewModel.adoptNavHost]).
 *
 * While the Activity lives, a changed grant closes the step and says so. KEEP-2 (#2266): the results
 * follow a newer library or Hidden set on the same grant: a photo that left goes, the others stay.
 */
@Composable
internal fun SearchRetentionFence(
    vm: GalleryViewModel,
    search: RetainedSearch,
    grants: GalleryMediaGrant,
    published: GalleryPublishedInventory,
    searchGrant: String?,
    hostVersion: Long
) {
    // Read here, not in the caller's frame: this composable skips when its arguments are the same.
    val open by remember(vm) {
        derivedStateOf { vm.navView.value.pages.any { it.pageState.holdsSearch } }
    }
    val searchOpen = open
    SideEffect {
        vm.rotation.trackResults(searchOpen, grants, published.epoch, published.showable(grants))
    }
    // A revoke drops results at once; a new publication, face epoch or Hidden set updates them.
    val hidden by vm.hiddenLive.keys.collectAsState()
    LaunchedEffect(search, searchGrant, hostVersion, hidden?.let(::CatalogSourceKey)) {
        withContext(Dispatchers.IO) { search.revalidate() }
    }
    LaunchedEffect(search, grants, published.epoch, published.fromCache) {
        when (vm.rotation.resultsFence(grants, published.epoch, published.showable(grants))) {
            RotationRoutes.ResultsFence.KEEP -> Unit
            RotationRoutes.ResultsFence.CLOSE -> {
                vm.rotation.logSearchClosed("live", grants, published)
                vm.closeRetainedSearch()
                vm.rotation.searchEnded = true
            }
            RotationRoutes.ResultsFence.RECHECK -> {
                // Only once nothing that left the library is in them may the gate move on.
                withContext(Dispatchers.IO) { search.revalidate() }
                vm.rotation.resultsRechecked(grants, published.epoch)
            }
        }
    }
}

/**
 * Back from Find similar, or from a face search whose browsing list is still being sorted: the
 * photo it started from. On the very list it was opened in while that list is on screen; otherwise,
 * also after a rotation built new lists, on that same list as the [library] has it now: without the
 * photos that left and with the current record of the others, so an edit or a new favourite shows.
 * The photo itself goes by the rules of face search (#1935). [library] is the current, granted and
 * unhidden catalogue, or null when the grant or publication is not current.
 *
 * Reads the whole library once: off the main thread.
 */
internal fun resolveSearchOriginReturn(
    origin: Pair<List<MediaRecord>, String>,
    library: List<MediaRecord>?,
    hidden: Set<String>?,
    checkpoint: () -> Unit = {}
): Pair<List<MediaRecord>, String>? {
    if (library == null || hidden == null) return null
    val wanted = origin.first.mapTo(HashSet(origin.first.size * 2)) { it.uri }
    val live = HashMap<String, MediaRecord>(wanted.size * 2)
    for ((index, record) in library.withIndex()) {
        if ((index and 511) == 0) checkpoint()
        if (record.uri in wanted) live[record.uri] = record
    }
    val list = origin.first.mapNotNull { live[it.uri] }
    return resolveFaceOriginReturn(origin, list, hidden, authorized = true)
}

/**
 * Reopens the viewer on the photo a closed search started from. [pending] is cleared once this
 * is answered, or when the screen goes on to something else first.
 */
@Composable
internal fun SearchOriginReturn(
    pending: Pair<List<MediaRecord>, String>,
    browsing: List<MediaRecord>,
    library: () -> List<MediaRecord>?,
    hidden: Set<String>?,
    onHandled: () -> Unit,
    onOpen: (List<MediaRecord>, String) -> Unit
) {
    val currentLibrary by rememberUpdatedState(library)
    val handled by rememberUpdatedState(onHandled)
    val open by rememberUpdatedState(onOpen)
    LaunchedEffect(pending) {
        try {
            val source = currentLibrary()
            val target = if (source != null && hidden != null && pending.first === browsing) pending
                else withContext(Dispatchers.Default) {
                    resolveSearchOriginReturn(pending, source, hidden) { ensureActive() }
                }
            // The grant, the publication and the Hidden set are all part of the source's identity.
            if (target != null && currentLibrary() === source) open(target.first, target.second)
        } finally {
            handled()
        }
    }
}
