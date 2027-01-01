package nl.atlas.gallery

import androidx.compose.runtime.MutableState
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featuredesign.GalleryNavigation
import nl.atlas.gallery.featuredesign.GalleryNavigationCodec
import nl.atlas.gallery.featuredesign.GalleryPage
import nl.atlas.gallery.featurecuration.PhotoDnaPart
import nl.atlas.gallery.featuredesign.GalleryRoute
import nl.atlas.gallery.featuredesign.GalleryTab
import nl.atlas.gallery.featuresearch.face.FaceSearchStep
import nl.atlas.gallery.featuresearch.visual.FindSimilarStep

/**
 * NAV-1 (#1808): what one entry of the app's back stack shows.
 *
 * MainActivity used to pick the page from about forty independent flags and
 * guess Back from whichever happened to be set (back-navigation audit
 * 2026-12-10). Those flags are now views of the CURRENT entry of one stack
 * ([GalleryNavigation], `GallerySemanticNavigation.kt`): reading `album` reads
 * `navigation.current`'s [NavPageState]; writing it edits that entry. Opening a
 * page pushes a copy first, so Back pops to the entry under it exactly as it
 * was, with its origin and what it had open. Samsung keeps the same one stack
 * of location keys (`PredictiveBackDelegate`, `debug://locationKeyStack`).
 *
 * The saved part ([encode]) holds route flags only. Person pages, a person
 * filter, face and similar results and a Declutter deck are in memory only
 * (never written to saved state), as before: after process death an entry
 * that needed them is dropped with everything above it.
 */
