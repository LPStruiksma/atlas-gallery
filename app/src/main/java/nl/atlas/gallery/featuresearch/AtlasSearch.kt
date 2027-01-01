package nl.atlas.gallery.featuresearch

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import nl.atlas.gallery.SearchInside
import nl.atlas.gallery.featuredesign.AtlasHeaderHeight
import nl.atlas.gallery.featuredesign.AtlasHeaderSearchSlot
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasHeaderSearchSlot
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * FIND-5 (#341, frame L): below this much window height above the keyboard
 * (landscape with the IME up), the field, both scope chips and Close share
 * one row so none of them sits under the keyboard.
 */
internal const val ATLAS_SEARCH_SINGLE_ROW_BELOW_DP = 280

/** #1920: the open header search leaves the rest of the window to the results under it. */
private const val ATLAS_SEARCH_HEADER_LIST_SHARE = 0.6f
private val ATLAS_SEARCH_HEADER_LIST_MIN = 120.dp

/** #1920: a long album name is cut here, so the words typed after it keep their room. */
private val ATLAS_SEARCH_SCOPE_MAX_WIDTH = 124.dp
private val ATLAS_SEARCH_SCOPE_MIN_HEIGHT = 32.dp
private const val ATLAS_SEARCH_SCOPE_PICTURE_BELOW_FONT = 1.3f

/** Material3's own top/bottom window margin for a DropdownMenu (MenuVerticalMargin). */
private val ATLAS_SEARCH_MENU_WINDOW_MARGIN = 48.dp

/**
 * #1318: vertical DropdownMenu offset (px) that puts the frame-L popup's top
 * one pixel below Material3's window margin, [menuMarginPx], from an anchor
 * ending at [anchorBottomInWindowPx]. A host that resized for the keyboard
 * already gets that position (no room below the anchor); an unresized host
 * would otherwise drop the popup below the anchor, over the counted Move
 * action that sits just above the keyboard. Null until the anchor is measured.
 */
internal fun atlasSearchSingleRowMenuOffsetPx(anchorBottomInWindowPx: Int, menuMarginPx: Int): Int? =
    if (anchorBottomInWindowPx <= 0) null else menuMarginPx + 1 - anchorBottomInWindowPx

/**
 * True when the panel must use its single-row layout (frame L).
 * [windowHeightDp] is the host view's current height and [keyboardObscuredDp]
 * the part of it the keyboard physically covers ([keyboardObscuredPx]), so a
 * host that resized for the keyboard (nothing covered) and an unresized host
 * (the overlap covered) reach the same available height.
 */
internal fun atlasSearchSingleRow(windowHeightDp: Int, keyboardObscuredDp: Int): Boolean =
    windowHeightDp - keyboardObscuredDp < ATLAS_SEARCH_SINGLE_ROW_BELOW_DP

/**
 * #1318: screen y of the keyboard's top edge, from the host window's own
 * frame bottom on screen and its raw IME inset (which is relative to that
 * frame), or null when no keyboard overlaps the window or the values are not
 * a valid geometry.
 */
internal fun imeTopOnScreen(windowBottomOnScreen: Int, imeBottomInsetPx: Int): Int? =
    if (imeBottomInsetPx > 0 && windowBottomOnScreen > imeBottomInsetPx) {
        windowBottomOnScreen - imeBottomInsetPx
    } else {
        null
    }

/**
 * #1318: pixels of a region ending at [regionBottomOnScreen] that the keyboard
 * physically covers. This is an intersection, never the inset size: a host
 * that already resized above the keyboard still reports the full raw IME
 * inset, and subtracting that again would double-count it.
 */
internal fun keyboardObscuredPx(regionBottomOnScreen: Int, imeTopOnScreen: Int?): Int =
    if (imeTopOnScreen == null) 0 else (regionBottomOnScreen - imeTopOnScreen).coerceAtLeast(0)

/** Screen geometry of a Compose host view and the keyboard over its window. */
internal data class HostWindowGeometry(
    val topOnScreen: Int,
    val heightPx: Int,
    val imeTopOnScreen: Int?
) {
    val bottomOnScreen: Int get() = topOnScreen + heightPx
    val keyboardObscuredPx: Int get() = keyboardObscuredPx(bottomOnScreen, imeTopOnScreen)
}

internal fun View.hostWindowGeometry(): HostWindowGeometry {
    val origin = IntArray(2).also { getLocationOnScreen(it) }
    // The window root spans the window frame the raw insets are relative to,
    // also when the content view inside it was resized for the keyboard.
    val root = rootView
    val rootOrigin = IntArray(2).also { root.getLocationOnScreen(it) }
    val ime = ViewCompat.getRootWindowInsets(this)
        ?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
    return HostWindowGeometry(origin[1], height, imeTopOnScreen(rootOrigin[1] + root.height, ime))
}

/**
 * The current host view's [HostWindowGeometry], re-read after every layout
 * pass of its window. A keyboard inset change requests such a pass even when
 * the host does not resize (ADJUST_NOTHING or a lost resize, #1318).
 */
@Composable
internal fun rememberHostWindowGeometry(): State<HostWindowGeometry> {
    val view = LocalView.current
    val geometry = remember(view) { mutableStateOf(view.hostWindowGeometry()) }
    DisposableEffect(view) {
        val update = { geometry.value = view.hostWindowGeometry() }
        val onGlobalLayout = ViewTreeObserver.OnGlobalLayoutListener { update() }
        val onLayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update() }
        val observer = view.viewTreeObserver
        observer.addOnGlobalLayoutListener(onGlobalLayout)
        view.addOnLayoutChangeListener(onLayout)
        update()
        onDispose {
            (if (observer.isAlive) observer else view.viewTreeObserver)
                .removeOnGlobalLayoutListener(onGlobalLayout)
            view.removeOnLayoutChangeListener(onLayout)
        }
    }
    return geometry
}

