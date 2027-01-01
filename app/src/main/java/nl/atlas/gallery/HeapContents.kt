package nl.atlas.gallery

import android.content.Context
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * #2580: what fills the Java heap: bytes per class, and which fields hold them. Read from a heap dump
 * that Atlas makes of itself. Only names from the code and numbers leave [read]: of the values in the
 * dump it follows references and lengths, and it never turns one into text.
 *
 * A dump is as large as the heap, and is read while that heap is nearly full. So it is streamed, several
 * times over, and only the classes and a sample of the objects are kept: of every class
 * objects at equal steps of its bytes, so a holder's part of the samples is its part of the bytes.
 */
internal data class HeapContents(val bytes: Long, val objects: Long, val classes: List<HeldClass>) {
    /** [holders]: the field of Atlas (or else the outermost one found) and its part of [bytes], largest first. */
    data class HeldClass(val name: String, val objects: Long, val bytes: Long, val holders: List<Pair<String, Int>>)

    fun report(): String = buildString {
        append(String.format(Locale.US, "%.1f MB in %d objects, the largest first", bytes / MB, objects))
        classes.forEach { held ->
            append('\n').append(String.format(Locale.US, "%.1f MB", held.bytes / MB))
            append(" · ").append(held.objects).append("x ").append(held.name)
            if (held.holders.isNotEmpty()) append(" · held by ")
                .append(held.holders.joinToString(", ") { (field, part) -> "$field $part %" })
        }
    }

    companion object {
        private const val MB = 1024.0 * 1024.0

        /** The [classes] largest, as far as each has [atLeast] bytes. */
        fun read(dump: File, classes: Int = 40, atLeast: Long = 1L shl 19, checkActive: () -> Unit = {}): HeapContents =
            HeapDumpReader(dump, checkActive).read(classes, atLeast)
    }
}

/** Where the speed test keeps its heap dump while it reads it. */
internal fun heapDumpFile(context: Context) = File(context.cacheDir, "atlas-heap.hprof")

/** HPROF 1.0.2 as the JVM writes it, and 1.0.3 as Android does (frameworks' art/runtime/hprof/hprof.cc). */
private class HeapDumpReader(private val file: File, private val checkActive: () -> Unit) {
    private class Kind(val name: String) {
        var parent = 0L
        var instanceBytes = 0
        /** The fields of this class alone, as they follow each other in an object: the name's id and the type. */
        var fieldNames = LongArray(0)
        var fieldTypes = ByteArray(0)
        /** Filled in by [layout]: where an object of this class keeps its references, and in which field. */
        var offsets: IntArray? = null
        var owners: Array<String> = emptyArray()
        var objects = 0L
        var bytes = 0L
        private var step = 1L
        private var next = 0L
        var sampled = 0
        var samples = LongArray(0)

        fun add(id: Long, size: Long) {
            if (objects == 0L) samples = LongArray(SAMPLES)
            objects++
            bytes += size
            while (next < bytes) {
                if (sampled == SAMPLES) {
                    // Every second one goes, and from here on the steps are twice as long.
                    for (i in 0 until SAMPLES / 2) samples[i] = samples[2 * i]
                    sampled = SAMPLES / 2
                    step *= 2
                    next = sampled * step
                    continue
                }
                samples[sampled++] = id
                next += step
            }
        }
    }

    private val strings = HashMap<Long, String>()
    private val kinds = ArrayList<Kind>()
    private val kindOf = LongIndex()
    private val arrays = arrayOfNulls<Kind>(12)
    private val static = HashMap<Long, LongArray>()

    fun read(top: Int, atLeast: Long): HeapContents {
        count()
        val all = (kinds + arrays.filterNotNull()).filter { it.objects > 0 }
        val largest = all.filter { it.bytes >= atLeast }.sortedByDescending { it.bytes }.take(top)
        val holders = climb(largest)
        return HeapContents(all.sumOf { it.bytes }, all.sumOf { it.objects }, largest.mapIndexed { i, kind ->
            HeapContents.HeldClass(kind.name, kind.objects, kind.bytes, holders[i])
        })
    }

