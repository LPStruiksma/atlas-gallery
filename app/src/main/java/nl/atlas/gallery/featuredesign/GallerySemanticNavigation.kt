package nl.atlas.gallery.featuredesign

/**
 * FLOW-7A-R and NAV-1: the same committed semantic navigation is used for
 * visible Back, system Back, and future page transitions. No Activity flags,
 * scroll holders, animation progress or Compose state belong in this reducer.
 */
enum class GalleryTab { PICTURES, ALBUMS, PEOPLE, SEARCH }

sealed interface GalleryPage {
    data class Root(val tab: GalleryTab) : GalleryPage
    /** [key] is a stable route identity, never an externally meaningful title. */
    data class Album(val key: String) : GalleryPage
    data class Person(val key: String) : GalleryPage
    /** [listKey] locates the source collection; [uri] locates the photo. */
    data class Viewer(
        val listKey: String,
        val uri: String,
        val detailsOpen: Boolean = false
    ) : GalleryPage
    data class FaceSearch(val key: String) : GalleryPage
    data class FindSimilar(val key: String) : GalleryPage
    data object Settings : GalleryPage
    data object LibraryStatus : GalleryPage
    data object LibraryInsights : GalleryPage
    data class SettingsDetail(val key: String) : GalleryPage
    data object Stories : GalleryPage
    data object PhotoDna : GalleryPage
    data object CleanUp : GalleryPage
    data object Declutter : GalleryPage
    data object HideAlbums : GalleryPage
    data object CollectionsLanding : GalleryPage
    data object PeopleReview : GalleryPage
    data object HiddenPeople : GalleryPage
    data object IgnoredPeople : GalleryPage
    data object NeedsSplitting : GalleryPage
    data object HiddenNeedsSplitting : GalleryPage
    data object SamePerson : GalleryPage
    data class SearchResults(val key: String) : GalleryPage
}

/**
 * Caller-owned stable ID identifies the retained scroll/query underlay.
 * [saved] is the host's own saved-state form of the page (round-tripped by
 * [GalleryNavigationCodec]); [live] is its in-memory form, never saved.
 */
data class GalleryRoute(
    val page: GalleryPage,
    val underlayId: String,
    val saved: List<String> = emptyList(),
    val live: Any? = null
) {
    init { require(underlayId.isNotBlank()) { "route underlayId must be stable and nonblank" } }
}

data class GalleryNavigation(val pages: List<GalleryRoute>) {
    init {
        require(pages.isNotEmpty()) { "navigation must have a root" }
        require(pages.first().page is GalleryPage.Root) { "navigation must begin with a root" }
        require(pages.drop(1).none { it.page is GalleryPage.Root }) {
            "tab switches replace the root; they are not nested pushes"
        }
    }

    val current: GalleryRoute get() = pages.last()
    val depth: Int get() = pages.size - 1
    val returnTo: GalleryRoute? get() = pages.getOrNull(pages.lastIndex - 1)
    /** A nested Collections album still lights Collections, never Pictures. */
    val originTab: GalleryTab get() = (pages.first().page as GalleryPage.Root).tab

    companion object {
        fun root(tab: GalleryTab, underlayId: String) =
            GalleryNavigation(listOf(GalleryRoute(GalleryPage.Root(tab), underlayId)))
    }
}

enum class GalleryDirection { FORWARD, BACK, TAB_SWITCH, NONE }
enum class GalleryMotion { ANIMATED, IMMEDIATE }
enum class GalleryDelegate { MODAL, IME, SEARCH, VIEWER, SELECTION }
enum class GalleryBackKind { DELEGATE, POP_PAGE, SYSTEM_ROOT, UNMAPPED }
enum class GalleryNavEvent { PUSH, POP, SWITCH_TAB, NO_CHANGE }

data class GalleryBackOwners(
    val modal: Boolean = false,
    val ime: Boolean = false,
    val search: Boolean = false,
    val viewer: Boolean = false,
    val selection: Boolean = false,
    /** Explicitly true when existing host flags cannot be uniquely mapped. */
    val unmapped: Set<String> = emptySet()
)

data class GalleryBackChoice(
    val kind: GalleryBackKind,
    val delegate: GalleryDelegate? = null,
    val from: GalleryRoute,
    val to: GalleryRoute? = null,
    val reason: Set<String> = emptySet()
)

/**
 * Transient owners run first. A non-Pictures root returns to Pictures; only
 * Pictures hands Back to the system. Unknown host state reports original flags.
 */
