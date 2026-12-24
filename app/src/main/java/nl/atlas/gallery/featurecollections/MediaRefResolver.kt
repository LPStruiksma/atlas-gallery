package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord

/** What a reference currently points at. */
enum class MediaRefState {
    /** The current occupant of the original row passed identity checks. */
    LIVE,
    /** The row is gone or untrusted, and exactly one file was proven to be the same photo. */
    RELINKED,
    /** Something plausible exists, but the proof is not strong enough to attach it. */
    AMBIGUOUS,
    /** Nothing in the catalogue matches. The reference is kept, not dropped. */
    MISSING,
    /** The catalogue cannot answer: storage not mounted or photo access is limited. */
    INACCESSIBLE
}

/** The proof behind a [MediaRefState.LIVE] or [MediaRefState.RELINKED] answer. */
enum class MediaRefEvidence {
    /** Exact local binding: same installation, provider version, row generation, modified time and signature. */
    ROW,
    /**
     * Same row confirmed by path and camera capture signature, or, right after the
     * media-location permission changed, by everything the catalogue shows about it.
     */
    ROW_CONFIRMED,
    /** Same folder, same name, matching camera capture signature. */
    PATH_AND_SIGNATURE,
    /** Same sampled bytes ([MediaFingerprint]). */
    FINGERPRINT,
    /** One file only, with the same name and a discriminating, agreeing signature. */
    NAME_AND_SIGNATURE
}

/** Why a reference is [MediaRefState.AMBIGUOUS], [MediaRefState.MISSING] or [MediaRefState.INACCESSIBLE]. */
enum class MediaRefReason {
    NO_CANDIDATE,
    /** Several files carry the same name and signature and none could be proven by fingerprint. */
    SEVERAL_LOOKALIKES,
    /** A file with the same size exists, but nothing ties it to the reference. */
    WEAK_MATCH_ONLY,
    /** A different file now sits at the reference's exact path. */
    REPLACED_AT_PATH,
    /**
     * Its own row, path and signature look the same, but this Android keeps no row
     * generation and the photo's bytes could never be sampled, so nothing proves it.
     */
    NEVER_SAMPLED,
    /** More same-size files than the fingerprint budget allows. */
    TOO_MANY_CANDIDATES,
    /** The row id is present but now names a different kind of media or a file that disagrees. */
    ROW_NOW_DIFFERENT,
    VOLUME_NOT_MOUNTED,
    ACCESS_LIMITED
}

/** A change seen on a row that is still the same photo. The ledger updates its hints from it. */
enum class MediaRefDrift { RENAMED, MOVED, CONTENT_CHANGED }

data class MediaRefResolution(
    val ref: MediaRef,
    val state: MediaRefState,
    /** The current catalogue record; present exactly for LIVE and RELINKED. */
    val record: MediaRecord? = null,
    val evidence: MediaRefEvidence? = null,
    val reason: MediaRefReason? = null,
    val drift: Set<MediaRefDrift> = emptySet(),
    /** For AMBIGUOUS: the files a person could choose from. Never attached automatically. */
    val candidates: List<MediaRecord> = emptyList(),
    /** Set when the row holds exactly the bytes Atlas wrote there: the reference's new fingerprint. */
    val ownWrite: MediaFingerprint? = null
) {
    val isResolved: Boolean get() = record != null
}

/** What the catalogue can vouch for at the moment of resolving. */
data class MediaCatalogueScope(
    /** Volumes MediaStore currently reports as mounted. */
    val mountedVolumes: Set<String>,
    /** False for "selected photos" access or none: an absent photo may only be out of view. */
    val fullAccess: Boolean
)

/**
 * ORG-0 (#1565): follows references through renames, moves, provider resets
 * and a new phone, and refuses to guess.
 *
 * Cost: one pass over the catalogue for rows, and one more only when some
 * reference needs a byte check or a search. No per-library index is built or kept, and no file
 * is read unless a reference with a stored fingerprint has lost its exact
 * local binding and needs a same-size candidate confirmed; that read is the bounded [MediaFingerprinter] sample.
 *
 * A wrong photo is the failure this class exists to prevent. Every automatic
 * relink needs one of the proofs in [MediaRefEvidence]; anything less is
 * reported as AMBIGUOUS with the candidates, or MISSING.
 */
