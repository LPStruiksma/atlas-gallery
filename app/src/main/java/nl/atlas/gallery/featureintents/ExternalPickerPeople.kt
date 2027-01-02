package nl.atlas.gallery.featureintents

import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.FaceCropPreview
import nl.atlas.gallery.GalleryMediaGrant
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PeopleDiscoveryHost
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.peopleHomeAlbumsForGrant
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.scopedNamedMatches
import nl.atlas.gallery.rememberPeopleDiscovery

/** Test tags for the picker's People tab (#1477). */
internal object ExternalPickerPeopleTags {
    const val TAB = "atlas-picker-tab-people"
    const val LIST = "atlas-picker-people"
    const val EMPTY = "atlas-picker-people-empty"
    const val PERSON_BACK = "atlas-picker-person-back"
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
    /**
     * Content URIs of [key]'s photos and videos under the live grant; null fails closed.
     * Blocking: call on IO. May throw; the caller logs and shows the full reason.
     */
    val mediaUris: (key: String) -> Set<String>?,
    val avatar: @Composable (PickerPerson, Modifier) -> Unit,
    /** Changes whenever People publishes (new matches, merges): an open person re-reads its media. */
    val revision: Long = 0L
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

/**
 * One read of a person's media for the picker grid. A thrown read is logged
 * with its full stack trace and returned as [failure] (the exception's own
 * text), so the grid fails closed but says why instead of "nothing here".
 */
internal class PickerPersonRead(val items: List<MediaRecord>, val failure: String?)

internal fun readPickerPersonMedia(
    offered: List<MediaRecord>, key: String, mediaUris: (String) -> Set<String>?
): PickerPersonRead = try {
    val uris = mediaUris(key)
    if (uris == null) {
        android.util.Log.w(PICKER_PEOPLE_LOG, "personAlbumUris returned null for the open person " +
            "(People scope not current for this grant); showing nothing")
    }
    PickerPersonRead(pickerPersonMedia(offered, uris), null)
} catch (stopped: kotlinx.coroutines.CancellationException) {
    throw stopped
} catch (failure: Exception) {
    android.util.Log.w(PICKER_PEOPLE_LOG, "Reading the open person's media failed", failure)
    PickerPersonRead(emptyList(), failure.toString())
}

internal const val PICKER_PEOPLE_LOG = "ATLAS_PICKER_PEOPLE"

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
    val revision by host.changes.collectAsState()
    val status = discovery.status
    val summary = status?.people
    val epoch = status?.displayEpoch
    return remember(host, grant, summary, epoch, status == null, status?.peoplePending, revision) {
        val people = when {
            status == null -> null
            summary == null -> if (status.peoplePending) null else emptyList()
            else -> pickerPeopleFor(summary, epoch)
        }
        PickerPeople(
            people = people,
            available = status != null && (summary != null || status.peoplePending),
            mediaUris = { key -> host.personAlbumUris(grant, PersonKey(key)) },
            revision = revision,
            avatar = { person, modifier ->
                val face = person.coverFaceUid
                Box(modifier.clip(RoundedCornerShape(AtlasSpace.CoverCorner)).background(MaterialTheme.colorScheme.surfaceVariant)) {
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
 * The People page: portraits with a name, as the albums beside it, and the header's search.
 * Tapping a person opens their photos in the picker grid.
 */
@Composable
internal fun PickerPeopleList(
    title: String,
    people: List<PickerPerson>?,
    available: Boolean,
    search: ScopedSearchState,
    onOpen: (PickerPerson) -> Unit,
    onCancel: () -> Unit,
    avatar: @Composable (PickerPerson, Modifier) -> Unit
) {
    if (people == null || !available || people.isEmpty()) {
        Column(Modifier.fillMaxSize()) {
            PickerHeader(title, onCancel)
            if (people == null) AtlasGalleryLoading(bottomInset = 0.dp)
            else AtlasEmptyState(
                title = "No people yet",
                explanation = "Name people in Atlas under People, then choose photos by person here.",
                bottomInset = 0.dp,
                modifier = Modifier.testTag(ExternalPickerPeopleTags.EMPTY)
            )
        }
        return
    }
    val shown = remember(people, search.query) { pickerPeopleMatching(people, search.query) }
    PickerCoverGrid(ExternalPickerPeopleTags.LIST, header = {
        PickerHeader(title, onCancel) {
            PickerSearch(search, if (shown.isEmpty()) "No one called “${search.query.trim()}”" else null)
        }
    }) {
        items(shown, key = { it.key }) { person ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(AtlasSpace.CoverCorner))
                .clickable(role = Role.Button, onClickLabel = "Show photos") { onOpen(person) }
                .testTag(ExternalPickerPeopleTags.row(person.key))) {
                avatar(person, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(AtlasSpace.CoverCorner)))
                Text(person.name, Modifier.padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