/**
 * Single shared search surface, with an icon-anchored expansion on overview
 * headers and an inline form on the global Search destination. The optional
 * tool slots let subsequent FIND units extend it without parallel chrome.
 * The caller owns the query, grant and exact screen/library source boundary.
 */
@Composable
fun AtlasSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    initialExpanded: Boolean = false,
    persistentInline: Boolean = false,
    initialScope: AtlasSearchScope = AtlasSearchScope.THIS_SCREEN,
    selectedScope: AtlasSearchScope? = null,
    showQueryField: Boolean = true,
    showScopeChips: Boolean = true,
    onScopeChange: (AtlasSearchScope) -> Unit = {},
    textTool: (@Composable () -> Unit)? = null,
    faceTool: (@Composable () -> Unit)? = null,
    imageTool: (@Composable () -> Unit)? = null,
    filtersTool: (@Composable () -> Unit)? = null,
    historyTool: (@Composable () -> Unit)? = null,
    suggestionsTool: (@Composable () -> Unit)? = null,
    /**
     * FIND-3a (#182): this bar's own recent searches (never per album or
     * person id). Null, or no [LocalSearchHistory], shows no history.
     */
    historyScope: SearchHistoryScope? = null,
    /**
     * #1599: inside an [AtlasGalleryHeader] the open search replaces the
     * header with a full-width bar (default). False keeps the anchored popup
     * (Declutter's landscape single row, #341/#1318).
     */
    headerBar: Boolean = true,
    /**
     * #1599: shown under the open bar when the caller's results are empty for
     * a non-blank query, e.g. "No albums match “x”". Null shows nothing.
     */
    noMatchText: String? = null,
    /**
     * BRAND-L7 (#660): the same sentence in the bar above the slab, for screens
     * whose own empty state already says it under the header. Blank queries show nothing.
     */
    barNoMatchText: String? = noMatchText,
    /** FIND-COMBO: Close also drops the caller's facet chips, never leaving a hidden filter. */
    onClosed: () -> Unit = {},
    /**
     * #1920: this page's own search, when the host keeps it across Back and
     * rotation. A page that comes back with an active one shows it again, in
     * the header or in the bar above the slab, wherever it was open.
     */
    kept: ScopedSearchState? = null,
    /**
     * Chips narrow the page, also without words: its field and its "no matches" stay in sight,
     * and a folded search says on its icon that a filter is on (#177).
     */
    chipsActive: Boolean = kept?.facets?.hasScopedChips() == true,
    /** #1920: the fixed chip naming the page the search stays in; null shows none. */
    scopeChip: AtlasSearchScopeChip? = null,
    /**
     * #181: this page as a place to search in by face or with a picture, asked at the
     * tap. The page must keep its search ([kept]): what narrows it is part of the place.
     * Null sends both to the whole library.
     */
    inside: (() -> SearchInside?)? = null,
    /**
     * FIND-1A (#2098): the words were committed, by the keyboard's Search key or
     * by picking a recent search. Typing alone never calls it; never for blank words.
     */
    onSubmitted: () -> Unit = {}
) {
    val history = LocalSearchHistory.current.takeIf { historyScope != null }
    val keyboard = LocalSoftwareKeyboardController.current
    val headerSlot = LocalAtlasHeaderSearchSlot.current
        ?.takeIf { headerBar && !persistentInline && !initialExpanded }
    // BRAND-L7 (#660): this is also the screen's search for the slab's sphere,
    // which shows it as a bar above the slab. One search at a time: the bar
    // takes over an open header search, and the header icon goes to the open bar.
    val bottom = LocalAtlasBottomSearch.current.takeIf { !persistentInline && !initialExpanded }
    val filtering = query.isNotBlank() || chipsActive
    // #1174: a header can leave and come back while its screen still filters on words or chips.
    // Rebuilt for a new result while the user types, it goes on as it was. Back later (a
    // photo closed, a rotation, Back to a page with its own search #1920), the field is there
    // with its query, without the keyboard; a search the screen then drops itself closes it again.
    val typing = remember(kept) { headerSlot != null && bottom?.headerTyping == true }
    var resumed by remember(kept) {
        // A page's own search knows where it was open; the bar may still show the page Back left.
        val inBar = if (kept != null) kept.inBar else bottom != null && (bottom.open || bottom.reopening)
        mutableStateOf(headerSlot != null && !typing && filtering && !(bottom != null && inBar))
    }
    var expanded by remember(kept) { mutableStateOf(initialExpanded || typing || resumed) }
    LaunchedEffect(resumed, filtering) {
        if (resumed && !filtering) { resumed = false; expanded = false }
    }
    var localScope by remember { mutableStateOf(initialScope) }
    val scope = selectedScope ?: localScope
    val selectScope: (AtlasSearchScope) -> Unit = {
        localScope = it
        // The whole library is another search: this page's own one ends here,
        // so Back returns to the page as it is without it.
        if (it == AtlasSearchScope.LIBRARY) kept?.clear()
        onScopeChange(it)
    }
    val close = {
        expanded = persistentInline
        bottom?.headerTyping = false
        onQueryChange("")
        onClosed()
        if (scope != initialScope) {
            selectScope(initialScope)
        }
    }
    // #1599: the keyboard's Search key commits the query: it is remembered,
    // the keyboard goes away and the results stay on screen. Only Close
    // (or Back) ends the search; a tap on the page never clears it.
    val focusManager = LocalFocusManager.current
    val submit = {
        if (history != null && historyScope != null && query.isNotBlank()) {
            history.remember(historyScope, SearchHistoryEntry(query.trim()))
        }
        keyboard?.hide()
        if (headerSlot != null) {
            bottom?.headerTyping = false
            focusManager.clearFocus()
        }
        if (query.isNotBlank()) onSubmitted()
    }
    val bottomEntry = remember(kept) { AtlasBottomSearchState.Entry(kept) }
    val expand: () -> Unit = {
        if (bottom?.focusIfActive(bottomEntry) != true) expanded = true
        if (expanded) {
            resumed = false
            kept?.inBar = false
            // Its cursor is in the field before the first letter: a rebuilt header goes on with it.
            if (headerSlot != null) bottom?.headerTyping = true
        }
    }
    if (bottom != null) AtlasBottomSearchRegistration(
        state = bottom,
        entry = bottomEntry,
        query = query,
        onQueryChange = onQueryChange,
        onOpened = { expanded = false },
        onClose = close,
        onClearQuery = { onQueryChange(""); onClosed() },
        scope = scope,
        onScope = selectScope,
        showScopeChips = showScopeChips,
        noMatchText = barNoMatchText,
        history = history,
        historyScope = historyScope,
        onSubmitted = onSubmitted,
        tools = {
            textTool?.invoke()
            faceTool?.invoke()
            imageTool?.invoke()
            filtersTool?.invoke()
            historyTool?.invoke()
        },
        suggestions = { suggestionsTool?.invoke() },
        scopeChip = scopeChip,
        chipsActive = chipsActive,
        inside = { inside?.takeIf { kept != null }?.invoke() }
    )
    // #1318: measure the host window here (the DropdownMenu popup below is
    // a separate window whose own inset does not describe the host). The
    // host may or may not have resized for the keyboard; only the part of it
    // the keyboard physically covers is subtracted.
    val density = LocalDensity.current
    val host by rememberHostWindowGeometry()
    val windowHeightDp = if (host.heightPx > 0) {
        with(density) { host.heightPx.toDp().value.toInt() }
    } else {
        LocalConfiguration.current.screenHeightDp
    }
    val keyboardObscuredDp = with(density) { host.keyboardObscuredPx.toDp().value.toInt() }
    // The IME-limited single-row layout belongs to the anchored overview popup.
    // Persistent inline global Search must retain its normal flexible row even
    // when its host is temporarily resized for the keyboard: fixed-width chips
    // could otherwise consume all width and leave Close with no tappable bounds.
    val singleRow = !persistentInline && showQueryField && showScopeChips &&
        atlasSearchSingleRow(windowHeightDp, keyboardObscuredDp)
    var anchorBottomInWindowPx by remember { mutableIntStateOf(-1) }
    val menuOffset = if (singleRow) {
        atlasSearchSingleRowMenuOffsetPx(
            anchorBottomInWindowPx,
            with(density) { ATLAS_SEARCH_MENU_WINDOW_MARGIN.roundToPx() }
        )?.let { DpOffset(0.dp, with(density) { it.toDp() }) } ?: DpOffset(0.dp, 0.dp)
    } else {
        DpOffset(0.dp, 0.dp)
    }
    val queryField: @Composable (Modifier) -> Unit = { fieldModifier ->
        OutlinedTextField(
            value = query,
            onValueChange = { onQueryChange(boundSearchQueryInput(it)) },
            singleLine = true,
            placeholder = { Text("Search") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                submit()
                // Popup form: Search shows the results, which the popup covers.
                expanded = persistentInline
            }),
            modifier = fieldModifier.testTag("atlas-scoped-search-field")
        )
    }
    val closeButton: @Composable () -> Unit = {
        IconButton(onClick = close, modifier = Modifier.testTag("atlas-search-close")) {
            Icon(Icons.Filled.Close, contentDescription = "Close search")
        }
    }
    val scopeChips: @Composable () -> Unit = {
        FilterChip(
            selected = scope == AtlasSearchScope.THIS_SCREEN,
            onClick = {
                selectScope(AtlasSearchScope.THIS_SCREEN)
            },
            label = { Text("This screen") },
            modifier = Modifier.testTag("atlas-search-scope-screen")
        )
        FilterChip(
            selected = scope == AtlasSearchScope.LIBRARY,
            onClick = {
                selectScope(AtlasSearchScope.LIBRARY)
            },
            label = { Text("Whole library") },
            modifier = Modifier.testTag("atlas-search-scope-library")
        )
    }
    // #2400: earlier searches that begin with the typed words, over the other rows.
    val recentRows = recentSearchesFor(history, historyScope, query, kept)
    val contents: @Composable () -> Unit = {
        Column(
            (if (singleRow) Modifier else Modifier.widthIn(max = 360.dp))
                .testTag("atlas-search-expanded"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (singleRow) {
                // Frame L: field, This screen, Whole library, Close in one
                // row (also the TalkBack order), all above the keyboard.
                Row(
                    Modifier.padding(horizontal = 8.dp).testTag("atlas-search-single-row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    queryField(Modifier.width(240.dp))
                    scopeChips()
                    closeButton()
                }
            } else {
                if (showQueryField) Row(Modifier.fillMaxWidth()) {
                    queryField(Modifier.weight(1f))
                    closeButton()
                }
                // As in the header: large text puts the second chip on its own line.
                if (showScopeChips) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { scopeChips() }
            }
            textTool?.invoke()
            faceTool?.invoke()
            imageTool?.invoke()
            filtersTool?.invoke()
            historyTool?.invoke()
            if (history != null && historyScope != null && showQueryField) {
                val searchAgain: (SearchHistoryEntry) -> Unit = { entry ->
                    onQueryChange(boundSearchQueryInput(entry.text))
                    history.remember(historyScope, entry)
                    onSubmitted()
                }
                if (query.isBlank() && !chipsActive) RecentSearchPills(
                    entries = history.visible(historyScope),
                    labelOf = { it.text },
                    onPick = searchAgain,
                    onRemove = { history.remove(historyScope, it) },
                    onClear = { history.clear(historyScope) }
                )
                RecentSearchRows(recentRows, searchAgain)
            }
            suggestionsTool?.invoke()
        }
    }
    if (headerSlot != null) {
        HeaderSearch(
            slot = headerSlot,
            expanded = expanded,
            covered = bottom?.covered == true,
            onExpand = expand,
            onClose = close,
            modifier = modifier,
            bar = {
                if (bottom != null) HeaderTypingEndsWithTheKeyboard(bottom)
                AtlasHeaderSearchBar(
                    query = query,
                    onQueryChange = {
                        resumed = false
                        bottom?.headerTyping = true
                        onQueryChange(boundSearchQueryInput(it))
                    },
                    onSubmit = submit,
                    onClose = close,
                    // A search that only came back shows its results, not the keyboard.
                    takeFocus = !resumed,
                    trailingChips = if (singleRow) scopeChips else null,
                    scopeChip = scopeChip
                )
                Column(
                    Modifier.fillMaxWidth()
                        // #1920: chips and suggestions scroll here, so the last one is never under the keyboard.
                        .heightIn(max = ((windowHeightDp - keyboardObscuredDp) * ATLAS_SEARCH_HEADER_LIST_SHARE)
                            .dp.coerceAtLeast(ATLAS_SEARCH_HEADER_LIST_MIN))
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = AtlasSpace.Gutter)
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val entries = bottom?.takeIf { inside != null && kept != null }
                    // On its side the page is low and wide: one row holds both, and the photos keep their room.
                    val together = showScopeChips && !singleRow &&
                        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                    if (showScopeChips && !singleRow) {
                        // Large text puts the second chip on its own line instead of breaking its words.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            scopeChips()
                            if (together && entries != null) HeaderSearchEntryChips(entries, bottomEntry)
                        }
                    }
                    val offered = remember { OfferedSuggestions() }
                    val noMatch = noMatchBesideSuggestions(noMatchText, offered, recent = recentRows.isNotEmpty())
                    if (noMatch != null && (query.isNotBlank() || chipsActive)) {
                        Text(
                            noMatch,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("atlas-search-no-match")
                        )
                    }
                    textTool?.invoke()
                    faceTool?.invoke()
                    imageTool?.invoke()
                    filtersTool?.invoke()
                    historyTool?.invoke()
                    if (history != null && historyScope != null) {
                        val searchAgain: (SearchHistoryEntry) -> Unit = { entry ->
                            onQueryChange(boundSearchQueryInput(entry.text))
                            history.remember(historyScope, entry)
                            bottom?.headerTyping = false
                            keyboard?.hide()
                            focusManager.clearFocus()
                            onSubmitted()
                        }
                        if (query.isBlank() && !chipsActive) RecentSearchPills(
                            entries = history.visible(historyScope),
                            labelOf = { it.text },
                            onPick = searchAgain,
                            onRemove = { history.remove(historyScope, it) },
                            onClear = { history.clear(historyScope) }
                        )
                        RecentSearchRows(recentRows, searchAgain)
                    }
                    OfferingSuggestions(offered) { suggestionsTool?.invoke() }
                    if (entries != null && !together) HeaderSearchEntries(entries, bottomEntry)
                }
            }
        )
        return
    }
    Column(modifier.testTag("atlas-search-shared").onGloballyPositioned {
        anchorBottomInWindowPx = kotlin.math.round(it.boundsInWindow().bottom).toInt()
    }) {
        if (persistentInline) {
            contents()
        } else if (initialExpanded) {
            if (expanded) contents() else IconButton(
                onClick = { expanded = true },
                modifier = Modifier.testTag("atlas-search-expand")
            ) { Icon(Icons.Filled.Search, "Search") }
        } else {
            val active = query.isNotBlank() || chipsActive
            IconButton(
                onClick = expand,
                modifier = Modifier.testTag("atlas-search-expand")
            ) {
                Icon(
                    Icons.Filled.Search,
                    "Search this screen" + (if (active) ", showing ${if (chipsActive) "filtered " else ""}results" else "") +
                        if (query.isNotBlank()) " for $query" else "",
                    tint = if (active) MaterialTheme.colorScheme.primary else LocalContentColor.current
                )
            }
            DropdownMenu(
                expanded = expanded,
                // #1599: a tap outside only folds the popup away; the query
                // and its results stay until Close clears them.
                onDismissRequest = { expanded = false },
                offset = menuOffset
            ) { contents() }
        }
    }
}

