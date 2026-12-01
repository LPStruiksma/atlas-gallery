package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/**
 * FIND-5 (#341, frame L): below this much window height above the keyboard
 * (landscape with the IME up), the field, both scope chips and Close share
 * one row so none of them sits under the keyboard.
 */
internal const val ATLAS_SEARCH_SINGLE_ROW_BELOW_DP = 280

/**
 * True when the panel must use its single-row layout (frame L).
 * [windowHeightDp] is the host window's current height, so a window that
 * resizes for the keyboard (and reports no IME inset) counts as well as an
 * edge-to-edge window that reports the keyboard as [imeBottomDp].
 */
internal fun atlasSearchSingleRow(windowHeightDp: Int, imeBottomDp: Int): Boolean =
    windowHeightDp - imeBottomDp < ATLAS_SEARCH_SINGLE_ROW_BELOW_DP

/**
 * Single shared search surface, with an icon-anchored expansion on overview
 * headers and an inline form on the global Search destination. The optional
 * tool slots let subsequent FIND units extend it without parallel chrome.
 * The caller owns the query, grant and exact screen/library source boundary.
 */
@OptIn(ExperimentalLayoutApi::class)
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
     * BRAND-L7 (#660): the screen found nothing for the current query. The
     * bar above the slab then says so and offers the Whole library handoff.
     */
    noResults: Boolean = false,
    /** What the screen lists, for the no-results sentence ("pictures", "people", "albums"). */
    noResultsNoun: String = "pictures"
) {
    val history = LocalSearchHistory.current.takeIf { historyScope != null }
    val keyboard = LocalSoftwareKeyboardController.current
    var expanded by remember { mutableStateOf(initialExpanded) }
    var localScope by remember { mutableStateOf(initialScope) }
    val scope = selectedScope ?: localScope
    val selectScope: (AtlasSearchScope) -> Unit = {
        localScope = it
        onScopeChange(it)
    }
    val close = {
        expanded = persistentInline
        onQueryChange("")
        if (scope != initialScope) {
            selectScope(initialScope)
        }
    }
    // BRAND-L7 (#660): an anchored search is also this screen's search for
    // the slab sphere, which shows it as a bar above the slab.
    val bottom = LocalAtlasBottomSearch.current.takeIf { !persistentInline && !initialExpanded }
    val bottomEntry = remember { AtlasBottomSearchState.Entry() }
    if (bottom != null) {
        DisposableEffect(bottom, bottomEntry) {
            bottom.register(bottomEntry)
            onDispose { bottom.unregister(bottomEntry) }
        }
    }
    val bottomActive = bottom?.isActive(bottomEntry) == true
    // Read the keyboard inset here, in the host window: the DropdownMenu
    // popup below does not receive the IME inset itself.
    val density = LocalDensity.current
    val imeBottomDp = with(density) { WindowInsets.ime.getBottom(density).toDp().value.toInt() }
    // The host view's own height, not the window container: a window that
    // resizes for the keyboard shrinks this view and reports no IME inset.
    val hostView = LocalView.current
    var hostHeightPx by remember(hostView) { mutableIntStateOf(hostView.height) }
    DisposableEffect(hostView) {
        val listener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            hostHeightPx = bottom - top
        }
        hostView.addOnLayoutChangeListener(listener)
        hostHeightPx = hostView.height
        onDispose { hostView.removeOnLayoutChangeListener(listener) }
    }
    val windowHeightDp = if (hostHeightPx > 0) {
        with(density) { hostHeightPx.toDp().value.toInt() }
    } else {
        LocalConfiguration.current.screenHeightDp
    }
    // The IME-limited single-row layout belongs to the anchored overview popup.
    // Persistent inline global Search must retain its normal flexible row even
    // when its host is temporarily resized for the keyboard: fixed-width chips
    // could otherwise consume all width and leave Close with no tappable bounds.
    val singleRow = !persistentInline && showQueryField && showScopeChips &&
        atlasSearchSingleRow(windowHeightDp, imeBottomDp)
    val queryField: @Composable (Modifier) -> Unit = { fieldModifier ->
        OutlinedTextField(
            value = query,
            onValueChange = { onQueryChange(boundSearchQueryInput(it)) },
            singleLine = true,
            placeholder = { Text("Search") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                if (history != null && historyScope != null && query.isNotBlank()) {
                    history.remember(historyScope, SearchHistoryEntry(query.trim()))
                }
                keyboard?.hide()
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
                if (showScopeChips) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    scopeChips()
                }
            }
            textTool?.invoke()
            faceTool?.invoke()
            imageTool?.invoke()
            filtersTool?.invoke()
            historyTool?.invoke()
            if (history != null && historyScope != null && showQueryField && query.isBlank()) {
                RecentSearchPills(
                    entries = history.visible(historyScope),
                    labelOf = { it.text },
                    onPick = { entry ->
                        onQueryChange(boundSearchQueryInput(entry.text))
                        history.remember(historyScope, entry)
                    },
                    onRemove = { history.remove(historyScope, it) },
                    onClear = { history.clear(historyScope) }
                )
            }
            suggestionsTool?.invoke()
        }
    }
    if (bottom != null) {
        val closeBar = {
            close()
            bottom.close(bottomEntry)
        }
        val bottomContents: @Composable () -> Unit = {
            // The field keeps its own value while the bar is open, so typing
            // never waits a frame for the screen's query to come back. Values
            // it sent are acknowledged as they return; any other value is an
            // outside change (a grant or route reset) and replaces the field.
            var field by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
            val sent = remember { ArrayDeque<String>() }
            val send: (String) -> Unit = { text ->
                sent.addLast(text)
                while (sent.size > 32) sent.removeFirst()
                onQueryChange(text)
            }
            LaunchedEffect(query) {
                when (val acked = bottomSearchAcknowledge(sent, query, field.text)) {
                    null -> Unit
                    else -> field = TextFieldValue(acked, TextRange(acked.length))
                }
            }
            val setQuery: (String) -> Unit = { text ->
                val bounded = boundSearchQueryInput(text)
                field = TextFieldValue(bounded, TextRange(bounded.length))
                send(bounded)
            }
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                // Quiet Frame v3: the bar opens focused, with the keyboard.
                runCatching { focus.requestFocus() }
                keyboard?.show()
            }
            AtlasBottomSearchContents(
                field = field,
                onFieldChange = { value ->
                    val bounded = boundSearchQueryInput(value.text)
                    val changed = bounded != field.text
                    field = if (bounded == value.text) value
                        else TextFieldValue(bounded, TextRange(bounded.length))
                    // Cursor or composition moves alone do not change the query.
                    if (changed) send(bounded)
                },
                onSearch = {
                    val text = field.text
                    if (history != null && historyScope != null && text.isNotBlank()) {
                        history.remember(historyScope, SearchHistoryEntry(text.trim()))
                    }
                    keyboard?.hide()
                },
                focus = focus,
                scope = scope,
                showScopeChips = showScopeChips,
                onScope = selectScope,
                onClose = closeBar,
                noResults = noResults && field.text.isNotBlank(),
                noResultsNoun = noResultsNoun,
                tools = {
                    textTool?.invoke()
                    faceTool?.invoke()
                    imageTool?.invoke()
                    filtersTool?.invoke()
                    historyTool?.invoke()
                    if (history != null && historyScope != null && field.text.isBlank()) {
                        RecentSearchPills(
                            entries = history.visible(historyScope),
                            labelOf = { it.text },
                            onPick = { entry ->
                                setQuery(entry.text)
                                history.remember(historyScope, entry)
                            },
                            onRemove = { history.remove(historyScope, it) },
                            onClear = { history.clear(historyScope) }
                        )
                    }
                    suggestionsTool?.invoke()
                }
            )
        }
        SideEffect {
            bottomEntry.content = bottomContents
            bottomEntry.onDismiss = close
            bottomEntry.onClearQuery = { onQueryChange("") }
            // One search at a time: the anchored popup gives way to the bar.
            if (bottomActive && expanded) expanded = false
        }
    }
    Column(modifier.testTag("atlas-search-shared")) {
        if (persistentInline) {
            contents()
        } else if (initialExpanded) {
            if (expanded) contents() else IconButton(
                onClick = { expanded = true },
                modifier = Modifier.testTag("atlas-search-expand")
            ) { Icon(Icons.Filled.Search, "Search") }
        } else {
            IconButton(
                onClick = { expanded = true },
                modifier = Modifier.testTag("atlas-search-expand")
            ) { Icon(Icons.Filled.Search, "Search this screen") }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = close
            ) { contents() }
        }
    }
}

