package nl.atlas.gallery.featurepersistence

import android.database.CharArrayBuffer
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.nio.ByteBuffer
import java.util.stream.IntStream
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featureface.onnx.SFaceModel
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding

/**
 * #2389: a packed copy of what [LibraryRead] needs. The tables it reads are 300 MB at 338,000 faces: uids as text,
 * vectors as floats, and the keys of pictures. This is 70 MB, in rows of about 4 KB, with every face as
 * [FaceEmbedding] keeps it.
 *
 * A part holds what one table gives for a range of its row numbers. It is exact as long as it is there: triggers
 * drop it in the statement that adds, changes or takes away one of its rows, by whatever statement or cascade. So
 * a face that is erased leaves nothing behind here either. A part that is not there is read from the table, until
 * [fill] makes it again. `review_copy` holds the format, the rules and the model that all parts were made with.
 *
 * The tables have no INTEGER PRIMARY KEY, so a VACUUM may number their rows anew: it would have to drop every part.
 * Derived, additive and created on open. Only called inside a transaction of [FaceIndexStore].
 */
internal class ReviewCopy(
    private val statement: () -> Unit,
    /** Instead of [Kind.size], in tests only: the triggers of a file keep the size they were made with. */
    private val rows: Int? = null
) {

    /**
     * [size]: rows of [of] in a part, as many as go into one page of 4 kB of the file: such a part is read without
     * a second look-up, and leaves nothing of its page unused. [step]: parts made at once.
     */
    enum class Kind(val table: String, val of: String, val size: Int, val step: Int) {
        GROUPS("review_copy_group", "cluster_members", 126, 32),
        MATCHES("review_copy_match", "people_matched", 200, 24),
        FACES("review_copy_face", "embeddings", 25, 20)
    }

    fun size(kind: Kind): Int = rows ?: kind.size

    /** Where [fill] goes on. */
    class Place(val kind: Int = 0, val part: Long = 0)

    fun create(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS review_copy(singleton INTEGER PRIMARY KEY CHECK(singleton=1), rules TEXT)")
        db.execSQL("INSERT OR IGNORE INTO review_copy(singleton) VALUES(1)")
        for (kind in Kind.entries) {
            val table = kind.table
            val size = size(kind)
            db.execSQL("CREATE TABLE IF NOT EXISTS $table(part INTEGER PRIMARY KEY NOT NULL, rows BLOB NOT NULL)")
            // Which parts there are, without going through the parts themselves.
            db.execSQL("CREATE INDEX IF NOT EXISTS ${table}_part ON $table(part)")
            fun on(name: String, event: String, vararg parts: String) = db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS ${table}_$name $event ON ${kind.of} BEGIN " +
                    parts.joinToString("") { "DELETE FROM $table WHERE part=$it; " } + "END")
            on("came", "AFTER INSERT", "NEW.rowid/$size")
            on("left", "AFTER DELETE", "OLD.rowid/$size")
            on("changed", "AFTER UPDATE", "OLD.rowid/$size", "NEW.rowid/$size")
            // Before: a row that replaces the one of its face takes that away without a delete trigger.
            on("replaced", "BEFORE INSERT", "(SELECT rowid/$size FROM ${kind.of} WHERE face_uid=NEW.face_uid)")
        }
        // A face counts while its picture is processed, at the revision it was found in.
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS ${FACES}_picture AFTER UPDATE OF media_key,state,revision ON catalog
            WHEN OLD.state<>NEW.state OR OLD.revision<>NEW.revision OR OLD.media_key<>NEW.media_key BEGIN
            DELETE FROM $FACES WHERE part IN (SELECT e.rowid/${size(Kind.FACES)} FROM faces f
                JOIN embeddings e ON e.face_uid=f.face_uid WHERE f.media_key IN (OLD.media_key,NEW.media_key)); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS ${FACES}_frame AFTER UPDATE OF media_key,face_uid,frame_ms ON faces BEGIN
            DELETE FROM $FACES WHERE part IN (SELECT rowid/${size(Kind.FACES)} FROM embeddings
                WHERE face_uid IN (OLD.face_uid,NEW.face_uid)); END""")
    }

    /** The number goes up when a part is written in another way, or [ClusterFrameKey] is. */
    private fun rules(version: String) = "1;${ClusterPolicy.DEFAULT.fingerprint};e=$version"

    /** Whether the parts that are there are of [version] under [policy]. */
    fun usable(db: SQLiteDatabase, version: String, policy: ClusterPolicy = ClusterPolicy.DEFAULT): Boolean {
        if (policy.fingerprint != ClusterPolicy.DEFAULT.fingerprint) return false
        statement()
        return db.rawQuery("SELECT 1 FROM review_copy WHERE rules=?", arrayOf(rules(version))).use { it.moveToFirst() }
    }

    /** How many parts all rows of [kind] take. */
    private fun parts(db: SQLiteDatabase, kind: Kind): Long {
        statement()
        return db.rawQuery("SELECT MAX(rowid) FROM ${kind.of}", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) / size(kind) + 1 else 0
        }
    }

    /** Whether so much of [kind] is not here that its tables are better read from start to end. */
    fun mostlyMissing(db: SQLiteDatabase, kind: Kind): Boolean {
        statement()
        val here = db.compileStatement("SELECT COUNT(*) FROM ${kind.table} INDEXED BY ${kind.table}_part").use { it.simpleQueryForLong() }
        return here < parts(db, kind) * 3 / 4
    }

    /**
     * Everything of [kind] in the order of its rows: the [parts] that are here, some at a time, and between them
     * the row numbers, from the first up to the second, that have to be asked of the table.
     */
    inline fun each(
        db: SQLiteDatabase, kind: Kind, usable: Boolean, parts: (List<ByteBuffer>) -> Unit, rows: (Long, Long) -> Unit
    ) {
        var next = 0L
        val at = LongArray(PAGE)
        val page = ArrayList<ByteBuffer>(PAGE)
        while (usable) {
            page.clear()
            count()
            db.rawQuery("SELECT part,rows FROM ${kind.table} WHERE part>=? ORDER BY part LIMIT $PAGE",
                arrayOf("$next")).use { c ->
                while (c.moveToNext()) { at[page.size] = c.getLong(0); page += ByteBuffer.wrap(c.getBlob(1)) }
            }
            var i = 0
            while (i < page.size) {
                if (at[i] != next) rows(next * size(kind), at[i] * size(kind))
                val from = i
                while (i < page.size && at[i] == at[from] + (i - from)) i++
                parts(page.subList(from, i))
                next = at[i - 1] + 1
            }
            if (page.size < PAGE) break
        }
        rows(next * size(kind), Long.MAX_VALUE)
    }

    fun count() = statement()

    /** Rows of the table of [kind] from number [from] up to [until], as [SELECT] lists them, [page] at a time. */
    inline fun table(db: SQLiteDatabase, kind: Kind, version: String, from: Long, until: Long, page: Int, each: (Cursor) -> Unit) {
        var after = from - 1
        while (after < until - 1) {
            var seen = 0
            count()
            val range = arrayOf("$after", "$until")
            db.rawQuery("${SELECT.getValue(kind)} LIMIT $page", if (kind == Kind.FACES) range + version else range).use { c ->
                while (c.moveToNext()) { seen++; after = c.getLong(0); each(c) }
            }
            if (seen < page) return
        }
    }

    /**
     * Makes the first parts from [from] on that are not here, a few milliseconds of work, and says where to go on;
     * null when none is missing after it. Inside a write transaction.
     */
    fun fill(db: SQLiteDatabase, version: String, from: Place): Place? {
        var kind = from.kind
        var part = from.part
        if (!usable(db, version)) {
            for (each in Kind.entries) { statement(); db.delete(each.table, null, null) }
            statement()
            db.execSQL("UPDATE review_copy SET rules=?", arrayOf(rules(version)))
            kind = 0
            part = 0
        }
        while (true) {
            val now = Kind.entries.getOrNull(kind) ?: return null
            val hole = firstHole(db, now, part)
            if (hole.isEmpty()) { kind++; part = 0; continue }
            val until = minOf(hole.last + 1, hole.first + now.step)
            make(db, now, version, hole.first, until)
            return Place(kind, until)
        }
    }

    private fun firstHole(db: SQLiteDatabase, kind: Kind, from: Long): LongRange {
        val all = parts(db, kind)
        var next = from
        while (next < all) {
            val before = next
            statement()
            db.rawQuery("SELECT part FROM ${kind.table} INDEXED BY ${kind.table}_part WHERE part>=? ORDER BY part LIMIT $PARTS", arrayOf("$next")).use { c ->
                while (c.moveToNext()) { if (c.getLong(0) > next) return next..<c.getLong(0); next++ }
            }
            if (next < before + PARTS) return next..<all
        }
        return LongRange.EMPTY
    }

    /** Pack the parts from [from] up to [until], also those without a row. */
    private fun make(db: SQLiteDatabase, kind: Kind, version: String, from: Long, until: Long) {
        val rows = List((until - from).toInt()) { ArrayList<ByteArray>() }
        val people = List(rows.size) { LinkedHashMap<String, Int>() }
        val uid = CharArrayBuffer(32)
        val text = CharArrayBuffer(128)
        class Face(val at: ByteBuffer, val vector: ByteArray)
        val faces = ArrayList<Face>()
        table(db, kind, version, from * size(kind), until * size(kind), PAGE_ROWS) { c ->
            val at = (c.getLong(0) / size(kind) - from).toInt()
            c.copyStringToBuffer(1, uid)
            val row = ByteBuffer.allocate(when (kind) { Kind.GROUPS -> 32; Kind.MATCHES -> 18; Kind.FACES -> FACE_BYTES })
            rows[at] += row.array()
            row.putLong(FaceRowNumbers.high(uid)).putLong(FaceRowNumbers.low(uid))
            when (kind) {
                Kind.GROUPS -> { c.copyStringToBuffer(2, uid); row.putLong(FaceRowNumbers.high(uid)).putLong(FaceRowNumbers.low(uid)) }
                Kind.MATCHES -> row.putShort(people[at].let { it.getOrPut(c.getString(2)) { it.size } }.toShort())
                Kind.FACES -> {
                    c.copyStringToBuffer(2, text)
                    row.putLong(ClusterFrameKey.of(text.data, text.sizeCopied, if (c.isNull(3)) null else c.getLong(3)))
                    faces += Face(row, c.getBlob(4))
                }
            }
        }
        // The arithmetic on the vectors goes over all cores: the next writer waits for this.
        IntStream.range(0, faces.size).parallel().forEach { i ->
            val face = ClusterPolicy.DEFAULT.embedding(NO_FACE, version, FaceEmbeddingVectorCodec.decode(faces[i].vector))
            check(face.quantized.size == SFaceModel.DIMENSION) { "A face of ${face.quantized.size} numbers" }
            faces[i].at.putFloat(face.crowd).putFloat(face.scale).put(face.quantized)
        }
        db.compileStatement("INSERT INTO ${kind.table}(part,rows) VALUES(?,?)").use { insert ->
            for ((i, part) in rows.withIndex()) {
                val names = people[i].keys.map { it.toByteArray() }
                val packed = ByteBuffer.allocate((if (kind == Kind.MATCHES) 2 + names.sumOf { 2 + it.size } else 0) + part.sumOf { it.size })
                if (kind == Kind.MATCHES) {
                    packed.putShort(names.size.toShort())
                    for (name in names) packed.putShort(name.size.toShort()).put(name)
                }
                for (row in part) packed.put(row)
                statement()
                insert.bindLong(1, from + i)
                insert.bindBlob(2, packed.array())
                insert.executeInsert()
            }
        }
    }

    companion object {
        private val FACES = Kind.FACES.table
        private val NO_FACE = NativeFaceObservationId("0".repeat(32))
        /** Face uid, picture, crowding, scale and vector. */
        const val FACE_BYTES = 16 + 8 + 4 + 4 + SFaceModel.DIMENSION
        /** Parts of about 4 KB, and rows of about 0.7 KB: well inside one 2 MB window. */
        const val PAGE = 320
        const val PAGE_ROWS = 1_024
        private const val PARTS = 4_096

        /** Column 0 is the row number, column 1 the face. */
        val SELECT = mapOf(
            Kind.GROUPS to "SELECT rowid,face_uid,anchor_uid FROM cluster_members WHERE rowid>? AND rowid<? ORDER BY rowid",
            Kind.MATCHES to "SELECT rowid,face_uid,person_key FROM people_matched WHERE rowid>? AND rowid<? ORDER BY rowid",
            Kind.FACES to """SELECT e.rowid,e.face_uid,f.media_key,f.frame_ms,e.vector FROM embeddings e
                CROSS JOIN faces f ON f.face_uid=e.face_uid
                CROSS JOIN catalog c ON c.media_key=f.media_key AND c.state='processed' AND c.revision=e.source_revision
                WHERE e.rowid>? AND e.rowid<? AND e.model_version=? ORDER BY e.rowid""")

        /** The people a packed part of matches names, in the order its rows count them. */
        fun people(part: ByteBuffer): List<String> = List(part.short.toInt()) {
            ByteArray(part.short.toInt()).also(part::get).decodeToString()
        }
    }
}