/**
 * #1599: the header form. Closed, it is the header's search icon; open, it
 * hands [bar] to the enclosing header, which draws it in place of its title
 * row, and Back closes it, unless the screen is [covered] by an open photo:
 * the viewer mounts the screen under itself, and Back still belongs to it.
 */
@Composable
private fun HeaderSearch(
    slot: AtlasHeaderSearchSlot,
    expanded: Boolean,
    covered: Boolean,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
    bar: @Composable () -> Unit
) {
    val latestBar = rememberUpdatedState(bar)
    val stableBar: @Composable () -> Unit = remember {
        { Column(Modifier.fillMaxWidth().testTag("atlas-search-expanded")) { latestBar.value() } }
    }
    DisposableEffect(slot, expanded) {
        if (expanded) slot.bar = stableBar
        onDispose { if (slot.bar === stableBar) slot.bar = null }
    }
    BackHandler(enabled = expanded && !covered, onBack = onClose)
    if (!expanded) {
        IconButton(
            onClick = onExpand,
            modifier = modifier.testTag("atlas-search-expand")
        ) { Icon(Icons.Filled.Search, "Search this screen") }
    }
}

/** #1174: once the user puts the keyboard away, a rebuilt header must not bring it back. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeaderTypingEndsWithTheKeyboard(state: AtlasBottomSearchState) {
    val shown = WindowInsets.isImeVisible
    var wasShown by remember { mutableStateOf(false) }
    LaunchedEffect(shown) {
        if (wasShown && !shown) state.headerTyping = false
        wasShown = shown
    }
}

/**
 * #1599: one rounded full-width search field: Close (back arrow) on the
 * left, the query, and Clear on the right once something is typed. It opens
 * with the keyboard up, unless [takeFocus] is false (a search that came back).
 */
