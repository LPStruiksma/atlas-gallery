package nl.atlas.gallery.featuredesign

/**
 * FLOW-7A-R: semantic page navigation only. No Compose, Android state, media paths,
 * mutable scroll holders or predictive-gesture progress belong in these values.
 *
 * The adapter in #1592 captures a snapshot at a *committed* navigation event.
 * It must not synthesize a route from a changing tab/album flag during animation.
 */
enum class GalleryTab { PICTURES, ALBUMS, PEOPLE, SEARCH }

sealed interface GalleryPage {
    data class Root(val tab: GalleryTab) : GalleryPage
    /** [key] is a stable, opaque route identity, not a title or a media URI. */
    data class Album(val key: String) : GalleryPage
    data class Person(val key: String) : GalleryPage
    data object Settings : GalleryPage
    data object LibraryStatus : GalleryPage
    data object LibraryInsights : GalleryPage
    data class SettingsDetail(val key: String) : GalleryPage
    data object Stories : GalleryPage
    data object PhotoDna : GalleryPage
    data object Declutter : GalleryPage
    data object HideAlbums : GalleryPage
    data object CollectionsLanding : GalleryPage
    data object PeopleReview : GalleryPage
    data object HiddenPeople : GalleryPage
    data object NeedsSplitting : GalleryPage
    data object HiddenNeedsSplitting : GalleryPage
    data class SearchResults(val key: String) : GalleryPage
}

/** Caller-owned stable ID identifies the *retained* underlay (e.g. grid scroll owner). */
data class GalleryRoute(val page: GalleryPage, val underlayId: String) {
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
 * Explicit precedence. Existing component handlers remain owners; a page animation
 * must never replace them. Unknown host states fail visibly with original flag names.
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
    } ?: GalleryBackChoice(GalleryBackKind.SYSTEM_ROOT, from = current)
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
 * Intents are committed by the owner after gesture completion, not at progress.
 * A completed Back carries the route it started on; a delayed second completion
 * therefore cannot pop a different page.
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
            if (current.current != intent.from || current.depth == 0) current
            else GalleryNavigation(current.pages.dropLast(1))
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

/**
 * A route can change its hosting tab AND selected album in one existing UI event:
 * push the destination over the original underlay; do not infer a tab switch from
 * a temporary host tab=Pictures. Insights opens a row this way and returns to
 * LibraryInsights even though settingsOpen was temporarily false.
 */
fun galleryNestedRoute(from: GalleryNavigation, destination: GalleryRoute): GalleryNavigation =
    reduceGalleryNavigation(from, GalleryNavigationIntent.Push(destination)).navigation