fun chooseGalleryBack(nav: GalleryNavigation, owners: GalleryBackOwners): GalleryBackChoice {
    val current = nav.current
    if (owners.unmapped.isNotEmpty()) return GalleryBackChoice(
        GalleryBackKind.UNMAPPED, from = current, reason = owners.unmapped)
    val owner = when {
        owners.modal -> GalleryDelegate.MODAL
        owners.ime -> GalleryDelegate.IME
        owners.search -> GalleryDelegate.SEARCH
        owners.viewer -> GalleryDelegate.VIEWER
        owners.selection -> GalleryDelegate.SELECTION
        else -> null
    }
    if (owner != null) return GalleryBackChoice(
        GalleryBackKind.DELEGATE, delegate = owner, from = current)
    return nav.returnTo?.let {
        GalleryBackChoice(GalleryBackKind.POP_PAGE, from = current, to = it)
    } ?: if (nav.originTab != GalleryTab.PICTURES) GalleryBackChoice(
        GalleryBackKind.POP_PAGE, from = current,
        to = GalleryRoute(GalleryPage.Root(GalleryTab.PICTURES), "pictures-root")
    ) else GalleryBackChoice(GalleryBackKind.SYSTEM_ROOT, from = current)
}

data class GalleryNavigationOutcome(
    val navigation: GalleryNavigation,
    val event: GalleryNavEvent,
    val direction: GalleryDirection,
    val motion: GalleryMotion,
    val from: GalleryRoute,
    val to: GalleryRoute
)

/**
 * CommitBack is fenced by the route it began on. A late completion cannot pop
 * a newly opened page or repeat a completed pop.
 */
sealed interface GalleryNavigationIntent {
    data class Push(val route: GalleryRoute) : GalleryNavigationIntent
    data class SwitchTab(val route: GalleryRoute) : GalleryNavigationIntent
    data class CommitBack(val from: GalleryRoute) : GalleryNavigationIntent
    data object CancelBack : GalleryNavigationIntent
}

fun reduceGalleryNavigation(
    current: GalleryNavigation,
    intent: GalleryNavigationIntent,
    animationsDisabled: Boolean = false
): GalleryNavigationOutcome {
    val next = when (intent) {
        is GalleryNavigationIntent.Push ->
            if (intent.route == current.current) current
            else {
                require(intent.route.page !is GalleryPage.Root) { "use SwitchTab for a root" }
                GalleryNavigation(current.pages + intent.route)
            }
        is GalleryNavigationIntent.SwitchTab -> {
            require(intent.route.page is GalleryPage.Root) { "SwitchTab requires a root" }
            if (current.depth == 0 && current.current == intent.route) current
            else GalleryNavigation(listOf(intent.route))
        }
        is GalleryNavigationIntent.CommitBack ->
            if (current.current != intent.from) current
            else if (current.depth > 0) GalleryNavigation(current.pages.dropLast(1))
            else if (current.originTab != GalleryTab.PICTURES)
                GalleryNavigation.root(GalleryTab.PICTURES, "pictures-root")
            else current
        GalleryNavigationIntent.CancelBack -> current
    }
    val event = when {
        next == current -> GalleryNavEvent.NO_CHANGE
        intent is GalleryNavigationIntent.Push -> GalleryNavEvent.PUSH
        intent is GalleryNavigationIntent.SwitchTab -> GalleryNavEvent.SWITCH_TAB
        else -> GalleryNavEvent.POP
    }
    val direction = when (event) {
        GalleryNavEvent.PUSH -> GalleryDirection.FORWARD
        GalleryNavEvent.POP -> GalleryDirection.BACK
        GalleryNavEvent.SWITCH_TAB -> GalleryDirection.TAB_SWITCH
        GalleryNavEvent.NO_CHANGE -> GalleryDirection.NONE
    }
    return GalleryNavigationOutcome(
        navigation = next, event = event, direction = direction,
        motion = if (animationsDisabled) GalleryMotion.IMMEDIATE else GalleryMotion.ANIMATED,
        from = current.current, to = next.current)
}

fun galleryNestedRoute(from: GalleryNavigation, destination: GalleryRoute): GalleryNavigation =
    reduceGalleryNavigation(from, GalleryNavigationIntent.Push(destination)).navigation

/**
 * Saved-instance-state-safe route codec. Encodes stable keys only, never media
 * bytes, a mutable list, scroll holder or permission grant. URIs are resolved
 * against the current published catalogue before the host renders them.
 */
