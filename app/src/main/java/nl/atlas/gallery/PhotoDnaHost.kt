package nl.atlas.gallery

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurecuration.PhotoDnaClearChecking
import nl.atlas.gallery.featurecuration.PhotoDnaClearOutcomePage
import nl.atlas.gallery.featurecuration.PhotoDnaClearReview
import nl.atlas.gallery.featurecuration.PhotoDnaClearStep
import nl.atlas.gallery.featurecuration.PhotoDnaCopy
import nl.atlas.gallery.featurecuration.CurationAsset
import nl.atlas.gallery.featurecuration.CurationByteDigest
import nl.atlas.gallery.featurecuration.CurationExactGroup
import nl.atlas.gallery.featurecuration.CurationPairEvidence
import nl.atlas.gallery.featurecuration.CurationPairKind
import nl.atlas.gallery.featurecuration.CurationReviewPlan
import nl.atlas.gallery.featurecuration.CurationReviewRequest
import nl.atlas.gallery.featurecuration.CurationVisualHash
import nl.atlas.gallery.featurecuration.PairsLook
import nl.atlas.gallery.featurecuration.PhotoDnaChoices
import nl.atlas.gallery.featurecuration.PhotoDnaPage
import nl.atlas.gallery.featurecuration.PhotoDnaReviewScreen
import nl.atlas.gallery.featureaiedit.save.AiEditLineageStore
import nl.atlas.gallery.featureaiedit.save.AiEditProvenanceGroup
import nl.atlas.gallery.featureaiedit.save.aiEditProvenanceGroups
import nl.atlas.gallery.featurecuration.PhotoDnaPart
import nl.atlas.gallery.featurecuration.curationDHash
import nl.atlas.gallery.featurecuration.findCurationVisualPairs
import nl.atlas.gallery.featurecuration.hashCurationBytes
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.AtlasToolPrimary
import nl.atlas.gallery.featuredesign.AtlasToolWorking
import nl.atlas.gallery.featuredesign.atlasToolNameStyle
import nl.atlas.gallery.featurepersistence.CurationKeepStore
import nl.atlas.gallery.featurepersistence.KeepReceipt
import nl.atlas.gallery.featurepersistence.KeepReceiptContract
import nl.atlas.gallery.featurepersistence.VerifiedKeepFamily
import nl.atlas.gallery.featurepersistence.VerifiedKeepMember
import java.io.File
import java.io.IOException

/*
 * E2b (#442): host wiring that makes lane C Photo DNA reachable from the
 * Albums tab. The plan is derived from the already-authorized MediaRecord
 * publication plus full-byte digests of files that share an exact size. It
 * is held in memory; nothing here deletes or moves anything.
 *
 * E2d (#445): an explicit Keep tap is saved as a CurationKeepStore receipt,
 * only after a fresh full-byte read of the whole family. A receipt that still
 * matches the live family marks that keeper as "Previously marked Keep",
 * which only PROTECTS it; it never selects or authorizes anything for Trash.
 *
 * E2e (#450): "possible visual matches" come from a 64-bit dHash of each
 * authorized image's small, orientation-corrected MediaStore thumbnail,
 * computed off main after the byte plan is shown. Successful dHashes can be
 * restored on a future opening from a grant-bound no-backup local cache, only
 * after the current MediaStore inventory has been freshly published.
 * Pairs are found through hash bands, never an all-pairs scan, and each one
 * is evidence stamped with the scope epoch and both revisions. A visual pair
 * only offers "Compare photos"; it never stages anything for Trash.
 *
 * E2g (#456): a thumbnail decode that fails is remembered per URI and
 * revision for the session (memory only, same grant binding as the hashes),
 * so it no longer takes a decode slot on every pass. While images are still
 * deferred, Photo DNA keeps running bounded passes while it is open, and an
 * unfinished chain resumes on the next opening without a new publication.
 */

/** One scope token per authorized publication and source list. */
internal data class PhotoDnaTokens(val scopeEpoch: String)

/** Null whenever the gallery is not currently authorized: then no plan is shown. */
internal fun photoDnaTokensOrNull(
    grant: GalleryMediaGrant,
    publicationEpoch: Long,
    authorized: Boolean,
    source: List<MediaRecord>,
    catalogRevision: Long? = null
): PhotoDnaTokens? {
    if (!authorized || !grant.hasAny || publicationEpoch < 0L) return null
    val scope = buildString {
        if (grant.images) append('i')
        if (grant.videos) append('v')
        if (grant.selected) append('s')
    }
    // Identity, not List.equals: never compare 150k records on the main thread.
    // The Activity supplies a monotonic identity revision so returning to an
    // earlier visible subset cannot resurrect an old review plan.
    val revision = catalogRevision?.let { "r$it" } ?: System.identityHashCode(source).toString()
    return PhotoDnaTokens("dna-$publicationEpoch-$scope-${source.size}-$revision")
}

/** Bounds for one planning pass. A class of equal-size files is hashed whole or not at all. */
internal data class PhotoDnaBudget(
    val maxFiles: Int = 2_000,
    val maxTotalBytes: Long = 4L * 1024 * 1024 * 1024,
    val maxFileBytes: Long = 512L * 1024 * 1024
)

/** Metadata that a fresh full-byte digest is bound to. Any change makes it stale. */
internal fun photoDnaRevision(record: MediaRecord): String =
    "${record.id}:${record.sizeBytes}:${record.modifiedAtSeconds}:${record.generationModified}"

/**
 * Only plain MediaStore items with trustworthy size and modification time can
 * reach the final Trash preflight, so only those are worth hashing. Trashed,
 * pending and dot-folder rows are never offered.
 */
internal fun photoDnaEligible(record: MediaRecord, budget: PhotoDnaBudget = PhotoDnaBudget()): Boolean {
    if (record.sizeBytes <= 0L || record.sizeBytes > budget.maxFileBytes ||
        record.modifiedAtSeconds <= 0L || record.id <= 0L) return false
    if (record.name.startsWith(".trashed-") || record.name.startsWith(".pending-")) return false
    if (hasHiddenFolder(record.relativePath)) return false
    return record.uriStartsWith(MEDIA_URI_START)
}

private val MEDIA_URI_START = "content://" + MediaStore.AUTHORITY + "/"

/** A path segment starting with '.', without splitting the path into strings. */
private fun hasHiddenFolder(path: String): Boolean =
    path.startsWith('.') || path.contains("/.")

internal data class PhotoDnaCandidates(
    /** Files to hash, grouped by size class (each class has at least two files). */
    val records: List<MediaRecord>,
    /** Files that shared a size but did not fit this pass's budget. */
    val deferredFiles: Int
)

/**
 * Find repeated URIs by sorting primitive URI hashes, not allocating a URI
 * string or set entry for each catalogue row. A collision is only a candidate:
 * exact URI comparisons decide duplicates, including malformed rows whose
 * MediaStore id differs from the URI's id. The map holds only actual duplicates.
 */
private fun repeatedPhotoDnaUris(source: List<MediaRecord>, checkpoint: () -> Unit): Map<Int, Set<String>> {
    if (source.size < 2) return emptyMap()
    val hashes = IntArray(source.size)
    source.forEachIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        hashes[index] = record.uriHashCodeWithoutAllocation()
    }
    hashes.sort()
    checkpoint()
    var repeatedHashes: HashSet<Int>? = null
    for (i in 1 until hashes.size) {
        if (hashes[i] == hashes[i - 1])
            (repeatedHashes ?: HashSet<Int>().also { repeatedHashes = it }).add(hashes[i])
    }
    val candidates = repeatedHashes ?: return emptyMap()
    val seen = HashSet<String>()
    val duplicated = HashMap<Int, MutableSet<String>>()
    source.forEachIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        val hash = record.uriHashCodeWithoutAllocation()
        if (hash in candidates) {
            val uri = record.uri
            if (!seen.add(uri)) duplicated.getOrPut(hash) { HashSet() }.add(uri)
        }
    }
    return duplicated
}

/** Compare actual URI text only for the few hashes known to contain duplicates. */
private fun photoDnaDistinctOk(record: MediaRecord, repeated: Map<Int, Set<String>>, budget: PhotoDnaBudget) =
    photoDnaEligible(record, budget) &&
        (repeated[record.uriHashCodeWithoutAllocation()]?.let { record.uri !in it } ?: true)

