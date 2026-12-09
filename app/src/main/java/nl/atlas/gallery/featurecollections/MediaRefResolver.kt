package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaRecord

/** What a reference currently points at. */
enum class MediaRefState {
    /** The same MediaStore row, proven by an unchanged provider version. */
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
    /** Same volume and row id under the same, known provider version. */
    ROW,
    /** Same row id under a changed or unknown provider version, confirmed by path and signature. */
    ROW_CONFIRMED,
    /** Same folder, same name, agreeing signature. */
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
    val candidates: List<MediaRecord> = emptyList()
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
 * reference lost its row. No per-library index is built or kept, and no file
 * is read unless a reference with a stored fingerprint needs a same-size
 * candidate confirmed; that read is the bounded [MediaFingerprinter] sample.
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
        /**
         * Indexes into [refs] whose bytes once disagreed with the file at their
         * row or path (see [CollectionLedger.markReplaced]). For these only, a
         * row or path match must also pass the stored fingerprint. Everything
         * else keeps the zero-read row pass.
         */
        byteChecked: Set<Int> = emptySet()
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
        val rowDisagrees = BooleanArray(refs.size)
        refs.forEachIndexed { index, ref ->
            val record = rowHit[index] ?: return@forEachIndexed
            val accepted = acceptRow(ref, record)
                ?.takeUnless { index in byteChecked && bytesDisagree(ref, record, fingerprintOf) }
            if (accepted != null) results[index] = accepted else rowDisagrees[index] = true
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
            results[index] = relink(refs[index], rowDisagrees[index], bySize, atPath, scope, fingerprintOf,
                index in byteChecked)
        }
        return results.map { it!! }
    }

    /** The row is the same photo: by provider version, or by path and signature when the version is in doubt. */
    private fun acceptRow(ref: MediaRef, record: MediaRecord): MediaRefResolution? {
        if (record.isVideo != ref.isVideo) return null
        val current = MediaSignature.of(record)
        val samePath = record.relativePath == ref.path.relativePath
        val sameName = record.name == ref.path.displayName
        val versionProven = ref.row.providerVersion != null && ref.row.providerVersion == record.providerVersion
        val drift = buildSet {
            if (!sameName) add(MediaRefDrift.RENAMED)
            if (!samePath) add(MediaRefDrift.MOVED)
            if (current.sizeBytes != ref.signature.sizeBytes) add(MediaRefDrift.CONTENT_CHANGED)
        }
        if (versionProven) return MediaRefResolution(ref, MediaRefState.LIVE, record, MediaRefEvidence.ROW, drift = drift)
        // Version changed or unknown: the number alone proves nothing.
        return if (samePath && sameName && ref.signature.agreesWith(current))
            MediaRefResolution(ref, MediaRefState.LIVE, record, MediaRefEvidence.ROW_CONFIRMED)
        else null
    }

    private fun relink(
        ref: MediaRef,
        rowDisagreed: Boolean,
        bySize: Map<Long, List<MediaRecord>>,
        atPath: Map<String, MediaRecord>,
        scope: MediaCatalogueScope,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint?,
        byteChecked: Boolean
    ): MediaRefResolution {
        val sameKind = bySize[ref.signature.sizeBytes].orEmpty().filter { it.isVideo == ref.isVideo }

        // 1. Same folder and name, agreeing signature: a restored library or a rebuilt provider.
        val pathMatches = sameKind.filter {
            it.relativePath == ref.path.relativePath && it.name == ref.path.displayName &&
                ref.signature.agreesWith(MediaSignature.of(it)) &&
                !(byteChecked && bytesDisagree(ref, it, fingerprintOf))
        }
        preferVolume(pathMatches, ref)?.let {
            return MediaRefResolution(ref, MediaRefState.RELINKED, it, MediaRefEvidence.PATH_AND_SIGNATURE)
        }

        // 2. Same bytes, wherever the file went.
        val stored = ref.fingerprint
        var fingerprintUsable = false
        // Candidates whose bytes were read and are different: never offered again below.
        var disproven: MutableSet<MediaRecord>? = null
        if (stored != null && sameKind.isNotEmpty()) {
            if (sameKind.size > FINGERPRINT_BUDGET_PER_REF)
                return MediaRefResolution(ref, MediaRefState.AMBIGUOUS,
                    reason = MediaRefReason.TOO_MANY_CANDIDATES,
                    candidates = sameKind.take(FINGERPRINT_BUDGET_PER_REF))
            val proven = ArrayList<MediaRecord>(1)
            for (candidate in sameKind) {
                val now = fingerprintOf(candidate, stored.view) ?: continue
                when (stored.sameContentAs(now)) {
                    true -> { fingerprintUsable = true; proven.add(candidate) }
                    false -> {
                        fingerprintUsable = true
                        (disproven ?: HashSet<MediaRecord>().also { disproven = it }).add(candidate)
                    }
                    null -> Unit
                }
            }
            // Byte-identical copies are the same photo: choose one deterministically.
            bestCopy(proven, ref)?.let {
                return MediaRefResolution(ref, MediaRefState.RELINKED, it, MediaRefEvidence.FINGERPRINT)
            }
        }

        // 3. No usable fingerprint: one file only, same name, and a camera-written
        // capture time that both sides carry and share. A candidate that merely
        // lacks a capture date is a lookalike, never proof.
        val agreeing = sameKind.filter {
            disproven?.contains(it) != true && ref.signature.agreesWith(MediaSignature.of(it))
        }
        if (!fingerprintUsable) {
            val named = agreeing.filter {
                it.name == ref.path.displayName && ref.signature.provesSameCapture(MediaSignature.of(it))
            }
            if (named.size == 1)
                return MediaRefResolution(ref, MediaRefState.RELINKED, named[0], MediaRefEvidence.NAME_AND_SIGNATURE)
            if (named.size > 1)
                return MediaRefResolution(ref, MediaRefState.AMBIGUOUS,
                    reason = MediaRefReason.SEVERAL_LOOKALIKES, candidates = named.sortedWith(STABLE))
        }

        // Nothing provable. Say why, most specific first.
        if (ref.row.volumeName !in scope.mountedVolumes)
            return MediaRefResolution(ref, MediaRefState.INACCESSIBLE, reason = MediaRefReason.VOLUME_NOT_MOUNTED)
        atPath[pathKey(ref)]?.takeIf { it.isVideo == ref.isVideo }?.let {
            return MediaRefResolution(ref, MediaRefState.AMBIGUOUS,
                reason = MediaRefReason.REPLACED_AT_PATH, candidates = listOf(it))
        }
        // Lookalikes that could not be read stay a choice even when another was ruled out by its bytes.
        if (agreeing.isNotEmpty())
            return MediaRefResolution(ref, MediaRefState.AMBIGUOUS,
                reason = MediaRefReason.WEAK_MATCH_ONLY, candidates = agreeing.sortedWith(STABLE).take(8))
        if (rowDisagreed)
            return MediaRefResolution(ref, MediaRefState.MISSING, reason = MediaRefReason.ROW_NOW_DIFFERENT)
        if (!scope.fullAccess)
            return MediaRefResolution(ref, MediaRefState.INACCESSIBLE, reason = MediaRefReason.ACCESS_LIMITED)
        return MediaRefResolution(ref, MediaRefState.MISSING, reason = MediaRefReason.NO_CANDIDATE)
    }

    /** True only when both fingerprints were read in the same view and differ. */
    private fun bytesDisagree(
        ref: MediaRef,
        record: MediaRecord,
        fingerprintOf: (MediaRecord, MediaByteView) -> MediaFingerprint?
    ): Boolean {
        val stored = ref.fingerprint ?: return false
        val now = fingerprintOf(record, stored.view) ?: return false
        return stored.sameContentAs(now) == false
    }

    private fun preferVolume(matches: List<MediaRecord>, ref: MediaRef): MediaRecord? =
        matches.firstOrNull { it.volumeName == ref.row.volumeName }
            ?: matches.sortedWith(STABLE).firstOrNull()

    /** Same folder first, then same name, then the oldest row: stable across runs. */
    private fun bestCopy(copies: List<MediaRecord>, ref: MediaRef): MediaRecord? =
        copies.sortedWith(
            compareByDescending<MediaRecord> { it.volumeName == ref.row.volumeName && it.relativePath == ref.path.relativePath }
                .thenByDescending { it.name == ref.path.displayName }
                .then(STABLE)
        ).firstOrNull()

    private val STABLE: Comparator<MediaRecord> =
        compareBy<MediaRecord> { it.volumeName }.thenBy { it.id }

    private fun pathKey(ref: MediaRef): String =
        pathKey(ref.row.volumeName, ref.path.relativePath, ref.path.displayName)

    private fun pathKey(volume: String, relativePath: String, name: String): String =
        volume + '\u0000' + relativePath + '\u0000' + name
}