@Composable
internal fun AtlasHeaderSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClose: () -> Unit,
    takeFocus: Boolean = true,
    trailingChips: (@Composable () -> Unit)? = null,
    scopeChip: AtlasSearchScopeChip? = null
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (takeFocus) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    // #1174: a field that comes back with text has its cursor after it, as it was left.
    var typed by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    val shown = if (typed.text == query) typed else TextFieldValue(query, TextRange(query.length))
    val colors = MaterialTheme.colorScheme
    // The header may sit on a bare background (no Surface): set the icon colour here.
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = AtlasHeaderHeight)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("atlas-search-bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AtlasSearchPill(
            empty = query.isEmpty(),
            onClose = onClose,
            onClear = { onQueryChange(""); focus.requestFocus(); keyboard?.show() },
            modifier = Modifier.weight(1f),
            scopeChip = scopeChip
        ) { fieldModifier, decoration ->
            BasicTextField(
                value = shown,
                onValueChange = { next ->
                    // [query] is one frame old: a second edit in the same frame that returns to
                    // it is still an edit after what was typed last.
                    val edited = next.text != typed.text || next.text != query
                    typed = next
                    if (edited) onQueryChange(next.text)
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = fieldModifier.focusRequester(focus)
                    .testTag("atlas-scoped-search-field"),
                decorationBox = decoration
            )
        }
        trailingChips?.invoke()
    }
    }
}

