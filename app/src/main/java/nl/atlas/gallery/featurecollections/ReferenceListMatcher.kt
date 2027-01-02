package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaRecord
import java.util.Locale

/** One line of a pasted or imported list: a file name, optionally with its size in bytes. */
data class ListedReference(val line: Int, val fileName: String, val sizeBytes: Long? = null)

sealed class ListedMatch {
    abstract val listed: ListedReference

    /** Exactly one file on this phone. Safe to add. */
    data class Found(override val listed: ListedReference, val record: MediaRecord) : ListedMatch()

    /** Several different files share the name. A person chooses; nothing is added by guess. */
    data class Several(override val listed: ListedReference, val candidates: List<MediaRecord>) : ListedMatch()

    data class NotFound(override val listed: ListedReference) : ListedMatch()
}

data class ListedMatchReport(val matches: List<ListedMatch>) {
    val found: List<ListedMatch.Found> get() = matches.filterIsInstance<ListedMatch.Found>()
    val several: List<ListedMatch.Several> get() = matches.filterIsInstance<ListedMatch.Several>()
    val notFound: List<ListedMatch.NotFound> get() = matches.filterIsInstance<ListedMatch.NotFound>()
}

/**
 * ORG-0 (#1565): "collect the photos this list names" without copying one.
 *
 * Takes a plain list of file names (an inventory of what was uploaded
 * somewhere, a folder listing, an older export) and finds the originals
 * already on the phone. Names that fit several different files are reported
 * for a person to choose; names with no file are reported as not found.
 *
 * Distinct catalogue rows with the same name and size (including identical-byte
 * copies in different folders) are never coalesced in name-only matching.
 * When more than one row matches without byte proof, [ListedMatch.Several]
 * reports every distinct candidate in deterministic `(volumeName, id)` order
 * rather than guessing [ListedMatch.Found] from row order. Byte proof of a
 * copy is the fingerprint's job (see [MediaRefResolver]), not this name match.
 *
 * Pure Kotlin, one pass over the catalogue, no file reads.
 */
object ReferenceListMatcher {
    const val MAX_LINES = 500_000

    /**
     * One reference per non-blank line: `name`, or `name<TAB>size`, or
     * `name,size`. A folder in front of the name is ignored, so a pasted path
     * works. Lines starting with `#` are comments.
     */
    fun parse(text: String): List<ListedReference> {
        val out = ArrayList<ListedReference>()
        var number = 0
        for (raw in text.lineSequence()) {
            number++
            require(number <= MAX_LINES) { "List has more than $MAX_LINES lines" }
            val line = raw.trim().trim('﻿')
            if (line.isEmpty() || line.startsWith("#")) continue
            val cut = line.lastIndexOfAny(charArrayOf('\t', ','))
            val size = if (cut > 0) line.substring(cut + 1).trim().toLongOrNull()?.takeIf { it > 0L } else null
            val namePart = (if (size != null) line.substring(0, cut) else line).trim().trim('"')
            val name = namePart.substringAfterLast('/').substringAfterLast('\\').trim()
            if (name.isNotEmpty()) out.add(ListedReference(number, name, size))
        }
        return out
    }

    fun match(
        listed: List<ListedReference>,
        catalogue: List<MediaRecord>,
        checkActive: () -> Unit = {}
    ): ListedMatchReport {
        if (listed.isEmpty()) return ListedMatchReport(emptyList())
        val wanted = HashSet<String>(listed.size * 2)
        listed.forEach { wanted.add(key(it.fileName)) }
        val byName = HashMap<String, MutableList<MediaRecord>>()
        catalogue.forEachIndexed { position, record ->
            if ((position and 4095) == 0) checkActive()
            val key = key(record.name)
            if (key in wanted) byName.getOrPut(key) { ArrayList(1) }.add(record)
        }
        return ListedMatchReport(listed.map { reference ->
            val named = byName[key(reference.fileName)].orEmpty()
            val sized = if (reference.sizeBytes != null) named.filter { it.sizeBytes == reference.sizeBytes } else named
            val candidates = sized.distinctBy { it.volumeName to it.id }.sortedWith(CANDIDATE_ORDER)
            when (candidates.size) {
                0 -> ListedMatch.NotFound(reference)
                1 -> ListedMatch.Found(reference, candidates[0])
                else -> ListedMatch.Several(reference, candidates)
            }
        })
    }

    private fun key(name: String): String = name.lowercase(Locale.ROOT)

    /**
     * Deterministic candidate ordering across volumes and MediaStore row ids.
     * Never used to collapse distinct catalogue rows into [ListedMatch.Found].
     */
    private val CANDIDATE_ORDER: Comparator<MediaRecord> =
        compareBy<MediaRecord> { it.volumeName }.thenBy { it.id }
}
