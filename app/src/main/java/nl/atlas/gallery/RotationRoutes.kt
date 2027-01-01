package nl.atlas.gallery

import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.setValue
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.GrantScopedSearchSession
import nl.atlas.gallery.featuresearch.ScopedSearchState

/**
 * ROT-1 (#1192): what a configuration change (rotation) keeps of the open routes.
 *
 * Lives in the Activity-retained [GalleryViewModel], so it survives a recreation
 * and nothing else: it is never written to a Bundle, to disk or to a log, and
 * process death restores nothing beyond what it restored before. MainActivity
 * mirrors its route state in here after each composition and reads it back once,
 * when a recreated Activity builds its first composition. Every restore is gated
 * on the same media grant that opened the route. KEEP-1 (#2181): a newer library on
 * that grant keeps the viewer and its Details while the focused photo still exists
 * ([detailsAccessHolds]); a changed grant closes it. KEEP-2 (#2266): the same goes for the
 * searches, whose results follow the library. Declutter still wants the exact publication.
 */
internal class RotationRoutes {
    /** The open photo/video route: its list, the focused item, and what admitted it. */
    class ViewerRoute(
        val items: List<MediaRecord>,
        val focusedUri: String,
        val hidden: Boolean,
        val grants: GalleryMediaGrant,
        val epoch: Long,
        /** Where each video of a Find similar list starts: its best moment. Null for any other list. */
        val startPositions: Map<String, Long>? = null
    )

    /** One overview page's search (words, scope, chips), valid only for its route string and photo access. */
    class SearchRoute(
        val route: String,
        query: String,
        scope: AtlasSearchScope,
        val grants: GalleryMediaGrant
    ) : ScopedSearchState(query, scope)

    var viewer: ViewerRoute? = null

    /** #1966: the open viewer's folder picker, and what was moved from that viewer. */
    val viewerFolders = ViewerFolders()

    /** Hidden's grid while Hidden is open, its viewer included; null from the moment it closes. */
    var hiddenGrid: LazyStaggeredGridState? = null

    /** #1920: the searches of the pages on the back stack, by the depth each was opened at. */
    private var searches: List<Pair<Int, SearchRoute>> = emptyList()

    /**
     * #1920: the search of the page at [depth] of the back stack. Back to a page
     * under this one and a recreated Activity find the search they left; a page
     * opened on top starts with its own. Settings, a result list or a deck over
     * a page has the same [route] and does not end that page's search.
     *
     * Without photo access nothing is shown, so nothing is searched: the kept
     * searches wait, and only return on the very access they were typed on.
     */
    fun searchAt(depth: Int, route: String, grants: GalleryMediaGrant, scope: AtlasSearchScope): SearchRoute {
        if (!grants.hasAny) return SearchRoute(route, "", scope, grants)
        val (open, ended) = searches.filter { (at, _) -> at <= depth }.partition { (_, search) -> search.grants == grants }
        // Of this page or of one Back leads to.
        if (ended.any { (_, search) -> search.active }) searchEnded = true
        open.lastOrNull()?.second?.takeIf { it.route == route }?.let { return it.also { searches = open } }
        val fresh = SearchRoute(route, "", scope, grants)
        searches = open.filter { (at, _) -> at < depth } + (depth to fresh)
        return fresh
    }

    /** #2266: the searches of the person pages opened last, the oldest first, by their opening (#584). */
    private val personSearches = LinkedHashMap<Long, SearchRoute>(8, 0.75f, true)
    /** Openings that lost their search to another photo access and have not said so yet. */
    private val endedPersonSearches = HashSet<Long>()

    /**
     * #2266: a person page has one search from its [opening] on: through a photo opened from it and
     * back, a rotation, a new name and a newer library. As in [searchAt], photo access decides: on
     * another one the search is gone, and without any the page only shows an empty one. A page that is
     * closed is never asked for again, so only the page on screen says that its search is gone.
     */
    fun personSearch(opening: Long, grants: GalleryMediaGrant): SearchRoute {
        fun fresh() = SearchRoute("person:$opening", "", AtlasSearchScope.THIS_SCREEN, grants)
        if (!grants.hasAny) return fresh()
        personSearches.filterValues { it.grants != grants }.forEach { (of, search) ->
            personSearches.remove(of)
            if (search.active) endedPersonSearches += of
        }
        if (endedPersonSearches.remove(opening)) searchEnded = true
        val search = personSearches.getOrPut(opening, ::fresh)
        // Pages on top of each other: a person from a photo's Details, and so on.
        val tooMany = (personSearches.size - MAX_PERSON_SEARCHES).coerceAtLeast(0)
        personSearches.keys.take(tooMany).forEach(personSearches::remove)
        return search
    }

