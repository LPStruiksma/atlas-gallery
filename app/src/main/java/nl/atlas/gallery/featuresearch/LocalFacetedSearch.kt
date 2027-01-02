package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.isKnownFavourite
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featurepeopleui.IndexedFaceCount
import java.util.TimeZone

enum class SearchMediaKind { ALL, PHOTOS, VIDEOS }

/**
 * FIND-COMBO-2 (#1919): how two or more picked people combine. TOGETHER =
 * photos with all of them (the default); EITHER = photos with any of them.
 * One mode for every picked person, reviewed and native alike, in every
 * search bar. Albums stay OR among themselves either way; kinds AND.
 */
enum class SearchPeopleMode { TOGETHER, EITHER }

/** SEARCH-START: exact filters for one-tap Search destinations. */
enum class SearchQuickFacet { FAVOURITES, SCREENSHOTS, THIS_MONTH_EARLIER_YEARS, LARGEST_FILES }

const val MAX_SEARCH_QUERY_CHARS = 160
const val MAX_SEARCH_QUERY_TERMS = 12

/**
 * Keep one character beyond the engine limit. Silently clipping a pasted
 * query to exactly the allowed length could DROP restrictive terms and show
 * broader results than the user asked for. The 161st character preserves the
 * rejected-over-limit state without retaining an unbounded paste in Compose.
 */
fun boundSearchQueryInput(input: String): String =
    input.take(MAX_SEARCH_QUERY_CHARS + 1)

/**
 * MediaStore location, not merely the displayed album name. These two fields
 * must come from the same authorized MediaRecord. An unqualified folder path
 * cannot prove it belongs to a specific external volume.
 */
data class SearchAlbumLocation(val volumeName: String, val relativePath: String) {
    init { require(volumeName.isNotBlank()) }
}

data class LocalSearchFacets(
    val text: String = "",
    /** Existing Search semantics: selected reviewed People jointly occur in the photo. */
    val confirmedPersonIds: Set<Long> = emptySet(),
    val kind: SearchMediaKind = SearchMediaKind.ALL,
    /** Actual relative paths, not folder display names. */
    val albumPaths: Set<String> = emptySet(),
    /** Only when independently bound sidecar total counts are available. */
    val onlyTheseIndexedFaces: Boolean = false,
    /** Precise (provider volume, relative folder) selections. OR within albums. */
    val albumLocations: Set<SearchAlbumLocation> = emptySet(),
    /** Absolute local-calendar interval; null means no date restriction. */
    val dateWindow: SearchDateWindow? = null,
    /**
     * #554: native People the user picked from a name suggestion (opaque
     * PersonKey values). AND: every picked person must be in the photo.
     */
    val nativePersonKeys: Set<String> = emptySet(),
    /** FIND-COMBO: picked people as alternatives, unlike legacy together/face-count. */
    val anyConfirmedPersonIds: Set<Long> = emptySet(),
    /** Native reviewed people as alternatives; resolved only from the current grant. */
    val anyNativePersonKeys: Set<String> = emptySet(),
    /**
     * GROUPS-1C (#2519): words that each stand for several people ([PeopleGroup.id]: a shared first
     * name, a role, an association). A photo with one of them will do; two words are two conditions.
     */
    val groupIds: Set<String> = emptySet(),
    /**
     * PLACE-SEARCH (#2553): the places a photo may be from ([LibraryPlace.id]): one of them will do.
     * Always besides the people, also when those are alternatives.
     */
    val placeIds: Set<String> = emptySet(),
    /** Reserved extension slot, empty until a real category source lands. */
    val categoryIds: Set<String> = emptySet(),
    /** One mutually exclusive quick destination; never emulate it with filename words. */
    val quickFacet: SearchQuickFacet? = null,
    /**
     * #1919: Together/Either for [confirmedPersonIds] + [nativePersonKeys].
     * EITHER keeps the picks in those same sets (so callers resolve native
     * URIs exactly as before) and the engine reads them as alternatives.
     */
    val peopleMode: SearchPeopleMode = SearchPeopleMode.TOGETHER,
    /** Explicit AND facet; only provider-known marked records qualify. */
    val favouritesOnly: Boolean = false,
    /** SAVED-1A (#2363): folders left out, by provider volume and relative folder. */
    val excludedAlbumLocations: Set<SearchAlbumLocation> = emptySet(),
    /** SAVED-1A (#2363): native People left out (opaque PersonKey values). */
    val excludedNativePersonKeys: Set<String> = emptySet()
)