object MediaRefResolver {
    /** Most same-size candidates fingerprinted for one reference. */
    const val FINGERPRINT_BUDGET_PER_REF = 16

    fun resolve(
        refs: List<MediaRef>,
        catalogue: List<MediaRecord>,
        scope: MediaCatalogueScope,
        /** Bounded fingerprint of a current record in the given view, or null when unreadable. */
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint? = { _, _ -> null },
        checkActive: () -> Unit = {},
        /** The view reads happen in now. A sample from the other view cannot be compared (see [heldRow]). */
        currentView: MediaByteView? = null,
        /** Uids of the references that were in their albums until this resolve ([StoredMediaRef.wasLive]). */
        lastLive: Set<String> = emptySet()
    ): List<MediaRefResolution> {
        if (refs.isEmpty()) return emptyList()
        val results = arrayOfNulls<MediaRefResolution>(refs.size)

        // Pass 1: rows. Wanted ids per volume; the catalogue is scanned once.
        val wanted = HashMap<String, HashMap<Long, MutableList<Int>>>()
        refs.forEachIndexed { index, ref ->
            wanted.getOrPut(ref.row.volumeName) { HashMap() }
                .getOrPut(ref.row.mediaId) { ArrayList(1) }.add(index)
        }
        val rowHit = arrayOfNulls<MediaRecord>(refs.size)
        catalogue.forEachIndexed { position, record ->
            if ((position and 4095) == 0) checkActive()
            val indexes = wanted[record.volumeName]?.get(record.id) ?: return@forEachIndexed
            for (index in indexes) rowHit[index] = record
        }
        refs.forEachIndexed { index, ref ->
            val record = rowHit[index] ?: return@forEachIndexed
            if (ref.row.volumeName !in scope.mountedVolumes || record.isVideo != ref.isVideo) return@forEachIndexed
            // Limited access: only a photo whose bytes were once sampled may stay attached.
            if (!scope.fullAccess && ref.fingerprint == null) return@forEachIndexed
            // The binding was written after proof on this installation. While the row's provider
            // version, generation, modified time and signature are all unchanged, nothing has
            // touched the file, so its bytes are not read again. Any difference goes to pass 2.
            val current = MediaSignature.of(record)
            val binding = ref.binding
            val samePath = record.relativePath == ref.path.relativePath && record.name == ref.path.displayName
            if (binding != null && !record.providerVersion.isNullOrBlank() &&
                ref.row.providerVersion == record.providerVersion && record.generationModified > 0 &&
                binding.generationModified == record.generationModified &&
                binding.modifiedAtSeconds == record.modifiedAtSeconds && current == ref.signature &&
                (samePath || ref.fingerprint == null && current.isDiscriminating)) {
                results[index] = live(ref, record, MediaRefEvidence.ROW)
            }
        }

        // Pass 2: only for references without a trusted row.
        val open = refs.indices.filter { results[it] == null }
        if (open.isEmpty()) return results.map { it!! }
        val bySize = HashMap<Long, MutableList<MediaRecord>>()
        val openSizes = HashSet<Long>()
        open.forEach { index -> refs[index].signature.sizeBytes.takeIf { it > 0L }?.let(openSizes::add) }
        // A file now at a reference's exact path, whatever its size.
        val atPath = HashMap<String, MediaRecord>()
        val openPaths = HashSet<String>()
        val openNames = HashSet<String>()
        open.forEach { index ->
            openPaths.add(pathKey(refs[index]))
            openNames.add(refs[index].path.displayName)
        }
        catalogue.forEachIndexed { position, record ->
            if ((position and 4095) == 0) checkActive()
            if (record.sizeBytes in openSizes) bySize.getOrPut(record.sizeBytes) { ArrayList(1) }.add(record)
            // Name first: no key string is built for the other rows of a large library.
            if (record.name in openNames) {
                val key = pathKey(record.volumeName, record.relativePath, record.name)
                if (key in openPaths) atPath[key] = record
            }
        }
        for (index in open) {
            checkActive()
            results[index] = relink(refs[index], rowHit[index], bySize, atPath, scope, fingerprintOf,
                currentView, refs[index].uid in lastLive)
        }
        return results.map { it!! }
    }