    /** NAV-1: a slab tap that leaves an open page starts over: no page returns, nor its search. */
    fun forgetSearches() {
        searches = emptyList()
        personSearches.clear()
        endedPersonSearches.clear()
    }

    /** BRAND-L7 (#660): the search bar was open above the slab, so the kept text stays visible. */
    var bottomSearchOpen = false

    /** #177: the search or person each grid last stood at the top for ([TopOfEachPlace]). */
    val gridPlaces = HashMap<String, Any>()

    /**
     * Activity-only Details overlays are children of one exact viewer route.
     * The parent list is compared by identity, not by walking media records.
     * Opening the same URI from another route is deliberately a different parent.
     */
    class DetailsRoute(
        val parent: ViewerRoute,
        val layers: List<DetailsLayer>,
        val detailsOpen: Boolean,
        val nestedDetailsOpen: Map<Int, Boolean> = emptyMap()
    )

    private var details: DetailsRoute? = null

    fun captureDetailsLayers(
        parent: ViewerRoute, layers: List<DetailsLayer>, detailsOpen: Boolean,
        nestedDetailsOpen: Map<Int, Boolean> = emptyMap()
    ) {
        details = if (layers.isEmpty() && !detailsOpen) null
            else DetailsRoute(parent, layers, detailsOpen,
                nestedDetailsOpen.filter { (index, open) -> index in layers.indices && open && layers[index] is DetailsLayer.Photo })
    }

    fun clearDetailsLayers() {
        details = null
    }

    /** Only the same retained viewer on its own grant may bring back overlays. */
    fun restorableDetailsLayers(
        grants: GalleryMediaGrant, epoch: Long, showable: Boolean,
        inLibrary: (String) -> Boolean
    ): DetailsRoute? {
        val route = restorableViewer(grants, epoch, showable, inLibrary) ?: return null
        return details?.takeIf { kept ->
            val parent = kept.parent
            parent.items === route.items && parent.focusedUri == route.focusedUri &&
                parent.hidden == route.hidden && parent.grants == route.grants &&
                parent.epoch == route.epoch
        }
    }

    /** ONE-14A (#1898): the open round of Same person? questions: its place, Undo and a name being typed. */
    var samePerson = SamePersonQueueSession()

    /** The Search tab's own state (text, facets, recents), scoped to a grant and a People generation. */
    var searchSession: GrantScopedSearchSession? = null

    /** How far the Search tab's controls are scrolled away on a phone on its side. */
    val searchFold = SearchFold()

    /** "Not now" to the language file of the scene search, on the Search tab. */
    val sceneFileDeclined = mutableStateOf(false)

    /** Another photo access ended a search; the page says so once ([SearchEndedMessage]). */
    var searchEnded by mutableStateOf(false)
    private var generationFor: Any? = null
    private var generation: String? = null
    private var generationBefore: String? = null
    private var stillThere: Set<Long> = emptySet()

    /** True while [people] is the People list the last frame was drawn from. */
    fun shows(people: Any): Boolean = generationFor === people

    /** The [peopleGeneration] that the open pages of imported people belong to. */
    var personPagesOf: String? = null

    /** An imported person's page shows only what its black-and-white folder holds. */
    val personBwFolderOnly = mutableStateOf(false)

    /** Same People list object (by identity) keeps the same generation token across a recreation. */
    fun peopleGeneration(people: Any): String {
        val kept = generation
        if (kept != null && generationFor === people) return kept
        fun entries(list: Any?) = (list as? List<*>).orEmpty().filterIsInstance<PersonEntry>()
        val named = entries(generationFor).associate { it.id to it.name }
        stillThere = entries(people).mapNotNullTo(HashSet()) { entry -> entry.id.takeIf { named[it] == entry.name } }
        generationBefore = kept
        generationFor = people
        return java.util.UUID.randomUUID().toString().also { generation = it }
    }

