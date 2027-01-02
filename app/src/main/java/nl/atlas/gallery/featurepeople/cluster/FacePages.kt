package nl.atlas.gallery.featurepeople.cluster

import nl.atlas.gallery.featureface.NativeFaceObservationId

/**
 * #2736: something about some of the faces, as the answers of the owner and grouping have it. Undo holds the state
 * before each of the last answers, and an answer is about a few faces of 150,000, so a copy has the pages of the map
 * it was made of until one of the two changes what is in them. An entry is two references: a java.util.HashMap spends
 * a 32-byte node on it, and did so again for every answer.
 *
 * Whoever makes one fills it. Once others have it, it is only read, or copied; both from any thread.
 */
internal abstract class FacePages<V : Any> protected constructor(
    private var pages: Array<Page>, private var count: Int
) : AbstractMap<NativeFaceObservationId, V>() {
    internal class Page(
        /** The keys and not their texts: a key made of a text is checked again. */
        @JvmField val keys: Array<NativeFaceObservationId?>,
        @JvmField val values: Array<Any?>
    ) {
        constructor(slots: Int) : this(arrayOfNulls(slots), arrayOfNulls(slots))
        fun copy() = Page(keys.copyOf(), values.copyOf())
    }

    protected constructor(expected: Int) : this(empty(slotsFor(expected)), 0)
    protected constructor(other: FacePages<V>) : this(other.pages.copyOf(), other.count) {
        mine.fill(false)
        other.mine = BooleanArray(other.pages.size)
    }

    /** The pages that no other map has. */
    private var mine = BooleanArray(pages.size) { true }

    /** What is kept of [value], and [unpack] gives it back. */
    protected abstract fun pack(value: V): Any
    protected abstract fun unpack(kept: Any): V

    override val size: Int get() = count
    internal val slots: Int get() = pages.size * pages[0].keys.size

    internal fun keyAt(slot: Int): NativeFaceObservationId? = pages[slot ushr BITS].keys[slot and LOW]
    internal fun keptAt(slot: Int): Any? = pages[slot ushr BITS].values[slot and LOW]

    private fun put(slot: Int, key: NativeFaceObservationId?, value: Any?) {
        val page = slot ushr BITS
        if (!mine[page]) {
            pages[page] = pages[page].copy()
            mine[page] = true
        }
        pages[page].keys[slot and LOW] = key
        pages[page].values[slot and LOW] = value
    }

    private fun homeOf(face: NativeFaceObservationId): Int = spread(face.localHex.hashCode()) and (slots - 1)

    /** The slot of [face], or the free one where it belongs. */
    private fun slotOf(face: NativeFaceObservationId): Int {
        val mask = slots - 1
        var i = homeOf(face)
        while (true) {
            val key = keyAt(i) ?: return i
            if (key == face) return i
            i = (i + 1) and mask
        }
    }

    override fun get(key: NativeFaceObservationId): V? = keptAt(slotOf(key))?.let(::unpack)
    override fun containsKey(key: NativeFaceObservationId): Boolean = keyAt(slotOf(key)) != null

    operator fun set(face: NativeFaceObservationId, value: V) {
        if (slotsFor(count + 1) > slots) resize(slotsFor(count + 1))
        val at = slotOf(face)
        val kept = pack(value)
        if (keptAt(at) == kept) return
        if (keyAt(at) == null) count++
        put(at, keyAt(at) ?: face, kept)
    }

    /** Takes [face] out; what it had, or null when it was not in here. */
    fun remove(face: NativeFaceObservationId): V? {
        val mask = slots - 1
        var hole = slotOf(face)
        val had = keptAt(hole) ?: return null
        count--
        // Close the gap: a later face that had to step past it moves back.
        var i = hole
        while (true) {
            while (true) {
                i = (i + 1) and mask
                val next = keyAt(i)
                if (next == null) {
                    put(hole, null, null)
                    return unpack(had)
                }
                if (((i - homeOf(next)) and mask) >= ((i - hole) and mask)) break
            }
            put(hole, keyAt(i), keptAt(i))
            hole = i
        }
    }

    private fun resize(size: Int) {
        val before = pages
        pages = empty(size)
        mine = BooleanArray(pages.size) { true }
        for (page in before) for (i in page.keys.indices) page.keys[i]?.let { put(slotOf(it), it, page.values[i]) }
    }

    /** From here on a key is the text that the face itself has, where [faces] has that face. */
    fun shareKeysWith(faces: Map<NativeFaceObservationId, FaceEmbedding>) {
        for (slot in 0 until slots) {
            val own = faces[keyAt(slot) ?: continue]?.observation ?: continue
            if (own.localHex !== keyAt(slot)?.localHex) put(slot, own, keptAt(slot))
        }
    }

    /** Each face that [other] does not have, or has with another value. What the two share is not gone through. */
    inline fun eachOtherThan(other: Map<NativeFaceObservationId, V>, block: (NativeFaceObservationId, V) -> Unit) {
        var slot = 0
        while (slot < slots) {
            if (slot and LOW == 0 && sharesPage(slot, other)) { slot += LOW + 1; continue }
            keyAt(slot)?.let { face ->
                val value = valueAt(slot)
                if (other[face] != value) block(face, value)
            }
            slot++
        }
    }

    internal fun valueAt(slot: Int): V = unpack(keptAt(slot)!!)
    internal fun sharesPage(slot: Int, other: Map<NativeFaceObservationId, V>): Boolean =
        other is FacePages<V> && other.pages.size == pages.size && other.pages[slot ushr BITS] === pages[slot ushr BITS]

    private inner class Slots<T>(private val of: (Int) -> T) : Iterator<T> {
        private var at = -1
        init { step() }
        private fun step() { do at++ while (at < slots && keyAt(at) == null) }
        override fun hasNext(): Boolean = at < slots
        override fun next(): T {
            if (!hasNext()) throw NoSuchElementException()
            return of(at).also { step() }
        }
    }

    override val keys: Set<NativeFaceObservationId> = object : AbstractSet<NativeFaceObservationId>() {
        override val size: Int get() = count
        override fun contains(element: NativeFaceObservationId): Boolean = containsKey(element)
        override fun iterator(): Iterator<NativeFaceObservationId> = Slots { keyAt(it)!! }
    }

    override val values: Collection<V> = object : AbstractCollection<V>() {
        override val size: Int get() = count
        override fun iterator(): Iterator<V> = Slots(::valueAt)
    }

    override val entries: Set<Map.Entry<NativeFaceObservationId, V>> =
        object : AbstractSet<Map.Entry<NativeFaceObservationId, V>>() {
            override val size: Int get() = count
            override fun iterator(): Iterator<Map.Entry<NativeFaceObservationId, V>> = Slots {
                java.util.AbstractMap.SimpleImmutableEntry(keyAt(it)!!, valueAt(it))
            }
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Map<*, *> || other.size != count) return false
        @Suppress("UNCHECKED_CAST")
        eachOtherThan(other as Map<NativeFaceObservationId, V>) { _, _ -> return false }
        return true
    }
    override fun hashCode(): Int = super.hashCode()

    companion object {
        private const val BITS = 8
        internal const val LOW = (1 shl BITS) - 1

        /** Few slots are one small page, and more are pages of [LOW] + 1. */
        private fun empty(slots: Int): Array<Page> =
            Array(maxOf(1, slots ushr BITS)) { Page(minOf(slots, LOW + 1)) }
    }
}