    /** First reading: the classes, their sizes and the samples. */
    private fun count() = walk(object : Visitor {
        override fun instance(id: Long, kind: Kind, input: Input, length: Int) {
            kind.add(id, rounded(maxOf(kind.instanceBytes, 8 + length).toLong()))
            input.skip(length.toLong())
        }
        override fun references(id: Long, kind: Kind, input: Input, length: Int) {
            kind.add(id, rounded(12L + length.toLong() * REFERENCE))
            input.skip(length.toLong() * input.idSize)
        }
        override fun values(id: Long, type: Int, length: Int) {
            val kind = arrays[type] ?: Kind(TYPE_NAMES[type] + "[]").also { arrays[type] = it }
            val width = TYPE_BYTES[type]
            kind.add(id, rounded((if (width == 8) 16L else 12L) + length.toLong() * width))
        }
    }, learn = true)

    /** One sampled object on its way up: [front] holds it, over as many steps as there were readings. */
    private class Way(val kind: Int, sample: Long) {
        var front = listOf(sample)
        val next = ArrayList<Long>()
        val seen = hashSetOf(sample)
        var field: String? = null
        var outermost: String? = null
        var done = false

        fun met(holder: Long, of: String) {
            if (done || holder in seen) return
            // An array or a list says little of itself: what holds it is what has to be named.
            if (of.startsWith(ATLAS) && !of.endsWith("[]")) { field = of; done = true; return }
            if (outermost == null) outermost = of
            if (holder == 0L || next.size == MAX_FRONT) return
            seen += holder
            next += holder
        }
    }

    /** The next readings: each goes one holder up, along every way, until a field of Atlas itself is met. */
    private fun climb(largest: List<Kind>): List<List<Pair<String, Int>>> {
        val ways = largest.flatMapIndexed { i, kind -> (0 until kind.sampled).map { Way(i, kind.samples[it]) } }
        for (level in 1..MAX_LEVELS) {
            val open = ways.filter { !it.done }
            if (open.isEmpty()) break
            val wanted = LongIndex()
            val groups = ArrayList<ArrayList<Way>>()
            open.forEach { way ->
                way.outermost = null
                way.front.forEach { at ->
                    val group = wanted[at]
                    if (group >= 0) groups[group] += way
                    else { wanted[at] = groups.size; groups += arrayListOf(way) }
                }
            }
            fun met(target: Long, holder: Long, field: String) {
                val group = wanted[target]
                if (group >= 0) groups[group].forEach { it.met(holder, field) }
            }
            static.forEach { (owner, held) ->
                val kind = kindOf[owner].let { if (it < 0) null else kinds[it] } ?: return@forEach
                for (i in held.indices step 2) {
                    val name = strings[held[i]] ?: "?"
                    // What Android writes for the size of a class itself: its methods and tables.
                    met(held[i + 1], 0L, if (name == "\$classOverhead") "loaded classes" else "${kind.name}.$name")
                }
            }
            walk(object : Visitor {
                override fun instance(id: Long, kind: Kind, input: Input, length: Int) {
                    val offsets = kind.offsets ?: layout(kind, input.idSize)
                    var read = 0
                    for (i in offsets.indices) {
                        if (offsets[i] + input.idSize > length) break
                        input.skip((offsets[i] - read).toLong())
                        val target = input.id()
                        read = offsets[i] + input.idSize
                        if (target != 0L) met(target, id, kind.owners[i])
                    }
                    input.skip((length - read).toLong())
                }
                override fun references(id: Long, kind: Kind, input: Input, length: Int) {
                    repeat(length) { val target = input.id(); if (target != 0L) met(target, id, kind.name) }
                }
                override fun values(id: Long, type: Int, length: Int) = Unit
            }, learn = false)
            open.forEach { way ->
                if (way.done) return@forEach
                if (way.outermost != null) way.field = way.outermost
                way.front = way.next.toList()
                way.next.clear()
                way.done = way.front.isEmpty()
            }
        }
        return largest.mapIndexed { i, kind ->
            val mine = ways.filter { it.kind == i }
            mine.groupingBy { it.field ?: NOT_HELD }.eachCount().entries.sortedByDescending { it.value }
                .take(MAX_HOLDERS).map { it.key.removePrefix(ATLAS) to Math.round(100f * it.value / kind.sampled) }
                .filter { it.second > 0 }
        }
    }

    /** A weak reference keeps nothing in memory, so it is not a holder. */
    private fun layout(kind: Kind, idSize: Int): IntArray {
        val offsets = ArrayList<Int>()
        val owners = ArrayList<String>()
        var at = 0
        var level: Kind? = kind
        while (level != null) {
            for (i in level.fieldTypes.indices) {
                val type = level.fieldTypes[i].toInt()
                if (type == OBJECT) {
                    val name = strings[level.fieldNames[i]] ?: "?"
                    if (level.name != "java.lang.ref.Reference") { offsets += at; owners += "${level.name}.$name" }
                    at += idSize
                } else at += TYPE_BYTES[type]
            }
            level = kindOf[level.parent].let { if (it < 0) null else kinds[it] }
        }
        kind.owners = owners.toTypedArray()
        return offsets.toIntArray().also { kind.offsets = it }
    }