/** Every picked person, both catalogs, both modes. */
fun LocalSearchFacets.pickedPeopleCount(): Int =
    confirmedPersonIds.size + nativePersonKeys.size + groupIds.size +
        anyConfirmedPersonIds.size + anyNativePersonKeys.size

/** The switch only means something with two or more people. */
fun LocalSearchFacets.offersPeopleModeSwitch(): Boolean = pickedPeopleCount() >= 2

/**
 * Either drops "Only these detected faces" (it counts faces for an AND of
 * people and has no Either meaning); never leave it silently ignored.
 */
fun LocalSearchFacets.withPeopleMode(mode: SearchPeopleMode): LocalSearchFacets =
    if (mode == SearchPeopleMode.EITHER) copy(peopleMode = mode, onlyTheseIndexedFaces = false)
    else copy(peopleMode = mode)

/** Below two people the mode resets, so the next pick starts as Together again. */
fun LocalSearchFacets.normalizedPeopleMode(): LocalSearchFacets =
    if (peopleMode == SearchPeopleMode.EITHER && pickedPeopleCount() < 2)
        copy(peopleMode = SearchPeopleMode.TOGETHER) else this

/**
 * The engine's view: in EITHER mode the Together sets join the alternatives.
 * Pure set moves, so the Either maths stays the one already proven in
 * [searchWithFacets] (FIND-COMBO-1).
 */
internal fun LocalSearchFacets.resolvedPeopleMode(): LocalSearchFacets =
    if (peopleMode != SearchPeopleMode.EITHER) this else copy(
        confirmedPersonIds = emptySet(),
        nativePersonKeys = emptySet(),
        groupIds = emptySet(),
        anyConfirmedPersonIds = anyConfirmedPersonIds + confirmedPersonIds,
        anyNativePersonKeys = anyNativePersonKeys + nativePersonKeys + groupIds,
        peopleMode = SearchPeopleMode.TOGETHER
    )

/** Folder-based screenshot evidence, not a filename guess or unbounded substring. */
fun isScreenshotLocation(relativePath: String): Boolean =
    relativePath.trimEnd('/').split('/').any {
        it.equals("Screenshots", ignoreCase = true) || it.equals("Screenshot", ignoreCase = true)
    }

/** A facet is active independently of the entered lexical search words. */
fun LocalSearchFacets.hasActiveFilterFacets(): Boolean =
    confirmedPersonIds.isNotEmpty() || kind != SearchMediaKind.ALL ||
        albumPaths.isNotEmpty() || albumLocations.isNotEmpty() ||
        onlyTheseIndexedFaces || dateWindow != null || nativePersonKeys.isNotEmpty() ||
        anyConfirmedPersonIds.isNotEmpty() || anyNativePersonKeys.isNotEmpty() ||
        groupIds.isNotEmpty() || placeIds.isNotEmpty() || categoryIds.isNotEmpty() || quickFacet != null || favouritesOnly ||
        excludedAlbumLocations.isNotEmpty() || excludedNativePersonKeys.isNotEmpty()

/** Explicit date clear must keep the query and every other chosen facet. */
fun LocalSearchFacets.clearDateFilter(): LocalSearchFacets = copy(dateWindow = null)

/**
 * The user's "clear filters" command is distinct from "reset search".
 * Preserve the complete lexical query verbatim, including any invalid
 * over-limit sentinel (never truncate restrictive words into a broad match).
 * All typed album, reviewed-People, native-People, excluded, face-count, kind
 * and date constraints go.
 */
fun LocalSearchFacets.clearFiltersKeepingQuery(): LocalSearchFacets =
    LocalSearchFacets(text = text)

/**
 * Rebuild on worker thread only. The media source has already been restricted
 * to the current Android permission epoch by I; never pass a stale source.
 */
