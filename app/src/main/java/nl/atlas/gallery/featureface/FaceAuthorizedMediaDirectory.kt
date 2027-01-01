package nl.atlas.gallery.featureface

import nl.atlas.gallery.MediaRecord
import java.util.Arrays
import java.util.BitSet
import nl.atlas.gallery.featurepersistence.IndexedMedia
import java.io.IOException
import java.util.concurrent.CancellationException

/**
 * Memory-bounded read-only resolver from a hashed native face key to an
 * actually permission-visible MediaStore content URI.
 *
 * Holds a frozen pointer snapshot for ordinary mutable sources. For the
 * immutable MediaRecordFaceView it shares the gallery list with ONE LongArray
 * index (8 bytes/admitted item), plus an IntArray only if the source has more
 * than 20-bit addressable rows. It stores a 44-bit
 * SHA-256 *search prefix* plus 20-bit offset into the admitted rows. Collisions are NOT
 * authority: every candidate is compared against the full 256-bit canonical
 * key AND exact source revision before returning any URI.
 *
 * I supplies an immutable, complete, permission-authorized MediaRecord list,
 * a pure projection via MediaRecord.toFaceVisibleMedia(), fresh epoch/provider
 * checks, and a cancellation callback. No permission request, media read,
 * network access, biometric embedding or imported People write happens here.
 *
 * VS-V1b (#468): videos are resolvable too, under their own "video" key. A
 * video whose provenance is incomplete is left out here exactly as
 * FaceCatalogPublisher leaves it out (same [durableFaceKeyOrNull] rule).
 * Photos with incomplete optional revision metadata remain admitted.
 *
 * VS-V1c (#468): both apply one [FaceCatalogAdmission] in inventory order, so
 * videos past [FaceCatalogLimits.MAX_VIDEOS] are left out of both, and a
 * video-heavy inventory never fails the build that photos depend on.
 */
