package nl.atlas.gallery.featuresearch

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.SearchInside
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasPageColor
import nl.atlas.gallery.featuredesign.AtlasPillEdge
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featuredesign.atlasShortWindow

/** BRAND-L7 (#660): the bar grows from the sphere over this long (Quiet Frame v3). */
const val ATLAS_BOTTOM_SEARCH_GROW_MS = AtlasMotion.RIGID_MS

/** BRAND-L7: the history and suggestion list scrolls inside the bar beyond this height. */
internal const val ATLAS_BOTTOM_SEARCH_LIST_MAX_DP = 240

/** From this text size on, the chips above a keyboard no longer all fit in rows of their own. */
private const val ATLAS_BOTTOM_SEARCH_LARGE_FONT = 1.3f

/**
 * BRAND-L7 (#660, Quiet Frame v3 Structure 4): the slab's search sphere opens
 * the current screen's own [AtlasSearch] as a full-width bar directly above
 * the slab, with the keyboard up. Only the placement and focus-on-open
 * change; the screen still owns its query, scope and Whole library handoff.
 *
 * Every anchored (header or popup) [AtlasSearch] registers here while it is
 * composed. The latest one is the current screen's search. A screen without
 * one (the Collections landing, the global Search tab) leaves the sphere's old
 * behaviour to the host.
 *
 * [reopen] brings the bar back, without the keyboard, on the first screen that
 * registers: a rotation keeps the query, so it must keep the bar that shows it.
 */
class AtlasBottomSearchState(reopen: Boolean = false) {
    /**
     * One registered [AtlasSearch]: the content it draws in the bar and how it
     * closes. [kept] is the page's own search when its host keeps it across
     * Back and rotation (#1920); null for a screen that keeps nothing.
     */
    class Entry(internal val kept: ScopedSearchState? = null) {
        /** This page came back with a search that was open in the bar: the bar comes back with it. */
        internal val comesBack: Boolean get() = kept != null && kept.inBar && (kept.active || kept.heldOpen)

        /** #181: this page as a place to search in by face or with a picture; null offers the whole library. */
        internal var inside: () -> SearchInside? = { null }
        internal var content by mutableStateOf<(@Composable () -> Unit)?>(null)
        internal var onOpened: () -> Unit = {}
        internal var onDismiss: () -> Unit = {}
        internal var onClearQuery: () -> Unit = {}
    }

    /**
     * One entry into the full suite (#175) that the host hands off to: faces, a picture, details.
     * One that is [staysInside] (#181) gets the page it was tapped on, where the page is a place to
     * search in, and leaves that page's words and chips on: they are part of what is searched.
     */
    class EntryAction(
        val label: String,
        val tag: String,
        val staysInside: Boolean = false,
        val onClick: (SearchInside?) -> Unit
    )

    /** Set by the host; shown in every bar under the screen's own history and tools. */
    var entryActions: List<EntryAction> by mutableStateOf(emptyList())

    private val entries = mutableStateListOf<Entry>()
    private var active by mutableStateOf<Entry?>(null)

    /** What the bar draws: the active entry, and still the last one while it collapses. */
    private var drawn by mutableStateOf<Entry?>(null)

    /** True while the bar is shown above the slab. */
    var open by mutableStateOf(false)
        private set

    /** True until a restored bar has found its screen. */
    var reopening by mutableStateOf(reopen)
        private set

    /**
     * True while a photo lies over the screen. The viewer mounts the screen under itself to
     * measure the way back, so the open bar's Back would be registered after the viewer's own
     * and take it: the search would go and the photo stay. Back belongs to the photo until then.
     */
    var covered by mutableStateOf(false)

    /** True when the current screen has a search the sphere can open. */
    val available: Boolean get() = entries.isNotEmpty()

    /** Height of the bar over the slab, 0 while closed; messages above the slab keep clear of it. */
    var barHeightPx by mutableIntStateOf(0)
        internal set

    /**
     * What the field shows, or null while it still equals the screen's query.
     * Kept here, not in the bar: a screen may rebuild its header (and with it
     * the entry) on every result, and typing must not lose the cursor.
     */
    internal var field by mutableStateOf<TextFieldValue?>(null)