/**
 * Ignore every occurrence of a URI that the catalogue repeats. Even if two
 * copies agree on metadata, including both would make the review plan reject
 * duplicate URIs and crash its uncaught UI planning coroutine. If they disagree,
 * choosing one would be unsafe for a later destructive preflight. Fail closed:
 * neither occurrence can be offered until a fresh catalogue is consistent.
 * Also used for visual hash candidates, whose pair keys require unique URIs.
 */
internal fun photoDnaDistinctEligible(
    source: List<MediaRecord>,
    budget: PhotoDnaBudget = PhotoDnaBudget(),
    checkpoint: () -> Unit = {}
): List<MediaRecord> {
    val repeated = repeatedPhotoDnaUris(source, checkpoint)
    val eligible = ArrayList<MediaRecord>()
    source.forEachIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        if (photoDnaDistinctOk(record, repeated, budget)) eligible.add(record)
    }
    return eligible
}

/**
 * Two files can only be byte-identical when their sizes match. Classes are
 * taken largest-potential-saving first and only while the whole class fits
 * the budget, so a class is never half-checked.
 *
 * #65: planned in passes over [source] without an intermediate list or map
 * per row. Pass 1 sorts the eligible sizes in a primitive array to find the
 * size classes; only the classes chosen for this pass (at most
 * [PhotoDnaBudget.maxFiles] files) are then gathered as records.
 */
internal fun photoDnaCandidates(
    source: List<MediaRecord>,
    budget: PhotoDnaBudget = PhotoDnaBudget(),
    checkpoint: () -> Unit = {}
): PhotoDnaCandidates {
    val repeated = repeatedPhotoDnaUris(source, checkpoint)
    val sizes = LongArray(source.size)
    var eligible = 0
    source.forEachIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        if (photoDnaDistinctOk(record, repeated, budget)) sizes[eligible++] = record.sizeBytes
    }
    java.util.Arrays.sort(sizes, 0, eligible)
    checkpoint()
    // Size classes with at least two files, as parallel primitive arrays.
    var classes = 0
    val classSize = LongArray(eligible / 2 + 1)
    val classCount = IntArray(eligible / 2 + 1)
    var i = 0
    while (i < eligible) {
        var j = i + 1
        while (j < eligible && sizes[j] == sizes[i]) j++
        if (j - i > 1) { classSize[classes] = sizes[i]; classCount[classes] = j - i; classes++ }
        i = j
    }
    val order = (0 until classes).sortedWith(compareByDescending<Int> {
        classSize[it] * (classCount[it] - 1)
    }.thenByDescending { classSize[it] })
    checkpoint()
    val chosenOrder = ArrayList<Long>()
    var files = 0
    var bytes = 0L
    var deferred = 0
    for (c in order) {
        val size = classSize[c]
        val count = classCount[c]
        val classBytes = size * count
        if (files + count > budget.maxFiles || classBytes > budget.maxTotalBytes - bytes) {
            deferred += count
            continue
        }
        chosenOrder += size
        files += count
        bytes += classBytes
    }
    if (chosenOrder.isEmpty()) return PhotoDnaCandidates(emptyList(), deferred)
    val members = HashMap<Long, ArrayList<MediaRecord>>(chosenOrder.size * 2)
    for (size in chosenOrder) members[size] = ArrayList(2)
    source.forEachIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        val bucket = members[record.sizeBytes]
        if (bucket != null && photoDnaDistinctOk(record, repeated, budget)) bucket.add(record)
    }
    val chosen = ArrayList<MediaRecord>(files)
    for (size in chosenOrder) {
        val bucket = members.getValue(size)
        bucket.sortBy { it.uri }
        chosen += bucket
    }
    return PhotoDnaCandidates(chosen, deferred)
}

/** A digest counts only when it covered exactly the bytes the catalogue reported. */
internal fun photoDnaAsset(record: MediaRecord, digest: CurationByteDigest?): CurationAsset {
    val revision = photoDnaRevision(record)
    val bound = digest?.takeIf { it.bytes == record.sizeBytes }
    return CurationAsset(
        uri = record.uri,
        revision = revision,
        bytes = record.sizeBytes,
        title = record.name.ifBlank { "Untitled" },
        sha256 = bound?.sha256,
        sha256AtRevision = bound?.let { revision },
        favorite = record.isFavorite && record.favoriteKnown
    )
}

internal class PhotoDnaResult(
    val tokens: PhotoDnaTokens,
    plan: CurationReviewPlan,
    /** Catalogue rows behind the plan, for thumbnails and the final recheck. */
    records: Map<String, MediaRecord>,
    val checkedFiles: Int,
    val deferredFiles: Int
) {
    /**
     * Replaced only by [markKept] and [addVisualPairs] (main thread), so a
     * saved Keep shows at once and on reopening. Readers take one snapshot
     * (`val plan = result.plan`).
     */
    var plan: CurationReviewPlan by mutableStateOf(plan, referentialEqualityPolicy())
        private set

    var records: Map<String, MediaRecord> by mutableStateOf(records, referentialEqualityPolicy())
        private set

    /** True once a visual pass ran for these tokens (even one that found nothing). */
    var visualPlanned: Boolean = false
        private set

    /** Images the last visual pass left for a later pass (decode budget reached). */
    var visualDeferred: Int = 0
        private set

    /** ONE-7 (#1222): what was chosen on the review pages for this plan. */
    val choices = PhotoDnaChoices()

    /** Another visual pass is due: none ran yet, or the last one left images waiting. */
    val needsVisualPass: Boolean get() = !visualPlanned || visualDeferred > 0

    private var visualEvidence: List<CurationPairEvidence> = emptyList()
    private var visualAssets: List<CurationAsset> = emptyList()

    /**
     * After a receipt was saved for this exact group: mark that keeper, and
     * only it, as kept. The group's digest and members are unchanged, so
     * groups and keys stay the same; a group that is gone is left alone.
     * Visual pairs are kept: their evidence still names the same revisions.
     */
    fun markKept(groupKey: String, keeperUri: String): Boolean {
        val current = plan
        val group = current.exactGroups.singleOrNull { it.key == groupKey } ?: return false
        if (group.members.none { it.uri == keeperUri }) return false
        val members = group.members.mapTo(HashSet()) { it.uri }
        plan = rebuild(current) { asset ->
            if (asset.uri in members) asset.copy(userKept = asset.uri == keeperUri) else asset
        }
        return true
    }

    /** Adds one visual pass's pairs; it must come from this result's tokens and plan. */
    fun addVisualPairs(pass: PhotoDnaVisualPass) {
        visualPlanned = true
        visualDeferred = pass.deferredFiles
        if (pass.evidence.isEmpty()) return
        visualEvidence = pass.evidence
        visualAssets = pass.assets
        records = records + pass.records
        plan = rebuild(plan) { it }
    }

    private fun rebuild(current: CurationReviewPlan, map: (CurationAsset) -> CurationAsset): CurationReviewPlan {
        val assets = LinkedHashMap<String, CurationAsset>()
        current.exactGroups.forEach { group -> group.members.forEach { assets.putIfAbsent(it.uri, map(it)) } }
        visualAssets.forEach { assets.putIfAbsent(it.uri, map(it)) }
        return CurationReviewPlan.build(current.scopeEpoch, assets.values.toList(), visualEvidence)
    }
}

/** Bounds for one visual pass: new thumbnail decodes, pairs shown and Hamming checks. */
internal data class PhotoDnaVisualBudget(
    val maxDecodes: Int = 2_000,
    val maxPairs: Int = 200,
    val maxComparisons: Long = 25_000_000L
)

/**
 * Compact, process-only visual dHashes indexed by (MediaStore volume, ID, media kind).
 * Five primitive arrays replace per-URI String/Entry/HashMap allocations. A small,
 * bounded volume dictionary keeps removable volumes distinct without a String per
 * cached photo. Only successful hashes may be persisted in no-backup storage;
 * failures and URIs remain process-only (#604).
 *
 * Each slot includes a digest of the same four revision fields as
 * [photoDnaRevision]. A cache hit is never evidence for Trash: the final byte
 * and revision preflight still reads the live MediaStore entries.
 */
