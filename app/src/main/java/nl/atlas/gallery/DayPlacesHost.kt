package nl.atlas.gallery

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuregrid.epochDayOrNull
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featureplaces.DayPlaceTable
import nl.atlas.gallery.featureplaces.DayPlaces
import nl.atlas.gallery.featureplaces.PlaceAtlas
import nl.atlas.gallery.featureplaces.SameSpotCoordinate
import nl.atlas.gallery.featureplaces.SameSpotService
import nl.atlas.gallery.featureplaces.dayPlaces
import nl.atlas.gallery.featureplaces.hasMediaLocationAccess
import nl.atlas.gallery.featuresearch.placeName

/** About a hundred metres: the photos of one square are one question. */
private const val SPOTS = 1000.0

/**
 * The names of the days of [library], or null when they are those of [stamp] already: then the list of the
 * world's places stays closed. [locate] is where a photo or video was taken, null when that is not known.
 */
internal suspend fun findDayPlaces(
    library: List<MediaRecord>, zone: ZoneId, stamp: Long?,
    locate: (MediaRecord) -> SameSpotCoordinate?, open: () -> InputStream
): DayPlaceTable? {
    val job = currentCoroutineContext()
    val days = HashMap<Long, ArrayList<Long>>()
    var next = 1L
    library.forEachIndexed { at, record ->
        if ((at and 1023) == 0) job.ensureActive()
        val spot = locate(record) ?: return@forEachIndexed
        val day = epochDayOrNull(record.takenAtMillis, zone) ?: return@forEachIndexed
        val position = Math.round(spot.latitude * SPOTS) * 1_000_000 + Math.round(spot.longitude * SPOTS)
        days.getOrPut(day) { ArrayList() }.add(position)
        next = (next * 31 + day) * 31 + position
    }
    if (next == stamp) return null
    if (days.isEmpty()) return DayPlaceTable(next, emptyMap())
    val atlas = open().use(PlaceAtlas::decode)
    val spots = HashMap<Long, PlaceAtlas.Spot?>()
    val places = atlas.dayPlaces(days.mapValues { (_, positions) -> positions.map { position ->
        spots.getOrPut(position) {
            job.ensureActive()
            val longitude = Math.floorMod(position + 500_000, 1_000_000L) - 500_000
            atlas.spot((position - longitude) / 1_000_000 / SPOTS, longitude / SPOTS)
        }
    } }) { job.ensureActive() }
    val names = HashMap<Int, String>()
    return DayPlaceTable(next, places.mapValues { (_, place) -> names.getOrPut(place) { placeName(atlas.names(place)) } })
}

/**
 * EDITORIAL-1 (#2569): finds where the days of Pictures were, all of its [library] and not only what a
 * search left on the page, after the page has come to rest and once all
 * positions are read, so that a name never changes while that goes on. Nothing is asked for: without
 * Android's permission to see where photos were taken the days have no names.
 */
@Composable
internal fun KeepDayPlaces(library: List<MediaRecord>?, zone: ZoneId) {
    val context = LocalContext.current
    // The permission is given and taken over Atlas, in a search or in Android's Settings.
    var access by remember(context) { mutableIntStateOf(0) }
    LifecycleResumeEffect(context) {
        access = if (hasMediaLocationAccess(context)) 1 else -1
        onPauseOrDispose { }
    }
    LaunchedEffect(CatalogSourceKey(library.orEmpty()), library == null, zone, access) {
        if (access == 0) return@LaunchedEffect
        val places = DayPlaces.forApp(context)
        withContext(dayPagesWorker) {
            if (access < 0) { places.clear(); return@withContext }
            if (library == null) return@withContext
            delay(dayHeroesWaitMillis)
            val spots = SameSpotService.create(context)
            if (!spots.readAll(library)) return@withContext
            while (ThumbnailPipeline.gridScrolling) delay(120L)
            try {
                val began = System.nanoTime()
                val found = findDayPlaces(library, zone, places.load()?.stamp, spots::knownPlace) {
                    context.assets.open(PlaceAtlas.ASSET) } ?: return@withContext
                places.keep(found)
                Log.i("AtlasDayPlaces", "named days=${found.names.size} photos=${library.size} ms=${(System.nanoTime() - began) / 1_000_000}")
            } catch (failure: IOException) {
                Log.e("AtlasDayPlaces", "the list of places cannot be read; the days have no names", failure)
            }
        }
    }
}
