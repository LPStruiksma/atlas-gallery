package nl.atlas.gallery.featuresearch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * #2266: what the [ScopedFacetPanel] of a search field offers for the words typed in it. "No pictures
 * match" right above the person or album with that very name contradicts itself, so a field says
 * that nothing matches only while it offers nothing either ([noMatchBesideSuggestions]).
 */
@Stable
internal class OfferedSuggestions {
    var any by mutableStateOf(false)
        private set

    /** The suggestions for the last letter are still being read. */
    var reading by mutableStateOf(false)
        private set

    fun report(any: Boolean, reading: Boolean) {
        this.any = any
        this.reading = reading
    }
}

private val LocalOfferedSuggestions = staticCompositionLocalOf<OfferedSuggestions?> { null }

/** The field's own suggestions, reporting to [offered]. */
@Composable
internal fun OfferingSuggestions(offered: OfferedSuggestions, suggestions: @Composable () -> Unit) =
    CompositionLocalProvider(LocalOfferedSuggestions provides offered, content = suggestions)

/** Called by the panel that shows [suggestions] and maybe a date. */
@Composable
internal fun ReportOfferedSuggestions(typed: String?, suggestions: List<SearchSuggestion>, date: Boolean) {
    val offered = LocalOfferedSuggestions.current ?: return
    val answers = suggestions as? SuggestionsFor
    SideEffect { offered.report(suggestions.isNotEmpty() || date, answers != null && answers.typed != typed) }
    DisposableEffect(offered) { onDispose { offered.report(any = false, reading = false) } }
}

/** Suggestions that know which words they were read for; null before the first ones were. */
internal class SuggestionsFor(
    val typed: String?, private val list: List<SearchSuggestion>
) : AbstractList<SearchSuggestion>() {
    override val size: Int get() = list.size
    override fun get(index: Int): SearchSuggestion = list[index]

    /** The same suggestions for the next letter are a new answer: a panel that skips equal ones would wait for ever. */
    override fun equals(other: Any?): Boolean = super.equals(other) && (other !is SuggestionsFor || other.typed == typed)
    override fun hashCode(): Int = super.hashCode()
}

/** [text], or null beside a suggestion or an earlier search ([recent], #2400). While those are being read the last answer stays: nothing jumps per letter. */
@Composable
internal fun noMatchBesideSuggestions(
    text: String?, offered: OfferedSuggestions, recent: Boolean = false
): String? {
    val last = remember(offered) { arrayOfNulls<String>(1) }
    if (!offered.reading) last[0] = text.takeUnless { offered.any }
    // Words that match again need no waiting.
    return last[0].takeIf { text != null && !recent }
}