internal class PhotoDnaVisualCache(private val maxEntries: Int = 250_000) {
    private companion object {
        const val EMPTY = 0
        const val HASH_INFORMATIVE = 1
        const val HASH_FLAT = 2
        const val FAILURE = 3
        const val VIDEO_OFFSET = 3
        const val MAX_VOLUMES = 32
        const val BYTES_PER_SLOT = 3 * 8 + 4 + 1
        // SplitMix64 constants, in signed Long notation.
        fun mix(value: Long): Long {
            var x = value - 7046029254386353131L
            x = (x xor (x ushr 30)) * -4658895280553007687L
            x = (x xor (x ushr 27)) * -7723592293110705685L
            return x xor (x ushr 31)
        }
        fun revision(record: MediaRecord): Long {
            var x = mix(record.id)
            x = mix(x xor record.sizeBytes)
            x = mix(x xor record.modifiedAtSeconds)
            return mix(x xor record.generationModified)
        }
    }

    private val volumeIds = HashMap<String, Int>()
    private var ids = LongArray(0)
    private var volumes = IntArray(0)
    private var revisions = LongArray(0)
    private var hashes = LongArray(0)
    // 0 empty; 1/2 successful image hash (informative/flat); 3 failed image;
    // 4/5 successful video hash; 6 failed video. No tombstones are needed.
    private var states = ByteArray(0)
    private var hashesCount = 0
    private var failureCount = 0
    private var grant: GalleryMediaGrant? = null

    private fun volumeId(record: MediaRecord, create: Boolean): Int {
        volumeIds[record.volumeName]?.let { return it }
        if (!create || volumeIds.size == MAX_VOLUMES) return 0
        return (volumeIds.size + 1).also { volumeIds[record.volumeName] = it }
    }

    private fun slot(record: MediaRecord, volume: Int): Int =
        slot(record.id, record.isVideo, volume)

    private fun slot(id: Long, isVideo: Boolean, volume: Int): Int {
        if (states.isEmpty()) return -1
        val combined = mix(id xor (volume.toLong() shl 32) xor
            (if (isVideo) Long.MIN_VALUE else 0L))
        var at = ((combined and Long.MAX_VALUE) % states.size).toInt()
        repeat(states.size) {
            val state = states[at].toInt()
            if (state == EMPTY || (ids[at] == id && volumes[at] == volume &&
                    (state > VIDEO_OFFSET) == isVideo)) return at
            at++
            if (at == states.size) at = 0
        }
        return -1
    }

    internal fun revisionDigest(record: MediaRecord): Long = revision(record)

    private fun isHash(state: Int) = state != EMPTY &&
        state != FAILURE && state != FAILURE + VIDEO_OFFSET

    private fun isFailure(state: Int) =
        state == FAILURE || state == FAILURE + VIDEO_OFFSET

    /** Grow only when load reaches 75%; cap the hash-only phase at 250k slots. */
    private fun ensureSlot(extra: Int) {
        if (states.isNotEmpty() && (hashesCount + failureCount + extra).toLong() * 4 <
            states.size.toLong() * 3) return
        val oldIds = ids
        val oldVolumes = volumes
        val oldRevisions = revisions
        val oldHashes = hashes
        val oldStates = states
        val firstCap = maxOf(8, (maxEntries.toLong() * 4 / 3 + 2).toInt())
        val bothCap = maxOf(firstCap, (maxEntries.toLong() * 8 / 3 + 2).toInt())
        val nextCap = if (states.size < firstCap)
            minOf(firstCap, maxOf(8, states.size * 2)) else
            minOf(bothCap, maxOf(firstCap + 1, states.size * 2))
        if (nextCap <= states.size) return
        ids = LongArray(nextCap)
        volumes = IntArray(nextCap)
        revisions = LongArray(nextCap)
        hashes = LongArray(nextCap)
        states = ByteArray(nextCap)
        for (old in oldStates.indices) {
            if (oldStates[old].toInt() == EMPTY) continue
            val video = oldStates[old].toInt() > VIDEO_OFFSET
            val combined = mix(oldIds[old] xor (oldVolumes[old].toLong() shl 32) xor
                (if (video) Long.MIN_VALUE else 0L))
            var at = ((combined and Long.MAX_VALUE) % nextCap).toInt()
            while (states[at].toInt() != EMPTY) {
                at++
                if (at == nextCap) at = 0
            }
            ids[at] = oldIds[old]
            volumes[at] = oldVolumes[old]
            revisions[at] = oldRevisions[old]
            hashes[at] = oldHashes[old]
            states[at] = oldStates[old]
        }
    }

    private fun reset() {
        ids = LongArray(0)
        volumes = IntArray(0)
        revisions = LongArray(0)
        hashes = LongArray(0)
        states = ByteArray(0)
        volumeIds.clear()
        hashesCount = 0
        failureCount = 0
    }

    @Synchronized fun bindGrant(current: GalleryMediaGrant) {
        if (current != grant) {
            reset()
            grant = current
        }
    }

    @Synchronized fun clear() {
        reset()
        grant = null
    }

    @Synchronized fun failed(record: MediaRecord): Boolean {
        val volume = volumeId(record, false)
        if (volume == 0) return false
        val at = slot(record, volume)
        return at >= 0 && isFailure(states[at].toInt()) &&
            revisions[at] == revision(record)
    }

    @Synchronized fun get(record: MediaRecord): CurationVisualHash? {
        val volume = volumeId(record, false)
        if (volume == 0) return null
        val at = slot(record, volume)
        if (at < 0) return null
        val state = states[at].toInt()
        if (!isHash(state) || revisions[at] != revision(record)) return null
        return CurationVisualHash(hashes[at],
            state == HASH_INFORMATIVE || state == HASH_INFORMATIVE + VIDEO_OFFSET)
    }

    @Synchronized fun put(record: MediaRecord, hash: CurationVisualHash) {
        val volume = volumeId(record, true)
        if (volume == 0) return
        var at = slot(record, volume)
        val previous = if (at < 0) EMPTY else states[at].toInt()
        if (!isHash(previous) && hashesCount >= maxEntries) return
        if (previous == EMPTY) {
            ensureSlot(1)
            at = slot(record, volume)
            if (at < 0) return
            ids[at] = record.id
            volumes[at] = volume
            hashesCount++
        } else if (isFailure(previous)) {
            failureCount--
            hashesCount++
        }
        revisions[at] = revision(record)
        hashes[at] = hash.value
        states[at] = ((if (hash.informative) HASH_INFORMATIVE else HASH_FLAT) +
            (if (record.isVideo) VIDEO_OFFSET else 0)).toByte()
    }

    @Synchronized fun putFailure(record: MediaRecord) {
        val volume = volumeId(record, true)
        if (volume == 0) return
        var at = slot(record, volume)
        val previous = if (at < 0) EMPTY else states[at].toInt()
        if (!isFailure(previous) && failureCount >= maxEntries) return
        if (previous == EMPTY) {
            ensureSlot(1)
            at = slot(record, volume)
            if (at < 0) return
            ids[at] = record.id
            volumes[at] = volume
            failureCount++
        } else if (isHash(previous)) {
            hashesCount--
            failureCount++
        }
        revisions[at] = revision(record)
        hashes[at] = 0L
        states[at] = (FAILURE + (if (record.isVideo) VIDEO_OFFSET else 0)).toByte()
    }

    /** Raw disk rows enter a temporary cache; fresh MediaRecord revisions must
     * still match on get() before any value can enter the process cache. */
    @Synchronized internal fun putPersisted(
        volumeName: String, id: Long, digest: Long, value: Long, informative: Boolean
    ) {
        if (id <= 0L || volumeName.isBlank() || hashesCount >= maxEntries) return
        val volume = volumeIds[volumeName] ?: run {
            if (volumeIds.size >= MAX_VOLUMES) return
            (volumeIds.size + 1).also { volumeIds[volumeName] = it }
        }
        ensureSlot(1)
        val at = slot(id, false, volume)
        if (at < 0 || states[at].toInt() != EMPTY) return
        ids[at] = id
        volumes[at] = volume
        revisions[at] = digest
        hashes[at] = value
        states[at] = (if (informative) HASH_INFORMATIVE else HASH_FLAT).toByte()
        hashesCount++
    }

    val size: Int @Synchronized get() = hashesCount
    val failedSize: Int @Synchronized get() = failureCount

    /** Primitive backing-store bytes (five JVM arrays; headers add < 200 B). */
    internal val primitiveBytes: Long @Synchronized get() =
        states.size.toLong() * BYTES_PER_SLOT
}