internal data class NavPageState(
    val tab: Int = 0,
    val collectionsLandingOpen: Boolean = false,
    val settingsOpen: Boolean = false,
    val statusOpen: Boolean = false,
    val insightsOpen: Boolean = false,
    val insightsReturn: Boolean = false,
    val albumReturnToAlbums: Boolean = false,
    val storiesOpen: Boolean = false,
    val photoDnaOpen: Boolean = false,
    /** The row of Clean up that opened it; null shows both parts (Albums ⋮). */
    val photoDnaPart: PhotoDnaPart? = null,
    /** ONE-7 (#1222): Collections → Clean up. Its tools open on top of it. */
    val cleanUpOpen: Boolean = false,
    val hideAlbumsOpen: Boolean = false,
    /** HIDE-1 (#585): the Hidden collection. */
    val hiddenOpen: Boolean = false,
    /** Settings → People numbers. */
    val album: String? = null,
    val albumVolume: String? = null,
    val albumSelectedFilter: AlbumMediaFilter = AlbumMediaFilter.ALL,
    val peopleReviewOpen: Boolean = false,
    val hiddenPeopleOpen: Boolean = false,
    /** YEARS-1 (#586): that list shows the ignored people instead. */
    val ignoredPeople: Boolean = false,
    val needsSplittingOpen: Boolean = false,
    val hiddenNeedsSplittingOpen: Boolean = false,
    /** ONE-14A (#1898): People → Same person?, a page of its own. */
    val samePersonOpen: Boolean = false,
    // In memory only:
    val nativePersonAlbum: NativePersonAlbumRequest? = null,
    val personFilter: Long? = null,
    val faceStep: FaceSearchStep? = null,
    val faceOrigin: Same<Pair<List<MediaRecord>, String>>? = null,
    val similarStep: FindSimilarStep? = null,
    val similarOrigin: Same<Pair<List<MediaRecord>, String>>? = null,
    /** FIND-2 (#181): the open search stays inside one screen; null searches the whole library. */
    val searchInside: SearchInside? = null,
    val declutterFolder: String? = null,
    val declutterSource: Same<List<MediaRecord>>? = null,
    val declutterItems: Same<List<MediaRecord>>? = null,
    val declutterSourceKind: String? = null,
    val declutterSourceId: String? = null,
    val declutterSourceFilter: String = "",
    val declutterSourceSort: String = "source-order",
    val declutterPersistentScope: String? = null
) {
    /** True when this entry shows something the saved state cannot bring back. */
    val needsMemory: Boolean
        get() = nativePersonAlbum != null || personFilter != null || faceStep != null ||
            similarStep != null || declutterFolder != null

    /** The slab place this entry belongs to: a Collections album or a list from Clean up lights Collections. */
    val slabTab: Int get() = if (tab == 0 && album != null && (albumReturnToAlbums || insightsReturn)) 1 else tab

    /** Semantic page of this entry, for Back and the page motion (FLOW-7A #1592). */
    fun page(nested: Boolean): GalleryPage = if (!nested) GalleryPage.Root(galleryTabOf(slabTab)) else when {
        declutterFolder != null -> GalleryPage.Declutter
        // One page per search, whatever step it is on: a step change edits
        // the entry, it never pushes (Back must not land on "Searching…").
        faceStep != null -> GalleryPage.FaceSearch("face")
        similarStep != null -> GalleryPage.FindSimilar("similar")
        statusOpen -> GalleryPage.LibraryStatus
        insightsOpen -> GalleryPage.LibraryInsights
        settingsOpen -> GalleryPage.Settings
        album != null -> GalleryPage.Album("${albumVolume.orEmpty()}:$album")
        personFilter != null -> GalleryPage.Person("filter")
        nativePersonAlbum != null -> GalleryPage.Person("native")
        samePersonOpen -> GalleryPage.SamePerson
        hiddenNeedsSplittingOpen -> GalleryPage.HiddenNeedsSplitting
        needsSplittingOpen -> GalleryPage.NeedsSplitting
        hiddenPeopleOpen -> if (ignoredPeople) GalleryPage.IgnoredPeople else GalleryPage.HiddenPeople
        peopleReviewOpen -> GalleryPage.PeopleReview
        hideAlbumsOpen -> GalleryPage.HideAlbums
        tab == 1 && hiddenOpen -> GalleryPage.Album("hidden")
        photoDnaOpen -> GalleryPage.PhotoDna
        storiesOpen -> GalleryPage.Stories
        tab == 1 && cleanUpOpen -> GalleryPage.CleanUp
        // Collections' root is its landing; a category (Albums) is a page on it.
        tab == 1 && !collectionsLandingOpen -> GalleryPage.Album("collections-category")
        else -> GalleryPage.SearchResults("tab:$tab")
    }

    /** Route flags only: no person, face, similar or Declutter state. */
    fun encode(): List<String> = listOf(
        tab.toString(), collectionsLandingOpen.toString(), settingsOpen.toString(),
        statusOpen.toString(), insightsOpen.toString(), insightsReturn.toString(),
        albumReturnToAlbums.toString(), storiesOpen.toString(), photoDnaOpen.toString(),
        hideAlbumsOpen.toString(), album ?: NONE, albumVolume ?: NONE, albumSelectedFilter.name,
        peopleReviewOpen.toString(), hiddenPeopleOpen.toString(), needsSplittingOpen.toString(),
        hiddenNeedsSplittingOpen.toString(), hiddenOpen.toString(),
        // 18 was "People numbers is open"; its place stays, so a state saved before #1213 is still read.
        false.toString(),
        needsMemory.toString(), ignoredPeople.toString(),
        cleanUpOpen.toString(), photoDnaPart?.name ?: NONE, samePersonOpen.toString())

    companion object {
        private const val NONE = "\u0000none"

        /** Throws, with the reason, when [saved] is not a state this version wrote. */
        fun decode(saved: List<String>): Pair<NavPageState, Boolean> {
            // 21: written before Clean up (#1222) and Same person? (#1898) were pages.
            require(saved.size == 24 || saved.size == 21) {
                "saved page state has ${saved.size} fields, this version writes 24"
            }
            fun b(i: Int) = saved[i].toBooleanStrict()
            fun s(i: Int) = saved[i].takeUnless { it == NONE }
            return NavPageState(
                tab = saved[0].toInt(), collectionsLandingOpen = b(1), settingsOpen = b(2),
                statusOpen = b(3), insightsOpen = b(4), insightsReturn = b(5),
                albumReturnToAlbums = b(6), storiesOpen = b(7), photoDnaOpen = b(8),
                hideAlbumsOpen = b(9), album = s(10), albumVolume = s(11),
                albumSelectedFilter = AlbumMediaFilter.valueOf(saved[12]),
                peopleReviewOpen = b(13), hiddenPeopleOpen = b(14), needsSplittingOpen = b(15),
                hiddenNeedsSplittingOpen = b(16), hiddenOpen = b(17),
                ignoredPeople = b(20),
                cleanUpOpen = saved.size > 21 && b(21),
                photoDnaPart = if (saved.size > 21) s(22)?.let(PhotoDnaPart::valueOf) else null,
                samePersonOpen = saved.size > 21 && b(23)) to b(19)
        }
    }
}