    /**
     * #1174: the header's own field is being typed in. A header rebuilt for a new result
     * keeps the cursor and the keyboard; one that comes back later (a photo closed) does not.
     */
    internal var headerTyping = false

    /** Queries sent to the screen and not yet seen coming back ([bottomSearchAcknowledge]). */
    internal val sent = ArrayDeque<String>()

    /** Counts explicit openings; each one focuses the field and shows the keyboard once. */
    internal var focusRequests by mutableIntStateOf(0)
        private set
    private var focusHandled = 0

    internal fun takeFocusRequest(): Boolean =
        (focusHandled != focusRequests).also { focusHandled = focusRequests }

    /**
     * Opens the current screen's search above the slab. False when the screen
     * has none, so the caller keeps its own behaviour.
     */
    fun requestOpen(): Boolean {
        val entry = entries.lastOrNull() ?: return false
        entry.kept?.heldOpen = false
        show(entry)
        focusRequests++
        entry.onOpened()
        return true
    }

    /** Counts how often the bar was shown ([ActiveContent]). */
    private var openings by mutableIntStateOf(0)

    private fun show(entry: Entry) {
        openings++
        entry.kept?.inBar = true
        reopening = false
        headerTyping = false
        field = null
        sent.clear()
        active = entry
        drawn = entry
        open = true
    }

    /** The header's search icon while the bar is open: back to the bar's field. */
    internal fun focusIfActive(entry: Entry): Boolean =
        isActive(entry).also { if (it) focusRequests++ }

    /**
     * Entries the open bar drew before their header left composition (the
     * selection bar replaced it). Their screens' queries are cleared with the
     * bar's, so none is left applied out of sight.
     */
    private val replaced = mutableListOf<Entry>()

    /** Close and Back: the screen's search closes as FIND-5 (its query is cleared). */
    fun dismiss() {
        val entry = active
        val earlier = replaced.toList()
        entry?.kept?.heldOpen = false
        close()
        entry?.onDismiss?.invoke()
        earlier.forEach { it.onClearQuery() }
    }

    /**
     * The host's page or photo access changed: the bar closes and its query
     * is cleared, so no filter is left that nobody can see. Unlike [dismiss]
     * it never touches scope, which the new route owns. A page that keeps its
     * search (#1920) is not cleared: Back brings it back with its bar.
     */
    fun dismissForRoute() {
        reopening = false
        headerTyping = false
        endActive(keptToo = false)
        entries.lastOrNull()?.takeIf { it.comesBack }?.let(::show)
    }

    /** Leaving for another search (faces, a picture, details): this page's own search ends. */
    fun leaveSearch() {
        reopening = false
        headerTyping = false
        endActive(keptToo = true)
    }

    /** Follows [action] from [entry]'s search, in the bar or in the header. */
    internal fun start(action: EntryAction, entry: Entry) {
        val inside = if (action.staysInside) entry.inside() else null
        if (inside == null) leaveSearch() else {
            val held = isActive(entry)
            reopening = false
            headerTyping = false
            endActive(keptToo = false)
            entry.kept?.heldOpen = held
        }
        action.onClick(inside)
    }

    private fun endActive(keptToo: Boolean) {
        val entry = active ?: return
        val ended = replaced + entry
        // Held only for the way back to this page, not once the user went on from it.
        if (keptToo || entry !in entries) entry.kept?.heldOpen = false
        close()
        ended.forEach { if (keptToo || it.kept == null) it.onClearQuery() }
    }

    /** Hides the bar without touching the screen's query (the caller resets it or it stays visible). */
    fun close() {
        open = false
        active = null
        replaced.clear()
    }

    /** The bar has left the screen: nothing of the closed search is kept. */
    internal fun released() {
        if (open) return
        drawn = null
        field = null
        sent.clear()
    }

    internal fun isActive(entry: Entry): Boolean = open && active === entry

    internal fun register(entry: Entry) {
        entries.remove(entry)
        entries.add(entry)
        val current = active
        if (!open) {
            if (reopening || entry.comesBack) show(entry)
        } else if (current != null && current !== entry && current !in entries) {
            // The open bar's header came back (selection ended) as a new search:
            // the bar now draws that one, which holds the screen's current query.
            if (current.kept === entry.kept) handOver(current, entry)
            // #1920: another page with its own search. The bar shows that one or nothing.
            else {
                endActive(keptToo = false)
                if (entry.comesBack) show(entry)
            }
        }
    }