internal class PhotoDnaVisualPass(
    val evidence: List<CurationPairEvidence>,
    /** The assets the evidence names (exact-group members reuse their hashed asset). */
    val assets: List<CurationAsset>,
    val records: Map<String, MediaRecord>,
    val hashedFiles: Int,
    val decodedFiles: Int,
    val deferredFiles: Int,
    val comparisons: Long,
    val truncated: Boolean
)

/**
 * One cancellable, bounded visual pass over the authorized images in
 * [source]. Hashes come from [cache] when they match the live revision, else
 * from [decode] (at most [PhotoDnaVisualBudget.maxDecodes] per pass, newest
 * first; the rest wait for a later pass). A decode that returns null is
 * remembered in [cache] for that revision and skipped by later passes, but
 * only when the grant still holds at the end of the pass (a revoke mid-pass
 * is not a decode failure). If the grant changed by the end
 * ([stillAuthorized] false), nothing is returned. Byte-identical members of
 * one exact group are not repeated as a pair.
 */
internal fun planPhotoDnaVisual(
    source: List<MediaRecord>,
    tokens: PhotoDnaTokens,
    plan: CurationReviewPlan,
    cache: PhotoDnaVisualCache,
    decode: (MediaRecord) -> CurationVisualHash?,
    stillAuthorized: () -> Boolean,
    budget: PhotoDnaVisualBudget = PhotoDnaVisualBudget(),
    checkpoint: () -> Unit = {},
    /** ONE-7 (#1222): how many of the photos have an answer so far, and how many there are. */
    onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
): PhotoDnaVisualPass {
    val none = PhotoDnaVisualPass(emptyList(), emptyList(), emptyMap(), 0, 0, 0, 0L, false)
    if (plan.scopeEpoch != tokens.scopeEpoch) return none
    val images = ArrayList(photoDnaDistinctEligible(source, checkpoint = checkpoint)
        .filterNot { it.isVideo })
    images.sortWith(compareByDescending<MediaRecord> { it.takenAtMillis }.thenBy { it.uri })
    val hashed = ArrayList<MediaRecord>()
    val values = ArrayList<Long>()
    val failed = ArrayList<MediaRecord>()
    var decoded = 0
    var deferred = 0
    images.forEachIndexed { index, record ->
        if ((index and 255) == 0) checkpoint()
        if ((index and 1023) == 0) onProgress(index - deferred, images.size)
        val hash = cache.get(record) ?: if (cache.failed(record)) {
            null
        } else if (decoded < budget.maxDecodes) {
            checkpoint()
            decoded++
            if (decoded % PHOTO_DNA_PROGRESS_STEP == 0) onProgress(index - deferred, images.size)
            decode(record)?.also { cache.put(record, it) } ?: run {
                failed.add(record)
                null
            }
        } else {
            deferred++
            null
        }
        if (hash != null && hash.informative) {
            hashed.add(record)
            values.add(hash.value)
        }
    }
    onProgress(images.size - deferred, images.size)
    checkpoint()
    if (!stillAuthorized()) return none
    failed.forEach(cache::putFailure)
    val members = HashMap<String, CurationAsset>()
    val groupOf = HashMap<String, String>()
    plan.exactGroups.forEach { group ->
        group.members.forEach {
            members[it.uri] = it
            groupOf[it.uri] = group.key
        }
    }
    val found = findCurationVisualPairs(values.toLongArray(), maxPairs = budget.maxPairs,
        maxComparisons = budget.maxComparisons,
        skip = { i, j ->
            val group = groupOf[hashed[i].uri]
            group != null && group == groupOf[hashed[j].uri]
        },
        checkpoint = checkpoint)
    val evidence = ArrayList<CurationPairEvidence>(found.matches.size)
    val assets = LinkedHashMap<String, CurationAsset>()
    val records = HashMap<String, MediaRecord>()
    found.matches.forEach { match ->
        val left = hashed[match.left]
        val right = hashed[match.right]
        evidence.add(CurationPairEvidence(left.uri, right.uri, CurationPairKind.GEOMETRIC_CANDIDATE,
            tokens.scopeEpoch, photoDnaRevision(left), photoDnaRevision(right)))
        listOf(left, right).forEach { record ->
            records[record.uri] = record
            assets.getOrPut(record.uri) { members[record.uri] ?: photoDnaAsset(record, null) }
        }
    }
    return PhotoDnaVisualPass(evidence, assets.values.toList(), records, hashed.size, decoded,
        deferred, found.comparisons, found.truncated)
}

/**
 * Whether a bounded chain of visual passes should run one more pass: images
 * are still deferred, the last pass made progress (fewer deferred than the
 * one before; a full cache would otherwise loop), and the per-opening cap
 * is not reached. Each pass stays capped by [PhotoDnaVisualBudget].
 */
internal fun photoDnaVisualChainContinues(
    previousDeferred: Int?,
    pass: PhotoDnaVisualPass,
    passesThisOpening: Int,
    maxPassesPerOpening: Int = PHOTO_DNA_MAX_PASSES_PER_OPENING
): Boolean = pass.deferredFiles > 0 && passesThisOpening < maxPassesPerOpening &&
    (previousDeferred == null || pass.deferredFiles < previousDeferred)

/** A count that moves about once a second while thumbnails are read. */
private const val PHOTO_DNA_PROGRESS_STEP = 32

/** 10 x 2,000 decodes per opening; an unfinished library resumes on the next one. */
internal const val PHOTO_DNA_MAX_PASSES_PER_OPENING = 10

/** Process-wide compact cache; the disk adapter is opened on IO, never on startup. */
private object PhotoDnaVisualHashes {
    val cache = PhotoDnaVisualCache()
    private var persisted: PhotoDnaVisualCacheStore? = null

    @Synchronized fun store(context: Context): PhotoDnaVisualCacheStore =
        persisted ?: PhotoDnaVisualCacheStore(
            File(context.noBackupFilesDir, "photo-dna-dhash-v1.bin")
        ).also { persisted = it }
}

/** A 9x8 dHash needs little detail, even for extreme panoramas. */
private const val PHOTO_DNA_THUMBNAIL_TARGET_EDGE = 96
internal const val PHOTO_DNA_THUMBNAIL_MAX_PIXELS = 256L * 256L

/**
 * loadThumbnail may preserve the aspect ratio while filling the requested
 * *short* edge. For an 8000x1000 panorama a 96x96 request can yield 768x96;
 * request 90x90 instead so the provider returns about 720x90 (<= 65536 px).
 * Use square requests for either EXIF orientation; absent dimensions get a
 * conservative default followed by a bounded retry when needed.
 */
internal fun photoDnaThumbnailEdge(width: Int, height: Int): Int {
    if (width <= 0 || height <= 0) return PHOTO_DNA_THUMBNAIL_TARGET_EDGE
    val short = minOf(width, height).toDouble()
    val long = maxOf(width, height).toDouble()
    return kotlin.math.sqrt(PHOTO_DNA_THUMBNAIL_MAX_PIXELS * short / long)
        .toInt().coerceIn(1, PHOTO_DNA_THUMBNAIL_TARGET_EDGE)
}

/** Never allocate a software copy or pixel array for a provider's huge bitmap. */
internal fun photoDnaThumbnailWithinBudget(width: Int, height: Int): Boolean =
    width > 0 && height > 0 &&
        width.toLong() * height <= PHOTO_DNA_THUMBNAIL_MAX_PIXELS

/**
 * The perceptual hash of one already-authorized image, from Android's own
 * thumbnail: ContentResolver.loadThumbnail returns a small bitmap and rotates
 * it by the provider's EXTRA_ORIENTATION, so EXIF orientation is normalized
 * (https://developer.android.com/reference/android/content/ContentResolver#loadThumbnail(android.net.Uri,%20android.util.Size,%20android.os.CancellationSignal)).
 * No new permission and no write access; the grant is checked before and
 * after the read, and any provider error, revoke or video yields null.
 */