    /** Who has the same id and name in both People lists; nobody unless [to] came right after [from]. */
    fun samePeople(from: String?, to: String): Set<Long> =
        if (from != null && from == generationBefore && to == generation) stillThere else emptySet()

    /** The grant and publication an open Declutter deck was first seen on. */
    class DeclutterGate(val grants: GalleryMediaGrant, val epoch: Long)
    var declutterGate: DeclutterGate? = null

    /** ROT-1b (#1944): the face and Find similar sessions, with their running searches. */
    var results: RetainedSearch? = null

    /**
     * The grant and publication an open face or Find similar step was last checked on.
     * A new Activity keeps the step on this grant, also with a newer library (KEEP-2 #2266):
     * its first check then takes out what left the library.
     */
    var resultGate: DeclutterGate? = null

    fun resultGateHolds(grants: GalleryMediaGrant, epoch: Long, showable: Boolean): Boolean =
        resultGate?.let {
            grants.hasAny && showable && it.grants == grants && it.epoch >= 0L && epoch >= it.epoch
        } == true

    /** Follows the stack: opening a search records its pair, closing the last one forgets it. */
    fun trackResults(open: Boolean, grants: GalleryMediaGrant, epoch: Long, showable: Boolean) {
        if (!open) resultGate = null
        else if (resultGate == null && grants.hasAny && showable && epoch >= 0L)
            resultGate = DeclutterGate(grants, epoch)
    }

    enum class ResultsFence {
        /** Nothing changed, or no search is open. */
        KEEP,
        /** A newer library on the same grant: the results follow it, the step stays. */
        RECHECK,
        /** Another or no grant: close the step. */
        CLOSE
    }

    /** What a new grant or publication does to an open search while its Activity lives. */
    fun resultsFence(grants: GalleryMediaGrant, epoch: Long, showable: Boolean): ResultsFence {
        val gate = resultGate ?: return ResultsFence.KEEP
        return when {
            !grants.hasAny || !showable || gate.grants != grants -> ResultsFence.CLOSE
            gate.epoch != epoch -> ResultsFence.RECHECK
            else -> ResultsFence.KEEP
        }
    }

    /** The results have followed the library; a search closed meanwhile stays closed. */
    fun resultsRechecked(grants: GalleryMediaGrant, epoch: Long) {
        if (resultGate != null) resultGate = DeclutterGate(grants, epoch)
    }

    /**
     * Forgets the results, not the sessions: AtlasApp remembers these same objects, so a
     * later search must land in the ones the next Activity gets.
     */
    fun clearResults() {
        results?.clear()
        resultGate = null
    }

    fun declutterGateHolds(grants: GalleryMediaGrant, epoch: Long, showable: Boolean): Boolean =
        declutterGate?.let {
            grants.hasAny && showable && it.grants == grants && it.epoch == epoch && epoch >= 0L
        } == true
    val playback = ViewerRotationPlayback()
    val declutterReview = DeclutterReviewRetention()
    /** TIDY-1C (#944): a deck Move awaiting Android's consent and the moves made from the deck. */
    val declutterFiling = DeclutterFilingRetention()

    /**
     * The viewer to reopen, or null when its grant is no longer the one it was opened on.
     * [inLibrary] is asked only after a library change: a photo that left it stays closed.
     */
    fun restorableViewer(
        grants: GalleryMediaGrant, epoch: Long, showable: Boolean,
        inLibrary: (String) -> Boolean
    ): ViewerRoute? =
        viewer?.takeIf {
            detailsAccessHolds(it.grants, it.epoch, grants, epoch, showable) &&
                it.items.isNotEmpty() && (it.epoch == epoch || inLibrary(it.focusedUri))
        }
}

/**
 * Video position and play intent across a recreation. Positions are the viewer's
 * own ephemeral resume points; the viewer clears them whenever it opens or closes.
 */
internal class ViewerRotationPlayback {
    val positions = ViewerPlaybackPositions()

    /** Written at every ON_PAUSE: the focused video that was playing at that moment. */
    @Volatile var pausedPlayingUri: String? = null

    /** Set once by a restore; the matching video starts playing on its first load. */
    @Volatile var autoPlayUri: String? = null

    /**
     * VIDEO-AUTO (#1652): set by a restore. The restored viewer's entry page is
     * not a new activation, so "Play videos automatically" leaves it to [autoPlayUri].
     */
    @Volatile private var restoredEntry = false