    internal fun unregister(entry: Entry) {
        entries.remove(entry)
        // The header was rebuilt and its new search is already here: hand over.
        // Otherwise the open bar keeps [active] even if its header leaves
        // composition (the selection top bar replaces it): its query belongs to
        // the screen. When the header returns, [register] hands the bar to it.
        // The host dismisses the bar on every route change.
        val next = entries.lastOrNull()
        if (isActive(entry) && next != null && next.kept === entry.kept) handOver(entry, next)
    }

    private fun handOver(from: Entry, to: Entry) {
        replaced += from
        replaced.remove(to)
        active = to
        drawn = to
    }

    /**
     * The bar's content belongs to the header: another composition, which updates it while it
     * recomposes. Compose drops such an update when the content only enters the bar in that same
     * pass, and opening does both at once: the bar then kept the first, empty search and never
     * said that nothing matches. Composed while it is measured, the content is in place before
     * the header can update it. Each opening starts again, also while the last one still collapses;
     * a header that is rebuilt hands over in place, so typing keeps its cursor.
     */
    @Composable
    internal fun ActiveContent() {
        key(openings) {
            BoxWithConstraints(propagateMinConstraints = true) { drawn?.content?.invoke() }
        }
    }
}

/** The host's bottom search, or null where there is no slab (tests, secondary hosts). */
val LocalAtlasBottomSearch = staticCompositionLocalOf<AtlasBottomSearchState?> { null }

/** #2303: the bar above the slab is open and says itself that nothing matches, so the page does not say it too. */
@Composable
fun atlasBarSaysNoMatch(): Boolean = LocalAtlasBottomSearch.current?.open == true

/**
 * BRAND-L7: offers one [AtlasSearch] to [state] while it is composed. The
 * caller keeps the query, scope and history; this only draws them in the bar.
 */
@Composable
internal fun AtlasBottomSearchRegistration(
    state: AtlasBottomSearchState,
    entry: AtlasBottomSearchState.Entry,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpened: () -> Unit,
    onClose: () -> Unit,
    onClearQuery: () -> Unit,
    scope: AtlasSearchScope,
    onScope: (AtlasSearchScope) -> Unit,
    showScopeChips: Boolean,
    noMatchText: String?,
    history: SearchHistoryController?,
    historyScope: SearchHistoryScope?,
    onSubmitted: () -> Unit,
    tools: @Composable () -> Unit,
    suggestions: @Composable () -> Unit,
    /** #1920: names the page the field searches in. */
    scopeChip: AtlasSearchScopeChip? = null,
    /** #1920: chips narrow the page, also without words. */
    chipsActive: Boolean = false,
    /** #181: the page as a place to search in. */
    inside: () -> SearchInside? = { null }
) {
    DisposableEffect(state, entry) {
        state.register(entry)
        onDispose { state.unregister(entry) }
    }
    // Added with the screen, so it outranks the screen's own Back also when the
    // screen came back (from a photo, a story) under a bar that stayed open.
    BackHandler(enabled = state.isActive(entry) && !state.covered) { state.dismiss() }
    val bar: @Composable () -> Unit = {
        AtlasBottomSearchContents(state, entry, query, onQueryChange, scope, onScope,
            showScopeChips, noMatchText, history, historyScope, onSubmitted, tools, suggestions,
            scopeChip, chipsActive)
    }
    SideEffect {
        entry.content = bar
        entry.onOpened = onOpened
        entry.onDismiss = onClose
        entry.onClearQuery = onClearQuery
        entry.inside = inside
    }
}

