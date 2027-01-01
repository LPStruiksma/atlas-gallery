package nl.atlas.gallery

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.featureplaces.PlaceAtlas
import nl.atlas.gallery.featureplaces.SameSpotService
import nl.atlas.gallery.featureplaces.hasMediaLocationAccess
import nl.atlas.gallery.featuresearch.PlacesKnown
import nl.atlas.gallery.featuresearch.SearchPlaces

/**
 * PLACE-SEARCH (#2553): the places the library has photos of, kept up while Atlas runs once a search was
 * opened. The positions come from the reading the viewer and Stories share ([SameSpotService]).
 */
internal class LibraryPlaces(
    private val spots: SameSpotService,
    val hasAccess: () -> Boolean,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    /** While positions are still being read the places are not counted again sooner than this. */
    private val againMillis: Long = 10_000,
    private val open: () -> InputStream
) {
    val places = MutableStateFlow(SearchPlaces.unknown(PlacesKnown.Starting))
    /** Somebody has searched: opening Atlas alone reads nothing. */
    val wanted = MutableStateFlow(false)

    /** Keeps [places] true for [library] until it is cancelled. */
    suspend fun follow(library: List<MediaRecord>) {
        if (!hasAccess()) {
            places.value = SearchPlaces.unknown(PlacesKnown.NoAccess)
            return
        }
        if (library.isEmpty()) return
        spots.prepareIfIdle(library)
        // The list of the world's places is large: it stays only as long as it is asked again and again.
        var atlas: PlaceAtlas? = null
        while (true) {
            val revision = spots.revision.value
            val reading = spots.reading.value
            try {
                withContext(worker) {
                    val known = atlas ?: open().use(PlaceAtlas::decode)
                    atlas = known.takeIf { reading != null }
                    places.value = SearchPlaces.of(library, known,
                        reading?.let { PlacesKnown.Reading(it.read, it.total) } ?: PlacesKnown.All,
                        checkpoint = { ensureActive() }, locate = spots::knownPlace)
                }
            } catch (failure: IOException) {
                Log.e(TAG, "The list of places cannot be read", failure)
                places.value = SearchPlaces.unknown(PlacesKnown.All)
                return
            }
            if (reading != null) withTimeoutOrNull(againMillis) { spots.reading.first { it == null } }
            combine(spots.revision, spots.reading) { at, now -> at != revision || (now == null) != (reading == null) }.first { it }
        }
    }

    companion object {
        private const val TAG = "AtlasPlaces"
        @Volatile private var shared: LibraryPlaces? = null

        /** An evidence test shows places without the permission, which would stay with all tests after it. */
        internal fun replaceForTest(places: LibraryPlaces?) { shared = places }

        fun of(context: Context): LibraryPlaces = shared ?: synchronized(this) {
            shared ?: context.applicationContext.let { app ->
                LibraryPlaces(SameSpotService.create(app), { hasMediaLocationAccess(app) }) { app.assets.open(PlaceAtlas.ASSET) }
            }.also { shared = it }
        }
    }
}

/** The places of [library] as far as they are known; reading them starts with the first search. */
@Composable
internal fun rememberSearchPlaces(library: List<MediaRecord>, searching: Boolean): SearchPlaces {
    val context = LocalContext.current
    val places = remember(context) { LibraryPlaces.of(context) }
    WantSearchPlaces(searching)
    val wanted by places.wanted.collectAsState()
    // Android's own question and its Settings page both lie over Atlas: coming back is when it may differ.
    var answers by remember(places) { mutableIntStateOf(0) }
    LifecycleResumeEffect(places) {
        if (places.hasAccess() == (places.places.value.known == PlacesKnown.NoAccess)) answers++
        onPauseOrDispose { }
    }
    LaunchedEffect(places, wanted, answers, CatalogSourceKey(library)) { if (wanted) places.follow(library) }
    return places.places.collectAsState().value
}

/** A search is open somewhere: Atlas looks where the photos are from. */
@Composable
internal fun WantSearchPlaces(searching: Boolean) {
    val context = LocalContext.current
    LaunchedEffect(searching) { if (searching) LibraryPlaces.of(context).wanted.value = true }
}
