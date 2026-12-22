package nl.atlas.gallery

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featuresearch.face.FaceSearchPort
import nl.atlas.gallery.featuresearch.face.FaceSearchSession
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
    /** Blocking (IO): drop results whose publication or face scope is gone. */
    fun revalidate() {
        face.revalidate()
        similar.revalidate()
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
    val facePort = host.faceSearchPort {
        val grant = readGalleryMediaGrant(app)
        publishedInventory.value.takeIf { it.showable(grant) }?.epoch?.toString()
    }
    val records = { uris: Set<String> ->
        // On IO: one pass over the permission-gated, unhidden gallery list.
        val hidden = hiddenLive.keys.value
        if (hidden == null) emptyMap()
        else publishedInventory.value.displayItems(readGalleryMediaGrant(app))
            .filter { it.uri in uris && HiddenMedia.isVisibleToAtlas(it, hidden) }
            .associateBy { it.uri }
    }
    val similarPort = AppFindSimilarPort(app, facePort) { epoch -> visualSearchSource(host, epoch) }
    return RetainedSearch(host, facePort, FaceSearchSession(facePort, records),
        FindSimilarSession(similarPort, records)).also { rotation.results = it }
}

/** Closes both search steps on every stack entry and forgets their results. */
internal fun GalleryViewModel.closeRetainedSearch() {
    settleNav()
    navBase.value = navBase.value.mapEntries { it.withoutSearch() }
    rotation.clearResults()
}

/**
 * Keeps [RotationRoutes.resultGate] equal to the grant and publication the open search was
 * last checked on, which is what the next Activity compares ([GalleryViewModel.adoptNavHost]).
 *
 * While the Activity lives, a newer library on the same grant drops stale results (the step
 * stays and says so, and Back still finds its photo, #1935); a changed grant closes the step.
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
    // A revoke, a new face epoch or a new publication drops results at once.
    LaunchedEffect(search, searchGrant, hostVersion) {
        withContext(Dispatchers.IO) { search.revalidate() }
    }
    LaunchedEffect(search, grants, published.epoch, published.fromCache) {
        when (vm.rotation.resultsFence(grants, published.epoch, published.showable(grants))) {
            RotationRoutes.ResultsFence.KEEP -> Unit
            RotationRoutes.ResultsFence.CLOSE -> vm.closeRetainedSearch()
            RotationRoutes.ResultsFence.RECHECK -> {
                // Only once nothing from the older publication is left may the gate move on.
                withContext(Dispatchers.IO) { search.revalidate() }
                vm.rotation.resultsRechecked(grants, published.epoch)
            }
        }
    }
}

/**
 * True while every photo of the list a search was opened from is still in [current], and the
 * photo it started on is one of them. One indexed pass, not one scan per row (up to 150k).
 */
internal fun rotationOriginStillAuthorized(
    origin: Pair<List<MediaRecord>, String>, current: List<MediaRecord>
): Boolean = origin.first.any { it.uri == origin.second } &&
    stillInLibrary(origin.first, current) === origin.first

/**
 * Back from Find similar: the photo it started from. On the very list it was opened in while
 * that list is still whole, also after a rotation built new lists; otherwise on the live
 * [browsing] list, by the rules face search uses (#1935). [library] is the current, granted
 * and unhidden catalogue, or null when the grant or publication is not current.
 */
internal fun resolveSimilarOriginReturn(
    origin: Pair<List<MediaRecord>, String>,
    library: List<MediaRecord>?,
    browsing: List<MediaRecord>,
    hidden: Set<String>?
): Pair<List<MediaRecord>, String>? = when {
    library == null || hidden == null -> null
    origin.first === browsing || rotationOriginStillAuthorized(origin, library) -> origin
    else -> resolveFaceOriginReturn(origin, browsing, hidden, authorized = true)
}
