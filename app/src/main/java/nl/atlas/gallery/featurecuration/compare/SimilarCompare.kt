package nl.atlas.gallery.featurecuration.compare

import nl.atlas.gallery.featurecuration.quality.ConservativeKeeper
import nl.atlas.gallery.featurecuration.quality.KeeperCandidate
import nl.atlas.gallery.featurecuration.quality.KeeperDecision

/**
 * TIDY-1C (#944): deliberate side-by-side or quick-flip comparison of similar
 * photos inside a Photo DNA review deck. Nothing here touches a file: the only
 * outcomes are ordinary Keep and Set aside decisions the deck already makes,
 * applied in the deck's own order, so the source never reshuffles.
 */

/** Most items compared at once: two columns, two rows on a phone. */
const val COMPARE_MAX_ITEMS = 4

enum class CompareLayout { SIDE_BY_SIDE, FLIP }

/** Upper zoom bound shared by every pane, and the double-tap zoom level. */
const val COMPARE_MAX_SCALE = 5f
const val COMPARE_DOUBLE_TAP_SCALE = 2.5f

/**
 * One zoom and pan, applied to every pane, so the same detail lines up in each
 * photo. Offsets are in pane pixels and clamped so the photo never leaves its pane.
 */
data class SharedZoom(val scale: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f) {
    val isIdentity: Boolean get() = scale == 1f && offsetX == 0f && offsetY == 0f

    fun transformed(zoom: Float, panX: Float, panY: Float, paneWidth: Float, paneHeight: Float): SharedZoom {
        val factor = if (zoom.isFinite() && zoom > 0f) zoom else 1f
        val nextScale = (scale * factor).coerceIn(1f, COMPARE_MAX_SCALE)
        if (nextScale == 1f) return IDENTITY
        val maxX = (paneWidth.coerceAtLeast(0f) * (nextScale - 1f)) / 2f
        val maxY = (paneHeight.coerceAtLeast(0f) * (nextScale - 1f)) / 2f
        val x = if (panX.isFinite()) offsetX + panX else offsetX
        val y = if (panY.isFinite()) offsetY + panY else offsetY
        return SharedZoom(nextScale, x.coerceIn(-maxX, maxX), y.coerceIn(-maxY, maxY))
    }

    /** Double tap: zoom in to [COMPARE_DOUBLE_TAP_SCALE], or back to the whole photo. */
    fun toggled(): SharedZoom = if (scale > 1f) IDENTITY else SharedZoom(COMPARE_DOUBLE_TAP_SCALE)

    companion object { val IDENTITY = SharedZoom() }
}

/**
 * The compare screen's state. [uris] are the compared items in deck order;
 * [selected] is what the user tapped. Nothing is selected until they tap:
 * a suggestion never preselects.
 */
data class CompareState(
    val uris: List<String>,
    val selected: Set<String> = emptySet(),
    val layout: CompareLayout = CompareLayout.SIDE_BY_SIDE,
    val flipIndex: Int = 0,
    val zoom: SharedZoom = SharedZoom.IDENTITY
) {
    init {
        require(uris.size in 2..COMPARE_MAX_ITEMS) { "Compare needs 2 to $COMPARE_MAX_ITEMS items" }
        require(uris.distinct().size == uris.size) { "Compare items must be distinct" }
    }

    fun toggle(uri: String): CompareState =
        if (uri !in uris) this
        else copy(selected = if (uri in selected) selected - uri else selected + uri)

    fun withLayout(next: CompareLayout): CompareState = copy(layout = next)

    /** Quick flip: the next item, wrapping. The zoom stays, so the same detail is shown. */
    fun flipped(): CompareState = copy(flipIndex = (flipIndex + 1) % uris.size)

    val flipUri: String get() = uris[flipIndex.coerceIn(0, uris.lastIndex)]

    fun resetZoom(): CompareState = copy(zoom = SharedZoom.IDENTITY)

    /** Adds the next deck item, up to [COMPARE_MAX_ITEMS]; the selection is kept. */
    fun including(nextUri: String): CompareState =
        if (uris.size >= COMPARE_MAX_ITEMS || nextUri in uris) this else copy(uris = uris + nextUri)

    /** Keep selected is a real choice only when some, not all, are selected. */
    val canKeepSelected: Boolean get() = selected.isNotEmpty() && selected.size < uris.size

    /** Items Keep selected sets aside, in deck order. */
    val notSelected: List<String> get() = uris.filter { it !in selected }
}

/**
 * The decisions a compare choice makes, one per compared item in deck order:
 * true sets the item aside, false keeps it. Keep all keeps every item; Keep
 * selected keeps exactly the selected ones and sets the rest aside (reversible,
 * never Trash: Trash still needs the counted Delete and Android's own prompt).
 */
fun compareDecisions(state: CompareState, keepAll: Boolean): List<Boolean> {
    if (keepAll) return state.uris.map { false }
    require(state.canKeepSelected) { "Select some, not all, items to keep" }
    return state.uris.map { it !in state.selected }
}

/** What the compare screen may say about the best shot. */
sealed class CompareQualityHint {
    data class Suggest(val uri: String, val reason: String) : CompareQualityHint()
    data class NoSuggestion(val reason: String) : CompareQualityHint()
}

fun interface CompareQualityAdvisor {
    fun advise(uris: List<String>): CompareQualityHint
}

/**
 * The shipped advisor. ATLAS has no verified, calibrated quality score on the
 * phone yet ([ConservativeKeeper] thresholds are provisional), so the compare
 * screen states plainly that it has no suggestion instead of guessing.
 */
object UncalibratedQualityAdvisor : CompareQualityAdvisor {
    const val REASON = "quality score not calibrated"
    override fun advise(uris: List<String>): CompareQualityHint = CompareQualityHint.NoSuggestion(REASON)
}

/**
 * A suggestion from the existing conservative keeper, given only when the
 * score is marked [calibrated] and the keeper itself does not abstain. Every
 * abstention keeps its exact reason.
 */
class CalibratedKeeperAdvisor(
    private val calibrated: Boolean,
    private val candidates: (List<String>) -> List<KeeperCandidate>
) : CompareQualityAdvisor {
    override fun advise(uris: List<String>): CompareQualityHint {
        if (!calibrated) return CompareQualityHint.NoSuggestion(UncalibratedQualityAdvisor.REASON)
        val found = candidates(uris)
        if (found.map { it.id }.toSet() != uris.toSet())
            return CompareQualityHint.NoSuggestion("quality signals missing for some items")
        return when (val decision = ConservativeKeeper.choose(found)) {
            is KeeperDecision.Suggest -> CompareQualityHint.Suggest(decision.id, "sharper")
            is KeeperDecision.Abstain -> CompareQualityHint.NoSuggestion(decision.reason)
        }
    }
}