    /** A recreated Activity restores the viewer: carry the play intent of the pause that preceded it. */
    fun armAutoPlay() {
        autoPlayUri = pausedPlayingUri
        pausedPlayingUri = null
        restoredEntry = true
    }

    /** True once after a restore; the viewer reads it when it first composes. */
    fun takeRestoredEntry(): Boolean = restoredEntry.also { restoredEntry = false }

    fun consumeAutoPlay(uri: String) {
        if (autoPlayUri == uri) autoPlayUri = null
    }

    fun clear() {
        positions.clear()
        pausedPlayingUri = null
        autoPlayUri = null
        restoredEntry = false
    }
}

/**
 * Declutter review progress across a recreation: the immutable [DeclutterSession]
 * (position and staged choices), whether the review list is open, the panel text
 * and scope, and the "resume or start again" choice. Each part is valid only for
 * the very same source deck object (and, for the review, the same resume choice
 * and restart generation), so a replaced deck or another source starts fresh.
 */
internal class DeclutterReviewRetention {
    /** Identity of one review: the frozen source deck, its scope, the resume choice and restart generation. */
    class Key(
        val deck: List<MediaRecord>,
        val scopeKey: String?,
        val chosen: Boolean,
        val generation: Int
    ) {
        override fun equals(other: Any?): Boolean = other is Key && other.deck === deck &&
            other.scopeKey == scopeKey && other.chosen == chosen && other.generation == generation
        override fun hashCode(): Int =
            (System.identityHashCode(deck) * 31 + (scopeKey?.hashCode() ?: 0)) * 31 +
                generation * 2 + if (chosen) 1 else 0
    }

    class Review(
        val key: Key,
        /** The exact frozen review deck: DeclutterSession insists on reference identity. */
        val reviewDeck: List<MediaRecord>,
        val session: DeclutterSession,
        val reviewing: Boolean,
        val searchText: String,
        val searchScope: AtlasSearchScope
    )

    private var resumeDeck: List<MediaRecord>? = null
    private var resumeScope: String? = null
    private var resumeGeneration = 0
    private var resumeChoice: Boolean? = null
    private var review: Review? = null

    /** The "resume or start again" answer, when it was given for this very source. */
    fun restoredResume(deck: List<MediaRecord>, scopeKey: String?, generation: Int): Boolean? =
        resumeChoice.takeIf { resumeDeck === deck && resumeScope == scopeKey && resumeGeneration == generation }

    fun saveResume(deck: List<MediaRecord>, scopeKey: String?, generation: Int, choice: Boolean?) {
        resumeDeck = deck
        resumeScope = scopeKey
        resumeGeneration = generation
        resumeChoice = choice
    }

    fun restoredReview(key: Key): Review? = review?.takeIf { it.key == key }

    fun saveReview(
        key: Key, reviewDeck: List<MediaRecord>, session: DeclutterSession, reviewing: Boolean,
        searchText: String, searchScope: AtlasSearchScope
    ) {
        review = Review(key, reviewDeck, session, reviewing, searchText, searchScope)
    }

    fun clear() {
        resumeDeck = null
        resumeScope = null
        resumeGeneration = 0
        resumeChoice = null
        review = null
    }
}

private const val MAX_PERSON_SEARCHES = 8

/** [RotationRoutes.personSearch] for the frames that show this [opening] on this photo access. */
@Composable
internal fun RotationRoutes.rememberPersonSearch(opening: Long, grants: GalleryMediaGrant): ScopedSearchState =
    remember(this, opening, grants) { personSearch(opening, grants) }

/**
 * The scroll place of Hidden (#177). It outlives the viewer and a rotation in memory only, and is
 * dropped once Hidden closes: the grid's layout holds the addresses of the photos it drew.
 */
@Composable
internal fun rememberHiddenGrid(rotation: RotationRoutes, open: Boolean): LazyStaggeredGridState {
    val grid = remember(rotation, open) {
        // A new Activity takes over the place, not the layout objects of the one that is gone.
        rotation.hiddenGrid?.takeIf { open }?.let { kept ->
            with(LazyStaggeredGridState.Saver) { SaverScope { true }.save(kept)?.let(::restore) }
        } ?: LazyStaggeredGridState()
    }
    SideEffect { rotation.hiddenGrid = grid.takeIf { open } }
    return grid
}