/** Identity equality for large in-memory values, so comparing entries stays cheap. */
internal class Same<T>(val value: T) {
    override fun equals(other: Any?): Boolean = other is Same<*> && other.value === value
    override fun hashCode(): Int = System.identityHashCode(value)
}

internal fun galleryTabOf(tab: Int): GalleryTab = when (tab) {
    1 -> GalleryTab.ALBUMS
    2 -> GalleryTab.PEOPLE
    3 -> GalleryTab.SEARCH
    else -> GalleryTab.PICTURES
}

internal val GalleryRoute.pageState: NavPageState
    get() = live as? NavPageState ?: NavPageState.decode(saved).first

internal val GalleryNavigation.state: NavPageState get() = current.pageState

/** An album is open on a page under the one on screen: Back can return to it. */
internal val GalleryNavigation.albumBelow: Boolean
    get() = pages.dropLast(1).any { it.pageState.album != null }

internal fun navRoute(state: NavPageState, nested: Boolean): GalleryRoute =
    GalleryRoute(state.page(nested), underlayId = "nav", saved = state.encode(), live = state)

/** A stack holding only [state]. */
internal fun navRootOf(state: NavPageState) = GalleryNavigation(listOf(navRoute(state, nested = false)))

/** Edits the current entry in place. */
internal fun GalleryNavigation.editCurrent(change: (NavPageState) -> NavPageState): GalleryNavigation {
    val before = state
    val after = change(before)
    if (after == before) return this
    return GalleryNavigation(pages.dropLast(1) + navRoute(after, nested = depth > 0))
}

/** Opens a page: a copy of the current entry on top, edited by what follows. */
internal fun GalleryNavigation.pushCopy(): GalleryNavigation =
    GalleryNavigation(pages + navRoute(state, nested = true))

/**
 * An entry that came back to exactly the entry under it is closed: one Back
 * never shows the same page twice.
 */
internal fun GalleryNavigation.collapsed(): GalleryNavigation {
    var pages = pages
    while (pages.size > 1 && pages.last().pageState == pages[pages.size - 2].pageState) pages = pages.dropLast(1)
    return if (pages.size == this.pages.size) this else GalleryNavigation(pages)
}

/** Back: the entry under the current one, or null on a root. */
internal fun GalleryNavigation.popped(): GalleryNavigation? =
    if (depth > 0) GalleryNavigation(pages.dropLast(1)) else null

/**
 * After process death: entries rebuilt from saved flags. An entry that needed
 * in-memory state (a person, results, a deck) is dropped with all above it.
 * A saved copy this version cannot read fails with its decoder's own reason
 * (the caller logs it in full before starting at Pictures).
 */