/** Who each confirmed face is ([ClusterReviewFacts.confirmed]). */
internal class ConfirmedFaces : FacePages<PersonKey> {
    constructor(expected: Int = 0) : super(expected)
    private constructor(other: ConfirmedFaces) : super(other)

    // The text and not the key: a key in here is an object of its own.
    override fun pack(value: PersonKey): Any = value.value
    override fun unpack(kept: Any): PersonKey = PersonKey(kept as String)

    /** The faces of [person]. */
    fun of(person: PersonKey): Set<NativeFaceObservationId> {
        val found = HashSet<NativeFaceObservationId>()
        for (slot in 0 until slots) if (keptAt(slot) == person.value) found += keyAt(slot)!!
        return found
    }

    companion object {
        /** [faces] itself when it is such a map, and else one with them, and with one text per person. */
        fun of(faces: Map<NativeFaceObservationId, PersonKey>): ConfirmedFaces = faces as? ConfirmedFaces ?: run {
            val people = HashMap<String, String>()
            ConfirmedFaces(faces.size).also {
                for ((face, person) in faces) it[face] = PersonKey(people.getOrPut(person.value) { person.value })
            }
        }

        /** One of its own with [faces], to be changed. */
        fun copyOf(faces: Map<NativeFaceObservationId, PersonKey>): ConfirmedFaces =
            if (faces is ConfirmedFaces) ConfirmedFaces(faces) else of(faces)
    }
}

/** Every confirmed face with its person, without an object for either. */
internal inline fun Map<NativeFaceObservationId, PersonKey>.eachFace(block: (NativeFaceObservationId, PersonKey) -> Unit) {
    val faces = ConfirmedFaces.of(this)
    for (slot in 0 until faces.slots) faces.keyAt(slot)?.let { block(it, faces.valueAt(slot)) }
}

/** The person each face is shown with that nobody confirmed ([FaceClusterState.matched]). */
internal class MatchedFaces : FacePages<PersonMatch> {
    constructor(expected: Int = 0) : super(expected)
    private constructor(other: MatchedFaces) : super(other)

    override fun pack(value: PersonMatch): Any = value
    override fun unpack(kept: Any): PersonMatch = kept as PersonMatch

    companion object {
        /** [faces] itself when it is such a map, and else one with them. */
        fun of(faces: Map<NativeFaceObservationId, PersonMatch>): MatchedFaces = faces as? MatchedFaces
            ?: MatchedFaces(faces.size).also { for ((face, match) in faces) it[face] = match }

        /** One of its own with [faces], to be changed. */
        fun copyOf(faces: Map<NativeFaceObservationId, PersonMatch>): MatchedFaces =
            if (faces is MatchedFaces) MatchedFaces(faces) else of(faces)
    }
}
