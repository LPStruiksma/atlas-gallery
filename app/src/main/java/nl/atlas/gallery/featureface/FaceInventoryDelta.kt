package nl.atlas.gallery.featureface

import nl.atlas.gallery.featurepersistence.IndexedMedia

/** What a store did with a changed-rows-only publication (#1211). */
internal sealed interface CatalogueDeltaResult {
    data object Committed : CatalogueDeltaResult
    /** Nothing was written; [reason] is the raw condition that did not hold. */
    data class Refused(val reason: String) : CatalogueDeltaResult
}

/**
 * What a publication writes over the catalogue a store holds, instead of all of
 * it (#1211): found by comparing two libraries ([FaceInventoryDelta]) or the
 * library with the stored rows ([FaceAuthorizedMediaDirectory.changesFrom]).
 */
internal interface CatalogueChanges {
    /** Media the catalogue holds and the library does not. */
    val goneKeys: List<String>
    /** Media that is new or stored differently, with its capture time. */
    val changedMedia: List<IndexedMedia>
    val changedTakenAtMillis: LongArray
    val changedRows: Int
}

/** What a comparison with the stored rows (#2375) found. */
internal sealed interface StoredComparison {
    interface Changes : StoredComparison, CatalogueChanges
    /** Nothing to build on, for this [reason]: the whole library is staged. */
    class Unknown(val reason: String) : StoredComparison
}

/** One row of a stored catalogue; [row] is its place there, for the next page. */
internal open class StoredCatalogueRow(val row: Long, val key: String, val revision: String) {
    /** Whether a publication of [media], at this same revision, leaves the row as it is. */
    open fun holds(media: FaceVisibleMedia): Boolean = true

    companion object {
        /** Rows read at a time: as many as fit one 2 MB cursor window. */
        const val PAGE = 4_000
    }
}

/** A face row has a capture time too, and a content signature that is written once (#1765). */
internal class StoredFaceRow(
    row: Long, key: String, revision: String, private val signed: Boolean, private val takenAtMillis: Long?
) : StoredCatalogueRow(row, key, revision) {
    override fun holds(media: FaceVisibleMedia): Boolean = takenAtMillis == media.takenAtMillis &&
        (signed || media.toIndexedMedia(FaceMediaKey(key, revision)).contentSig == null)
}

/**
 * #1211: what changed between two newest-first readings of the library, so a
 * publication writes the changed rows instead of the whole catalogue.
 *
 * It only says which rows differ. It grants nothing: [after] is the inventory
 * the live grant shows now, and a store still checks that its own catalogue is
 * the one made from [before]. [between] returns null whenever the rows of the
 * two readings are not independent of each other (a cap is reached) or too
 * much changed; the caller then restages the whole library as before.
 */
