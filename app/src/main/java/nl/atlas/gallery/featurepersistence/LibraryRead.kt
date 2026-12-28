package nl.atlas.gallery.featurepersistence

import android.database.CharArrayBuffer
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import java.util.stream.IntStream

/**
 * #2389: every face of the library with the group it is in, for a cluster state.
 *
 * One query that joins a face with its group, picture and vector looks up five places in the file for each
 * face, and faces are numbered at random. So each table is read by itself here, from start to end in the
 * order its rows are stored, and joined in memory. A vector that [read] is given is not read again.
 * Only called inside a transaction of [FaceIndexStore].
 */
internal class LibraryRead(
    private val statement: () -> Unit, private val row: () -> Unit,
    /** Rows per page: of two face numbers, of a picture's key, of a vector. */
    private val short: Int = 8_192, private val long: Int = 4_096, private val wide: Int = 2_048
) {

    /**
     * [groups] are the stored ones, but for the one-face groups of faces that are stored as a named person's:
     * those are [matched]. [plain]: every stored member and confirmed face is here, and no other, and none is both.
     */
    class Faces(
        val all: List<FaceEmbedding>, val groups: List<List<FaceEmbedding>>,
        val matched: List<Pair<FaceEmbedding, PersonKey>>, val plain: Boolean
    )

    private class Row(expected: Int) {
        val numbers = FaceRowNumbers(expected)
        var group = IntArray(expected) { NONE }
        var person = IntArray(expected) { NONE }
        /** Of the picture; 0 until the face is found in a picture that is processed. */
        var frame = LongArray(expected)
        var revision = LongArray(expected)
        var confirmed = java.util.BitSet()

        fun add(uid: CharArrayBuffer): Int {
            val n = numbers.add(uid)
            if (n == group.size) {
                val more = maxOf(16, n * 2)
                group = group.copyOf(more).also { it.fill(NONE, n) }
                person = person.copyOf(more).also { it.fill(NONE, n) }
                frame = frame.copyOf(more)
                revision = revision.copyOf(more)
            }
            return n
        }
    }

    /** [all]: also faces that no publication has placed yet. [known]: faces of an earlier read, to be used again. */
    fun read(
        db: SQLiteDatabase, version: String, all: Boolean, confirmed: Set<NativeFaceObservationId>,
        known: Collection<FaceEmbedding>?, policy: ClusterPolicy = ClusterPolicy.DEFAULT
    ): Faces {
        val rows = Row(count(db))
        val uid = CharArrayBuffer(32)
        val text = CharArrayBuffer(128)
        val groups = FaceRowNumbers(1_024)
        pages(db, """SELECT rowid,face_uid,anchor_uid FROM cluster_members
            WHERE rowid>? ORDER BY rowid LIMIT $short""", short) { c ->
            c.copyStringToBuffer(1, uid)
            val n = rows.add(uid)
            c.copyStringToBuffer(2, uid)
            rows.group[n] = groups.add(uid)
        }
        val people = ArrayList<PersonKey>()
        val personOf = HashMap<String, Int>()
        pages(db, """SELECT rowid,face_uid,person_key FROM people_matched
            WHERE rowid>? ORDER BY rowid LIMIT $short""", short) { c ->
            c.copyStringToBuffer(1, uid)
            rows.person[rows.add(uid)] = c.getString(2).let { key ->
                personOf.getOrPut(key) { people.add(PersonKey(key)); people.size - 1 }
            }
        }
        for (face in confirmed) rows.confirmed.set(rows.add(face.localHex.toBuffer(uid)))
        val stored = rows.numbers.size

        // The catalogue is asked by key: it is wider than what is needed of it.
        pages(db, """SELECT f.rowid,f.face_uid,f.media_key,f.frame_ms,c.revision FROM faces f
            CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed'
            WHERE f.rowid>? ORDER BY f.rowid LIMIT $long""", long) { c ->
            c.copyStringToBuffer(1, uid)
            val n = if (all) rows.add(uid) else rows.numbers[uid]
            if (n != NONE) {
                c.copyStringToBuffer(2, text)
                rows.frame[n] = ClusterFrameKey.of(text.data, text.sizeCopied, if (c.isNull(3)) null else c.getLong(3))
                c.copyStringToBuffer(4, text)
                rows.revision[n] = ClusterFrameKey.of(text.data, text.sizeCopied, null)
            }
        }

        val found = arrayOfNulls<FaceEmbedding>(rows.numbers.size)
        var reused = 0
        if (known != null) for (face in known) {
            val n = rows.numbers[face.observation.localHex.toBuffer(uid)]
            if (n != NONE && face.frame == policy.frameOf(rows.frame[n])) {
                found[n] = face
                reused++
            }
        }
        val here = java.util.BitSet(found.size)
        fun face(c: Cursor): Int {
            c.copyStringToBuffer(1, uid)
            c.copyStringToBuffer(2, text)
            val n = rows.numbers[uid]
            return if (n == NONE || rows.frame[n] == 0L ||
                rows.revision[n] != ClusterFrameKey.of(text.data, text.sizeCopied, null)) NONE else n
        }
        fun decode(n: Int, id: String, vector: ByteArray) {
            found[n] = policy.embedding(NativeFaceObservationId(id), version,
                FaceEmbeddingVectorCodec.decode(vector), rows.frame[n])
        }
        // Nearly all of them known: the rows without their vectors, then the few that are new.
        if (reused > found.size - found.size / 8) {
            val fresh = ArrayList<String>()
            pages(db, """SELECT rowid,face_uid,source_revision FROM embeddings
                WHERE rowid>? AND model_version=? ORDER BY rowid LIMIT $short""", short, version) { c ->
                val n = face(c)
                if (n != NONE) { here.set(n); if (found[n] == null) fresh += c.getString(1) }
            }
            for (id in fresh) {
                statement()
                db.rawQuery("SELECT vector FROM embeddings WHERE face_uid=?", arrayOf(id)).use { c ->
                    check(c.moveToFirst())
                    decode(rows.numbers[id.toBuffer(uid)], id, c.getBlob(0))
                }
            }
        } else {
            // Half of the time is arithmetic on the vectors, so a page of them goes over all cores.
            val at = IntArray(wide)
            val ids = arrayOfNulls<String>(wide)
            val vectors = arrayOfNulls<ByteArray>(wide)
            var waiting = 0
            fun decode() {
                IntStream.range(0, waiting).parallel().forEach { decode(at[it], ids[it]!!, vectors[it]!!) }
                waiting = 0
            }
            pages(db, """SELECT rowid,face_uid,source_revision,vector FROM embeddings
                WHERE rowid>? AND model_version=? ORDER BY rowid LIMIT $wide""", wide, version) { c ->
                val n = face(c)
                if (n != NONE) {
                    here.set(n)
                    if (found[n] == null) {
                        at[waiting] = n
                        ids[waiting] = c.getString(1)
                        vectors[waiting++] = c.getBlob(3)
                        if (waiting == wide) decode()
                    }
                }
            }
            decode()
        }

        val sizes = IntArray(groups.size)
        for (n in 0 until found.size) if (rows.group[n] != NONE && here[n]) sizes[rows.group[n]]++
        val members = arrayOfNulls<ArrayList<FaceEmbedding>>(groups.size)
        val faces = ArrayList<FaceEmbedding>(here.cardinality())
        val matched = ArrayList<Pair<FaceEmbedding, PersonKey>>()
        var plain = true
        for (n in 0 until found.size) {
            val group = rows.group[n]
            val person = rows.person[n]
            if (!here[n]) { if (n < stored) plain = false; continue }
            val face = found[n]!!
            faces += face
            row()
            if (rows.confirmed[n] == (group != NONE)) plain = false // Both, or neither: not placed yet.
            if (person != NONE && group != NONE && sizes[group] == 1) { matched += face to people[person]; continue }
            if (group != NONE)
                (members[group] ?: ArrayList<FaceEmbedding>(sizes[group]).also { members[group] = it }).add(face)
        }
        return Faces(faces, members.filterNotNull(), matched, plain)
    }

    private fun count(db: SQLiteDatabase): Int {
        statement()
        return db.compileStatement("SELECT COUNT(*) FROM cluster_members").use { it.simpleQueryForLong() }.toInt()
    }

    /**
     * Android copies a cursor in windows of 2 MB, and goes through the query again from its first row for every
     * next one. So a table is read in pages that fit in one, by row number, which has to be column 0.
     */
    private inline fun pages(
        db: SQLiteDatabase, sql: String, size: Int, version: String? = null, each: (Cursor) -> Unit
    ) {
        var after = 0L
        while (true) {
            var seen = 0
            statement()
            db.rawQuery(sql, if (version == null) arrayOf("$after") else arrayOf("$after", version)).use { c ->
                while (c.moveToNext()) {
                    seen++
                    after = c.getLong(0)
                    each(c)
                }
            }
            if (seen < size) return
        }
    }

    private fun String.toBuffer(buffer: CharArrayBuffer): CharArrayBuffer {
        if (buffer.data.size < length) buffer.data = CharArray(length)
        toCharArray(buffer.data, 0, 0, length)
        buffer.sizeCopied = length
        return buffer
    }

    private companion object {
        const val NONE = FaceRowNumbers.NONE
    }
}

