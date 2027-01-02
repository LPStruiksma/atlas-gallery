package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeopleui.peopleHomeAlbumsForGrant
import nl.atlas.gallery.featurepeople.groups.PersonGroupsRead
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchPeople
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.knows
import nl.atlas.gallery.featuresearch.needed
import nl.atlas.gallery.featuresearch.personSearchLabel
import nl.atlas.gallery.featuresearch.whyNothing
import nl.atlas.gallery.featuresearch.withGroupPhotos
import nl.atlas.gallery.featuresearch.withPlacePhotos

/**
 * The people a search can name: those who have a name in Atlas under the current photo access, with
 * what their names, roles and associations mean (#554, GROUPS-1C #2519).
 */
@Stable
internal class SearchTabPeople(
    /** Each with the face on their portrait. */
    val faces: List<Pair<SearchPerson, NativeFaceObservationId?>>,
    val words: SearchPeople,
    val photoCounts: Map<String, Int>
) {
    val named: List<SearchPerson> get() = words.named
    private val covers = faces.associate { (person, face) -> person.key to face }

    @Composable
    fun Face(host: PeopleDiscoveryHost, epoch: String?, person: SearchPerson) {
        val face = covers[person.key]
        val nobody = @Composable { Icon(Icons.Filled.Person, null, Modifier.fillMaxSize().padding(6.dp)) }
        if (face == null) nobody() else FaceCropPreview(host, epoch, face.localHex, person.name,
            imageModifier = Modifier.fillMaxSize(), fallback = nobody)
    }

    /** What an empty result says: the search that found nothing, or which of its words means nobody any more. */
    fun nothingFor(facets: LocalSearchFacets): String = words.whyNothing(facets)
        ?: personSearchLabel(named, facets, words).let { if (it.isEmpty()) "No results" else "No results for \u201C$it\u201D" }
}

@Composable
internal fun rememberSearchTabPeople(
    host: PeopleDiscoveryHost, people: PeopleHomeSummary?, epoch: String?,
    /** #2553: every photo and video there is, for the places they are from; [searching] on the Search tab. */
    library: List<MediaRecord>, searching: Boolean
): SearchTabPeople {
    val places = rememberSearchPlaces(library, searching)
    val groups by host.personGroups.state.collectAsState()
    LaunchedEffect(host) { withContext(Dispatchers.IO) { host.personGroups.load() } }
    val faces = remember(people, epoch) {
        peopleHomeAlbumsForGrant(people, epoch, people?.sourceGeneration).map { entry ->
            val cover = people?.people?.get(entry.person)?.coverFaceUid
                ?.let { uid -> runCatching { NativeFaceObservationId(uid) }.getOrNull() }
            SearchPerson(entry.person.value, entry.name) to cover
        }
    }
    // The people as they were called and grouped last: a running scan only counts photos anew.
    val named = remember(faces.map { it.first }) { faces.map { it.first } }
    val called = remember(named, groups) {
        SearchPeople(named, (groups as? PersonGroupsRead.Ready)?.groups, groups is PersonGroupsRead.Unreadable)
    }
    val words = remember(called, places) { called.with(places) }
    return remember(faces, words, people, epoch) {
        SearchTabPeople(faces, words, people?.people?.entries?.associate { it.key.value to it.value.photoCount }.orEmpty())
    }
}

/** The photos of every person [facets] chose and of each chosen group; null while People is being read. */
@Composable
internal fun rememberSearchPeopleUris(
    host: PeopleDiscoveryHost, grant: String?, facets: LocalSearchFacets, words: SearchPeople, people: PeopleHomeSummary?
): Map<String, Set<String>>? {
    val needed = remember(facets.nativePersonKeys, facets.excludedNativePersonKeys, facets.groupIds, words) { words.needed(facets) }
    val photos = rememberNativePersonUris(host, grant, needed, people)
    return remember(photos, facets.groupIds, facets.placeIds, words) {
        photos?.takeIf { words.knows(facets) }?.let { words.withPlacePhotos(words.withGroupPhotos(it, facets.groupIds), facets) }
    }
}