internal class FaceInventoryDelta private constructor(
    val before: List<FaceVisibleMedia>,
    val after: List<FaceVisibleMedia>,
    /** Positions in [before] of the rows that are gone or read differently now. */
    private val removed: IntArray,
    /** Positions in [after] of the rows that are new or read differently now. */
    internal val added: IntArray,
    /** Position in [before] to position in [after]; [GONE] for a [removed] row. */
    private val moved: IntArray,
    private val inOrder: Boolean,
    /** The most videos either reading holds, for a catalogue with a smaller video cap. */
    val mostVideos: Int
) : CatalogueChanges {
    /** The two readings hold the same rows in the same order. */
    val unchanged: Boolean get() = removed.isEmpty() && added.isEmpty() && inOrder
    override val changedRows: Int get() = removed.size + added.size

    private val removedAdmission = FaceCatalogAdmission()
    private val addedAdmission = FaceCatalogAdmission()
    private val removedKeys = removed.map { removedAdmission.admit(before[it]) }

    /** The catalogue key of each [added] row; null for a row no catalogue holds. */
    internal val addedKeys: List<FaceMediaKey?> = added.map { addedAdmission.admit(after[it]) }

    /** Catalogued rows of [before] whose media is no longer in [after]. */
    override val goneKeys: List<String>
    /** Catalogued rows of [after] that are new or differ, with their capture time. */
    override val changedMedia: List<IndexedMedia>
    override val changedTakenAtMillis: LongArray

    init {
        val kept = addedKeys.mapNotNullTo(HashSet()) { it?.canonicalMediaKey }
        goneKeys = removedKeys.mapNotNull { it?.canonicalMediaKey }.filter { it !in kept }
        val rows = added.indices.filter { addedKeys[it] != null }
        changedMedia = rows.map { after[added[it]].toIndexedMedia(addedKeys[it]!!) }
        changedTakenAtMillis = LongArray(rows.size) { after[added[rows[it]]].takenAtMillis }
    }

    fun positionAfter(beforePosition: Int): Int = moved[beforePosition]

    /** The counts a full publication of [after] would report, from those of [before]. */
    fun publicationAfter(epoch: String, previous: FaceCatalogPublication): FaceCatalogPublication {
        val gone = removedAdmission
        val new = addedAdmission
        val fields = LinkedHashMap(previous.missingPhotoFields)
        gone.missingPhotoFields.forEach { (field, n) -> fields[field] = (fields[field] ?: 0) - n }
        new.missingPhotoFields.forEach { (field, n) -> fields[field] = (fields[field] ?: 0) + n }
        return previous.copy(
            permissionEpoch = epoch,
            sourcePhotoRows = previous.sourcePhotoRows - gone.photoRows + new.photoRows,
            ignoredVideoRows = previous.ignoredVideoRows - gone.ignoredVideoRows + new.ignoredVideoRows,
            sourceVideoRows = previous.sourceVideoRows - gone.videoRows + new.videoRows,
            ignoredPhotoRows = previous.ignoredPhotoRows - gone.ignoredPhotoRows + new.ignoredPhotoRows,
            weakPhotoRows = previous.weakPhotoRows - gone.weakPhotoRows + new.weakPhotoRows,
            observedPhotoRows = previous.observedPhotoRows - gone.observedPhotoRows + new.observedPhotoRows,
            missingPhotoFields = fields.filterValues { it > 0 })
    }

    companion object {
        const val GONE = -1
        /**
         * Past this many changed rows a full restage is used. A row written on
         * its own costs several times a bulk one, so this stays well below the
         * library sizes where the full restage hurts.
         */
        const val MAX_CHANGED_ROWS = 10_000
        /** Rows with one capture time and id are matched pairwise, up to this many pairs. */
        private const val MAX_TIED_PAIRS = 4_096L

        /**
         * Both lists must be in [nl.atlas.gallery.newestFirst] order. Linear;
         * an unchanged gallery row is normally the very same object, so no key
         * is hashed and no URI is built for it.
         */
        fun between(
            before: List<FaceVisibleMedia>, after: List<FaceVisibleMedia>,
            maxPhotoRows: Int = FaceCatalogLimits.MAX_PHOTOS,
            maxVideoRows: Int = FaceCatalogLimits.MAX_VIDEOS,
            maxChangedRows: Int = MAX_CHANGED_ROWS
        ): FaceInventoryDelta? {
            // Below the caps every row is admitted on its own merits. At a cap,
            // one new photo also pushes another one out: that is a full restage.
            val videosBefore = videosIn(before)
            val videosAfter = videosIn(after)
            val mostVideos = maxOf(videosBefore, videosAfter)
            if (mostVideos > maxVideoRows || before.size - videosBefore > maxPhotoRows ||
                after.size - videosAfter > maxPhotoRows) return null
            val removed = Positions(maxChangedRows)
            val added = Positions(maxChangedRows)
            val moved = IntArray(before.size) { GONE }
            var last = -1
            var inOrder = true
            fun keep(i: Int, j: Int) {
                moved[i] = j
                if (j < last) inOrder = false
                last = j
            }
            var i = 0
            var j = 0
            while (i < before.size || j < after.size) {
                if (removed.size + added.size > maxChangedRows) return null
                val order = when {
                    i == before.size -> 1
                    j == after.size -> -1
                    else -> newestFirstOrder(before, i, after, j)
                }
                if (order < 0) { removed.add(i++); continue }
                if (order > 0) { added.add(j++); continue }
                val iEnd = endOfTie(before, i)
                val jEnd = endOfTie(after, j)
                if ((iEnd - i).toLong() * (jEnd - j) > MAX_TIED_PAIRS) return null
                val taken = BooleanArray(jEnd - j)
                while (i < iEnd) {
                    val match = (j until jEnd).firstOrNull { !taken[it - j] && sameRow(before, i, after, it) }
                    if (match == null) removed.add(i) else { taken[match - j] = true; keep(i, match) }
                    i++
                }
                for (k in taken.indices) if (!taken[k]) added.add(j + k)
                j = jEnd
            }
            if (removed.size + added.size > maxChangedRows) return null
            return FaceInventoryDelta(before, after, removed.toArray(), added.toArray(), moved, inOrder,
                mostVideos)
        }

        private fun videosIn(rows: List<FaceVisibleMedia>): Int {
            val view = rows as? MediaRecordFaceView
            return rows.indices.count { if (view != null) view.recordAt(it).isVideo else rows[it].isVideo }
        }

        private fun endOfTie(rows: List<FaceVisibleMedia>, start: Int): Int {
            var end = start + 1
            while (end < rows.size && newestFirstOrder(rows, start, rows, end) == 0) end++
            return end
        }

        /** The order of [nl.atlas.gallery.newestFirst], without its position tie-break. */
        private fun newestFirstOrder(a: List<FaceVisibleMedia>, i: Int,
                                     b: List<FaceVisibleMedia>, j: Int): Int {
            if (a is MediaRecordFaceView && b is MediaRecordFaceView) {
                val left = a.recordAt(i)
                val right = b.recordAt(j)
                if (left === right) return 0
                val byTime = right.takenAtMillis.compareTo(left.takenAtMillis)
                return if (byTime != 0) byTime else right.id.compareTo(left.id)
            }
            val left = a[i]
            val right = b[j]
            val byTime = right.takenAtMillis.compareTo(left.takenAtMillis)
            return if (byTime != 0) byTime else right.id.compareTo(left.id)
        }

        /**
         * Everything a catalogue row is made from is equal. Only a gallery row
         * that differs somewhere (a favourite, a name) is projected to see
         * whether the difference matters here.
         */
        private fun sameRow(a: List<FaceVisibleMedia>, i: Int,
                            b: List<FaceVisibleMedia>, j: Int): Boolean {
            if (a is MediaRecordFaceView && b is MediaRecordFaceView) {
                val left = a.recordAt(i)
                val right = b.recordAt(j)
                if (left === right || left == right) return true
            }
            return a[i] == b[j]
        }

        /** Growable positions; one past [limit] is enough for the caller to stop. */
        private class Positions(limit: Int) {
            private var values = IntArray(minOf(16, limit + 1))
            var size = 0
                private set
            fun add(position: Int) {
                if (size == values.size) values = values.copyOf(size * 2)
                values[size++] = position
            }
            fun toArray(): IntArray = values.copyOf(size)
        }
    }
}

/** The one catalogue row of an admitted medium, for a full and a changed-rows publication. */
internal fun FaceVisibleMedia.toIndexedMedia(key: FaceMediaKey): IndexedMedia =
    IndexedMedia(key.canonicalMediaKey, key.sourceRevision,
        if (isVideo) null else FaceMediaSourceKey.photoContentSignature(
            providerVersion, generationModified, sizeBytes, modifiedAtSeconds,
            editorRevision, widthPixels, heightPixels, orientationDegrees))