internal fun visualHashAuthorizedImage(
    resolver: ContentResolver,
    record: MediaRecord,
    stillAuthorized: () -> Boolean,
    checkCancelled: () -> Unit,
    onOverBudget: () -> Unit = {}
): CurationVisualHash? {
    if (record.isVideo) return null
    checkCancelled()
    if (!stillAuthorized()) return null
    val uri = Uri.parse(record.uri)
    val signal = CancellationSignal()
    fun load(edge: Int): Bitmap? = try {
        resolver.loadThumbnail(uri, Size(edge, edge), signal)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
    val initialEdge = photoDnaThumbnailEdge(record.widthPixels, record.heightPixels)
    var bitmap = load(initialEdge) ?: return null
    // A provider can ignore metadata or the requested size. Retry at most
    // once with the measured aspect ratio; never copy a bitmap over budget.
    if (!photoDnaThumbnailWithinBudget(bitmap.width, bitmap.height)) {
        val measuredEdge = photoDnaThumbnailEdge(bitmap.width, bitmap.height)
        val scale = kotlin.math.sqrt(PHOTO_DNA_THUMBNAIL_MAX_PIXELS.toDouble() /
            (bitmap.width.toLong() * bitmap.height).toDouble())
        val retryEdge = minOf(initialEdge - 1, measuredEdge,
            (initialEdge * scale).toInt())
        bitmap.recycle()
        if (retryEdge < 1) {
            onOverBudget()
            return null
        }
        checkCancelled()
        if (!stillAuthorized()) return null
        val retried = load(retryEdge)
        if (retried == null) {
            onOverBudget()
            return null
        }
        bitmap = retried
        if (!photoDnaThumbnailWithinBudget(bitmap.width, bitmap.height)) {
            bitmap.recycle()
            onOverBudget()
            return null
        }
    }
    // Keep the #38 HARDWARE guard: no hardware-to-ARGB copy before the
    // provider's actual (not merely requested) dimensions are within budget.
    val software = if (bitmap.config == Bitmap.Config.HARDWARE)
        bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
    return try {
        checkCancelled()
        if (software == null || !stillAuthorized()) return null
        val pixels = IntArray(software.width * software.height)
        software.getPixels(pixels, 0, software.width, 0, 0, software.width, software.height)
        curationDHash(software.width, software.height, pixels)
    } finally {
        if (software !== bitmap) software?.recycle()
        bitmap.recycle()
    }
}

/** The family a Keep receipt is bound to: digest, size and every member's revision. */
internal fun photoDnaKeepFamily(group: CurationExactGroup): VerifiedKeepFamily {
    val bytes = group.members.first().bytes
    return VerifiedKeepFamily("sha256:$bytes:${group.key}", group.members.map {
        VerifiedKeepMember(mediaKey = it.uri, contentVersion = it.revision, byteSize = it.bytes,
            sha256 = it.sha256.orEmpty(), readableNow = true, digestVerified = true)
    })
}

/**
 * Mark the keeper of every group whose saved receipt still matches the live,
 * just-hashed family. [resolve] is CurationKeepStore.resolveCurrentlyValid;
 * it is asked in bounded batches and any failure means "no receipts".
 */
internal fun withKeepReceipts(
    plan: CurationReviewPlan,
    resolve: (List<VerifiedKeepFamily>) -> List<KeepReceipt>
): CurationReviewPlan {
    if (plan.exactGroups.isEmpty()) return plan
    val kept = photoDnaStoredKeepers(plan.exactGroups) {
        try { resolve(it) } catch (_: RuntimeException) { emptyList() }
    }
    if (kept.isEmpty()) return plan
    val assets = plan.exactGroups.flatMap { group ->
        val keeper = kept[group.key]
        group.members.map { if (keeper != null) it.copy(userKept = it.uri == keeper) else it }
    }
    return CurationReviewPlan.build(plan.scopeEpoch, assets, emptyList())
}

/** The keeper of each group, by digest, whose saved receipt matches exactly this family. */
internal fun photoDnaStoredKeepers(
    groups: List<CurationExactGroup>,
    resolve: (List<VerifiedKeepFamily>) -> List<KeepReceipt>
): Map<String, String> {
    val families = groups.map { it to photoDnaKeepFamily(it) }
    val kept = HashMap<String, String>()
    var batch = ArrayList<Pair<CurationExactGroup, VerifiedKeepFamily>>()
    var batchMembers = 0L
    fun flush() {
        if (batch.isEmpty()) return
        val byKey = batch.associateBy { it.second.familyKey }
        val receipts = resolve(batch.map { it.second })
        receipts.forEach { receipt ->
            val (group, family) = byKey[receipt.familyKey] ?: return@forEach
            // Re-check here too: a receipt counts only for the family it names.
            if (KeepReceiptContract.remainsValid(receipt, family)) kept[group.key] = receipt.keeperKey
        }
        batch = ArrayList()
        batchMembers = 0L
    }
    families.forEach { entry ->
        val size = entry.second.members.size
        if (batch.size >= KeepReceiptContract.MAX_BATCH ||
            batchMembers + size > KeepReceiptContract.MAX_MEMBERS) flush()
        batch.add(entry)
        batchMembers += size
    }
    flush()
    return kept
}

/** One cancellable, bounded planning pass. [hash] returns null for anything unreadable. */
internal fun planPhotoDna(
    source: List<MediaRecord>,
    tokens: PhotoDnaTokens,
    hash: (MediaRecord) -> CurationByteDigest?,
    budget: PhotoDnaBudget = PhotoDnaBudget(),
    checkpoint: () -> Unit = {},
    keepReceipts: (List<VerifiedKeepFamily>) -> List<KeepReceipt> = { emptyList() }
): PhotoDnaResult {
    val candidates = photoDnaCandidates(source, budget, checkpoint)
    val assets = candidates.records.map { record ->
        checkpoint()
        photoDnaAsset(record, hash(record))
    }
    checkpoint()
    val plan = withKeepReceipts(
        CurationReviewPlan.build(tokens.scopeEpoch, assets, emptyList()), keepReceipts)
    return PhotoDnaResult(tokens, plan, candidates.records.associateBy { it.uri },
        candidates.records.size, candidates.deferredFiles)
}

/** The result belongs to the live tokens; anything else is never rendered or acted on. */
internal fun currentPhotoDna(result: PhotoDnaResult?, tokens: PhotoDnaTokens?): PhotoDnaResult? =
    result?.takeIf { tokens != null && it.tokens == tokens }

internal sealed interface PhotoDnaTrashCheck {
    /** Live rows to hand to DeclutterTrashPreflight and then Android's own Trash dialog. */
    data class Ready(val keeper: MediaRecord, val selected: List<MediaRecord>) : PhotoDnaTrashCheck
    data class Refused(val reason: String) : PhotoDnaTrashCheck
}

/**
 * The click-time recheck CurationReviewPlan requires: the live tokens still
 * match the plan, every group member is still in the live catalogue with the
 * same metadata, and a FRESH full-byte read of every member (keeper included)
 * still gives the group's digest. Any difference refuses the whole review.
 * Call off main: it reads every member's bytes again.
 */
internal fun recheckPhotoDnaTrash(
    result: PhotoDnaResult,
    request: CurationReviewRequest,
    liveTokens: PhotoDnaTokens?,
    liveSource: List<MediaRecord>,
    hash: (MediaRecord) -> CurationByteDigest?,
    checkpoint: () -> Unit = {}
): PhotoDnaTrashCheck {
    val plan = result.plan
    if (liveTokens == null || liveTokens != result.tokens ||
        request.scopeEpoch != plan.scopeEpoch)
        return PhotoDnaTrashCheck.Refused("Your library changed. Review again; nothing was trashed.")
    val group = plan.exactGroups.singleOrNull { it.key == request.exactGroupKey }
        ?: return PhotoDnaTrashCheck.Refused("This group is no longer current. Nothing was trashed.")
    val memberUris = group.members.mapTo(HashSet()) { it.uri }
    val live = HashMap<String, MediaRecord>(memberUris.size)
    liveSource.forEachIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        if (record.uri in memberUris) live[record.uri] = record
    }
    val liveAssets = group.members.mapNotNull { member ->
        checkpoint()
        // A Keep mark only protects (it can never be staged), so it is carried over.
        live[member.uri]?.let { photoDnaAsset(it, hash(it)).copy(userKept = member.userKept) }
    }
    val review = try {
        plan.prepareManualTrashReview(request.exactGroupKey, request.keeperUri,
            request.explicitlySelectedUris, liveTokens.scopeEpoch, liveAssets)
    } catch (_: IllegalArgumentException) {
        return PhotoDnaTrashCheck.Refused(
            "These files changed or are no longer identical. Nothing was trashed.")
    }
    val keeper = live[review.keeperUri]
        ?: return PhotoDnaTrashCheck.Refused("The kept copy is unavailable. Nothing was trashed.")
    return PhotoDnaTrashCheck.Ready(keeper, review.selectedUris.map { live.getValue(it) })
}