fun searchWithFacets(
    media: List<MediaRecord>,
    people: List<PersonEntry>,
    filters: LocalSearchFacets,
    /** URI-keyed verified counts: never copy unbound raw imported image-path totals. */
    verifiedFaceCountsByUri: Map<String, IndexedFaceCount> = emptyMap(),
    /** Native permission-scope generation from Lane I; null disallows face totals. */
    currentPermissionEpoch: String? = null,
    /** Lane M full source identity/revision, mapped by authorized URI. */
    currentMediaRevisionsByUri: Map<String, String> = emptyMap(),
    /** Lane M/I must inject the exact provider volume; null denies typed facets. */
    mediaVolumeOf: (MediaRecord) -> String? = { null },
    cancellationCheckpoint: () -> Unit = {},
    /**
     * #554: authorized photo URIs per picked native person, resolved by the
     * caller under the current grant. A picked key without an entry fails
     * closed (no results) rather than ignoring that person. #2519: a chosen group's
     * entry is under its id, the photos of everybody in it, and a chosen place's under its own.
     */
    nativePersonUris: Map<String, Set<String>> = emptyMap(),
    /** Calendar zone for year/month words ("2019", "june"). */
    timeZone: TimeZone = TimeZone.getDefault(),
    /** The largest-file shortcut is a stable top-size selection from the current grant. */
    largestFileFloorBytes: Long? = null
): List<MediaRecord> {
    @Suppress("NAME_SHADOWING")
    val filters = filters.resolvedPeopleMode()
    // Until a category catalogue is connected, an opaque selection must not be
    // interpreted as All photos.
    if (filters.categoryIds.isNotEmpty()) return emptyList()
    val placeUris = filters.placeIds.map { nativePersonUris[it] ?: return emptyList() }.let { places ->
        if (places.size < 2) places else listOf(places.flatMapTo(HashSet()) { it }) }
    val pickedPersonUris = ((filters.nativePersonKeys + filters.groupIds).map {
        nativePersonUris[it] ?: return emptyList()
    } + placeUris).sortedBy { it.size }
    // Build the Either-People native union once, not once for every row in
    // a 150k-library scan. The keys and their URI sets are already bound to
    // the caller's current grant; missing keys still deny the selection.
    val hasAnyNativeSelection = filters.anyNativePersonKeys.isNotEmpty()
    val anyNativeUris = HashSet<String>()
    filters.anyNativePersonKeys.forEachIndexed { index, key ->
        if ((index and 31) == 0) cancellationCheckpoint()
        val uris = nativePersonUris[key] ?: return emptyList()
        uris.forEachIndexed { uriIndex, uri ->
            if ((uriIndex and 511) == 0) cancellationCheckpoint()
            anyNativeUris.add(uri)
        }
    }
    // SAVED-1A (#2363): union of all left-out native people's URIs. A missing
    // key fails closed (empty results) so that person's photos are never shown.
    val excludedNativeUris = HashSet<String>()
    filters.excludedNativePersonKeys.forEachIndexed { index, key ->
        if ((index and 31) == 0) cancellationCheckpoint()
        val uris = nativePersonUris[key] ?: return emptyList()
        uris.forEachIndexed { uriIndex, uri ->
            if ((uriIndex and 511) == 0) cancellationCheckpoint()
            excludedNativeUris.add(uri)
        }
    }
    val personsById = people.associateBy { it.id }
    // Confirmed People IDs are identity keys, never a last-write-wins map.
    // A corrupt/imported duplicate ID must not silently redefine ownership.
    // Keep ordinary filename/album search available even with a bad roster.
    val reviewedRosterUnambiguous = personsById.size == people.size
    if (!reviewedRosterUnambiguous &&
        (filters.confirmedPersonIds.isNotEmpty() || filters.anyConfirmedPersonIds.isNotEmpty()))
        return emptyList()
    if (filters.confirmedPersonIds.any { it !in personsById } ||
        filters.anyConfirmedPersonIds.any { it !in personsById }) return emptyList()
    if (filters.onlyTheseIndexedFaces && filters.confirmedPersonIds.isEmpty()) return emptyList()
    val anyReviewedPaths = HashSet<String>()
    filters.anyConfirmedPersonIds.forEachIndexed { index, personId ->
        if ((index and 31) == 0) cancellationCheckpoint()
        val paths = personsById.getValue(personId).imagePaths
        paths.forEachIndexed { pathIndex, path ->
            if ((pathIndex and 511) == 0) cancellationCheckpoint()
            anyReviewedPaths.add(path)
        }
    }
    val hasAnyReviewedSelection = filters.anyConfirmedPersonIds.isNotEmpty()
    val selectedPaths = filters.confirmedPersonIds
        .mapNotNull { personsById[it]?.imagePaths }
        .sortedBy { it.size }
    // A selected Person path is a candidate only when every other picked
    // Person also owns it. Intersect the smallest set first; never replace
    // URI, provider-volume, or duplicate-path provenance validation.
    val selectedPathIntersection = if (selectedPaths.isEmpty()) null else {
        val common = selectedPaths.first().toHashSet()
        for (i in 1 until selectedPaths.size) {
            // Preserve cancellability during potentially large intersections.
            val retain = selectedPaths[i]
            val iter = common.iterator()
            var visited = 0
            while (iter.hasNext()) {
                if ((visited++ and 511) == 0) cancellationCheckpoint()
                if (iter.next() !in retain) iter.remove()
            }
        }
        common
    }
    // Bounded input matters at 150k records: one path bitset supports every
    // person-name token instead of allocating a 150k-entry set PER token.
    // If a programmatic query exceeds the cap, reject it; NEVER silently
    // discard words and broaden the results.
    // Same lexical admission as suggestions and session recents: rejecting an
    // overlong, >12-term, or combining-mark-only query must not silently
    // broaden results by dropping the unusable restriction.
    val words = admittedSearchQueryWordsOrNull(filters.text) ?: return emptyList()
    // A year or full month name also matches by the photo's date, so
    // "Susanne 2019" means her photos taken in 2019. Text matches still count.
    val dateTokens = words.map(::searchDateToken)
    val dateMatcher = if (dateTokens.any { it != null }) SearchDateMatcher(timeZone) else null
    val personNameMaskByPath = HashMap<String, Int>()
    words.forEachIndexed { wordIndex, word ->
        val bit = 1 shl wordIndex
        if (!reviewedRosterUnambiguous) return@forEachIndexed
        people.forEachIndexed { personIndex, person ->
            if ((personIndex and 31) == 0) cancellationCheckpoint()
            if (plainSearchText(person.name).contains(word)) {
                person.imagePaths.forEachIndexed { pathIndex, path ->
                    if ((pathIndex and 511) == 0) cancellationCheckpoint()
                    personNameMaskByPath[path] =
                        (personNameMaskByPath[path] ?: 0) or bit
                }
            }
        }
    }
    // Confirmed CSV paths may be ambiguous after multi-volume enumeration.
    // Never treat a path shared by two different native media URIs as proof
    // that either is the reviewed photo.
    val relevantPaths = HashSet<String>()
    // Ambiguity checks for confirmed People need only paths that satisfy
    // every selected identity, not the union of all their photo paths.
    selectedPathIntersection?.let { relevantPaths.addAll(it) }
    relevantPaths.addAll(anyReviewedPaths)
    relevantPaths.addAll(personNameMaskByPath.keys)
    val firstUriByPath = HashMap<String, String>()
    val ambiguousPaths = HashSet<String>()
    if (relevantPaths.isNotEmpty()) media.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        val path = item.absolutePath
        // An ineligible video, removable volume, or mismatched-collection
        // URI cannot claim a reviewed imported image path and must not poison its
        // ambiguity proof. Use EXACTLY the same admission as final matching
        // and Lane I's reviewed People album. Two valid distinct image URIs
        // sharing the same primary path remain ambiguous and fail closed.
        if (path in relevantPaths && mayAttributeReviewedPerson(
                item.uri, item.isVideo, mediaVolumeOf(item), path
            )) {
            val earlier = firstUriByPath.putIfAbsent(path, item.uri)
            if (earlier != null && earlier != item.uri) ambiguousPaths.add(path)
        }
    }
    // Pre-index once: constructing an AlbumLocation for every one of 150k
    // MediaRecord rows adds avoidable allocations during fast filtering.
    val selectedVolumesByAlbum = filters.albumLocations
        .groupBy { it.relativePath }
        .mapValues { (_, locations) -> locations.map { it.volumeName }.toHashSet() }
    val excludedVolumesByAlbum = filters.excludedAlbumLocations
        .groupBy { it.relativePath }
        .mapValues { (_, locations) -> locations.map { it.volumeName }.toHashSet() }
    val output = ArrayList<MediaRecord>()
    // A quick facet is a real AND predicate; an unsupported floor never silently
    // turns Largest files into an unrestricted catalogue result.
    val calendar = java.util.Calendar.getInstance(timeZone)
    val today = java.util.Calendar.getInstance(timeZone)
    val currentYear = today.get(java.util.Calendar.YEAR)
    val currentMonth = today.get(java.util.Calendar.MONTH)
    // Which words an album's name holds, one bit per word: worked out once per folder, not per photo.
    val wordsByFolder = HashMap<String, Int>()
    media.forEachIndexed { index, item ->
        if ((index and 511) == 0) cancellationCheckpoint()
        if (excludedNativeUris.isNotEmpty() && item.uri in excludedNativeUris) return@forEachIndexed
        if (excludedVolumesByAlbum.isNotEmpty()) {
            val excludedVolumes = excludedVolumesByAlbum[item.relativePath]
            if (excludedVolumes != null) {
                val providerVolume = mediaVolumeOf(item)
                if (providerVolume == null || providerVolume in excludedVolumes) return@forEachIndexed
            }
        }
        if (filters.favouritesOnly && !item.isKnownFavourite()) return@forEachIndexed
        when (filters.quickFacet) {
            SearchQuickFacet.FAVOURITES -> if (!item.isKnownFavourite()) return@forEachIndexed
            SearchQuickFacet.SCREENSHOTS -> if (!isScreenshotLocation(item.relativePath)) return@forEachIndexed
            SearchQuickFacet.THIS_MONTH_EARLIER_YEARS -> {
                if (item.takenAtMillis <= 0L) return@forEachIndexed
                calendar.timeInMillis = item.takenAtMillis
                if (calendar.get(java.util.Calendar.MONTH) != currentMonth ||
                    calendar.get(java.util.Calendar.YEAR) >= currentYear) return@forEachIndexed
            }
            SearchQuickFacet.LARGEST_FILES -> if (largestFileFloorBytes == null ||
                item.sizeBytes < largestFileFloorBytes || item.sizeBytes <= 0L) return@forEachIndexed
            null -> Unit
        }
        if (!matchesSearchDateFacet(item.takenAtMillis, filters.dateWindow)) return@forEachIndexed
        if (pickedPersonUris.any { item.uri !in it }) return@forEachIndexed
        // Either-People is one OR across reviewed and native identities, not
        // an AND between their distinct catalogs. Unknown keys failed above.
        val matchesEitherNative = hasAnyNativeSelection && item.uri in anyNativeUris
        if (filters.kind == SearchMediaKind.PHOTOS && item.isVideo) return@forEachIndexed
        if (filters.kind == SearchMediaKind.VIDEOS && !item.isVideo) return@forEachIndexed
        if (filters.albumPaths.isNotEmpty() || filters.albumLocations.isNotEmpty()) {
            val legacyAllVolumes = item.relativePath in filters.albumPaths
            val acceptedVolumes = selectedVolumesByAlbum[item.relativePath]
            val providerVolume = if (acceptedVolumes != null) mediaVolumeOf(item) else null
            val exactVolume = providerVolume != null &&
                acceptedVolumes?.contains(providerVolume) == true
            if (!legacyAllVolumes && !exactVolume) return@forEachIndexed
        }
        // A path is a new string for every photo: without a person in the question nobody asks for it.
        val path = if (relevantPaths.isEmpty()) "" else item.absolutePath
        // Validate provenance only for actual candidate reviewed paths.
        // Standalone filename/album search remains available across all
        // authorized volumes, including videos; it makes no Person claims.
        val reviewedPrimaryImage =
            path in relevantPaths && mayAttributeReviewedPerson(
                item.uri, item.isVideo, mediaVolumeOf(item), path
            )
        val matchesEitherReviewed = hasAnyReviewedSelection &&
            reviewedPrimaryImage && path in anyReviewedPaths && path !in ambiguousPaths
        if ((hasAnyReviewedSelection || hasAnyNativeSelection) &&
            !matchesEitherReviewed && !matchesEitherNative) return@forEachIndexed
        if (selectedPathIntersection != null &&
            (!reviewedPrimaryImage || path !in selectedPathIntersection ||
                path in ambiguousPaths)) return@forEachIndexed
        if (filters.onlyTheseIndexedFaces) {
            val known = verifiedFaceCountsByUri[item.uri]?.knownTotalFor(
                item.uri, currentPermissionEpoch, currentMediaRevisionsByUri[item.uri]
            )
            if (known != filters.confirmedPersonIds.size) return@forEachIndexed
        }
        if (words.isNotEmpty()) {
            val folder = wordsByFolder.getOrPut(item.relativePath) {
                val album = plainSearchText(item.album)
                words.foldIndexed(0) { i, held, word -> if (album.contains(word)) held or (1 shl i) else held }
            }
            // The cheapest question first: a word that the folder or the date answers asks nothing of the name.
            if (words.indices.any { wordIndex ->
                    folder and (1 shl wordIndex) == 0 &&
                        dateTokens[wordIndex].let { token ->
                            token == null || dateMatcher?.matches(token, item.takenAtMillis) != true
                        } &&
                        !plainSearchTextContains(item.name, words[wordIndex]) &&
                        (path in ambiguousPaths || !reviewedPrimaryImage ||
                            ((personNameMaskByPath[path] ?: 0) and
                                (1 shl wordIndex)) == 0)
                }) return@forEachIndexed
        }
        output.add(item)
    }
    cancellationCheckpoint()
    return output
}

