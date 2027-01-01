package nl.atlas.gallery.featurepeople.groups

import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * What one change in People (a merge, a name removed or given) does to the labels. [gone] and [new] are
 * the people it takes away and adds: the names themselves say whether the change was committed.
 * [before] and [after] hold only the people whose labels differ; no labels means not there.
 */
internal data class PersonGroupMove(val undoId: String?, val gone: Set<String>, val new: Set<String>,
                                    val before: Map<String, PersonGroups>, val after: Map<String, PersonGroups>) {
    val people: Set<String> get() = before.keys + after.keys

    fun committed(names: Set<String>): Boolean = names.containsAll(new) && gone.none { it in names }

    /** Labels that are no longer as they were before the change were moved already, or typed since. */
    fun applyTo(state: PersonGroupState): PersonGroupState = people.fold(state) { labels, person ->
        if (labels.members[person] == before[person]) labels.edit(person, after[person] ?: PersonGroups()).after else labels
    }
}

/** [open] is a change that is being made, [done] the last one that was, for its Undo. */
internal data class PersonGroupJournal(val done: PersonGroupMove? = null, val open: PersonGroupMove? = null)

/**
 * PEOPLE-GROUPS (#1756): the names and the labels are two files, so a change of both is written down
 * here before the names change. After a crash or a full disk the labels still follow, and Undo still
 * knows whose they were. Beside the labels in private storage; keys and labels only.
 */
internal class PersonGroupJournalFile(private val file: File) {
    fun read(): PersonGroupJournal =
        if (file.exists()) decode(file.readText(StandardCharsets.UTF_8)) else PersonGroupJournal()

    fun write(journal: PersonGroupJournal) {
        if (journal != PersonGroupJournal()) writeWhole(file, encode(journal))
        else if (file.exists() && !file.delete()) throw java.io.IOException("Cannot delete ${file.path}")
    }

    internal companion object {
        private const val HEADER = "atlas-person-groups-journal-v1"
        private const val END = "end"
        private const val NONE = "-"

        fun encode(journal: PersonGroupJournal): String = listOfNotNull(HEADER, journal.done?.let { line("done", it) },
            journal.open?.let { line("open", it) }, END).joinToString("\n", postfix = "\n")

        private fun line(kind: String, move: PersonGroupMove) = listOf(kind, move.undoId?.let(::token) ?: NONE,
            people(move.gone), people(move.new), token(PersonGroupCodec.encode(PersonGroupState(move.before))),
            token(PersonGroupCodec.encode(PersonGroupState(move.after)))).joinToString("\t")

        fun decode(text: String): PersonGroupJournal {
            val lines = text.removeSuffix("\n").split('\n')
            require(lines.first() == HEADER) { "Unsupported person-group journal header" }
            require(lines.last() == END) { "Missing person-group journal end" }
            val moves = lines.drop(1).dropLast(1).associate { line ->
                val fields = line.split('\t')
                require(fields.size == 6 && (fields[0] == "done" || fields[0] == "open")) { "Invalid person-group journal entry" }
                fields[0] to PersonGroupMove(fields[1].takeIf { it != NONE }?.let(::untoken), people(fields[2]), people(fields[3]),
                    PersonGroupCodec.decode(untoken(fields[4])).members, PersonGroupCodec.decode(untoken(fields[5])).members)
            }
            return PersonGroupJournal(moves["done"], moves["open"])
        }

        private fun people(keys: Set<String>) = if (keys.isEmpty()) NONE else keys.sorted().joinToString(",", transform = ::token)
        private fun people(field: String) = if (field == NONE) emptySet() else field.split(',').mapTo(LinkedHashSet(), ::untoken)
        private fun token(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(StandardCharsets.UTF_8))
        private fun untoken(value: String) = String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)
    }
}
