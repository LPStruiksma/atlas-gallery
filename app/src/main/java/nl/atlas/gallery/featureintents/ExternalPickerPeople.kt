package nl.atlas.gallery.featureintents

import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.FaceCropPreview
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.peopleHomeAlbumsForGrant
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.scopedNamedMatches
import nl.atlas.gallery.rememberPeopleDiscovery

/** Test tags for the picker's People tab (#1477). */
internal object ExternalPickerPeopleTags {
    const val TAB = "atlas-picker-tab-people"
    const val LIST = "atlas-picker-people"
    const val EMPTY = "atlas-picker-people-empty"
    const val NO_MATCH = "atlas-picker-people-no-match"
    const val PERSON_BACK = "atlas-picker-person-back"
    const val PERSON_TITLE = "atlas-picker-person-title"
    const val PERSON_EMPTY = "atlas-picker-person-empty"
    fun row(key: String) = "atlas-picker-person-$key"
}

/** One named, visible person the picker may offer; never a hidden one. */
@Immutable
internal data class PickerPerson(val key: String, val name: String, val coverFaceUid: String? = null)

/**
 * What the People tab can show right now. [people] is null while People is
 * still loading; [available] is false when face discovery is off or has no
 * readable People yet (then the tab explains where people come from).
 */
@Immutable
internal class PickerPeople(
    val people: List<PickerPerson>?,
    val available: Boolean,
    /** Content URIs of [key]'s photos and videos under the live grant; null fails closed. Blocking: call on IO. */
    val mediaUris: (key: String) -> Set<String>?,
    val avatar: @Composable (PickerPerson, Modifier) -> Unit
) {
    companion object {
        /** An instrumented test installs synthetic People; app code never sets it. */
        @VisibleForTesting
        @Volatile
        internal var replaceForTest: PickerPeople? = null
    }
}

/**
 * #1477: the same named People list as Search and People home, under the
 * same grant. [PeopleHomeSummary] never holds a hidden person, so hidden
 * people stay out of the picker exactly as they stay out of Search.
 */
internal fun pickerPeopleFor(summary: PeopleHomeSummary?, epoch: String?): List<PickerPerson> =
    peopleHomeAlbumsForGrant(summary, epoch, summary?.sourceGeneration).map { entry ->
        PickerPerson(entry.person.value, entry.name, summary?.people?.get(entry.person)?.coverFaceUid)
    }

/** Accent- and case-insensitive name filter shared with Search; keeps the incoming order. */
internal fun pickerPeopleMatching(people: List<PickerPerson>, query: String): List<PickerPerson> =
    scopedNamedMatches(people, query) { it.name }

/** A person route only stays open while that person is still offered (renamed, hidden or removed closes it). */
internal fun pickerVisiblePerson(key: String?, people: List<PickerPerson>?): PickerPerson? =
    key?.let { k -> people?.firstOrNull { it.key == k } }

/** The offered items (already kind- and hidden-album-filtered) that hold the person, in offer order. */
internal fun pickerPersonMedia(offered: List<MediaRecord>, uris: Set<String>?): List<MediaRecord> =
    if (uris.isNullOrEmpty()) emptyList() else offered.filter { it.uri in uris }

@Composable
internal fun rememberPickerPeople(grants: GalleryMediaGrant, published: nl.atlas.gallery.GalleryPublishedInventory): PickerPeople {
    PickerPeople.replaceForTest?.let { return it }
    val context = androidx.compose.ui.platform.LocalContext.current
    val host = remember(context) { PeopleDiscoveryHost.forApp(context) }
    // The same grant token and inventory the library binds People to.
    val grant = if (published.showable(grants) && published.epoch >= 0L) published.epoch.toString() else null
    val discovery = rememberPeopleDiscovery(host, grant, published.displayItems(grants))
    val status = discovery.status
    val summary = status?.people
    val epoch = status?.displayEpoch
    return remember(host, grant, summary, epoch, status == null, status?.peoplePending) {
        val people = when {
            status == null -> null
            summary == null -> if (status.peoplePending) null else emptyList()
            else -> pickerPeopleFor(summary, epoch)
        }
        PickerPeople(
            people = people,
            available = status != null && (summary != null || status.peoplePending),
            mediaUris = { key -> runCatching { host.personAlbumUris(grant, PersonKey(key)) }.getOrNull() },
            avatar = { person, modifier ->
                val face = person.coverFaceUid
                Box(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    if (face != null) {
                        FaceCropPreview(host, epoch, face, person.name,
                            imageModifier = Modifier.fillMaxSize(),
                            fallback = { PersonFallback() })
                    } else PersonFallback()
                }
            }
        )
    }
}

@Composable
private fun PersonFallback() {
    Icon(Icons.Filled.Person, null, Modifier.fillMaxSize().padding(8.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * The People tab: the shared Atlas search field over named people, then one
 * row per person. Tapping a person opens their photos in the picker grid.
 */
@Composable
internal fun PickerPeopleList(
    people: List<PickerPerson>?,
    available: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpen: (PickerPerson) -> Unit,
    avatar: @Composable (PickerPerson, Modifier) -> Unit
) {
    when {
        people == null -> AtlasGalleryLoading(bottomInset = 0.dp)
        !available || people.isEmpty() -> AtlasEmptyState(
            title = "No people yet",
            explanation = "Name people in Atlas under People, then choose photos by person here.",
            bottomInset = 0.dp,
            modifier = Modifier.testTag(ExternalPickerPeopleTags.EMPTY)
        )
        else -> Column(Modifier.fillMaxSize()) {
            AtlasSearch(
                query = query,
                onQueryChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                initialExpanded = true,
                persistentInline = true,
                showScopeChips = false
            )
            val shown = remember(people, query) { pickerPeopleMatching(people, query) }
            if (shown.isEmpty()) {
                Text("No one called \"${query.trim()}\"",
                    Modifier.fillMaxWidth().padding(20.dp).testTag(ExternalPickerPeopleTags.NO_MATCH),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(Modifier.fillMaxSize().testTag(ExternalPickerPeopleTags.LIST)) {
                    items(shown, key = { it.key }) { person ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                                .clickable(role = Role.Button, onClickLabel = "Show photos") { onOpen(person) }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .testTag(ExternalPickerPeopleTags.row(person.key)),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            avatar(person, Modifier.size(48.dp))
                            Text(person.name, Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
