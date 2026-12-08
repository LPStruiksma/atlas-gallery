package nl.atlas.gallery.featuresearch

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * FIND-5 (#341, frame L): below this much window height above the keyboard
 * (landscape with the IME up), the field, both scope chips and Close share
 * one row so none of them sits under the keyboard.
 */
internal const val ATLAS_SEARCH_SINGLE_ROW_BELOW_DP = 280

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
    /** Optional host state: keeps the expanded origin when a face/image route hides this bar. */
    expandedState: Boolean? = null,
    onExpandedChange: (Boolean) -> Unit = {}
) {
    val history = LocalSearchHistory.current.takeIf { historyScope != null }
    val keyboard = LocalSoftwareKeyboardController.current
    var localExpanded by remember { mutableStateOf(initialExpanded) }
    val expanded = expandedState ?: localExpanded
    val setExpanded: (Boolean) -> Unit = {
        localExpanded = it
        onExpandedChange(it)
    }
    var localScope by remember { mutableStateOf(initialScope) }
    val scope = selectedScope ?: localScope
    val selectScope: (AtlasSearchScope) -> Unit = {
        localScope = it
        onScopeChange(it)
    }
    val close = {
        setExpanded(persistentInline)
        onQueryChange("")
        if (scope != initialScope) {
            selectScope(initialScope)
        }
    }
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
            if (faceTool != null || imageTool != null || filtersTool != null) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    faceTool?.invoke()
                    imageTool?.invoke()
                    filtersTool?.invoke()
                }
            }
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
    Column(modifier.testTag("atlas-search-shared").onGloballyPositioned {
        anchorBottomInWindowPx = kotlin.math.round(it.boundsInWindow().bottom).toInt()
    }) {
        if (persistentInline) {
            contents()
        } else if (initialExpanded) {
            if (expanded) contents() else IconButton(
                onClick = { setExpanded(true) },
                modifier = Modifier.testTag("atlas-search-expand")
            ) { Icon(Icons.Filled.Search, "Search") }
        } else {
            IconButton(
                onClick = { setExpanded(true) },
                modifier = Modifier.testTag("atlas-search-expand")
            ) { Icon(Icons.Filled.Search, "Search this screen") }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = close,
                offset = menuOffset
            ) { contents() }
        }
    }
}