internal fun restoredNavigation(encoded: List<String>): Result<GalleryNavigation> = runCatching {
    val decoded = GalleryNavigationCodec.decode(encoded)
    val drop = decoded.pages.withIndex().firstOrNull { (index, route) ->
        index > 0 && NavPageState.decode(route.saved).second
    }?.index
    val pages = (if (drop == null) decoded.pages else decoded.pages.take(drop)).map { route ->
        val state = NavPageState.decode(route.saved).first
        route.copy(live = state)
    }
    GalleryNavigation(pages).collapsed()
}

/** How many pages this entry has open on top of its tab: closing lowers it. */
internal val NavPageState.level: Int
    get() = listOf(declutterFolder != null, faceStep != null, similarStep != null, statusOpen,
        insightsOpen, settingsOpen, album != null, personFilter != null, nativePersonAlbum != null,
        samePersonOpen, hiddenNeedsSplittingOpen, needsSplittingOpen, hiddenPeopleOpen, peopleReviewOpen,
        hideAlbumsOpen, photoDnaOpen, storiesOpen, tab == 1 && cleanUpOpen, tab == 1 && !collectionsLandingOpen,
        tab == 1 && hiddenOpen).count { it }

/** How a batch of page-flag writes enters the stack. */
internal enum class NavCommit {
    /** Ordinary: same page edits, an open pushes, a close pops. */
    FOLLOW,
    /** A jump to another place (Search the whole library, open a person): always a push. */
    JUMP,
    /** A slab tap: the stack starts again from that tab's root. */
    RESET
}

/**
 * Commits [draft] (the flags as the last event left them) to the stack.
 * Writes from one event land together, so one open or close is one step:
 * - the same page with other filters or steps edits the current entry;
 * - a page already under it returns to that entry;
 * - a close (fewer pages open) pops back to the entry under it EXACTLY as it
 *   was, whatever the old close code would have guessed (#1808: Details ->
 *   person -> Back lands back on the photo, not on Collections);
 * - anything else opens a page: a push. A tab change on a root replaces it.
 */
internal fun GalleryNavigation.commit(draft: NavPageState, how: NavCommit = NavCommit.FOLLOW): GalleryNavigation {
    if (how == NavCommit.RESET) return navRootOf(draft)
    val top = state
    if (draft == top) return this
    if (how == NavCommit.FOLLOW) {
        if (draft.page(true) == top.page(true)) return editCurrent { draft }
        // Back to a page already under this one (an old close naming its
        // parent): return to that entry exactly as it was.
        val below = pages.dropLast(1).indexOfLast { it.pageState.page(true) == draft.page(true) }
        if (below >= 0) return GalleryNavigation(pages.take(below + 1))
        if (draft.level < top.level) return popped() ?: navRootOf(draft)
        if (depth == 0 && draft.level == 0 && top.level == 0) return navRootOf(draft)
    }
    return GalleryNavigation(pages + navRoute(draft, nested = true)).collapsed()
}

/** Changes every entry (for example a new People roster clears person filters). */
internal fun GalleryNavigation.mapEntries(change: (NavPageState) -> NavPageState): GalleryNavigation {
    val mapped = pages.mapIndexed { index, route ->
        val before = route.pageState
        val after = change(before)
        if (after == before) route else navRoute(after, nested = index > 0)
    }
    return GalleryNavigation(mapped).collapsed()
}

/** True while this entry shows search by face or Find similar. */
internal val NavPageState.holdsSearch: Boolean get() = faceStep != null || similarStep != null

/** This entry without its search by face or Find similar step and their origins. */
internal fun NavPageState.withoutSearch(): NavPageState =
    copy(faceStep = null, faceOrigin = null, similarStep = null, similarOrigin = null, searchInside = null)

/**
 * What a new Activity cannot keep. [keepSearch]: the photo grant and publication the open search
 * was checked on still hold (ROT-1b #1944). [keepPerson]: the imported People list is still the one
 * that the page of an imported person was opened from (#2266).
 */