fun eligibleForIndexedFacesFilter(
    media: List<MediaRecord>,
    people: List<PersonEntry>,
    selectedPersonIds: Set<Long>,
    verifiedFaceCountsByUri: Map<String, IndexedFaceCount>,
    currentPermissionEpoch: String? = null,
    currentMediaRevisionsByUri: Map<String, String> = emptyMap(),
    /** Same authoritative volume callback as searchWithFacets. */
    mediaVolumeOf: (MediaRecord) -> String? = { null },
    cancellationCheckpoint: () -> Unit = {}
): Boolean {
    if (selectedPersonIds.isEmpty()) return false
    val matched = searchWithFacets(
        media, people, LocalSearchFacets(confirmedPersonIds = selectedPersonIds),
        mediaVolumeOf = mediaVolumeOf,
        cancellationCheckpoint = cancellationCheckpoint
    )
    return matched.any { item ->
        verifiedFaceCountsByUri[item.uri]?.knownTotalFor(
            item.uri, currentPermissionEpoch, currentMediaRevisionsByUri[item.uri]
        ) == selectedPersonIds.size
    }
}

/**
 * In-memory recents, fenced to one photo grant. Kept for callers and tests
 * that pass a fixed list. The Search tab and the scoped search bars now use
 * the persistent, on-device [SearchHistoryStore] instead (FIND-3a, #182, on
 * the owner's ask for a search history): see SearchHistory.kt for what is
 * stored, where, and when it is cleared. Neither is logged, exported, put in
 * analytics, saved-state Bundles or cloud backup.
 */