    private interface Visitor {
        fun instance(id: Long, kind: Kind, input: Input, length: Int)
        fun references(id: Long, kind: Kind, input: Input, length: Int)
        fun values(id: Long, type: Int, length: Int)
    }

    private fun walk(visitor: Visitor, learn: Boolean) = Input(file).use { input ->
        while (input.byte() != 0) Unit // The format's name.
        input.idSize = input.int()
        check(input.idSize == 4 || input.idSize == 8) { "ids of ${input.idSize} bytes" }
        input.skip(8)
        while (!input.atEnd()) {
            checkActive()
            val tag = input.byte()
            input.skip(4)
            val length = input.int().toLong() and 0xFFFFFFFFL
            val end = input.position + length
            when (tag) {
                0x01 -> if (learn) {
                    val id = input.id()
                    strings[id] = input.text((length - input.idSize).toInt())
                }
                0x02 -> if (learn) {
                    input.skip(4)
                    val id = input.id()
                    input.skip(4)
                    kindOf[id] = kinds.size
                    kinds += Kind(className(strings[input.id()] ?: "?"))
                }
                0x0C, 0x1C -> objects(input, end, visitor, learn)
            }
            input.skip(end - input.position)
        }
    }

    private var unknown: Kind? = null
    private fun kind(id: Long): Kind = kindOf[id].let {
        if (it >= 0) kinds[it] else unknown ?: Kind("?").also { kind -> unknown = kind; kinds += kind }
    }

    private fun objects(input: Input, end: Long, visitor: Visitor, learn: Boolean) {
        val idSize = input.idSize.toLong()
        var seen = 0
        while (input.position < end) {
            if ((++seen and 0xFFFF) == 0) checkActive()
            when (val tag = input.byte()) {
                0xFF, 0x05, 0x07, 0x89, 0x8A, 0x8B, 0x8C, 0x8D, 0x90 -> input.skip(idSize)
                0x01 -> input.skip(2 * idSize)
                0x02, 0x03, 0x08, 0x8E -> input.skip(idSize + 8)
                0x04, 0x06, 0xFE -> input.skip(idSize + 4)
                0x20 -> classDump(input, learn)
                0x21 -> {
                    val id = input.id()
                    input.skip(4)
                    val kind = kind(input.id())
                    visitor.instance(id, kind, input, input.int())
                }
                0x22 -> {
                    val id = input.id()
                    input.skip(4)
                    val length = input.int()
                    visitor.references(id, kind(input.id()), input, length)
                }
                0x23, 0xC3 -> {
                    val id = input.id()
                    input.skip(4)
                    val length = input.int()
                    val type = input.byte()
                    visitor.values(id, type, length)
                    if (tag == 0x23) input.skip(length.toLong() * TYPE_BYTES[type])
                }
                else -> error("unknown record 0x${tag.toString(16)} at ${input.position - 1}")
            }
        }
    }

    private fun classDump(input: Input, learn: Boolean) {
        val id = input.id()
        input.skip(4)
        val parent = input.id()
        input.skip(5L * input.idSize)
        val instanceBytes = input.int()
        fun width(type: Int) = if (type == OBJECT) input.idSize else TYPE_BYTES[type]
        repeat(input.short()) { input.skip(2); input.skip(width(input.byte()).toLong()) }
        val held = ArrayList<Long>()
        repeat(input.short()) {
            val name = input.id()
            val type = input.byte()
            if (type == OBJECT) { held += name; held += input.id() } else input.skip(TYPE_BYTES[type].toLong())
        }
        val fields = input.short()
        val names = LongArray(fields)
        val types = ByteArray(fields)
        for (i in 0 until fields) { names[i] = input.id(); types[i] = input.byte().toByte() }
        if (!learn) return
        if (held.isNotEmpty()) static[id] = held.toLongArray()
        val kind = kind(id)
        kind.parent = parent
        kind.instanceBytes = instanceBytes
        kind.fieldNames = names
        kind.fieldTypes = types
    }