/**
 * BRAND-L7 (#660): the bar's layout above the slab. Suggestions and history
 * stack upward from the field, so they stay above the keyboard and near the
 * thumb; the field sits at the bottom, next to the slab. TalkBack starts at
 * the field (it opens focused), then the scope chips, Close, then the rest.
 * A short window (landscape) puts the chips beside the field.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtlasBottomSearchContents(
    state: AtlasBottomSearchState,
    entry: AtlasBottomSearchState.Entry,
    query: String,
    onQueryChange: (String) -> Unit,
    scope: AtlasSearchScope,
    onScope: (AtlasSearchScope) -> Unit,
    showScopeChips: Boolean,
    noMatchText: String?,
    history: SearchHistoryController?,
    historyScope: SearchHistoryScope?,
    onSubmitted: () -> Unit,
    tools: @Composable () -> Unit,
    suggestions: @Composable () -> Unit,
    scopeChip: AtlasSearchScopeChip?,
    chipsActive: Boolean
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    // The field keeps its own value while the bar is open, so typing never
    // waits a frame for the screen's query to come back. Values it sent are
    // acknowledged as they return; any other value is an outside change (a
    // library or route reset) and replaces the field.
    val field = state.field ?: TextFieldValue(query, TextRange(query.length))
    LaunchedEffect(query) {
        val shown = state.field ?: return@LaunchedEffect
        val outside = bottomSearchAcknowledge(state.sent, query, shown.text) ?: return@LaunchedEffect
        state.field = TextFieldValue(outside, TextRange(outside.length))
    }
    val edit: (TextFieldValue) -> Unit = { value ->
        val bounded = boundSearchQueryInput(value.text)
        val before = (state.field?.text ?: query)
        state.field = if (bounded == value.text) value
            else TextFieldValue(bounded, TextRange(bounded.length))
        // Cursor or composition moves alone do not change the query.
        if (bounded != before) {
            state.sent.addLast(bounded)
            while (state.sent.size > 32) state.sent.removeFirst()
            onQueryChange(bounded)
        }
    }
    val showResults = {
        keyboard?.hide()
        focusManager.clearFocus()
    }
    // Quiet Frame v3: the bar opens focused, with the keyboard. A bar that
    // only came back (after a selection, a photo or a rotation) does not.
    LaunchedEffect(state.focusRequests) {
        if (state.takeFocusRequest()) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    // #2266: not above a suggestion with that very name; Whole library stays under the list.
    val offered = remember { OfferedSuggestions() }
    // #2400: earlier searches that begin with the typed words, over the other rows.
    val recentRows = recentSearchesFor(history, historyScope, field.text, entry.kept)
    val noMatch = noMatchBesideSuggestions(noMatchText, offered, recent = recentRows.isNotEmpty())
    val short = atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    val chips: @Composable () -> Unit = {
        for ((choice, label, tag) in listOf(
            Triple(AtlasSearchScope.THIS_SCREEN, "This screen", "atlas-search-scope-screen"),
            Triple(AtlasSearchScope.LIBRARY, "Whole library", "atlas-search-scope-library")
        )) FilterChip(
            selected = scope == choice,
            onClick = { onScope(choice) },
            label = { Text(label) },
            modifier = Modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget).testTag(tag)
        )
    }
    val chipGroup = Modifier.semantics { isTraversalGroup = true; traversalIndex = -1f }
    // The #660 board: the entries have their own row under the scrolling list, so
    // they are always whole. Large text and a landscape window have no height for
    // that: there they follow the list, on one line that scrolls sideways.
    val entriesScroll = short || LocalDensity.current.fontScale >= ATLAS_BOTTOM_SEARCH_LARGE_FONT
    val entryActions: @Composable () -> Unit = {
        if (state.entryActions.isNotEmpty()) AtlasBottomSearchEntries(entriesScroll) {
            state.entryActions.forEach { EntryChip(state, entry, it) }
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(8.dp)
            .semantics { isTraversalGroup = true }
            .testTag("atlas-search-expanded"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // A collapsing bar keeps its field only: its query is already cleared.
        if (state.isActive(entry)) Column(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = ATLAS_BOTTOM_SEARCH_LIST_MAX_DP.dp)
                .verticalScroll(rememberScrollState())
                .testTag("atlas-bottom-search-list"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (noMatch != null && (field.text.isNotBlank() || chipsActive)) {
                Column(Modifier.padding(horizontal = AtlasTokens.Spacing.Gutter).padding(top = 8.dp)
                    .testTag("atlas-bottom-search-no-results")) {
                    Text(noMatch, style = MaterialTheme.typography.bodyLarge)
                    TextButton(
                        onClick = { onScope(AtlasSearchScope.LIBRARY) },
                        // Its words start where the sentence above it starts.
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget)
                            .testTag("atlas-bottom-search-whole-library")
                    ) { Text("Search whole library") }
                }
            }
            tools()
            if (history != null && historyScope != null) {
                val searchAgain: (SearchHistoryEntry) -> Unit = { picked ->
                    edit(TextFieldValue(picked.text, TextRange(picked.text.length)))
                    history.remember(historyScope, picked)
                    showResults()
                    onSubmitted()
                }
                if (field.text.isBlank() && !chipsActive) RecentSearchPills(
                    entries = history.visible(historyScope),
                    labelOf = { it.text },
                    onPick = searchAgain,
                    onRemove = { history.remove(historyScope, it) },
                    onClear = { history.clear(historyScope) },
                    oneLine = true
                )
                RecentSearchRows(recentRows, searchAgain, Modifier.padding(horizontal = AtlasTokens.Spacing.Gutter))
            }
            // Chips and suggestions start where the entries and scope chips under them start.
            Box(Modifier.padding(horizontal = AtlasTokens.Spacing.Gutter)) {
                OfferingSuggestions(offered, suggestions)
            }
            if (entriesScroll) entryActions()
        }
        if (state.isActive(entry) && !entriesScroll) entryActions()
        if (showScopeChips && !short) FlowRow(
            chipGroup.fillMaxWidth().padding(horizontal = AtlasTokens.Spacing.Gutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) { chips() }
        // TalkBack: field, This screen, Whole library, Close, then the list
        // (FIND-5's order). The row is not a group, so its children sort
        // among the bar's own nodes.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Full 48 dp targets (IconButton alone is 40 dp in Material 3).
            AtlasSearchPill(
                empty = field.text.isEmpty(),
                onClose = { state.dismiss() },
                onClear = {
                    edit(TextFieldValue(""))
                    focus.requestFocus()
                    keyboard?.show()
                },
                modifier = Modifier.weight(1f),
                closeModifier = Modifier.size(AtlasTokens.Spacing.MinimumTarget)
                    .semantics { traversalIndex = -0.5f },
                clearModifier = Modifier.size(AtlasTokens.Spacing.MinimumTarget),
                scopeChip = scopeChip,
                // TalkBack opens on the field, then hears which page it searches in.
                scopeModifier = Modifier.semantics { traversalIndex = -2.5f }
            ) { fieldModifier, decoration ->
                BasicTextField(
                    value = field,
                    onValueChange = edit,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge
                        .copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (history != null && historyScope != null && field.text.isNotBlank()) {
                            history.remember(historyScope, SearchHistoryEntry(field.text.trim()))
                        }
                        showResults()
                        // As in the header: a person's page also looks for the described scene (#2098).
                        if (field.text.isNotBlank()) onSubmitted()
                    }),
                    modifier = fieldModifier.focusRequester(focus)
                        .semantics { traversalIndex = -3f }.testTag("atlas-scoped-search-field"),
                    decorationBox = decoration
                )
            }
            if (showScopeChips && short) Row(
                chipGroup, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) { chips() }
        }
    }
}

@Composable
private fun EntryChip(
    state: AtlasBottomSearchState, entry: AtlasBottomSearchState.Entry, action: AtlasBottomSearchState.EntryAction,
    /** As high as the header's own chips beside it; the place to tap is 48 dp all the same. */
    inHeader: Boolean = false
) = AssistChip(
    // Leaving for another flow closes the bar and clears this screen's query
    // first, unless that flow searches inside what it narrows (#181).
    onClick = { state.start(action, entry) },
    label = { Text(action.label, maxLines = 1, softWrap = false) },
    modifier = (if (inHeader) Modifier else Modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget))
        .testTag(action.tag)
)