internal fun NavPageState.withoutComposeOnly(
    keepDeclutter: Boolean = false, keepSearch: Boolean = false, keepPerson: Boolean = false
): NavPageState {
    // A search inside an imported person's page goes with that page: it may not become a wider one (#181).
    val keep = keepSearch && (keepPerson || personFilter == null || searchInside?.route == null)
    val kept = (if (keep) this else withoutSearch()).copy(personFilter = personFilter.takeIf { keepPerson })
    return if (keepDeclutter) kept else kept.copy(
        declutterFolder = null, declutterSource = null, declutterItems = null, declutterSourceKind = null,
        declutterSourceId = null, declutterSourceFilter = "", declutterSourceSort = "source-order",
        declutterPersistentScope = null)
}

/**
 * One page flag as a view of the shown entry: `var album by vm.navField(...)`.
 * Reading reads the entry; writing edits it, and the stack settles once the
 * event's writes are done. A [MutableState] so Compose's inline delegate
 * keeps each read as small as before (AtlasApp is near the JVM method limit).
 */
internal class NavField<T>(
    private val vm: GalleryViewModel,
    private val get: (NavPageState) -> T,
    private val set: (NavPageState, T) -> NavPageState
) : MutableState<T> {
    override var value: T
        get() = get(vm.navView.value.state)
        set(value) = vm.editNav { set(it, value) }
    override fun component1(): T = value
    override fun component2(): (T) -> Unit = { value = it }
}

/** ONE-4 (#1213): Settings → Hidden albums and people: the Hidden page of Collections, with Settings under it. */
internal fun GalleryViewModel.openHiddenFromSettings() {
    jumpNav()
    editNav { NavPageState(tab = 1, hiddenOpen = true) }
}

/** ONE-7 (#1222): Clean up → Exact copies, or Similar photos. */
internal fun GalleryViewModel.openPhotoDnaPart(part: PhotoDnaPart) =
    editNav { it.copy(photoDnaOpen = true, photoDnaPart = part) }

/** #1221: Collections → Hidden → Hidden people, or Ignored people (#586), with the Hidden page under it. */
internal fun GalleryViewModel.openLeftOutPeople(ignored: Boolean) {
    jumpNav()
    editNav { NavPageState(tab = 2, hiddenPeopleOpen = true, ignoredPeople = ignored) }
}

/** ONE-14A (#1898): People → Same person? starts a new round: no Undo of an earlier visit. */
internal fun GalleryViewModel.openSamePerson() {
    rotation.samePerson = SamePersonQueueSession()
    editNav { it.copy(samePersonOpen = true) }
}

/** Lets go of that round's list of questions too. */
internal fun GalleryViewModel.closeSamePerson() {
    editNav { it.copy(samePersonOpen = false) }
    rotation.samePerson = SamePersonQueueSession()
}

