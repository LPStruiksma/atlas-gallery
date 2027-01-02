package nl.atlas.gallery.featurecollections

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.planSearchStart
import nl.atlas.gallery.featuresearch.searchWithFacets

/**
 * ORG-LIVE (#1788): what a living album shows.
 *
 * Effective membership = (rule matches ∪ pins) − removals, by photo identity.
 * The rule is evaluated by the one search engine (FIND-COMBO), over the
 * catalogue Atlas may show now. Nothing here reads, copies, moves or deletes
 * a file.
 */
class LivingAlbumState(
    val rule: LivingRule?,
    val ruleChangedAtMillis: Long?,
    val phase: Phase,
    /** Photos the rule matches now (before pins and removals). */
    val matchCount: Int = 0,
    /** Photos added by hand that are shown. */
    val pinnedShown: Int = 0,
    /** Shown photos that arrived on their own in the last seven days; null until known. */
    val addedThisWeek: Int? = null,
    /** Names of picked people that no longer exist (merged or removed in People). */
    val missingPeople: List<String> = emptyList(),
    /** The exact reason for [Phase.UNAVAILABLE] or [Phase.FAILED]. */
    val reason: String? = null,
    /** Keys of the hand-added photos, for the pin mark. */
    val pinnedKeys: Set<MediaKey> = emptySet(),
    /** The library it was worked out over, by identity; null while it was not. */
    internal val library: List<MediaRecord>? = null
) {
    enum class Phase { UPDATING, READY, UNAVAILABLE, FAILED }

    companion object {
        fun pending(snapshot: LivingSnapshot?): LivingAlbumState {
            val record = snapshot?.rule
            return when {
                record == null -> LivingAlbumState(null, null, Phase.UNAVAILABLE,
                    reason = "This album has no stored rule")
                record.rule == null -> LivingAlbumState(null, record.changedAtMillis, Phase.UNAVAILABLE,
                    reason = record.ruleError)
                else -> LivingAlbumState(record.rule, record.changedAtMillis, Phase.UPDATING)
            }
        }
    }
}

/** One evaluation of one rule over one catalogue. */
class LivingEvaluation(
    /** Effective members in catalogue order. */
    val shown: List<MediaRecord>,
    val matchCount: Int,
    val pinnedShown: Int,
    val missingPeople: List<String>,
    val unavailableReason: String?,
    val millis: Long
)

object LivingAlbumEvaluator {
    /**
     * Pure and main-thread free: one pass over [catalogue] (in its order),
     * hash lookups for pins and removals. A rule part this Atlas cannot check,
     * or a picked person who is gone, makes the rule unavailable: then only the
     * pins are shown, never everything.
     *
     * [personUris] are the photo URIs of each picked person under the current
     * grant; a key absent from it is a person that no longer exists.
     */
    fun evaluate(
        catalogue: List<MediaRecord>,
        rule: LivingRule,
        personUris: Map<String, Set<String>>,
        pins: List<MediaRecord>,
        excluded: List<MediaRecord>,
        nameOf: (String) -> String? = { null },
        checkpoint: () -> Unit = {},
        clock: () -> Long = System::nanoTime,
        /** Wall clock for "This month in earlier years" and the Largest files floor, as in Search. */
        nowMillis: Long = System.currentTimeMillis()
    ): LivingEvaluation {
        val started = clock()
        val missing = (rule.people + rule.excludedPeople)
            .distinctBy { it.key }
            .filter { it.key !in personUris }
            .map { nameOf(it.key) ?: it.nameWhenPicked }
        val unavailable = when {
            rule.unsupported.isNotEmpty() -> "This rule was made by a newer Atlas: ${rule.unsupported.size} part(s) can't be checked here"
            missing.isNotEmpty() -> missing.joinToString(", ") + if (missing.size == 1) " is no longer in People" else " are no longer in People"
            !rule.hasCondition -> "This rule has no conditions"
            else -> null
        }
        val matches: List<MediaRecord> = if (unavailable != null) emptyList() else searchWithFacets(
            media = catalogue,
            people = emptyList(),
            filters = rule.toSearchFacets(),
            mediaVolumeOf = { it.volumeName },
            cancellationCheckpoint = checkpoint,
            nativePersonUris = personUris,
            // Largest files: the same floor Search start computes from the same catalogue.
            largestFileFloorBytes = if (rule.category == SearchQuickFacet.LARGEST_FILES)
                planSearchStart(catalogue, nowMillis, checkpoint = checkpoint).largestFileFloorBytes else null
        )
        val excludedKeys = excluded.mapTo(HashSet(excluded.size * 2)) { MediaKey(it.volumeName, it.id) }
        val pinKeys = pins.mapTo(HashSet(pins.size * 2)) { MediaKey(it.volumeName, it.id) }
        val wanted = HashSet<MediaKey>((matches.size + pins.size) * 2)
        matches.forEach { wanted.add(MediaKey(it.volumeName, it.id)) }
        wanted.addAll(pinKeys)
        // A hand add wins over a removal in the ledger already; a key in both is shown.
        wanted.removeAll(excludedKeys - pinKeys)
        val shown = ArrayList<MediaRecord>(wanted.size)
        val placed = HashSet<MediaKey>(wanted.size * 2)
        catalogue.forEachIndexed { index, record ->
            if ((index and 4095) == 0) checkpoint()
            val key = MediaKey(record.volumeName, record.id)
            if (key in wanted && placed.add(key)) shown.add(record)
        }
        // Pins resolved outside this catalogue's order still show, last.
        pins.forEach { if (placed.add(MediaKey(it.volumeName, it.id))) shown.add(it) }
        return LivingEvaluation(shown, matches.size, pins.size, missing, unavailable, (clock() - started) / 1_000_000)
    }
}