/**
 * The rounded pill around a search field: Close (back arrow), the caller's
 * [field], and Clear once something is typed. The header's bar (#1599) and the
 * bar above the slab (BRAND-L7, #660) share it, so search looks the same in both.
 * [scopeChip] (#1920) is the fixed ink chip in front of the words: the page the
 * search stays in.
 */
@Composable
internal fun AtlasSearchPill(
    empty: Boolean,
    onClose: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    closeModifier: Modifier = Modifier,
    clearModifier: Modifier = Modifier,
    scopeChip: AtlasSearchScopeChip? = null,
    scopeModifier: Modifier = Modifier,
    field: @Composable (Modifier, @Composable (@Composable () -> Unit) -> Unit) -> Unit
) {
    Row(
        modifier.heightIn(min = 52.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClose, modifier = closeModifier.testTag("atlas-search-close")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close search")
        }
        if (scopeChip != null) AtlasSearchScopeInk(scopeChip, scopeModifier)
        field(Modifier.weight(1f)) { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (empty) Text(
                    "Search",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                inner()
            }
        }
        if (!empty) {
            IconButton(onClick = onClear, modifier = clearModifier.testTag("atlas-search-clear")) {
                Icon(Icons.Filled.Close, contentDescription = "Clear search")
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}

/** Signature idea 5: the page the search stays in, in ink. It names a place; it is not a button. */
@Composable
private fun AtlasSearchScopeInk(chip: AtlasSearchScopeChip, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val paper = MaterialTheme.colorScheme.background
    val style = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    // Large text needs the picture's room for the name.
    val picture = chip.picture.takeIf { density.fontScale < ATLAS_SEARCH_SCOPE_PICTURE_BELOW_FONT }
    val height = with(density) { style.lineHeight.toDp() + 4.dp }.coerceAtLeast(ATLAS_SEARCH_SCOPE_MIN_HEIGHT)
    Row(
        modifier.padding(end = 10.dp).height(height).widthIn(max = ATLAS_SEARCH_SCOPE_MAX_WIDTH)
            .clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
            .background(ink)
            .semantics(mergeDescendants = true) { contentDescription = "Inside ${chip.label}" }
            .testTag("atlas-search-scope-chip"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (picture != null) Box(Modifier.size(height)) { picture(Modifier.fillMaxSize()) }
        Text(
            chip.label,
            style = style,
            color = paper,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
    }
}