/** Every page flag of MainActivity, built once per ViewModel (keeps AtlasApp under the JVM method limit). */
internal class NavFlags(vm: GalleryViewModel) {
    /** Same person? belongs to People: another place closes it, as do the list of mixed-up groups and its callers below. */
    val tab = NavField(vm, { it.tab }) { s, v -> s.copy(tab = v, samePersonOpen = s.samePersonOpen && v == 2) }
    val collectionsLandingOpen = NavField(vm, { it.collectionsLandingOpen }) { s, v -> s.copy(collectionsLandingOpen = v) }
    val statusOpen = NavField(vm, { it.statusOpen }) { s, v -> s.copy(statusOpen = v) }
    val settingsOpen = NavField(vm, { it.settingsOpen }) { s, v -> s.copy(settingsOpen = v) }
    val insightsOpen = NavField(vm, { it.insightsOpen }) { s, v -> s.copy(insightsOpen = v) }
    val insightsReturn = NavField(vm, { it.insightsReturn }) { s, v -> s.copy(insightsReturn = v) }
    val albumReturnToAlbums = NavField(vm, { it.albumReturnToAlbums }) { s, v -> s.copy(albumReturnToAlbums = v) }
    val storiesOpen = NavField(vm, { it.storiesOpen }) { s, v -> s.copy(storiesOpen = v) }
    val photoDnaOpen = NavField(vm, { it.photoDnaOpen }) { s, v -> s.copy(photoDnaOpen = v, photoDnaPart = null) }
    val cleanUpOpen = NavField(vm, { it.cleanUpOpen }) { s, v -> s.copy(cleanUpOpen = v) }
    val hiddenOpen = NavField(vm, { it.hiddenOpen }) { s, v -> s.copy(hiddenOpen = v) }
    val hideAlbumsOpen = NavField(vm, { it.hideAlbumsOpen }) { s, v -> s.copy(hideAlbumsOpen = v) }
    val album = NavField(vm, { it.album }) { s, v -> s.copy(album = v) }
    val albumVolume = NavField(vm, { it.albumVolume }) { s, v -> s.copy(albumVolume = v) }
    val albumSelectedFilter = NavField(vm, { it.albumSelectedFilter }) { s, v -> s.copy(albumSelectedFilter = v) }
    val peopleReviewOpen = NavField(vm, { it.peopleReviewOpen }) { s, v -> s.copy(peopleReviewOpen = v) }
    /** Hidden people. Closing it closes Ignored people too, which is the same page ([openLeftOutPeople]). */
    val hiddenPeopleOpen = NavField(vm, { it.hiddenPeopleOpen }) { s, v -> s.copy(hiddenPeopleOpen = v, ignoredPeople = false) }
    val needsSplittingOpen = NavField(vm, { it.needsSplittingOpen }) { s, v -> s.copy(needsSplittingOpen = v, samePersonOpen = false) }
    val hiddenNeedsSplittingOpen = NavField(vm, { it.hiddenNeedsSplittingOpen }) { s, v -> s.copy(hiddenNeedsSplittingOpen = v) }
    val nativePersonAlbum = NavField(vm, { it.nativePersonAlbum }) { s, v -> s.copy(nativePersonAlbum = v) }
    // Closing a search also ends its screen (#181): the next one says itself where it searches.
    val faceStep = NavField(vm, { it.faceStep }) { s, v ->
        s.copy(faceStep = v, searchInside = if (v == null) null else s.searchInside) }
    val faceOrigin = NavField(vm, { it.faceOrigin?.value }) { s, v -> s.copy(faceOrigin = v?.let(::Same)) }
    val similarStep = NavField(vm, { it.similarStep }) { s, v ->
        s.copy(similarStep = v, searchInside = if (v == null) null else s.searchInside) }
    val searchInside = NavField(vm, { it.searchInside }) { s, v -> s.copy(searchInside = v) }
    val similarOrigin = NavField(vm, { it.similarOrigin?.value }) { s, v -> s.copy(similarOrigin = v?.let(::Same)) }
    val personFilter = NavField(vm, { it.personFilter }) { s, v -> s.copy(personFilter = v) }
    val declutterFolder = NavField(vm, { it.declutterFolder }) { s, v -> s.copy(declutterFolder = v) }
    val declutterSource = NavField(vm, { it.declutterSource?.value }) { s, v -> s.copy(declutterSource = v?.let(::Same)) }
    val declutterItems = NavField(vm, { it.declutterItems?.value }) { s, v -> s.copy(declutterItems = v?.let(::Same)) }
    val declutterSourceKind = NavField(vm, { it.declutterSourceKind }) { s, v -> s.copy(declutterSourceKind = v) }
    val declutterSourceId = NavField(vm, { it.declutterSourceId }) { s, v -> s.copy(declutterSourceId = v) }
    val declutterSourceFilter = NavField(vm, { it.declutterSourceFilter }) { s, v -> s.copy(declutterSourceFilter = v) }
    val declutterSourceSort = NavField(vm, { it.declutterSourceSort }) { s, v -> s.copy(declutterSourceSort = v) }
    val declutterPersistentScope = NavField(vm, { it.declutterPersistentScope }) { s, v -> s.copy(declutterPersistentScope = v) }
}