internal sealed interface PhotoDnaKeepOutcome {
    data class Saved(val groupKey: String, val keeperUri: String) : PhotoDnaKeepOutcome
    data class Refused(val reason: String) : PhotoDnaKeepOutcome
}

/**
 * Save an explicit Keep choice. Every member of the group (keeper included)
 * is read again in full and must still give the group's digest at the planned
 * revision, and [unchanged] (MediaStore metadata) must hold, before the
 * receipt goes to [save] (CurationKeepStore.saveVerified). Call off main.
 */
internal fun savePhotoDnaKeeper(
    result: PhotoDnaResult,
    groupKey: String,
    keeperUri: String,
    hash: (MediaRecord) -> CurationByteDigest?,
    unchanged: (List<MediaRecord>) -> Boolean,
    save: (VerifiedKeepFamily, String) -> Unit,
    checkpoint: () -> Unit = {}
): PhotoDnaKeepOutcome {
    val changed = PhotoDnaKeepOutcome.Refused("These files changed. Keep was not saved.")
    val group = result.plan.exactGroups.singleOrNull { it.key == groupKey }
        ?: return PhotoDnaKeepOutcome.Refused("This group is no longer current. Keep was not saved.")
    if (group.members.none { it.uri == keeperUri }) return changed
    val records = group.members.map { result.records[it.uri] ?: return changed }
    val fresh = group.members.zip(records).map { (planned, record) ->
        checkpoint()
        val asset = photoDnaAsset(record, hash(record))
        if (asset.revision != planned.revision || asset.sha256 != groupKey ||
            asset.sha256AtRevision != asset.revision) return changed
        asset
    }
    checkpoint()
    if (!records.chunked(200).all(unchanged)) return changed
    val family = photoDnaKeepFamily(group.copy(members = fresh))
    return try {
        save(family, keeperUri)
        PhotoDnaKeepOutcome.Saved(groupKey, keeperUri)
    } catch (_: IllegalArgumentException) {
        changed
    } catch (_: IllegalStateException) {
        PhotoDnaKeepOutcome.Refused("Couldn't save Keep. Nothing was changed.")
    } catch (_: android.database.SQLException) {
        PhotoDnaKeepOutcome.Refused("Couldn't save Keep. Nothing was changed.")
    }
}

/** One receipt database per process; the helper opens lazily on IO. */
private object PhotoDnaKeepStore {
    @Volatile private var store: CurationKeepStore? = null
    fun get(context: Context): CurationKeepStore = store ?: synchronized(this) {
        store ?: CurationKeepStore(context.applicationContext).also { store = it }
    }
}

internal fun photoDnaKeepStore(context: Context): CurationKeepStore = PhotoDnaKeepStore.get(context)

/**
 * Full-byte digest of one already-authorized item. No new permission, no
 * write access; a provider error, a revoked grant or a size change yields null.
 */
internal fun hashAuthorizedMedia(
    resolver: ContentResolver,
    record: MediaRecord,
    stillAuthorized: () -> Boolean,
    checkCancelled: () -> Unit
): CurationByteDigest? = hashCurationBytes(
    expectedBytes = record.sizeBytes,
    openAuthorized = { resolver.openInputStream(Uri.parse(record.uri)) },
    stillAuthorized = stillAuthorized,
    checkCancelled = checkCancelled
)

/**
 * #42: how one Photo DNA planning step ended. Any throwable but a
 * cancellation, including a failed `require` in CurationReviewPlan and an
 * OutOfMemoryError on a large library, becomes [Failed] instead of reaching
 * the main looper and killing the app.
 */
internal sealed interface PhotoDnaOutcome<out T> {
    data class Done<T>(val value: T) : PhotoDnaOutcome<T>
    class Failed(val error: Throwable) : PhotoDnaOutcome<Nothing>
}

internal inline fun <T> photoDnaOutcome(step: () -> T): PhotoDnaOutcome<T> = try {
    PhotoDnaOutcome.Done(step())
} catch (cancel: kotlinx.coroutines.CancellationException) {
    throw cancel
} catch (failure: Throwable) {
    PhotoDnaOutcome.Failed(failure)
}

/**
 * The host's Photo DNA state: the plan (if any), whether planning failed
 * before a plan could be shown, and a Retry that runs planning again.
 */
@Stable
internal class PhotoDnaPlanning {
    var result: PhotoDnaResult? by mutableStateOf(null, referentialEqualityPolicy())
        internal set
    /** True when planning stopped on an error and no plan is on screen. */
    var failed: Boolean by mutableStateOf(false)
        internal set
    internal var attempt: Int by mutableIntStateOf(0)
        private set

    /** ONE-7 (#1222): the plan is on screen, but looking for pairs stopped on an error. */
    var pairsFailed: Boolean by mutableStateOf(false)
        internal set

    /** How many of the library's photos were looked at, of how many; null before the first count. */
    var progress: PhotoDnaProgress? by mutableStateOf(null)
        internal set

    /** An earlier look left its results on the phone; null until that is known. */
    var checkedBefore: Boolean? by mutableStateOf(null)
        internal set

    /** DNA-B1 (#1198): the pages behind "Clear all duplicates". */
    val clear = PhotoDnaClear()

    /** Somebody asked for a look since the app started. */
    var asked: Boolean by mutableStateOf(false)
        private set

    // The one run that may end "running": a cancelled one can end after its successor began.
    private var run: Any? by mutableStateOf(null, referentialEqualityPolicy())
    val running: Boolean get() = run != null
    internal fun begin(): Any = Any().also { run = it }
    internal fun end(begun: Any) { if (run === begun) run = null }

    fun start() { asked = true }

    fun look(grant: GalleryMediaGrant): (PhotoDnaResult) -> PairsLook =
        { pairsLook(it, running, pairsFailed, grant.somePhotos) }

    fun retry() {
        failed = false
        pairsFailed = false
        attempt++
    }
}

internal data class PhotoDnaProgress(val checked: Int, val total: Int)

/**
 * Plans off main, only while [enabled], and only when the tokens or source
 * list change, never per recomposition. A result from older tokens is kept
 * but never rendered: every reader goes through [currentPhotoDna]. While
 * images are deferred the visual passes chain (bounded, each cancellable,
 * cancelled when Photo DNA closes); reopening resumes them (#456).
 */
@Composable
internal fun rememberPhotoDna(
    source: List<MediaRecord>,
    tokens: PhotoDnaTokens?,
    enabled: Boolean,
    /** True only for a real grant-matched MediaStore publication, not the startup disk inventory. */
    freshScan: Boolean = false,
    /**
     * ONE-7 (#1222): Clean up is open. It looks by itself once there was a look before; the very
     * first one waits for "Start checking".
     */
    onCleanUp: Boolean = false,
    hash: (MediaRecord, () -> Unit) -> CurationByteDigest?
): PhotoDnaPlanning {
    val context = LocalContext.current.applicationContext
    val state = remember { PhotoDnaPlanning() }
    // While duplicates go to Trash their files are being read already: the next look waits for the end.
    val active = !state.clear.working && (enabled || onCleanUp && (state.asked || state.checkedBefore == true))
    // Opening a review is asking too: Back to Clean up in the middle of the first look goes on with it.
    // Left with Back or for another place in the app: nothing stays selected for Trash.
    LaunchedEffect(enabled) {
        if (enabled) state.start() else {
            state.result?.choices?.unselect()
            state.clear.left()
        }
    }
    LaunchedEffect(tokens, CatalogSourceKey(source), active, freshScan, state.attempt) {
        // A lightweight grant-header check only; no ordinary startup reads hashes.
        state.checkedBefore = withContext(Dispatchers.IO) {
            PhotoDnaVisualHashes.store(context).run {
                purgeUnlessGrant(readGalleryMediaGrant(context))
                diskBytes() > 0L
            }
        }
        if (tokens == null) {
            state.result = null
            state.failed = false
            state.pairsFailed = false
            state.progress = null
            PhotoDnaVisualHashes.cache.clear()
            return@LaunchedEffect
        }
        val current = currentPhotoDna(state.result, tokens)
        if (!active || current?.needsVisualPass == false) return@LaunchedEffect
        state.failed = false
        state.pairsFailed = false
        if (current == null) state.progress = null
        val run = state.begin()
        // #42: any failure in the byte plan or a visual pass (a `require` in
        // CurationReviewPlan, an OOM on a large library, a provider error)
        // ends here: recorded as Last crash, shown as Retry when no plan is
        // on screen, never thrown into the main looper.
        val outcome = try {
            photoDnaOutcome {
                planAndChainVisualPasses(context, source, tokens, current, hash, freshScan,
                    latest = { state.result },
                    // A later pass starts at the first photo again; the count never goes back.
                    onProgress = { checked, total ->
                        val last = state.progress
                        if (last?.total != total || checked > last.checked)
                            state.progress = PhotoDnaProgress(checked, total)
                    }) { state.result = it }
            }
        } finally {
            state.end(run)
        }
        if (outcome is PhotoDnaOutcome.Failed) {
            if (currentPhotoDna(state.result, tokens) == null) state.failed = true else state.pairsFailed = true
            withContext(NonCancellable + Dispatchers.IO) {
                LastCrashRecorder.recordHandled(context, outcome.error)
            }
        }
    }
    return state
}