/** #181: the entries that search inside this page, in the header's own search too. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HeaderSearchEntries(state: AtlasBottomSearchState, entry: AtlasBottomSearchState.Entry) {
    if (state.entryActions.any { it.staysInside }) FlowRow(
        Modifier.fillMaxWidth().testTag("atlas-header-search-entries"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) { HeaderSearchEntryChips(state, entry) }
}

@Composable
internal fun HeaderSearchEntryChips(state: AtlasBottomSearchState, entry: AtlasBottomSearchState.Entry) {
    for (action in state.entryActions) if (action.staysInside) EntryChip(state, entry, action, inHeader = true)
}

/** Faces, a picture and details (#175): one line at the default text size, wrapped only on a narrow screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtlasBottomSearchEntries(sideways: Boolean, chips: @Composable () -> Unit) {
    val row = Modifier.fillMaxWidth().testTag("atlas-bottom-search-entries")
    if (sideways) Row(
        row.horizontalScroll(rememberScrollState()).padding(horizontal = AtlasTokens.Spacing.Gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) { chips() } else FlowRow(
        row.padding(horizontal = AtlasTokens.Spacing.Gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) { chips() }
}

/**
 * BRAND-L7: matches a query that came back from the screen against the values
 * the bar sent. Returns null when [query] is an acknowledgement (ours, now or
 * a frame late), or the value to show when it is an outside change.
 */