    private fun live(ref: MediaRef, record: MediaRecord, evidence: MediaRefEvidence) =
        MediaRefResolution(ref, MediaRefState.LIVE, record, evidence, drift = buildSet {
            if (record.name != ref.path.displayName) add(MediaRefDrift.RENAMED)
            if (record.relativePath != ref.path.relativePath) add(MediaRefDrift.MOVED)
        })

    private fun relink(
        ref: MediaRef,
        row: MediaRecord?,
        bySize: Map<Long, List<MediaRecord>>,
        atPath: Map<String, MediaRecord>,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint?,
        currentView: MediaByteView?,
        wasLive: Boolean
    ): MediaRefResolution {
        if (ref.row.volumeName !in scope.mountedVolumes)
            return MediaRefResolution(ref, MediaRefState.INACCESSIBLE, reason = MediaRefReason.VOLUME_NOT_MOUNTED)
        // Atlas wrote these bytes over the proven photo. Only the same row counts, never another file.
        val own = ref.ownWrite
        if (own != null && row != null && row.isVideo == ref.isVideo && row.sizeBytes == own.sizeBytes &&
            fingerprintOf(row, currentView ?: own.view)?.let(own::sameSampleAs) == true)
            return live(ref, row, MediaRefEvidence.FINGERPRINT).copy(ownWrite = own)
        val sameKind = bySize[ref.signature.sizeBytes].orEmpty().filter {
            it.isVideo == ref.isVideo && it.volumeName in scope.mountedVolumes
        }
        val stored = ref.fingerprint
        // The media-location permission changed since the sample was taken. For this photo's own row only:
        // a copy elsewhere whose tags were blanked could equal the old sample without being the photo.
        if (stored != null && currentView != null && stored.view != currentView && row != null && row.isVideo == ref.isVideo) {
            if (scope.fullAccess && wasLive && heldRow(ref, row)) return live(ref, row, MediaRefEvidence.ROW_CONFIRMED)
            if (row.sizeBytes == stored.sizeBytes && fingerprintOf(row, currentView)?.let(stored::sameSampleAs) == true)
                return live(ref, row, MediaRefEvidence.FINGERPRINT)
        }
        val disproven = HashSet<MediaRecord>()
        val crowded = sameKind.size > FINGERPRINT_BUDGET_PER_REF
        if (stored != null) {
            // Check the row and exact path even in a crowded size bucket. Each candidate
            // gets at most one read, and a failed read never falls back to metadata.
            val candidates = if (!crowded) sameKind else sameKind.filter {
                it === row || (it.relativePath == ref.path.relativePath && it.name == ref.path.displayName)
            }
            val ordered = candidates.sortedWith(
                compareByDescending<MediaRecord> { it === row }
                    .thenByDescending { it.volumeName == ref.row.volumeName && it.relativePath == ref.path.relativePath }
                    .thenByDescending { it.name == ref.path.displayName }
                    .then(STABLE)
            )
            for (candidate in ordered.take(FINGERPRINT_BUDGET_PER_REF)) {
                val now = fingerprintOf(candidate, stored.view) ?: continue
                when (stored.sameContentAs(now)) {
                    true -> return if (candidate === row) live(ref, candidate, MediaRefEvidence.FINGERPRINT)
                        else MediaRefResolution(ref, MediaRefState.RELINKED, candidate, MediaRefEvidence.FINGERPRINT)
                    false -> disproven.add(candidate)
                    null -> Unit
                }
            }
        }
        if (!scope.fullAccess)
            return MediaRefResolution(ref, MediaRefState.INACCESSIBLE, reason = MediaRefReason.ACCESS_LIMITED)
        if (stored != null && crowded)
            return MediaRefResolution(ref, MediaRefState.AMBIGUOUS, reason = MediaRefReason.TOO_MANY_CANDIDATES,
                candidates = sameKind.filterNot { it in disproven }.take(FINGERPRINT_BUDGET_PER_REF))

        val agreeing = sameKind.filter {
            it !in disproven && ref.signature.agreesWith(MediaSignature.of(it))
        }
        if (stored == null) {
            val named = agreeing.filter {
                it.name == ref.path.displayName && ref.signature.provesSameCapture(MediaSignature.of(it))
            }
            if (named.size == 1) {
                val match = named.single()
                val samePath = match.relativePath == ref.path.relativePath
                if (match === row && samePath) return live(ref, match, MediaRefEvidence.ROW_CONFIRMED)
                val evidence = if (samePath) MediaRefEvidence.PATH_AND_SIGNATURE else MediaRefEvidence.NAME_AND_SIGNATURE
                return MediaRefResolution(ref, MediaRefState.RELINKED, match, evidence)
            }
            if (named.size > 1)
                return MediaRefResolution(ref, MediaRefState.AMBIGUOUS,
                    reason = MediaRefReason.SEVERAL_LOOKALIKES, candidates = named.sortedWith(STABLE))
        }

        atPath[pathKey(ref)]?.takeIf { it.isVideo == ref.isVideo }?.let {
            val unsampled = stored == null && it === row && LocalRowBinding.of(it)?.provesRow != true &&
                ref.row.providerVersion == it.providerVersion && ref.signature.agreesWith(MediaSignature.of(it))
            return MediaRefResolution(ref, MediaRefState.AMBIGUOUS, candidates = listOf(it),
                reason = if (unsampled) MediaRefReason.NEVER_SAMPLED else MediaRefReason.REPLACED_AT_PATH)
        }
        // Lookalikes that could not be read stay a choice even when another was ruled out by its bytes.
        if (agreeing.isNotEmpty())
            return MediaRefResolution(ref, MediaRefState.AMBIGUOUS,
                reason = MediaRefReason.WEAK_MATCH_ONLY, candidates = agreeing.sortedWith(STABLE).take(8))
        if (row != null)
            return MediaRefResolution(ref, MediaRefState.MISSING, reason = MediaRefReason.ROW_NOW_DIFFERENT)
        return MediaRefResolution(ref, MediaRefState.MISSING, reason = MediaRefReason.NO_CANDIDATE)
    }