/** ONE-7 (#1222): what may be said about pairs; "none" only after every photo was looked at. */
internal fun pairsLook(
    result: PhotoDnaResult, running: Boolean, failed: Boolean,
    /** False with access to videos alone: there are no photos to compare. */
    photos: Boolean
): PairsLook = when {
    failed -> PairsLook.FAILED
    !photos -> PairsLook.NO_PHOTOS
    running || !result.visualPlanned -> PairsLook.RUNNING
    result.visualDeferred > 0 -> PairsLook.PARTIAL
    else -> PairsLook.DONE
}

/** The body of [rememberPhotoDna]'s effect; it may throw, the caller catches. */
private suspend fun planAndChainVisualPasses(
    context: Context,
    source: List<MediaRecord>,
    tokens: PhotoDnaTokens,
    current: PhotoDnaResult?,
    hash: (MediaRecord, () -> Unit) -> CurationByteDigest?,
    freshScan: Boolean,
    latest: () -> PhotoDnaResult?,
    onProgress: (Int, Int) -> Unit,
    publish: (PhotoDnaResult) -> Unit
) {
    // Show the byte plan first; visual pairs follow when their pass ends.
    val planned = current ?: withContext(Dispatchers.IO) {
        val check = { ensureActive() }
        planPhotoDna(source, tokens, { hash(it, check) }, checkpoint = check,
            keepReceipts = { PhotoDnaKeepStore.get(context).resolveCurrentlyValid(it) })
    }.also(publish)
    val grant = readGalleryMediaGrant(context)
    if (!grant.somePhotos) return
    val authorized = { readGalleryMediaGrant(context) == grant }
    val diskAllowed = freshScan && PhotoDnaVisualCacheStore.diskAllowed(grant)
    if (diskAllowed) withContext(Dispatchers.IO) {
        val check = { ensureActive() }
        PhotoDnaVisualHashes.cache.bindGrant(grant)
        val start = System.nanoTime()
        val restored = PhotoDnaVisualHashes.store(context).restoreInto(
            PhotoDnaVisualHashes.cache, grant, source, authorized, check)
        val elapsed = (System.nanoTime() - start) / 1_000_000
        android.util.Log.i("ATLAS_PHOTO_DNA",
            "visual restore entries=$restored restoreMs=$elapsed")
    }
    var previousDeferred: Int? = null
    var passes = 0
    var totalOversizedSkips = 0
    while (true) {
        // The byte plan (with any Keep marks) is the base; visual pairs are rebuilt on it.
        val basePlan = planned.plan
        val (pass, oversizedThumbnailSkips) = withContext(Dispatchers.IO) {
            val check = { ensureActive() }
            var skipped = 0
            PhotoDnaVisualHashes.cache.bindGrant(grant)
            val visual = planPhotoDnaVisual(source, tokens, basePlan, PhotoDnaVisualHashes.cache,
                decode = { record -> visualHashAuthorizedImage(context.contentResolver,
                    record, authorized, check, onOverBudget = { skipped++ }) },
                stillAuthorized = authorized, checkpoint = check, onProgress = onProgress)
            visual to skipped
        }
        passes++
        if (latest() !== planned || readGalleryMediaGrant(context) != grant) return
        totalOversizedSkips += oversizedThumbnailSkips
        // One count-only record per pass, never a URI or personal-media detail.
        android.util.Log.i("ATLAS_PHOTO_DNA", "visual pass decoded=${pass.decodedFiles} " +
            "hashed=${pass.hashedFiles} oversizedThumbnailSkips=$oversizedThumbnailSkips " +
            "totalOversizedSkips=$totalOversizedSkips deferred=${pass.deferredFiles}")
        planned.addVisualPairs(pass)
        if (!photoDnaVisualChainContinues(previousDeferred, pass, passes)) break
        previousDeferred = pass.deferredFiles
    }
    // Cache is best-effort: failure leaves the existing in-memory plan intact.
    // Never publish disk bytes after this plan or grant has been superseded.
    if (diskAllowed && latest() === planned && authorized()) {
        withContext(Dispatchers.IO) {
            val check = { ensureActive() }
            val store = PhotoDnaVisualHashes.store(context)
            val written = store.save(PhotoDnaVisualHashes.cache, grant, source,
                authorized, check)
            android.util.Log.i("ATLAS_PHOTO_DNA",
                "visual stored=$written diskBytes=" + store.diskBytes())
        }
    }
}