data class EphemeralSearchHistory(
    val terms: List<String> = emptyList(),
    /** Null means unscoped legacy state: never render it as a trusted grant history. */
    val permissionEpoch: String? = null
) {
    /** Old names must not remain visible after photo access changes or is revoked. */
    fun forGrant(currentPermissionEpoch: String?): EphemeralSearchHistory {
        if (currentPermissionEpoch.isNullOrBlank()) return EphemeralSearchHistory()
        return if (permissionEpoch == currentPermissionEpoch) this
            else EphemeralSearchHistory(permissionEpoch = currentPermissionEpoch)
    }

    /** Worker/UI owner must call forGrant BEFORE remembering a new query. */
    fun rememberForGrant(
        text: String,
        currentPermissionEpoch: String?,
        capacity: Int = 10
    ): EphemeralSearchHistory =
        forGrant(currentPermissionEpoch).let { current ->
            if (current.permissionEpoch == null) current
            else current.remember(text, capacity)
        }

    /** Samsung keeps ten recent searches (PPL:20). */
    fun remember(text: String, capacity: Int = 10): EphemeralSearchHistory {
        require(capacity in 1..20)
        val clean = text.trim()
        if (clean.isEmpty() ||
            admittedSearchQueryWordsOrNull(text) == null) return this
        // Do not truncate a submitted query: the lost tail can be a
        // restrictive keyword, and replaying this recent would broaden
        // results compared with the original search.
        return EphemeralSearchHistory(
            (listOf(clean) + terms.filterNot { it.equals(clean, ignoreCase = true) })
                .take(capacity),
            permissionEpoch = permissionEpoch
        )
    }
    fun clear(): EphemeralSearchHistory =
        EphemeralSearchHistory(permissionEpoch = permissionEpoch)
}