internal fun bottomSearchAcknowledge(sent: ArrayDeque<String>, query: String, fieldText: String): String? {
    val index = sent.lastIndexOf(query)
    if (index >= 0) {
        repeat(index + 1) { sent.removeFirst() }
        return null
    }
    if (query == fieldText) return null
    sent.clear()
    return query
}

/**
 * BRAND-L7: the bar itself, which the slab places right above itself. It grows
 * leftwards from the sphere ([ATLAS_BOTTOM_SEARCH_GROW_MS]); with "remove
 * animations" on (animator scale 0) it is a cut. Back closes it after
 * the keyboard's own Back (two-step Back, FIND-5).
 */
@Composable
fun AtlasBottomSearchPanel(
    state: AtlasBottomSearchState,
    modifier: Modifier = Modifier,
    edge: Dp = AtlasPillEdge
) {
    // "Remove animations" (animator scale 0) makes the bar a cut. Read on
    // each open, so a change in Settings applies to the next one.
    val context = LocalContext.current
    val reduceMotion = remember(state.open) { AtlasMotion.animationsDisabled(context) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var wasOpen by remember { mutableStateOf(state.open) }
    LaunchedEffect(state.open) {
        // The keyboard leaves with the bar, not when its last frame is gone.
        if (wasOpen && !state.open) {
            keyboard?.hide()
            focusManager.clearFocus()
        }
        wasOpen = state.open
    }
    DisposableEffect(state) {
        onDispose {
            state.barHeightPx = 0
            state.headerTyping = false // the page itself left (a photo opened), not only its header
        }
    }
    // The frame is as wide as the growth so far, pinned to the sphere's end.
    Box(modifier.fillMaxWidth().onSizeChanged { state.barHeightPx = it.height },
        contentAlignment = Alignment.BottomEnd) {
        AnimatedVisibility(
            visible = state.open,
            modifier = Modifier.testTag("atlas-bottom-search-frame"),
            enter = if (reduceMotion) EnterTransition.None else
                expandHorizontally(AtlasMotion.rigid(ATLAS_BOTTOM_SEARCH_GROW_MS), expandFrom = Alignment.End) +
                    fadeIn(AtlasMotion.rigid(ATLAS_BOTTOM_SEARCH_GROW_MS)),
            exit = if (reduceMotion) ExitTransition.None else
                shrinkHorizontally(AtlasMotion.rigid(ATLAS_BOTTOM_SEARCH_GROW_MS), shrinkTowards = Alignment.End) +
                    fadeOut(AtlasMotion.rigid(ATLAS_BOTTOM_SEARCH_GROW_MS))
        ) {
            DisposableEffect(state) { onDispose { state.released() } }
            // Added when the bar opens, so it outranks every earlier route handler.
            BackHandler(enabled = state.open && !state.covered) { state.dismiss() }
            // The page's own colour with a rule around it: the field inside is
            // the same mist pill as the header's search (#1599).
            Surface(
                shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
                color = AtlasPageColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, atlasRuleColor()),
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(start = edge, end = edge, top = 8.dp)
                    .testTag("atlas-bottom-search")
            ) {
                state.ActiveContent()
            }
        }
    }
}
