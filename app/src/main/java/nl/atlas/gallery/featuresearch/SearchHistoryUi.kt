package nl.atlas.gallery.featuresearch

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import nl.atlas.gallery.featuredesign.AtlasTokens

private object SearchHistoryStoreHolder {
    @Volatile private var store: SearchHistoryStore? = null

    fun get(context: Context): SearchHistoryStore = store ?: synchronized(this) {
        store ?: run {
            val app = context.applicationContext
            // filesDir is resolved on the I/O thread inside the file seam.
            SearchHistoryStore(SearchHistoryFile.atomic {
                File(app.filesDir, "search-history-v1.txt")
            }).also { store = it }
        }
    }
}

/** One store per process, so rotation or a new Activity keeps the same history. */
fun searchHistoryStoreFor(context: Context): SearchHistoryStore = SearchHistoryStoreHolder.get(context)

/**
 * The live history for the UI: reads [state], writes through [store] on I/O,
 * and offers Undo on the shared [snackbar]. Undo snackbars hold no query text.
 */
@Stable
class SearchHistoryController(
    private val store: SearchHistoryStore,
    private val stateHolder: State<SearchHistoryState>,
    private val scope: CoroutineScope,
    val snackbar: SnackbarHostState,
    /** Opaque keys of people who currently have a name (null: none known yet). */
    private val namedPersonKeys: () -> Set<String>
) {
    val state: SearchHistoryState get() = stateHolder.value

    private fun change(op: (SearchHistoryState) -> SearchHistoryState) {
        if (store.update(op)) scope.launch(Dispatchers.IO) { store.flush() }
    }

    /** Shown pills for [scope]: hides any person who is no longer named. */
    fun visible(scope: SearchHistoryScope): List<SearchHistoryEntry> {
        val named = namedPersonKeys()
        return state.shown(scope).filter { entry -> entry.personKeys.all { it in named } }
    }

    /** Every kept search of [scope], not only the pills, without a person who is no longer named. */
    internal fun earlier(scope: SearchHistoryScope): List<SearchHistoryEntry> {
        if (!state.enabled) return emptyList()
        val named = namedPersonKeys()
        return state.entries(scope).filter { entry -> entry.personKeys.all { it in named } }
    }

    /** #2400: the searches of [scope] that [typed] is the beginning of, for the rows under the field. */
    internal fun matching(scope: SearchHistoryScope, typed: String): List<SearchHistoryEntry> =
        if (typed.isBlank()) emptyList() else matchingRecentSearches(earlier(scope), typed)

    fun remember(scope: SearchHistoryScope, entry: SearchHistoryEntry) =
        change { it.remember(scope, entry) }

    fun remove(scope: SearchHistoryScope, entry: SearchHistoryEntry) =
        withUndo("Removed") { it.remove(scope, entry) }

    fun clear(scope: SearchHistoryScope) = withUndo("Recent searches cleared") { it.clear(scope) }

    fun clearAll() = withUndo("Search history cleared") { it.clearAll() }

    fun setEnabled(on: Boolean) {
        if (on) change { it.withEnabled(true) } else withUndo("Search history off") { it.withEnabled(false) }
    }

    fun onGrant(level: SearchGrantLevel) = change { it.onGrant(level) }

    private fun withUndo(message: String, op: (SearchHistoryState) -> SearchHistoryState) {
        val before = store.state.value
        if (!store.update(op) && store.state.value == before) return
        scope.launch(Dispatchers.IO) { store.flush() }
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo",
                withDismissAction = false, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) change { it.restore(before) }
        }
    }
}

/** Provided once by MainActivity; null (tests, previews) means no history UI. */
val LocalSearchHistory = staticCompositionLocalOf<SearchHistoryController?> { null }

/**
 * Undo messages for history actions, drawn over the app (not in the
 * Scaffold slot, which ignores the keyboard): it sits right above an open
 * IME ([keyboardClearance]), and [bottomClearance] above the navigation bar otherwise.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchHistorySnackbarHost(
    controller: SearchHistoryController?,
    modifier: Modifier = Modifier,
    /** Space kept free above the navigation bar while the keyboard is closed. */
    bottomClearance: Dp = 0.dp,
    /** Space kept free above an open keyboard: more when the search bar sits on it (BRAND-L7). */
    keyboardClearance: Dp = 8.dp
) {
    if (controller == null) return
    val imeOpen = WindowInsets.isImeVisible
    SnackbarHost(controller.snackbar,
        modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .padding(bottom = if (imeOpen) keyboardClearance else bottomClearance)
            .testTag("atlas-search-history-snackbar"))
}

/** How many earlier searches stand above the other rows while typing (#2400). */
internal const val RECENT_SEARCH_ROWS = 2

/**
 * #2400 (FIND-3B3): the newest [RECENT_SEARCH_ROWS] of [entries] (newest first) that hold every
 * typed word at the start of one of their own, by the words the search itself compares (case and
 * accents aside). The search that is already in the field is not offered. [wordsOf] adds the names
 * of the people in it, where a search can hold them.
 */