object GalleryNavigationCodec {
    fun encode(nav: GalleryNavigation): List<String> = nav.pages.map { route ->
        val tag: String
        val args: List<String>
        when (val page = route.page) {
            is GalleryPage.Root -> { tag = "root"; args = listOf(page.tab.name) }
            is GalleryPage.Album -> { tag = "album"; args = listOf(page.key) }
            is GalleryPage.Person -> { tag = "person"; args = listOf(page.key) }
            is GalleryPage.Viewer -> {
                tag = "viewer"; args = listOf(page.listKey, page.uri, page.detailsOpen.toString())
            }
            is GalleryPage.FaceSearch -> { tag = "face"; args = listOf(page.key) }
            is GalleryPage.FindSimilar -> { tag = "similar"; args = listOf(page.key) }
            GalleryPage.Settings -> { tag = "settings"; args = emptyList() }
            GalleryPage.LibraryStatus -> { tag = "status"; args = emptyList() }
            GalleryPage.LibraryInsights -> { tag = "insights"; args = emptyList() }
            is GalleryPage.SettingsDetail -> { tag = "settings-detail"; args = listOf(page.key) }
            GalleryPage.Stories -> { tag = "stories"; args = emptyList() }
            GalleryPage.PhotoDna -> { tag = "dna"; args = emptyList() }
            GalleryPage.CleanUp -> { tag = "clean-up"; args = emptyList() }
            GalleryPage.Declutter -> { tag = "declutter"; args = emptyList() }
            GalleryPage.HideAlbums -> { tag = "hide"; args = emptyList() }
            GalleryPage.CollectionsLanding -> { tag = "collections"; args = emptyList() }
            GalleryPage.PeopleReview -> { tag = "review"; args = emptyList() }
            GalleryPage.HiddenPeople -> { tag = "hidden-people"; args = emptyList() }
            GalleryPage.IgnoredPeople -> { tag = "ignored-people"; args = emptyList() }
            GalleryPage.NeedsSplitting -> { tag = "split"; args = emptyList() }
            GalleryPage.HiddenNeedsSplitting -> { tag = "hidden-split"; args = emptyList() }
            GalleryPage.SamePerson -> { tag = "same-person"; args = emptyList() }
            is GalleryPage.SearchResults -> { tag = "search"; args = listOf(page.key) }
        }
        // Length-prefixed fields are unambiguous for arbitrary keys and URIs.
        (listOf(tag, route.underlayId, args.size.toString()) + args + route.saved)
            .joinToString("") { "${it.length}:$it" }
    }

    fun decode(encoded: List<String>): GalleryNavigation {
        val pages = encoded.map { entry ->
            val values = ArrayList<String>()
            var index = 0
            while (index < entry.length) {
                val colon = entry.indexOf(':', index)
                require(colon > index) { "invalid route field at $index" }
                val len = entry.substring(index, colon).toInt()
                require(len >= 0 && colon + 1 + len <= entry.length) { "invalid route field length $len" }
                values += entry.substring(colon + 1, colon + 1 + len)
                index = colon + 1 + len
            }
            require(values.size >= 3) { "missing route tag/underlay/arity" }
            val arity = values[2].toInt()
            require(arity >= 0 && values.size >= 3 + arity) { "missing route args" }
            val args = values.subList(3, 3 + arity)
            val saved = values.drop(3 + arity)
            fun arg(i: Int) = args.getOrElse(i) { throw IllegalArgumentException("missing route arg $i") }
            val page: GalleryPage = when (values[0]) {
                "root" -> GalleryPage.Root(GalleryTab.valueOf(arg(0)))
                "album" -> GalleryPage.Album(arg(0))
                "person" -> GalleryPage.Person(arg(0))
                "viewer" -> GalleryPage.Viewer(arg(0), arg(1), arg(2).toBooleanStrict())
                "face" -> GalleryPage.FaceSearch(arg(0))
                "similar" -> GalleryPage.FindSimilar(arg(0))
                "settings" -> GalleryPage.Settings
                "status" -> GalleryPage.LibraryStatus
                "insights" -> GalleryPage.LibraryInsights
                "settings-detail" -> GalleryPage.SettingsDetail(arg(0))
                "stories" -> GalleryPage.Stories
                "dna" -> GalleryPage.PhotoDna
                "clean-up" -> GalleryPage.CleanUp
                "declutter" -> GalleryPage.Declutter
                "hide" -> GalleryPage.HideAlbums
                "collections" -> GalleryPage.CollectionsLanding
                "review" -> GalleryPage.PeopleReview
                "hidden-people" -> GalleryPage.HiddenPeople
                "ignored-people" -> GalleryPage.IgnoredPeople
                "split" -> GalleryPage.NeedsSplitting
                "hidden-split" -> GalleryPage.HiddenNeedsSplitting
                "same-person" -> GalleryPage.SamePerson
                "search" -> GalleryPage.SearchResults(arg(0))
                else -> throw IllegalArgumentException("unknown route tag ${values[0]}")
            }
            GalleryRoute(page, values[1], saved)
        }
        return GalleryNavigation(pages)
    }
}

/**
 * After grant or catalogue changes, inaccessible viewer routes and everything
 * above them are dropped. Never show a restored stale photo or person overlay.
 */
fun GalleryNavigation.withAccessibleMedia(isAccessible: (String) -> Boolean): GalleryNavigation {
    val index = pages.indexOfFirst { route ->
        (route.page as? GalleryPage.Viewer)?.let { !isAccessible(it.uri) } == true
    }
    return if (index < 0) this else GalleryNavigation(pages.take(index).ifEmpty { listOf(pages.first()) })
}