    /** Android writes `java.lang.String[]`, the JVM `[Ljava/lang/String;`. */
    private fun className(raw: String): String {
        val depth = raw.indexOfFirst { it != '[' }
        if (depth <= 0) return raw.replace('/', '.')
        val of = raw.substring(depth)
        val name = if (of.startsWith("L")) of.substring(1).removeSuffix(";")
            else TYPE_NAMES["ZCFDBSIJ".indexOf(of[0]) + 4]
        return name.replace('/', '.') + "[]".repeat(depth)
    }

    private fun rounded(bytes: Long) = (bytes + 7L) and 7L.inv()

    private companion object {
        const val SAMPLES = 64
        const val MAX_LEVELS = 10
        const val MAX_FRONT = 8
        const val MAX_HOLDERS = 4
        const val OBJECT = 2
        /** A reference in the heap of ART, whatever the width of an id in the file. */
        const val REFERENCE = 4L
        const val ATLAS = "nl.atlas.gallery."
        const val NOT_HELD = "no field found"
        val TYPE_NAMES = arrayOf("?", "?", "object", "?", "boolean", "char", "float", "double", "byte", "short", "int", "long")
        val TYPE_BYTES = intArrayOf(0, 0, 4, 0, 1, 2, 4, 8, 1, 2, 4, 8)
    }

    /** Numbers by id, without an object for each: open addressing in two arrays. Absent is -1. */
    private class LongIndex {
        private var keys = LongArray(1 shl 12)
        private var values = IntArray(1 shl 12)
        private var size = 0

        private fun slot(key: Long, keys: LongArray): Int {
            var i = ((key * -7046029254386353131L) ushr 32).toInt() and (keys.size - 1)
            while (keys[i] != 0L && keys[i] != key) i = (i + 1) and (keys.size - 1)
            return i
        }

        operator fun get(key: Long): Int {
            if (key == 0L) return -1
            val i = slot(key, keys)
            return if (keys[i] == key) values[i] else -1
        }

        operator fun set(key: Long, value: Int) {
            if (2 * (size + 1) > keys.size) {
                val larger = LongArray(keys.size * 2)
                val moved = IntArray(keys.size * 2)
                for (i in keys.indices) if (keys[i] != 0L) {
                    val to = slot(keys[i], larger)
                    larger[to] = keys[i]
                    moved[to] = values[i]
                }
                keys = larger
                values = moved
            }
            val i = slot(key, keys)
            if (keys[i] == 0L) { keys[i] = key; size++ }
            values[i] = value
        }
    }

    private class Input(file: File) : Closeable {
        private val source = RandomAccessFile(file, "r")
        private val total = source.length()
        private val buffer = ByteArray(1 shl 18)
        private var start = 0L
        private var filled = 0
        private var at = 0
        var idSize = 4
        val position: Long get() = start + at

        fun atEnd() = position >= total

        /** Makes sure that [count] bytes (at most the buffer) can be taken from [at]. */
        private fun need(count: Int) {
            if (filled - at >= count) return
            val left = filled - at
            System.arraycopy(buffer, at, buffer, 0, left)
            start += at
            at = 0
            filled = left
            while (filled < count) {
                val read = source.read(buffer, filled, buffer.size - filled)
                if (read < 0) throw EOFException("the dump ends at $total, in a record")
                filled += read
            }
        }

        fun byte(): Int { need(1); return buffer[at++].toInt() and 0xFF }
        fun short(): Int = (byte() shl 8) or byte()
        fun int(): Int {
            need(4)
            val value = (buffer[at].toInt() shl 24) or ((buffer[at + 1].toInt() and 0xFF) shl 16) or
                ((buffer[at + 2].toInt() and 0xFF) shl 8) or (buffer[at + 3].toInt() and 0xFF)
            at += 4
            return value
        }
        fun id(): Long = if (idSize == 4) int().toLong() and 0xFFFFFFFFL
            else (int().toLong() shl 32) or (int().toLong() and 0xFFFFFFFFL)

        fun text(bytes: Int): String {
            if (bytes > buffer.size) { skip(bytes.toLong()); return "?" }
            need(bytes)
            return String(buffer, at, bytes, Charsets.UTF_8).also { at += bytes }
        }

        fun skip(bytes: Long) {
            if (bytes <= filled - at) { at += bytes.toInt(); return }
            val to = position + bytes
            if (to > total) throw EOFException("the dump ends at $total, a record at $to")
            source.seek(to)
            start = to
            at = 0
            filled = 0
        }

        override fun close() = source.close()
    }
}