    /**
     * Nothing the catalogue shows about this row's file changed: same provider
     * version, path and signature, and the same modified time. A reference from an
     * older ledger has no stored modified time: its signature then has to hold a
     * camera date, or the modified time itself, which is the date of a photo without one.
     * Weaker than bytes, so it counts only for a reference that was live until
     * now and whose sample is from the other byte view.
     */
    private fun heldRow(ref: MediaRef, row: MediaRecord): Boolean =
        !row.providerVersion.isNullOrBlank() && row.providerVersion == ref.row.providerVersion &&
            row.relativePath == ref.path.relativePath && row.name == ref.path.displayName &&
            MediaSignature.of(row) == ref.signature &&
            (ref.binding?.let { it.modifiedAtSeconds == row.modifiedAtSeconds } ?:
                (ref.signature.isDiscriminating || row.dateSource == MediaDateSource.MODIFIED))

    private val STABLE: Comparator<MediaRecord> =
        compareBy<MediaRecord> { it.volumeName }.thenBy { it.id }

    private fun pathKey(ref: MediaRef): String =
        pathKey(ref.row.volumeName, ref.path.relativePath, ref.path.displayName)

    private fun pathKey(volume: String, relativePath: String, name: String): String =
        volume + '\u0000' + relativePath + '\u0000' + name
}