class FaceAuthorizedMediaDirectory<T> private constructor(
    private val permissionEpoch: String,
    private val sources: List<T>,
    private val projection: (T) -> FaceVisibleMedia,
    private val packedIndex: LongArray,
    private val sourceOffsets: IntArray?,
    private val activeEpoch: () -> String?,
    private val providerSnapshotCurrent: () -> Boolean,
    /**
     * #538: admitted rows that repeated an earlier row's canonical key and
     * revision (one MediaStore item listed twice), resolved through the first.
     */
    val repeatedRows: Int = 0,
    /** What [build] admitted and left out; null for an index made from another one. */
    private val admission: FaceCatalogAdmission? = null,
    /** #2375: the [tail] of each row's revision by row offset, when [build] was asked for it. */
    private val revisionTails: LongArray? = null
) {
    companion object {
        /** 20 bits: room for every admitted photo and video (600k). */
        private const val OFFSET_BITS = 20
        private const val MAX_OFFSET = (1 shl OFFSET_BITS) - 1
        private const val OFFSET_MASK = (1L shl OFFSET_BITS) - 1L
        private const val PREFIX = "atlas-face-media-v1:"
        /** No fingerprint: those are never negative. */
        private const val NO_KEY = -1L
        /** #2157: lookups between two scope checks in [authorizedUris]. */
        const val CHECK_EVERY = 512

        fun <T> build(
            permissionEpoch: String,
            sourceRows: List<T>,
            projection: (T) -> FaceVisibleMedia,
            activeEpoch: () -> String?,
            providerSnapshotCurrent: () -> Boolean,
            checkActive: () -> Unit = {},
            /** The publisher's photo cap (#508): the same rows on both sides. */
            maxPhotoRows: Int = FaceCatalogLimits.MAX_PHOTOS,
            /** Eight more bytes a row, so [changesFrom] need not hash every row again. */
            toCompare: Boolean = false
        ): FaceAuthorizedMediaDirectory<T> {
            require(permissionEpoch.isNotBlank())
            fun validate() {
                checkActive()
                check(activeEpoch() == permissionEpoch && providerSnapshotCurrent()) {
                    "Expired or changed media permission inventory"
                }
            }
            validate()
            // PERF-6b: a MediaRecordFaceView is an immutable snapshot. Index
            // directly into it instead of freezing all the temporary projected
            // FaceVisibleMedia objects (and their freshly rebuilt URI Strings).
            // All other callers keep the original copied-pointer semantics,
            // including protection against a later mutation of their input.
            val sharedGallery = sourceRows is MediaRecordFaceView
            val frozen = if (sharedGallery) null else ArrayList<T>()
            val capacity = minOf(sourceRows.size,
                maxPhotoRows + FaceCatalogLimits.MAX_VIDEOS)
            val keys = LongArray(capacity)
            // Direct 20-bit offsets suffice for <= 1,048,576 source rows.
            // An exceptionally large gallery needs a compact admitted->source
            // offset table, not another full-library object list.
            val sourceOffsets = if (sharedGallery && sourceRows.size > MAX_OFFSET + 1)
                IntArray(capacity) else null
            val tails = if (!toCompare) null
                else LongArray(if (sharedGallery && sourceOffsets == null) sourceRows.size else capacity)
            val admission = FaceCatalogAdmission(maxPhotoRows = maxPhotoRows)
            var admittedCount = 0
            for ((i, item) in sourceRows.withIndex()) {
                if ((i and 127) == 0) validate()
                val media = admission.admit(projection(item)) ?: continue
                val offset = if (sharedGallery) {
                    if (sourceOffsets == null) i
                    else {
                        sourceOffsets[admittedCount] = i
                        admittedCount
                    }
                } else frozen!!.size
                if (offset > MAX_OFFSET) {
                    throw IllegalArgumentException("Media resolver exceeds native index cap")
                }
                tails?.set(offset, requireNotNull(tail(media.sourceRevision)))
                keys[admittedCount++] =
                    (fingerprint(media.canonicalMediaKey) shl OFFSET_BITS) or offset.toLong()
                frozen?.add(item)
            }
            validate()
            val packed = if (admittedCount == keys.size) keys else keys.copyOf(admittedCount)
            Arrays.sort(packed)
            // #538: duplicate canonical keys resolve through the first row.
            // A conflicting source revision refuses the index. Full key
            // comparisons also distinguish unrelated 44-bit prefix collisions.
            // Compact in place; do not allocate a second full-sized LongArray.
            var keptCount = 0
            var repeated = 0
            var runStart = 0
            while (runStart < packed.size) {
                val prefix = packed[runStart] ushr OFFSET_BITS
                var runEnd = runStart + 1
                while (runEnd < packed.size && packed[runEnd] ushr OFFSET_BITS == prefix) runEnd++
                if (runEnd - runStart == 1) {
                    packed[keptCount++] = packed[runStart]
                } else {
                    val seen = ArrayList<FaceMediaKey>(runEnd - runStart)
                    for (i in runStart until runEnd) {
                        val offset = (packed[i] and OFFSET_MASK).toInt()
                        val sourceIndex = sourceOffsets?.get(offset) ?: offset
                        val row = (frozen ?: sourceRows)[sourceIndex]
                        val key = projection(row).toDurableFaceKey()
                        val same = seen.firstOrNull { it.canonicalMediaKey == key.canonicalMediaKey }
                        when {
                            same == null -> { seen.add(key); packed[keptCount++] = packed[i] }
                            same.sourceRevision == key.sourceRevision -> repeated++
                            else -> throw IllegalArgumentException(
                                "Contradictory duplicate canonical media identity")
                        }
                    }
                }
                runStart = runEnd
            }
            val sorted = if (keptCount == packed.size) packed else packed.copyOf(keptCount)
            validate()
            return FaceAuthorizedMediaDirectory(
                permissionEpoch, frozen ?: sourceRows, projection, sorted,
                sourceOffsets?.copyOf(admittedCount), activeEpoch,
                providerSnapshotCurrent, repeated, admission, tails
            )
        }

        /**
         * #1211: the directory [build] would make of [delta]'s new inventory,
         * from [previous] and the changed rows only. Null when [previous] was
         * not built from [delta]'s old inventory, or when two rows name one
         * media item; the caller then builds it in full. The same scope checks
         * as [build], and the same per-lookup checks afterwards.
         */
        internal fun update(
            previous: FaceAuthorizedMediaDirectory<FaceVisibleMedia>,
            delta: FaceInventoryDelta,
            permissionEpoch: String,
            activeEpoch: () -> String?,
            providerSnapshotCurrent: () -> Boolean
        ): FaceAuthorizedMediaDirectory<FaceVisibleMedia>? {
            val after = delta.after as? MediaRecordFaceView ?: return null
            if (previous.sources !== delta.before || previous.sourceOffsets != null ||
                previous.repeatedRows != 0 || after.size > MAX_OFFSET + 1) return null
            require(permissionEpoch.isNotBlank())
            fun validate() = check(activeEpoch() == permissionEpoch && providerSnapshotCurrent()) {
                "Expired or changed media permission inventory"
            }
            validate()
            if (delta.unchanged) return FaceAuthorizedMediaDirectory(permissionEpoch, after,
                previous.projection, previous.packedIndex, null, activeEpoch, providerSnapshotCurrent)
            val fresh = LongArray(delta.addedKeys.count { it != null })
            var filled = 0
            delta.addedKeys.forEachIndexed { i, key ->
                if (key != null) fresh[filled++] =
                    (fingerprint(key.canonicalMediaKey) shl OFFSET_BITS) or delta.added[i].toLong()
            }
            Arrays.sort(fresh)
            val old = previous.packedIndex
            val merged = LongArray(old.size + fresh.size)
            var size = 0
            var next = 0
            for (entry in old) {
                val offset = delta.positionAfter((entry and OFFSET_MASK).toInt())
                if (offset == FaceInventoryDelta.GONE) continue
                // Signed, as Arrays.sort ordered both: a prefix may set the top bit.
                val prefix = entry shr OFFSET_BITS
                while (next < fresh.size && fresh[next] shr OFFSET_BITS < prefix) merged[size++] = fresh[next++]
                merged[size++] = (prefix shl OFFSET_BITS) or offset.toLong()
            }
            while (next < fresh.size) merged[size++] = fresh[next++]
            // Rows that share a search prefix keep their position order. The
            // same media item twice is the full build's decision, not this one's.
            var start = 0
            while (start < size) {
                var end = start + 1
                while (end < size && merged[end] ushr OFFSET_BITS == merged[start] ushr OFFSET_BITS) end++
                if (end - start > 1) {
                    Arrays.sort(merged, start, end)
                    val keys = (start until end).map {
                        after[(merged[it] and OFFSET_MASK).toInt()].toDurableFaceKey().canonicalMediaKey
                    }
                    if (keys.toSet().size != keys.size) return null
                }
                start = end
            }
            validate()
            return FaceAuthorizedMediaDirectory(permissionEpoch, after, previous.projection,
                if (size == merged.size) merged else merged.copyOf(size), null,
                activeEpoch, providerSnapshotCurrent)
        }

        private fun fingerprint(canonicalKey: String): Long =
            fingerprintOrNone(canonicalKey).also { require(it != NO_KEY) { "Malformed face media key" } }

        /** [NO_KEY] for anything that is no canonical key. Makes no objects: asked for every indexed photo. */
        private fun fingerprintOrNone(canonicalKey: CharSequence): Long {
            if (canonicalKey.length != PREFIX.length + 64 || !canonicalKey.startsWith(PREFIX)) return NO_KEY
            // Twelve exact hex chars = 48 bits; drop the low four => 44 bits,
            // leaving 20 bits for up to 1,048,576 admitted-row offsets.
            var bits = 0L
            for (i in PREFIX.length until PREFIX.length + 12) {
                val c = canonicalKey[i]
                val digit = when (c) {
                    in '0'..'9' -> c - '0'
                    in 'a'..'f' -> c - 'a' + 10
                    else -> return NO_KEY
                }
                bits = (bits shl 4) or digit.toLong()
            }
            return bits ushr 4
        }

        /** The last 64 bits of a revision's digest; null when it is no digest. */
        private fun tail(revision: String): Long? {
            if (revision.length < 16) return null
            var bits = 0L
            for (i in revision.length - 16 until revision.length) {
                val digit = Character.digit(revision[i], 16)
                if (digit < 0) return null
                bits = (bits shl 4) or digit.toLong()
            }
            return bits
        }
    }

    /**
     * #1211: this same index for the epoch that takes over the same inventory,
     * instead of building it a second time. Every lookup then follows
     * [permissionEpoch] and the new checks, as after [build].
     */
    internal fun forEpoch(
        permissionEpoch: String, activeEpoch: () -> String?, providerSnapshotCurrent: () -> Boolean
    ): FaceAuthorizedMediaDirectory<T> {
        require(permissionEpoch.isNotBlank())
        check(activeEpoch() == permissionEpoch && providerSnapshotCurrent()) {
            "Expired or changed media permission inventory"
        }
        return FaceAuthorizedMediaDirectory(permissionEpoch, sources, projection, packedIndex,
            sourceOffsets, activeEpoch, providerSnapshotCurrent, repeatedRows)
    }

    /**
     * #2322: which gallery row a key names, for a scene search that asks it of every indexed photo.
     * Null when this index does not stand on the gallery's own rows. See [GalleryRowsByKey].
     */
    internal fun galleryRows(): GalleryRowsByKey? = (sources as? MediaRecordFaceView)?.let { rows ->
        // The index is asked in the order of its keys, which is this one's too: look on from the last place.
        var last = 0
        GalleryRowsByKey { key ->
            val prefix = fingerprintOrNone(key)
            if (prefix == NO_KEY) return@GalleryRowsByKey null
            val at = firstAt(prefix, last)
            last = at
            when {
                at >= packedIndex.size || packedIndex[at] ushr OFFSET_BITS != prefix -> null
                // Two rows share these 44 bits: only the whole key tells them apart.
                at + 1 < packedIndex.size && packedIndex[at + 1] ushr OFFSET_BITS == prefix ->
                    find(key.toString())?.let { rows.recordAt(offsetAt(it.position)) }
                else -> rows.recordAt(offsetAt(at))
            }
        }
    }

    /** The place in [sources] of the row at [position] in the index. */
    private fun offsetAt(position: Int): Int {
        val offset = (packedIndex[position] and OFFSET_MASK).toInt()
        return sourceOffsets?.get(offset) ?: offset
    }

    /**
     * The counts [FaceCatalogPublisher.publish] reports for the same rows, for
     * a catalogue that is served again without being published (#1211). Null for
     * an index [update] or [forEpoch] made.
     */
    internal fun publication(detectorVersion: String): FaceCatalogPublication? =
        admission?.publication(permissionEpoch, detectorVersion)

    /** Resolvable photos and videos (admitted rows only, each source once). */
    val mediaCount: Int get() = packedIndex.size

    /**
     * Current provider/grant state only. Unlike [authorizedSource], this does not
     * require a particular row to exist, allowing callers to distinguish a stale
     * row (which may be omitted) from a changed permission scope (whole-query stop).
     */
    fun isCurrent(): Boolean = try {
        validScope()
        true
    } catch (_: SecurityException) {
        false
    }


    private fun validScope() {
        val active = try {
            activeEpoch() == permissionEpoch && providerSnapshotCurrent()
        } catch (stopped: CancellationException) {
            // Worker stop is NOT a permission-denial retry; preserve cancellation.
            throw stopped
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (_: SecurityException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: IllegalStateException) {
            // Provider generation and version IPC may fail while media unmounts.
            // Such a source is stale, not a failed on-device face inference.
            false
        }
        if (!active) throw SecurityException("Face media source is outside the active grant")
    }

    /**
     * O(log N + tiny collision group), source-grant gated URI lookup.
     * Never return an old URI on epoch, model-source revision or grant change.
     */
    fun authorizedUri(media: FaceMediaKey): String = authorizedSource(media).uri

    /**
     * The same gated lookup, returning the whole visible row: a video scan
     * needs its duration and provider revision, never more than the grant.
     */
    fun authorizedSource(media: FaceMediaKey): FaceVisibleMedia {
        validScope()
        val prefix = try { fingerprint(media.canonicalMediaKey) }
        catch (_: IllegalArgumentException) {
            throw SecurityException("Malformed face media key")
        }
        val target = prefix shl OFFSET_BITS
        var pos = Arrays.binarySearch(packedIndex, target)
        if (pos < 0) pos = -pos - 1
        else {
            while (pos > 0 && packedIndex[pos - 1] ushr OFFSET_BITS == prefix) pos--
        }
        while (pos < packedIndex.size && packedIndex[pos] ushr OFFSET_BITS == prefix) {
            val offset = (packedIndex[pos] and OFFSET_MASK).toInt()
            val source = projection(sources[sourceOffsets?.get(offset) ?: offset])
            val actual = try { source.toDurableFaceKey() }
            catch (_: IllegalArgumentException) {
                throw SecurityException("Media source revision unavailable")
            }
            if (actual.canonicalMediaKey == media.canonicalMediaKey &&
                actual.sourceRevision == media.sourceRevision) {
                validScope()
                return source
            }
            pos++
        }
        throw SecurityException("Media source is absent, stale or not permitted")
    }

    /**
     * #2157: the URIs of many media under ONE grant window: the scope is
     * checked before the first lookup, every [CHECK_EVERY] lookups and after
     * the last, instead of twice per item (each check reads three Android
     * permissions). A medium outside the index or at another revision maps to
     * null; a scope that is no longer current throws [SecurityException], so
     * the caller drops the whole answer exactly as a per-item check would.
     */
    fun authorizedUris(media: List<FaceMediaKey>): List<String?> {
        validScope()
        val out = ArrayList<String?>(media.size)
        for ((i, key) in media.withIndex()) {
            if (i > 0 && i % CHECK_EVERY == 0) validScope()
            out += lookup(key)?.uri
        }
        validScope()
        return out
    }

    /**
     * #2608: where [canonicalKey] stands in the inventory (0 is its first row),
     * or -1. Told by the 44 bits in the index, so a whole queue costs no
     * digests. No authority: [keysAt] checks the scope.
     */
    internal fun placeOf(canonicalKey: String): Int {
        val prefix = try { fingerprint(canonicalKey) } catch (_: IllegalArgumentException) { return -1 }
        var at = firstAt(prefix)
        if (at >= packedIndex.size || packedIndex[at] ushr OFFSET_BITS != prefix) return -1
        // Two items with the same 44 bits: only the whole key tells them apart.
        if (at + 1 < packedIndex.size && packedIndex[at + 1] ushr OFFSET_BITS == prefix)
            at = find(canonicalKey)?.position ?: return -1
        return (packedIndex[at] and OFFSET_MASK).toInt()
    }

    /** #2608: whether the item at a place from [placeOf] is a video. */
    internal fun isVideoAt(place: Int): Boolean = rowAt(place).isVideo

    /** #2608: the keys of the items at [places], under one grant window as [authorizedUris]. */
    internal fun keysAt(places: List<Int>): List<FaceMediaKey> {
        require(places.size <= CHECK_EVERY)
        validScope()
        return places.map { rowAt(it).toDurableFaceKey() }.also { validScope() }
    }

    /** The row for [media] in this index, without a scope check; null when absent or stale. */
    private fun lookup(media: FaceMediaKey): FaceVisibleMedia? =
        find(media.canonicalMediaKey)?.takeIf { it.key.sourceRevision == media.sourceRevision }?.source

    private class Found(val position: Int, val source: FaceVisibleMedia, val key: FaceMediaKey)

    /** The one row of this index with [canonicalKey], at whatever revision it has now. */
    private fun find(canonicalKey: String): Found? {
        val prefix = try { fingerprint(canonicalKey) }
        catch (_: IllegalArgumentException) { return null }
        var pos = firstAt(prefix)
        while (pos < packedIndex.size && packedIndex[pos] ushr OFFSET_BITS == prefix) {
            val source = sourceAt(pos)
            val actual = try { source.toDurableFaceKey() } catch (_: IllegalArgumentException) { return null }
            if (actual.canonicalMediaKey == canonicalKey) return Found(pos, source, actual)
            pos++
        }
        return null
    }

    /**
     * Where the rows with this key [prefix] start in the index, or would. [near] is a guess, any one:
     * the search widens from there, so asking in the order of the keys costs a step or two each.
     */
    private fun firstAt(prefix: Long, near: Int = packedIndex.size / 2): Int {
        val target = prefix shl OFFSET_BITS
        var low = near.coerceIn(0, packedIndex.size)
        var high = low
        var step = 1
        while (low > 0 && packedIndex[low - 1] >= target) {
            high = low - 1
            low = maxOf(0, low - step)
            step *= 2
        }
        step = 1
        while (high < packedIndex.size && packedIndex[high] < target) {
            low = high + 1
            high = minOf(packedIndex.size, high + step)
            step *= 2
        }
        while (low < high) {
            val middle = (low + high) ushr 1
            if (packedIndex[middle] < target) low = middle + 1 else high = middle
        }
        return low
    }

    /**
     * The position of the row [stored] was made from, or -1 when that takes a
     * full look. Told by 44 bits of the key's digest, which one row here has,
     * and 64 of the revision's: neither is hashed again. Were it another row
     * after all, the store would count one row too many and refuse.
     */
    private fun unchangedAt(stored: StoredCatalogueRow): Int {
        val tails = revisionTails ?: return -1
        val prefix = try { fingerprint(stored.key) } catch (_: IllegalArgumentException) { return -1 }
        val at = firstAt(prefix)
        if (at >= packedIndex.size || packedIndex[at] ushr OFFSET_BITS != prefix ||
            (at + 1 < packedIndex.size && packedIndex[at + 1] ushr OFFSET_BITS == prefix)) return -1
        return if (tails[(packedIndex[at] and OFFSET_MASK).toInt()] == tail(stored.revision) &&
            stored.holds(sourceAt(at))) at else -1
    }

    private fun sourceAt(position: Int): FaceVisibleMedia = projection(sources[offsetAt(position)])

    private fun rowAt(offset: Int): FaceVisibleMedia = projection(sources[sourceOffsets?.get(offset) ?: offset])

    /**
     * #2375: what differs between the catalogue a store holds and the media of
     * this index, for a process that has no list of what it was made from.
     * [page] gives the stored rows after a row number, none at the end, and
     * null when that catalogue may no longer be compared with. It grants
     * nothing: the store checks that its catalogue is still the same one.
     */
    internal fun changesFrom(
        maxChangedRows: Int = FaceInventoryDelta.MAX_CHANGED_ROWS,
        page: (afterRow: Long) -> List<StoredCatalogueRow>?
    ): StoredComparison {
        if (repeatedRows != 0) return StoredComparison.Unknown("$repeatedRows rows name media listed before")
        val changes = StoredChanges()
        fun tooMany() = StoredComparison.Unknown("more than $maxChangedRows rows differ")
        val seen = BitSet(mediaCount)
        var after = Long.MIN_VALUE
        while (true) {
            val rows = page(after)
                ?: return StoredComparison.Unknown("the stored catalogue or the grant changed meanwhile")
            if (rows.isEmpty()) break
            for (stored in rows) {
                val same = unchangedAt(stored)
                if (same >= 0) { seen.set(same); continue }
                val found = find(stored.key)
                if (found == null) { changes.goneKeys += stored.key; continue }
                seen.set(found.position)
                if (stored.revision != found.key.sourceRevision || !stored.holds(found.source))
                    changes.write(found.source, found.key)
            }
            if (changes.changedRows > maxChangedRows) return tooMany()
            after = rows.last().row
        }
        if (changes.changedRows + mediaCount - seen.cardinality() > maxChangedRows) return tooMany()
        var new = seen.nextClearBit(0)
        while (new < mediaCount) {
            val media = sourceAt(new)
            changes.write(media, media.toDurableFaceKey())
            new = seen.nextClearBit(new + 1)
        }
        return changes
    }

    private class StoredChanges : StoredComparison.Changes {
        override val goneKeys = ArrayList<String>()
        override val changedMedia = ArrayList<IndexedMedia>()
        private val taken = ArrayList<Long>()
        override val changedTakenAtMillis: LongArray get() = taken.toLongArray()
        override val changedRows: Int get() = goneKeys.size + changedMedia.size
        fun write(source: FaceVisibleMedia, key: FaceMediaKey) {
            changedMedia += source.toIndexedMedia(key)
            taken += source.takenAtMillis
        }
    }

    /** P's FaceScanEngine sourceRevisionCurrent callback. */
    fun sourceRevisionCurrent(media: FaceMediaKey): Boolean =
        try { authorizedUri(media); true }
        catch (_: SecurityException) { false }
}

/**
 * #2322: from a canonical key to the gallery row it names, without hashing anything. 44 bits of the
 * key's digest decide, so this narrows a search and grants nothing: whatever is shown goes through
 * [FaceAuthorizedMediaDirectory.authorizedUri], which compares the whole key, revision and grant.
 */
fun interface GalleryRowsByKey {
    fun row(key: CharSequence): MediaRecord?
}

fun FaceVisibleMedia.toDurableFaceKey(): FaceMediaKey =
    if (isVideo) FaceMediaSourceKey.fromVisibleVideo(
        uri, volumeName, id, providerVersion, generationModified,
        sizeBytes, modifiedAtSeconds, editorRevision,
        widthPixels, heightPixels, orientationDegrees, durationMs
    ) else FaceMediaSourceKey.fromVisiblePhoto(
        uri, volumeName, isVideo, id, providerVersion, generationModified,
        sizeBytes, modifiedAtSeconds, editorRevision,
        widthPixels, heightPixels, orientationDegrees
    )

/**
 * The catalogue rule shared by FaceCatalogPublisher and the directory: a
 * photo with incomplete optional provenance still has a durable weak revision.
 * A photo without even a canonical volume and ID is omitted, while a video
 * with incomplete provenance is omitted too. Both sides use this rule.
 */
fun FaceVisibleMedia.durableFaceKeyOrNull(): FaceMediaKey? =
    try { toDurableFaceKey() } catch (_: IllegalArgumentException) { null }

/**
 * VS-V1c (#468): the face catalogue's separate, named budgets. Photos have
 * their own cap; videos have theirs. Videos past [MAX_VIDEOS] are deferred
 * (left out of this publication), never a reason to abort the photo scan.
 * Together they fit the directory's 20-bit offset (600k <= 1,048,576).
 */
object FaceCatalogLimits {
    const val MAX_PHOTOS = 500_000
    const val MAX_VIDEOS = 100_000
}

/**
 * One single-pass admission over an inventory, shared by FaceCatalogPublisher
 * and FaceAuthorizedMediaDirectory so both keep exactly the same rows when fed
 * the same inventory in the same order (newest first, #508: the first
 * [maxPhotoRows] photos and [maxVideoRows] complete videos win; a later
 * publication re-evaluates).
 *
 * [admit] returns the durable key to catalogue, or null for a row left out: a
 * video with incomplete provenance ([ignoredVideoRows]), a video past its
 * budget ([deferredVideoRows]) or, since #508, a photo past [maxPhotoRows]
 * ([deferredPhotoRows]): a library above the cap scans its newest photos
 * instead of refusing. Faces of a photo that leaves the window (the library
 * grew past the cap) are pruned like those of a deleted photo. An admitted
 * photo with missing canonical identity is omitted, while incomplete optional
 * fields use explicit unknown revision markers. Deferred rows are not inspected.
 */
class FaceCatalogAdmission(
    private val maxPhotoRows: Int = FaceCatalogLimits.MAX_PHOTOS,
    private val maxVideoRows: Int = FaceCatalogLimits.MAX_VIDEOS
) {
    init {
        require(maxPhotoRows in 1..FaceCatalogLimits.MAX_PHOTOS)
        require(maxVideoRows in 0..FaceCatalogLimits.MAX_VIDEOS)
    }

    var photoRows = 0; private set
    var ignoredPhotoRows = 0; private set
    var weakPhotoRows = 0; private set
    var observedPhotoRows = 0; private set
    val missingPhotoFields: Map<String, Int> get() = photoFieldCounts.toMap()
    private val photoFieldCounts = LinkedHashMap<String, Int>()
    var videoRows = 0; private set
    var ignoredVideoRows = 0; private set
    var deferredVideoRows = 0; private set
    var deferredPhotoRows = 0; private set
    val leftOutVideoRows: Int get() = ignoredVideoRows + deferredVideoRows
    val leftOutRows: Int get() = leftOutVideoRows + ignoredPhotoRows + deferredPhotoRows

    fun admit(row: FaceVisibleMedia): FaceMediaKey? {
        if (!row.isVideo) {
            // A deferred photo is never catalogued, so its provenance is not
            // checked: an odd old photo must not refuse the newest window.
            if (photoRows >= maxPhotoRows) {
                deferredPhotoRows++
                return null
            }
            observedPhotoRows++
            val key = row.durableFaceKeyOrNull()
            if (key == null) {
                ignoredPhotoRows++
                return null
            }
            val missing = FaceMediaSourceKey.missingPhotoFields(
                row.providerVersion, row.generationModified, row.sizeBytes,
                row.modifiedAtSeconds, row.editorRevision, row.widthPixels,
                row.heightPixels, row.orientationDegrees)
            if (missing.isNotEmpty()) weakPhotoRows++
            for (field in missing) photoFieldCounts[field] = (photoFieldCounts[field] ?: 0) + 1
            photoRows++
            return key
        }
        val key = row.durableFaceKeyOrNull()
        if (key == null) {
            ignoredVideoRows++
            return null
        }
        if (videoRows >= maxVideoRows) {
            deferredVideoRows++
            return null
        }
        videoRows++
        return key
    }

    internal fun publication(permissionEpoch: String, detectorVersion: String) =
        FaceCatalogPublication(permissionEpoch, detectorVersion, photoRows, ignoredVideoRows,
            videoRows, deferredVideoRows, deferredPhotoRows, ignoredPhotoRows, weakPhotoRows,
            observedPhotoRows, missingPhotoFields)
}