/**
 * BRAND-L7 (#660): the bar's layout above the slab. Suggestions and history
 * stack upward from the field, so they stay above the keyboard and near the
 * thumb; the field row sits at the bottom, next to the slab. TalkBack starts
 * at the field (it opens focused), then the scope chips, Close, then the rest.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AtlasBottomSearchContents(
    field: TextFieldValue,
    onFieldChange: (TextFieldValue) -> Unit,
    onSearch: () -> Unit,
    focus: FocusRequester,
    scope: AtlasSearchScope,
    showScopeChips: Boolean,
    onScope: (AtlasSearchScope) -> Unit,
    onClose: () -> Unit,
    noResults: Boolean,
    noResultsNoun: String,
    tools: @Composable () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(8.dp)
            .semantics { isTraversalGroup = true }
            .testTag("atlas-search-expanded"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = ATLAS_BOTTOM_SEARCH_LIST_MAX_DP.dp)
                .verticalScroll(rememberScrollState())
                .testTag("atlas-bottom-search-list"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (noResults) {
                val shown = field.text.trim()
                Column(Modifier.padding(horizontal = 8.dp).testTag("atlas-bottom-search-no-results")) {
                    Text("No $noResultsNoun match \u2018$shown\u2019 on this screen.",
                        style = MaterialTheme.typography.bodyLarge)
                    Text("Try fewer words, or search your whole library.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(
                        onClick = { onScope(AtlasSearchScope.LIBRARY) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-bottom-search-whole-library")
                    ) { Text("Search whole library") }
                }
            }
            tools()
            // Faces, a picture and details: the full suite's entry points (#175),
            // which the host hands off to its existing flows.
            val host = LocalAtlasBottomSearch.current
            host?.entryActions?.takeIf { it.isNotEmpty() }?.let { actions ->
                FlowRow(
                    Modifier.fillMaxWidth().testTag("atlas-bottom-search-entries"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    actions.forEach { action ->
                        AssistChip(
                            // Leaving for another flow closes the bar and clears
                            // this screen's query first: no filter is left behind.
                            onClick = { host.dismissForRoute(); action.onClick() },
                            label = { Text(action.label) },
                            leadingIcon = { Icon(action.icon, null) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag(action.tag)
                        )
                    }
                }
            }
        }
        if (showScopeChips) FlowRow(
            Modifier.fillMaxWidth().semantics { isTraversalGroup = true; traversalIndex = -1f },
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = scope == AtlasSearchScope.THIS_SCREEN,
                onClick = { onScope(AtlasSearchScope.THIS_SCREEN) },
                label = { Text("This screen") },
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-search-scope-screen")
            )
            FilterChip(
                selected = scope == AtlasSearchScope.LIBRARY,
                onClick = { onScope(AtlasSearchScope.LIBRARY) },
                label = { Text("Whole library") },
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-search-scope-library")
            )
        }
        // TalkBack: field, This screen, Whole library, Close, then the list
        // (FIND-5's order). The row is not a group, so its two children sort
        // among the bar's own nodes.
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = field,
                onValueChange = onFieldChange,
                singleLine = true,
                placeholder = { Text("Search photos, people, places") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.weight(1f).focusRequester(focus)
                    .semantics { traversalIndex = -3f }.testTag("atlas-scoped-search-field")
            )
            // A full 48 dp target (IconButton alone is 40 dp in Material 3).
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)
                .semantics { traversalIndex = -0.5f }.testTag("atlas-search-close")) {
                Icon(Icons.Filled.Close, contentDescription = "Close search")
            }
        }
    }
}

/** BRAND-L7: the history and suggestion list scrolls inside the bar beyond this height. */
internal const val ATLAS_BOTTOM_SEARCH_LIST_MAX_DP = 240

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