/**
 * Turns every living album in [entries] into its effective membership, off
 * the main thread, for the [catalogue] on screen. Other albums pass through.
 * While a result is computed the previous one stays shown with "Updating".
 *
 * [personUris] maps every person key of every living rule to its photo URIs
 * under the current grant (null while still being read). After each result
 * the album's "first seen" rows are written (full photo access only, so a
 * narrower grant never makes photos look newly added).
 */
@Composable
fun rememberLivingAlbumEntries(
    entries: List<AlbumEntry>,
    catalogue: List<MediaRecord>?,
    personUris: Map<String, Set<String>>?,
    fullAccess: Boolean,
    runtime: CollectionsRuntime?,
    nameOf: (String) -> String?,
    /** Bumped by Retry: evaluates again with the same inputs. */
    retryToken: Int = 0,
    now: () -> Long = System::currentTimeMillis
): List<AlbumEntry> {
    if (entries.none { it.living != null }) return entries
    val result by produceState(entries, entries, catalogue, personUris, fullAccess, retryToken) {
        // Keep the last result for the same albums while computing (Updating album).
        value = entries.map { fresh -> carryOver(fresh, value.firstOrNull { it.uid == fresh.uid }) }
        val records = catalogue ?: return@produceState
        val uris = personUris ?: return@produceState
        val worker = currentCoroutineContext()
        val computed = withContext(Dispatchers.Default) {
            entries.map { entry -> evaluateEntry(entry, records, uris, nameOf) { worker.ensureActive() } }
        }
        value = computed
        if (runtime == null || !fullAccess) return@produceState
        val counted = computed.map { entry ->
            val living = entry.living ?: return@map entry
            val changedAt = living.ruleChangedAtMillis
            if (living.phase != LivingAlbumState.Phase.READY || changedAt == null) return@map entry
            val keys = entry.shown.map { MediaKey(it.volumeName, it.id) }
            val added = try {
                runtime.write { it.recordSeen(entry.collection.id, keys, changedAt, now()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "living album first-seen write failed", failure)
                null
            }
            entry.withLiving(living.copyAdded(added))
        }
        value = counted
    }
    return result
}

private fun carryOver(fresh: AlbumEntry, previous: AlbumEntry?): AlbumEntry {
    val living = fresh.living ?: return fresh
    val before = previous?.living
    if (previous == null || before == null || living.rule == null || before.rule != living.rule ||
        before.phase != LivingAlbumState.Phase.READY) return fresh
    return AlbumEntry(fresh.collection, previous.shown, previous.shownRefIds, fresh.notHere,
        LivingAlbumState(living.rule, living.ruleChangedAtMillis, LivingAlbumState.Phase.UPDATING,
            before.matchCount, before.pinnedShown, before.addedThisWeek, pinnedKeys = before.pinnedKeys),
        fresh.pins, fresh.excludedRecords)
}

internal fun evaluateEntry(
    entry: AlbumEntry,
    catalogue: List<MediaRecord>,
    personUris: Map<String, Set<String>>,
    nameOf: (String) -> String?,
    checkpoint: () -> Unit
): AlbumEntry {
    val living = entry.living ?: return entry
    val rule = living.rule ?: return entry
    return try {
        val started = SystemClock.elapsedRealtime()
        val evaluation = LivingAlbumEvaluator.evaluate(catalogue, rule, personUris.filterKeys { it in rule.personKeys },
            entry.pins, entry.excludedRecords, nameOf, checkpoint)
        Log.i(TAG, "living album evaluated: catalogue=${catalogue.size} matches=${evaluation.matchCount} " +
            "shown=${evaluation.shown.size} ms=${SystemClock.elapsedRealtime() - started}")
        val pinKeys = entry.pins.mapTo(HashSet()) { MediaKey(it.volumeName, it.id) }
        AlbumEntry(entry.collection, evaluation.shown, evaluation.shown.map { NOT_A_PIN }, entry.notHere,
            LivingAlbumState(rule, living.ruleChangedAtMillis,
                if (evaluation.unavailableReason != null) LivingAlbumState.Phase.UNAVAILABLE else LivingAlbumState.Phase.READY,
                evaluation.matchCount, evaluation.shown.count { MediaKey(it.volumeName, it.id) in pinKeys },
                null, evaluation.missingPeople, evaluation.unavailableReason, pinKeys, catalogue),
            entry.pins, entry.excludedRecords)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.w(TAG, "living album evaluation failed", failure)
        AlbumEntry(entry.collection, entry.shown, entry.shownRefIds, entry.notHere,
            LivingAlbumState(rule, living.ruleChangedAtMillis, LivingAlbumState.Phase.FAILED,
                reason = "${failure.javaClass.simpleName}: ${failure.message}", library = catalogue),
            entry.pins, entry.excludedRecords)
    }
}

private fun LivingAlbumState.copyAdded(added: Int?) = LivingAlbumState(rule, ruleChangedAtMillis, phase, matchCount,
    pinnedShown, added, missingPeople, reason, pinnedKeys, library)

private fun AlbumEntry.withLiving(state: LivingAlbumState) =
    AlbumEntry(collection, shown, shownRefIds, notHere, state, pins, excludedRecords)

/** shownRefIds value of a living album photo that is shown by the rule, not by hand. */
internal const val NOT_A_PIN = -1L

private const val TAG = "AtlasLivingAlbums"
