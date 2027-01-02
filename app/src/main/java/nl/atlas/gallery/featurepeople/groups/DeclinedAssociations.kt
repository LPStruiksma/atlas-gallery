package nl.atlas.gallery.featurepeople.groups

import java.io.File
import java.io.IOException
import java.util.Base64

/**
 * PEOPLE-GROUPS-2 (#2548): the associations the owner said no to, per person, so that Atlas does not offer
 * them again. Folded words, app-private, beside the associations themselves. Losing it costs one
 * more question, so a file that cannot be read is logged and started again.
 *
 * Every function blocks: never on the main thread. [file] null keeps it in memory.
 */
class DeclinedAssociations(private val file: File?, private val log: (String, Throwable) -> Unit = { _, _ -> }) {
    /** [before]: what the people of the last change in People had said no to, for its Undo [undoId]. */
    private data class Held(val of: Map<String, Set<String>> = emptyMap(), val undoId: String? = null,
                            val before: Map<String, Set<String>> = emptyMap())
    private var held: Held? = null

    @Synchronized fun of(person: String): Set<String> = current().of[person].orEmpty()

    @Synchronized fun add(person: String, labels: Collection<String>) {
        val next = of(person) + labels.map(::groupLabelKey)
        if (next != of(person)) write(current().let { it.copy(of = it.of + (person to next)) })
    }

    /**
     * After a change in People: [gone] have no name any more, [new] have one, maybe under a key that was
     * used before. A no goes along into the person somebody is [merged] with. [undoId] is the change's Undo.
     */
    @Synchronized fun follow(gone: Set<String>, new: Set<String>, merged: PersonGroupLifecycle.Merge?, undoId: String?) {
        val was = current()
        val target = merged?.takeIf { it.sourceKey in gone && it.targetKey !in gone }
        val moved = target?.let { was.of[it.sourceKey] }.orEmpty()
        val next = was.of - gone - new + (if (moved.isEmpty()) emptyMap()
            else mapOf(target!!.targetKey to was.of[target.targetKey].orEmpty() + moved))
        if (next == was.of) return
        val touched = (was.of.keys + next.keys).filter { was.of[it] != next[it] }
        write(if (undoId == null) Held(next) else Held(next, undoId, touched.associateWith { was.of[it].orEmpty() }))
    }

    /** Undo of the change [undoId]: everybody has their own no again, beside what was said since. [names] is who has a name now. */
    @Synchronized fun undo(undoId: String, names: Set<String>) {
        val now = current()
        if (now.undoId != undoId) return
        val known = now.before.values.flatten().toSet()
        write(Held((now.of + now.before.mapValues { (person, labels) -> labels + (now.of[person].orEmpty() - known) })
            .filter { (person, labels) -> person in names && labels.isNotEmpty() }))
    }

    private fun current(): Held = held ?: (try {
        file?.takeIf { it.exists() }?.readLines()?.let(::decode) ?: Held()
    } catch (error: Exception) {
        log("The declined associations cannot be read; Atlas may ask again", error)
        Held()
    }).also { held = it }

    private fun write(next: Held) {
        held = next
        if (file == null) return
        val part = File(file.path + ".part")
        try {
            file.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Cannot create ${it.path}") }
            part.writeText(encode(next))
            if (!part.renameTo(file)) throw IOException("Cannot replace ${file.path}")
        } catch (error: Exception) {
            log("The declined associations cannot be saved; Atlas may ask again after a restart", error)
        } finally { part.delete() }
    }

    companion object {
        private const val HEADER = "atlas-association-declined-v1"
        fun inFilesDir(filesDir: File, log: (String, Throwable) -> Unit) =
            DeclinedAssociations(filesDir.resolve("people/association-declined-v1.txt"), log)

        /** "no" and "undo" lines: a person and their labels; "last": the change that the "undo" lines belong to. */
        private fun encode(held: Held): String = (listOf(HEADER) + held.of.lines("no") +
            listOfNotNull(held.undoId?.let { "last\t" + token(it) }) + held.before.lines("undo")).joinToString("\n", postfix = "\n")

        private fun Map<String, Set<String>>.lines(kind: String) = toSortedMap().map { (person, labels) ->
            (listOf(kind, token(person)) + labels.sorted().map(::token)).joinToString("\t")
        }

        private fun decode(lines: List<String>): Held {
            require(lines.firstOrNull() == HEADER) { "Unsupported header: ${lines.firstOrNull()}" }
            val read = lines.drop(1).filter { it.isNotEmpty() }.map { line ->
                line.substringBefore('\t') to line.split('\t').drop(1).map { String(Base64.getUrlDecoder().decode(it)) }
            }
            fun people(kind: String) = read.filter { it.first == kind }.associate { (_, words) -> words.first() to words.drop(1).toSet() }
            return Held(people("no"), read.firstOrNull { it.first == "last" }?.second?.single(), people("undo"))
        }

        private fun token(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
    }
}