/**
 * #2389: numbers from 0 for face uids, in the order they come. The 32 hex digits are kept as two longs, so a
 * uid costs 20 bytes per slot and no object.
 */
internal class FaceRowNumbers(expected: Int) {
    private var keys: LongArray
    private var numbers: IntArray
    var size = 0
        private set

    init {
        var slots = 16
        while (slots / 3 * 2 < expected) slots *= 2
        keys = LongArray(slots * 2)
        numbers = IntArray(slots)
    }

    /** The slot of a uid, or the free one where it belongs. A slot holds its number + 1. */
    private fun slotOf(high: Long, low: Long): Int {
        val mask = numbers.size - 1
        var i = ((high * -0x61c8864680b583ebL xor low) * -0x4b47d0c5a7b2b1bdL ushr 32).toInt() and mask
        while (numbers[i] != 0 && (keys[2 * i] != high || keys[2 * i + 1] != low)) i = (i + 1) and mask
        return i
    }

    operator fun get(uid: CharArrayBuffer): Int = numbers[slotOf(hex(uid, 0), hex(uid, 16))] - 1

    /** The number of [uid]: the next one when it is new. */
    fun add(uid: CharArrayBuffer): Int {
        val high = hex(uid, 0)
        val low = hex(uid, 16)
        var at = slotOf(high, low)
        if (numbers[at] != 0) return numbers[at] - 1
        if (size + 1 > numbers.size / 3 * 2) { grow(); at = slotOf(high, low) }
        keys[2 * at] = high
        keys[2 * at + 1] = low
        numbers[at] = ++size
        return size - 1
    }

    private fun grow() {
        val oldKeys = keys
        val old = numbers
        keys = LongArray(oldKeys.size * 2)
        numbers = IntArray(old.size * 2)
        for (i in old.indices) if (old[i] != 0) {
            val at = slotOf(oldKeys[2 * i], oldKeys[2 * i + 1])
            keys[2 * at] = oldKeys[2 * i]
            keys[2 * at + 1] = oldKeys[2 * i + 1]
            numbers[at] = old[i]
        }
    }

    private fun hex(uid: CharArrayBuffer, from: Int): Long {
        require(uid.sizeCopied == 32) { "A face uid of ${uid.sizeCopied} characters" }
        var value = 0L
        for (i in from until from + 16) {
            val digit = when (val c = uid.data[i]) {
                in '0'..'9' -> c - '0'
                in 'a'..'f' -> c - 'a' + 10
                else -> throw IllegalArgumentException("A face uid is not 32 hex digits")
            }
            value = (value shl 4) or digit.toLong()
        }
        return value
    }

    companion object { const val NONE = -1 }
}