internal fun matchingRecentSearches(
    entries: List<SearchHistoryEntry>, typed: String, wordsOf: (SearchHistoryEntry) -> String = { it.text }
): List<SearchHistoryEntry> {
    val words = admittedSearchQueryWordsOrNull(typed).orEmpty()
    if (words.isEmpty()) return emptyList()
    return entries.asSequence()
        .map { it to admittedSearchQueryWordsOrNull(wordsOf(it)).orEmpty() }
        .filter { (_, own) -> own != words && words.all { word -> own.any { it.hasWordStarting(word) } } }
        .distinctBy { (_, own) -> own }
        .map { (entry, _) -> entry }
        .take(RECENT_SEARCH_ROWS).toList()
}

/** Also after punctuation, as names of people and albums match: "neil" finds O'Neil. */
private fun String.hasWordStarting(word: String): Boolean {
    var at = indexOf(word)
    while (at > 0 && this[at - 1].isLetterOrDigit()) at = indexOf(word, at + 1)
    return at >= 0
}

/**
 * The rows a field offers for [typed]; none without a history or a [scope] of its own, and none for
 * words that the Search key took in [kept]: their photos are shown now, and the photos get the room.
 */
@Composable
internal fun recentSearchesFor(
    history: SearchHistoryController?, scope: SearchHistoryScope?, typed: String, kept: ScopedSearchState?
): List<SearchHistoryEntry> = if (history == null || scope == null || kept != null && kept.asked > 0) emptyList()
    else history.matching(scope, typed)

/**
 * #2400: earlier searches above the other rows while typing, drawn as those rows are ([ScopedFacetPanel]),
 * with the pills' icon where a person or an album shows its picture. A tap searches again, as on a pill.
 */
@Composable
internal fun RecentSearchRows(
    entries: List<SearchHistoryEntry>, onPick: (SearchHistoryEntry) -> Unit, modifier: Modifier = Modifier,
    labelOf: (SearchHistoryEntry) -> String = { it.text }
) {
    if (entries.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        entries.forEach { entry ->
            val label = labelOf(entry)
            SearchOfferRow(Icons.Outlined.History, label, "Recent search",
                "Recent search $label, search again", "atlas-search-recent-row") { onPick(entry) }
        }
    }
}

/** One offered row without a picture of its own: its words start where those of a person or an album do. */
@Composable
internal fun SearchOfferRow(
    icon: ImageVector?, title: String, detail: String, spoken: String, tag: String,
    /** What TalkBack adds after [spoken], such as the number of photos. */
    state: String? = null,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = AtlasTokens.Spacing.MinimumTarget)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = spoken
                if (state != null) stateDescription = state
            }
            .testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.padding(vertical = 4.dp).size(44.dp), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * #134 + FIND-3a: "Recent searches" header with Clear (this scope), then up to
 * ten 32 dp pills that wrap; each pill has a trailing ✕ to remove it.
 * Query text never goes into a saveable key or saved-state Bundle here.
 */
@Composable
fun RecentSearchPills(
    entries: List<SearchHistoryEntry>,
    labelOf: (SearchHistoryEntry) -> String,
    onPick: (SearchHistoryEntry) -> Unit,
    onRemove: (SearchHistoryEntry) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    /** BRAND-L7 (#660): one line that scrolls sideways, for the bar above the keyboard. */
    oneLine: Boolean = false
) {
    if (entries.isEmpty()) return
    if (oneLine) {
        Row(modifier.fillMaxWidth().padding(end = 4.dp).testTag("atlas-search-recents"),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.History, "Recent searches", Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                entries.take(SearchHistoryState.SHOWN).forEach { entry ->
                    // A long search keeps room for the next one to show beside it.
                    RecentSearchPill(labelOf(entry), { onPick(entry) }, { onRemove(entry) },
                        Modifier.widthIn(max = 220.dp))
                }
            }
            TextButton(onClick = onClear,
                modifier = Modifier.testTag("atlas-search-recents-clear")) { Text("Clear") }
        }
        return
    }
    Column(modifier.fillMaxWidth().testTag("atlas-search-recents"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().padding(end = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            // The heading wraps at a large font, never the button's one word.
            SearchSectionHeader("Recent searches", Modifier.weight(1f))
            TextButton(onClick = onClear,
                modifier = Modifier.testTag("atlas-search-recents-clear")) { Text("Clear") }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            entries.take(SearchHistoryState.SHOWN).forEach { entry ->
                RecentSearchPill(labelOf(entry), { onPick(entry) }, { onRemove(entry) })
            }
        }
    }
}

@Composable
private fun RecentSearchPill(
    label: String, onPick: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier
) {
    InputChip(
        selected = false,
        onClick = onPick,
        label = { Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            // The ✕ fills the chip height so it is easy to hit
            // without the chip growing past #134's 32 dp.
            Box(Modifier.size(width = 32.dp, height = 32.dp)
                .clickable(role = Role.Button, onClick = onRemove)
                .semantics {
                    contentDescription = "Remove “$label” from recent searches"
                }
                .testTag("atlas-search-recent-remove"),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, null, Modifier.size(InputChipDefaults.IconSize))
            }
        },
        shape = SearchChipShape,
        modifier = modifier.testTag("atlas-search-recent")
    )
}
