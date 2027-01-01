package nl.atlas.gallery

import java.text.Collator
import java.util.Locale

/** One sort contract shared by every media overview. */
enum class MediaSortKey {
    DATE_CREATED, DATE_MODIFIED, FILE_NAME, SIZE, RANDOM,
    /** #2530: album by album. Only for a page with photos of several albums, a person's; not in [MediaSort.standardOptions]. */
    ALBUM
}
enum class SortDirection { ASCENDING, DESCENDING }

data class MediaSort(val key: MediaSortKey, val direction: SortDirection) {
    companion object {
        val default = MediaSort(MediaSortKey.DATE_CREATED, SortDirection.DESCENDING)
        val standardOptions: List<MediaSortKey> = MediaSortKey.entries - MediaSortKey.ALBUM
    }

    val usesDateHeaders: Boolean
        get() = key == MediaSortKey.DATE_CREATED || key == MediaSortKey.DATE_MODIFIED
}

/** Natural numeric-aware locale collation. Per-sort collator is not shared across threads. */
internal fun naturalNameCompare(a: String, b: String, collator: Collator): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val aDigit = a[i] in '0'..'9'
        val bDigit = b[j] in '0'..'9'
        if (aDigit && bDigit) {
            val aEnd = a.indexOfFirstDigitEnd(i)
            val bEnd = b.indexOfFirstDigitEnd(j)
            var aSignificant = i
            var bSignificant = j
            while (aSignificant < aEnd && a[aSignificant] == '0') aSignificant++
            while (bSignificant < bEnd && b[bSignificant] == '0') bSignificant++
            val lenA = aEnd - aSignificant
            val lenB = bEnd - bSignificant
            if (lenA != lenB) return lenA.compareTo(lenB)
            for (offset in 0 until lenA) {
                val cmp = a[aSignificant + offset].compareTo(b[bSignificant + offset])
                if (cmp != 0) return cmp
            }
            i = aEnd
            j = bEnd
        } else {
            val aStart = i
            val bStart = j
            while (i < a.length && a[i] !in '0'..'9') i++
            while (j < b.length && b[j] !in '0'..'9') j++
            // A digit vs a text segment is compared by localized collation.
            if (aStart == i || bStart == j) {
                val cmp = collator.compare(a[aStart].toString(), b[bStart].toString())
                if (cmp != 0) return cmp
                i = aStart + 1
                j = bStart + 1
            } else {
                val cmp = collator.compare(a.substring(aStart, i), b.substring(bStart, j))
                if (cmp != 0) return cmp
            }
        }
    }
    return (a.length - i).compareTo(b.length - j)
}

private fun String.indexOfFirstDigitEnd(from: Int): Int {
    var index = from
    while (index < length && this[index] in '0'..'9') index++
    return index
}

/** Stable comparator: direction flips the requested key, never the ID tie-break. Threads may share it. */
fun mediaComparator(sort: MediaSort, seed: Long, locale: Locale = Locale.getDefault()): Comparator<MediaRecord> {
    val direction = if (sort.direction == SortDirection.ASCENDING) 1 else -1
    return when (sort.key) {
        MediaSortKey.DATE_CREATED -> by(direction) { a, b -> a.takenAtMillis.compareTo(b.takenAtMillis) }
        MediaSortKey.DATE_MODIFIED -> by(direction) { a, b -> a.modifiedAtSeconds.compareTo(b.modifiedAtSeconds) }
        MediaSortKey.SIZE -> by(direction) { a, b -> a.sizeBytes.compareTo(b.sizeBytes) }
        MediaSortKey.RANDOM -> by(direction) { a, b ->
            shuffleSortKey(a.randomShuffleDiscriminator(), seed)
                .compareTo(shuffleSortKey(b.randomShuffleDiscriminator(), seed))
            MediaSortKey.ALBUM -> error("sortMedia puts albums in order as a whole")
        }
        MediaSortKey.FILE_NAME -> {
            val collators = ThreadLocal.withInitial {
                Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
            }
            by(direction) { a, b -> naturalNameCompare(a.name, b.name, collators.get()!!) }
        }
    }
}

private inline fun by(direction: Int, crossinline key: (MediaRecord, MediaRecord) -> Int) =
    Comparator<MediaRecord> { a, b ->
        val primary = key(a, b)
        when {
            primary != 0 -> if (primary < 0) -direction else direction
            a.id != b.id -> if (a.id < b.id) -1 else 1
            else -> a.uri.compareTo(b.uri)
        }
    }

/**
 * Cancellation is checked outside and during the sort, including large catalogues.
 * #603: a large one is sorted in pieces on all cores, which keeps equal items in place as TimSort does.
 */
fun sortMedia(
    items: List<MediaRecord>,
    sort: MediaSort,
    seed: Long,
    locale: Locale = Locale.getDefault(),
    cancellationCheckpoint: (() -> Unit)? = null
): List<MediaRecord> {
    cancellationCheckpoint?.invoke()
    if (sort.key == MediaSortKey.ALBUM) return sortByAlbum(items, sort.direction, locale, cancellationCheckpoint)
    val comparator = mediaComparator(sort, seed, locale)
    var comparisons = 0
    val guarded = if (cancellationCheckpoint == null) comparator
    else if (items.size < 8192) Comparator { left, right ->
        if ((++comparisons and 1023) == 0) cancellationCheckpoint()
        comparator.compare(left, right)
    } else Comparator { left, right ->
        // A count would go back and forth between the cores; one photo in 1024 asks instead.
        if ((left.id * -7046029254386353131L) ushr 54 == 0L) cancellationCheckpoint()
        comparator.compare(left, right)
    }
    val sorted = items.toTypedArray()
    sortInPieces(sorted, guarded)
    cancellationCheckpoint?.invoke()
    return sorted.asList()
}

/** Same avalanche permutation as the established random sort, without allocations. */
private fun shuffleSortKey(id: Long, seed: Long): Long {
    var value = id xor seed
    value = (value xor (value ushr 33)) * -49064778989728563L
    value = (value xor (value ushr 33)) * -4265267296055464877L
    return value xor (value ushr 33)
}