/** The Photo DNA row on the Albums tab, under Stories. */
@Composable
internal fun PhotoDnaAlbumsEntry(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 4.dp)
            .clip(RoundedCornerShape(AtlasSpace.CoverCorner))
            .background(MaterialTheme.colorScheme.surface)
            .clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("atlas-albums-photo-dna-entry"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.secondary),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondary)
        }
        Column(Modifier.weight(1f)) {
            Text(PhotoDnaCopy.TITLE, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            Text(PhotoDnaCopy.ENTRY_SUBTITLE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Photo DNA over the Albums tab: a back row, then progress, the review screen,
 * or (when the host has no current Photo DNA tokens, [accessible] false) a
 * no-access message instead of a spinner that would never finish.
 */
@Composable
internal fun PhotoDnaRoute(
    result: PhotoDnaResult?,
    verifying: Boolean,
    onBack: () -> Unit,
    onOpenPhoto: (String) -> Unit,
    onDeclutterSource: (String, List<MediaRecord>) -> Unit = { _, _ -> },
    onReviewRequested: (CurationReviewRequest) -> Unit,
    modifier: Modifier = Modifier,
    accessible: Boolean = true,
    /** #42: planning failed before a plan could be shown; offer [onRetry]. */
    failed: Boolean = false,
    onRetry: () -> Unit = {},
    /** ONE-7 (#1222): what may be said about pairs. */
    look: (PhotoDnaResult) -> PairsLook = { pairsLook(it, running = false, failed = false, photos = true) },
    /** Tests only: replaces the fresh full-byte read under the grant held at the Keep tap. */
    hashForKeep: ((MediaRecord, () -> Unit) -> CurationByteDigest?)? = null,
    unchanged: (Context, List<MediaRecord>) -> Boolean = { context, records ->
        DeclutterTrashPreflight.unchanged(context.contentResolver, records)
    },
    keepStore: (Context) -> CurationKeepStore = PhotoDnaKeepStore::get,
    onComparePhotos: (String, String) -> Unit = { _, _ -> },
    listState: LazyListState = rememberLazyListState(),
    /** ONE-7 (#1222): the row of Clean up that opened it; null shows both parts (Albums ⋮). */
    part: PhotoDnaPart? = null,
    /** DNA-B1 (#1198): the review of all exact copies, and what follows it. */
    clear: PhotoDnaClear = remember { PhotoDnaClear() },
    /** Atlas sees only the photos somebody picked for it. */
    limited: Boolean = false,
    onOpenTrash: () -> Unit = {}
) {
    val shown = result?.takeIf { accessible }
    if (clear.open && (accessible || clear.step != PhotoDnaClearStep.Review)) {
        LaunchedEffect(shown) { if (shown != null) clear.follow(shown) }
        CoverableBackHandler(onBack = clear::close)
        Box(modifier.fillMaxSize().statusBarsPadding().testTag("atlas-photo-dna")) {
            PhotoDnaClearRoute(clear, current = shown != null && clear.held === shown, onOpenPhoto, onOpenTrash)
        }
        return
    }
    // System Back closes Photo DNA and lands on the page that opened it.
    CoverableBackHandler(onBack = onBack)
    // Back from there: the page stands where it stood, once the files that are left are known.
    LaunchedEffect(shown) {
        val place = clear.returnTo
        if (shown != null && place != null) {
            clear.returnTo = null
            listState.requestScrollToItem(place.first, place.second)
        }
    }
    val context = LocalContext.current
    var provenance by remember { mutableStateOf(emptyList<AiEditProvenanceGroup>()) }
    LaunchedEffect(shown, accessible) {
        provenance = emptyList()
        if (shown != null && accessible) {
            provenance = withContext(Dispatchers.IO) {
                runCatching {
                    aiEditProvenanceGroups(AiEditLineageStore(context.applicationContext).all(),
                        shown.records.keys)
                }.getOrDefault(emptyList())
            }
        }
    }
    val userEdits = LocalUserEdits.current
    val editFeedback = (context.applicationContext as? AtlasApplication)?.editFeedback
    val latest by rememberUpdatedState(shown)
    val saving = remember { HashMap<String, Job>() }
    // #449 receipt note 1: a Keep that is refused or ignored puts the radio
    // back on the stored or suggested keeper instead of the refused choice.
    fun keep(groupKey: String, keeperUri: String) {
        val held = latest ?: return
        fun resetKeeper(key: String) = held.choices.resetKeeper(key)
        val grant = readGalleryMediaGrant(context)
        val hashOne = hashForKeep ?: { record, check ->
            if (!grant.hasAny) null
            else hashAuthorizedMedia(context.contentResolver, record,
                stillAuthorized = { readGalleryMediaGrant(context) == grant },
                checkCancelled = check)
        }
        // A confirmed Keep may already be writing; never cancel it on another tap.
        // The radio already moved to the second choice: put it back on the stored keeper.
        if (saving[groupKey]?.isActive == true) return resetKeeper(groupKey)
        saving[groupKey] = userEdits.submit("Declutter Keep", {
            val worker = currentCoroutineContext()
            val check = { worker.ensureActive() }
            savePhotoDnaKeeper(held, groupKey, keeperUri,
                hash = { hashOne(it, check) },
                unchanged = { unchanged(context, it) },
                save = { family, keeper ->
                    keepStore(context).saveVerified(listOf(family to keeper))
                },
                checkpoint = check)
        }, completed = { outcome ->
            // Only the plan still on screen (same tokens) takes the mark.
            when (outcome) {
                is PhotoDnaKeepOutcome.Saved ->
                    // #42: rebuilding the plan may throw; a refused mark is a reset, not a crash.
                    if (latest !== held || !runCatching {
                            held.markKept(outcome.groupKey, outcome.keeperUri)
                        }.getOrDefault(false)) resetKeeper(groupKey)
                is PhotoDnaKeepOutcome.Refused -> {
                    resetKeeper(groupKey)
                    editFeedback?.show(outcome.reason)
                }
            }
            saving.remove(groupKey)
        }, failed = {
            saving.remove(groupKey)
            resetKeeper(groupKey)
        })
    }
    // #73: this route replaces the Albums scaffold and must consume its own
    // top system inset under Android edge-to-edge, in either theme.
    Box(modifier.fillMaxSize().statusBarsPadding().testTag("atlas-photo-dna")) {
        if (!accessible) PhotoDnaPage(part, onBack, listState) {
            item(key = "state") {
                PhotoDnaState(PhotoDnaCopy.NO_ACCESS_STATUS, PhotoDnaCopy.NO_ACCESS_BODY,
                    "atlas-photo-dna-no-access")
            }
        } else if (shown == null && failed) PhotoDnaPage(part, onBack, listState) {
            item(key = "state") {
                PhotoDnaState(PhotoDnaCopy.FAILED_STATUS, PhotoDnaCopy.FAILED_BODY, "atlas-photo-dna-failed")
                AtlasToolPrimary(PhotoDnaCopy.RETRY, "atlas-photo-dna-retry", onRetry)
            }
        } else if (shown == null) PhotoDnaPage(part, onBack, listState) {
            item(key = "state") {
                AtlasToolWorking(PhotoDnaCopy.SEARCHING, null, "atlas-photo-dna-status", "atlas-photo-dna-progress")
            }
        } else {
            PhotoDnaReviewScreen(
                plan = shown.plan,
                provenance = provenance,
                provenanceThumbnail = { uri, thumbModifier ->
                    shown.records[uri]?.let { record ->
                        MediaPreview(record, thumbModifier, ContentScale.Crop, 512)
                    }
                },
                onOpenProvenancePhoto = onOpenPhoto,
                thumbnail = { asset, thumbModifier ->
                    val record = shown.records[asset.uri]
                    if (record != null) {
                        MediaPreview(record,
                            thumbModifier.clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
                                .clickable(role = Role.Image) { onOpenPhoto(asset.uri) }
                                .testTag("atlas-photo-dna-thumb"),
                            ContentScale.Crop, 512)
                    }
                },
                onReviewRequested = { if (!verifying) onReviewRequested(it) },
                onDeclutterSource = { sourceId, uris ->
                    val records = uris.mapNotNull { shown.records[it] }
                    if (!verifying && records.size == uris.size && records.isNotEmpty()) {
                        onDeclutterSource("${shown.plan.scopeEpoch}:$sourceId", records)
                    }
                },
                // A visual pair opens exactly its two photos; it never stages anything.
                onComparePair = { onComparePhotos(it.left.uri, it.right.uri) },
                listState = listState,
                onKeeperChosen = { group, keeper ->
                    if (!verifying) keep(group, keeper) else shown.choices.resetKeeper(group)
                },
                choices = shown.choices,
                part = part,
                onBack = onBack,
                notice = if (!verifying) null else ({
                    AtlasToolWorking(PhotoDnaCopy.RECHECKING, null, "atlas-photo-dna-status",
                        "atlas-photo-dna-progress")
                }),
                pairsLook = look(shown),
                moreCopies = shown.deferredFiles > 0,
                limited = limited,
                onClearAll = if (Build.VERSION.SDK_INT < 30) null else ({
                    if (!verifying) clear.review(shown,
                        listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset)
                }),
                clearEnabled = !verifying && !clear.busy
            )
        }
    }
}

/** The pages behind "Clear all duplicates", with the app's own pictures. */
@Composable
private fun PhotoDnaClearRoute(
    clear: PhotoDnaClear, current: Boolean, onOpenPhoto: (String) -> Unit, onOpenTrash: () -> Unit
) {
    val held = clear.held ?: return
    val step = clear.step ?: return
    val soFar = held.deferredFiles > 0
    @Composable fun Picture(asset: CurationAsset, modifier: Modifier) {
        val record = held.records[asset.uri]
        if (record != null) MediaPreview(record, modifier.clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile)),
            ContentScale.Crop, 512)
    }
    when (step) {
        PhotoDnaClearStep.Review -> PhotoDnaClearReview(held.plan, clear.choice, soFar, current,
            asks = !currentMediaManagement().silent(),
            photo = { asset, tile -> Picture(asset, tile) },
            tile = { asset, tile ->
                Picture(asset, tile.clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
                    .clickable(role = Role.Image) { onOpenPhoto(asset.uri) }.testTag("atlas-photo-dna-thumb"))
            }, onCancel = clear::close, onMove = clear::move)
        is PhotoDnaClearStep.Checking -> PhotoDnaClearChecking(step, clear.checkedFiles,
            photo = { asset, tile -> Picture(asset, tile) }, onStop = clear::stop)
        is PhotoDnaClearStep.Outcome -> PhotoDnaClearOutcomePage(step,
            photo = { asset, tile -> Picture(asset, tile) }, onDone = clear::close, onOpenTrash = onOpenTrash)
    }
}

/** Why there is nothing to review here, and that nothing was changed. */
@Composable
private fun PhotoDnaState(title: String, body: String, tag: String) =
    Column(Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 16.dp, bottom = 12.dp)) {
        Text(title, Modifier.testTag("atlas-photo-dna-status"), style = atlasToolNameStyle())
        Text(body, Modifier.padding(top = 6.dp).testTag(tag), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
