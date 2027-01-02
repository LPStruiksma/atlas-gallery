package nl.atlas.gallery

import android.os.Process
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import java.time.ZoneId
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.toDurableFaceKey
import nl.atlas.gallery.featureface.toFaceVisibleMedia
import nl.atlas.gallery.featuregrid.DAY_HERO_MIN_PHOTOS
import nl.atlas.gallery.featuregrid.DayHero
import nl.atlas.gallery.featuregrid.DayHeroes
import nl.atlas.gallery.featuregrid.HeroFace
import nl.atlas.gallery.featuregrid.bestHero
import nl.atlas.gallery.featuregrid.epochDayOrNull
import nl.atlas.gallery.featuregrid.heroCandidates
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featurepersistence.IndexedMedia

/*
 * EDITORIAL-1 (#2028): chooses the photo that opens each big day in Pictures, once per run of the
 * app and after the page has come to rest. Rules: featuregrid/DayHeroes.kt.
 */

/** What the day page finds out about its days, one thing at a time. */
internal val dayPagesWorker = Executors.newSingleThreadExecutor { task ->
    Thread({
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        task.run()
    }, "atlas-day-pages")
}.asCoroutineDispatcher()

/** How long Pictures stands before the choosing starts; tests shorten it. */
internal var dayHeroesWaitMillis = 5_000L

/** Photos whose faces are read together: one short read of the faces. */
private const val FACES_AT_ONCE = 400

/**
 * The heroes of the big days in [items], which are in the order of a page by day.
 * [facesOf] gives the faces of some photos by photo id.
 */
internal suspend fun chooseDayHeroes(
    items: List<MediaRecord>, dateOf: (MediaRecord) -> Long, zone: ZoneId,
    facesOf: suspend (List<MediaRecord>) -> Map<Long, List<HeroFace>>
): List<DayHero> {
    val job = currentCoroutineContext()
    val out = ArrayList<DayHero>()
    val waiting = ArrayList<List<MediaRecord>>()
    suspend fun choose() {
        while (ThumbnailPipeline.gridScrolling) delay(120L)
        val faces = facesOf(waiting.flatten())
        for (day in waiting) bestHero(day) { faces[it.id].orEmpty() }?.let(out::add)
        waiting.clear()
    }
    var start = 0
    while (start < items.size) {
        job.ensureActive()
        val day = epochDayOrNull(dateOf(items[start]), zone)
        var end = start + 1
        while (end < items.size && epochDayOrNull(dateOf(items[end]), zone) == day) end++
        if (day != null && end - start >= DAY_HERO_MIN_PHOTOS) {
            val photos = items.subList(start, end)
            if (photos.count { !it.isVideo } >= DAY_HERO_MIN_PHOTOS) waiting.add(heroCandidates(photos))
            if (waiting.sumOf { it.size } >= FACES_AT_ONCE) choose()
        }
        start = end
    }
    if (waiting.isNotEmpty()) choose()
    return out
}

/** The faces People found on [photos], by photo id; nothing while People is off. Waits for People to follow the library. */
private suspend fun PeopleDiscoveryHost.heroFaces(grant: () -> String, photos: List<MediaRecord>): Map<Long, List<HeroFace>> {
    val keys = photos.mapNotNull { record ->
        try { record.toFaceVisibleMedia(editorRevision = 0L).toDurableFaceKey() to record.id }
        catch (_: IllegalArgumentException) { null } // Not a photo People can know.
    }
    val idOf = keys.associate { (key, id) -> IndexedMedia(key.canonicalMediaKey, key.sourceRevision) to id }
    return readWhenPeopleFollows(keepWaiting = true) { photoFaces(grant(), idOf.keys) }.orEmpty().mapKeys { (media, _) -> idOf.getValue(media) }
}

/**
 * Chooses for the next start of the app. [items] is Pictures by day, newest or oldest first, of the
 * gallery's [publicationEpoch]; null while it is not whole.
 */
@Composable
internal fun KeepDayHeroes(items: List<MediaRecord>?, dateOf: ((MediaRecord) -> Long)?, zone: ZoneId,
                           publicationEpoch: Long) {
    val context = LocalContext.current
    val date by rememberUpdatedState(dateOf)
    val publication by rememberUpdatedState(publicationEpoch)
    LaunchedEffect(items, zone) {
        val heroes = DayHeroes.forApp(context)
        val dateNow = date
        if (items == null || dateNow == null || heroes.chosen) return@LaunchedEffect
        withContext(dayPagesWorker) {
            delay(dayHeroesWaitMillis)
            if (galleryPhotoGrantToken(context) == null) {
                heroes.clear()
                return@withContext
            }
            val people = PeopleDiscoveryHost.forApp(context)
            try {
                val began = System.nanoTime()
                val found = chooseDayHeroes(items, dateNow, zone) { photos -> people.heroFaces({ publication.toString() }, photos) }
                heroes.keep(found)
                Log.i("AtlasDayHeroes", "chosen days=${found.size} with_faces=${found.count { it.focusY != null }} " +
                    "photos=${items.size} ms=${(System.nanoTime() - began) / 1_000_000}")
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (failure: Exception) {
                Log.w("AtlasDayHeroes", "choosing failed; the days open as before", failure)
            }
        }
    }
}
