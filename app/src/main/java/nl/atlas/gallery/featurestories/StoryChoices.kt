package nl.atlas.gallery.featurestories

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/*
 * STORY-4 (#2555): what the owner left out of Stories. It is about the stories Atlas suggests, never
 * about a photo itself: Pictures, albums, People and the owner's own stories stay as they are.
 */

sealed interface StoryChoice {
    /** Somebody in People, by their key: the name is not kept here. */
    data class Person(val key: String) : StoryChoice
    data class Day(val date: LocalDate) : StoryChoice
    data class Kind(val kind: StoryKind) : StoryChoice
    /** One theme or one group, which is called by its own title. */
    data class Story(val key: String, val title: String) : StoryChoice
}

/** Everything that is left out, the latest last. */
data class StoryChoices(val all: List<StoryChoice> = emptyList()) {
    val people: Set<String> = all.filterIsInstance<StoryChoice.Person>().mapTo(HashSet()) { it.key }
    val days: Set<LocalDate> = all.filterIsInstance<StoryChoice.Day>().mapTo(HashSet()) { it.date }
    private val kinds = all.filterIsInstance<StoryChoice.Kind>().mapTo(HashSet()) { it.kind }
    private val stories = all.filterIsInstance<StoryChoice.Story>().mapTo(HashSet()) { it.key }

    operator fun plus(one: StoryChoice): StoryChoices = StoryChoices(all.filterNot { it.same(one) } + one)
    operator fun minus(one: StoryChoice): StoryChoices = StoryChoices(all.filterNot { it.same(one) })

    /** A theme or a group can have another title by now. */
    private fun StoryChoice.same(other: StoryChoice) =
        if (this is StoryChoice.Story && other is StoryChoice.Story) key == other.key else this == other

    /** Whether [card], a story about [about], may be on the page; which photos it has is not looked at. */
    fun allows(card: StoryCard, about: Set<String> = emptySet()): Boolean = card.kind == StoryKind.MANUAL ||
        card.kind !in kinds && card.key !in stories && about.none { it in people }
}

/** What a kind of story is called where it is left out; null for a kind that is left out by its own title, or not at all. */
internal val StoryKind.choiceName: String? get() = when (this) {
    StoryKind.ON_THIS_DAY -> "On this day"
    StoryKind.LAST_MONTH -> "Last month"
    StoryKind.FAVORITES -> "Favourites"
    StoryKind.TRIP -> "Trips"
    StoryKind.PERSON_YEARS -> "One person through the years"
    StoryKind.TABLE_YEARS -> "Gatherings that come back"
    StoryKind.THIS_WEEK -> "This week in earlier years"
    StoryKind.SEASON -> "Earlier seasons"
    StoryKind.YEAR -> "Whole years"
    StoryKind.BIG_DAY -> "Days with many photos"
    StoryKind.PLACE -> "Places you went back to"
    StoryKind.TIME_OF_DAY -> "Early mornings and late nights"
    StoryKind.VIDEOS -> "Stories of videos"
    StoryKind.PAIR -> "Two people together"
    StoryKind.TOGETHER -> "Everybody together"
    StoryKind.SOMEBODY_NEW -> "Somebody’s first photos"
    StoryKind.BIRTHDAY -> "Birthdays"
    StoryKind.THEME, StoryKind.GROUP, StoryKind.MANUAL -> null
}

private val DAY = DateTimeFormatter.ofPattern("d\u00A0MMMM yyyy", Locale.UK)

/** What a choice is called; [nameOf] is null for somebody who is not in People now. */
internal fun StoryChoice.label(nameOf: (String) -> String?): String? = when (this) {
    is StoryChoice.Person -> nameOf(key)
    is StoryChoice.Day -> date.format(DAY)
    is StoryChoice.Kind -> kind.choiceName
    is StoryChoice.Story -> title
}

/** A story about more people than this is about all of them, not about one. */
private const val PEOPLE_BY_NAME = 4

/** What can be left out because of [card]: who it is about, the [day] on screen, and its kind. */
internal fun storyChoicesFor(card: StoryCard, about: Set<String>, day: LocalDate?): List<StoryChoice> =
    if (card.kind == StoryKind.MANUAL) emptyList() else buildList {
        if (about.size <= PEOPLE_BY_NAME) about.sorted().forEach { add(StoryChoice.Person(it)) }
        day?.let { add(StoryChoice.Day(it)) }
        add(if (card.kind.choiceName == null) StoryChoice.Story(card.key, card.title) else StoryChoice.Kind(card.kind))
    }

/** One row: what is left out, or can be, under the name it has now. */
class StoryChoiceRow(val choice: StoryChoice, val label: String)

/** What the page needs of the choices; the host behind it keeps them. */
interface StoryChoicesOnPage {
    /** Null while it is not known; empty when nothing is left out. */
    val leftOut: List<StoryChoiceRow>?
    /** [shown] is the photo of an open story. */
    fun offered(card: StoryCard, shown: StoryMedia?): List<StoryChoiceRow>
    /** Both return false when it could not be kept: then nothing changed. */
    suspend fun leaveOut(choice: StoryChoice): Boolean
    suspend fun bringBack(choice: StoryChoice): Boolean
}

/** What is known of the choices. */
sealed interface StoryChoicesRead {
    data object NotYet : StoryChoicesRead
    data class Ready(val choices: StoryChoices) : StoryChoicesRead
    /** The file is there and is kept as it is. */
    data class Unreadable(val error: Exception) : StoryChoicesRead
}

/**
 * What one change in People (two groups joined, a name taken away or given) does to who is left out.
 * [gone] and [new] are whose names go and come: the names say whether the change was made. [out] is
 * left out no longer, [added] is from now on.
 */
internal data class StoryPeopleMove(val undoId: String?, val gone: Set<String>, val new: Set<String>,
                                    val out: Set<String>, val added: Set<String>) {
    fun made(names: Set<String>): Boolean = names.containsAll(new) && gone.none { it in names }
}

/** All of the file. [open] is a change in People that is being made, [done] the last one that was, for its Undo. */
internal data class StoryChoicesKept(val choices: StoryChoices = StoryChoices(), val done: StoryPeopleMove? = null,
                                     val open: StoryPeopleMove? = null)

/** App-private, never shared storage. It has keys, dates, kinds and the title of a theme or group; no photo and no name of a person. */
class StoryChoicesFile(private val file: File) {
    companion object {
        fun inFilesDir(filesDir: File) = StoryChoicesFile(filesDir.resolve("stories/left-out-v1.txt"))
    }

    internal fun read(): StoryChoicesKept = if (file.exists()) StoryChoicesCodec.decode(file.readText()) else StoryChoicesKept()

    /** The earlier file stays when this fails. */
    internal fun write(kept: StoryChoicesKept) {
        val folder = file.absoluteFile.parentFile!!
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create ${folder.path}")
        val next = File.createTempFile(".left-out-", ".tmp", folder)
        try {
            next.outputStream().use { it.write(StoryChoicesCodec.encode(kept).toByteArray()); it.fd.sync() }
            try {
                Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            next.delete()
        }
    }
}

/** Strict: a damaged file is an error, never "nothing is left out". */
internal object StoryChoicesCodec {
    private const val HEADER = "atlas-stories-left-out-v1"

    private fun String.packed() = Base64.getUrlEncoder().withoutPadding().encodeToString(toByteArray())
    private fun String.unpacked() = String(Base64.getUrlDecoder().decode(this))
    private fun Set<String>.packed() = sorted().joinToString(",") { it.packed() }
    private fun String.unpackedSet() = if (isEmpty()) emptySet() else split(',').mapTo(LinkedHashSet()) { it.unpacked() }

    fun encode(kept: StoryChoicesKept): String = buildString {
        fun move(what: String, one: StoryPeopleMove?) = one?.run {
            append("$what\t${undoId.orEmpty().packed()}\t${gone.packed()}\t${new.packed()}\t${out.packed()}\t${added.packed()}\n")
        }
        append(HEADER).append('\n')
        move("done", kept.done)
        move("open", kept.open)
        for (one in kept.choices.all) append(when (one) {
            is StoryChoice.Person -> "person\t${one.key.packed()}"
            is StoryChoice.Day -> "day\t${one.date}"
            is StoryChoice.Kind -> "kind\t${one.kind.name}"
            is StoryChoice.Story -> "story\t${one.key.packed()}\t${one.title.packed()}"
        }).append('\n')
        append("end\t").append(kept.choices.all.size + listOfNotNull(kept.done, kept.open).size).append('\n')
    }

    fun decode(text: String): StoryChoicesKept {
        val lines = text.removeSuffix("\n").split('\n')
        require(lines.first() == HEADER) { "Unknown header" }
        val moves = HashMap<String, StoryPeopleMove>()
        val all = ArrayList<StoryChoice>()
        lines.subList(1, lines.size - 1).forEachIndexed { at, line ->
            val fields = line.split('\t')
            fun field(index: Int) = requireNotNull(fields.getOrNull(index)) { "Field $index is missing in line ${at + 2}" }
            when (fields[0]) {
                "done", "open" -> moves[fields[0]] = StoryPeopleMove(field(1).unpacked().ifEmpty { null },
                    field(2).unpackedSet(), field(3).unpackedSet(), field(4).unpackedSet(), field(5).unpackedSet())
                "person" -> all += StoryChoice.Person(field(1).unpacked())
                "day" -> all += StoryChoice.Day(LocalDate.parse(field(1)))
                "kind" -> all += StoryChoice.Kind(StoryKind.valueOf(field(1)))
                "story" -> all += StoryChoice.Story(field(1).unpacked(), field(2).unpacked())
                else -> throw IllegalArgumentException("Unknown entry in line ${at + 2}")
            }
        }
        val entries = all.size + moves.size
        require(lines.last() == "end\t$entries") { "The end says something else than $entries entries" }
        return StoryChoicesKept(StoryChoices(all), moves["done"], moves["open"])
    }
}

/**
 * The one place that holds, reads and writes the choices. Every function that reads or writes blocks:
 * never on the main thread. [file] null keeps everything in memory (tests that are about something else).
 */
class StoryChoicesHolder(private val file: StoryChoicesFile?, private val log: (String, Throwable) -> Unit = { _, _ -> }) {
    private val lock = Any()
    private val held = MutableStateFlow<StoryChoicesRead>(
        if (file == null) StoryChoicesRead.Ready(StoryChoices()) else StoryChoicesRead.NotYet)
    val state: StateFlow<StoryChoicesRead> = held.asStateFlow()

    private var kept = StoryChoicesKept()
    /** The file does not have [kept] yet, because it could not be written. */
    private var behind = false

    fun load() { synchronized(lock) { if (held.value !is StoryChoicesRead.Ready) current() } }

    private fun current(): StoryChoices? = (held.value as? StoryChoicesRead.Ready)?.choices ?: try {
        checkNotNull(file).read().also { kept = it; held.value = StoryChoicesRead.Ready(it.choices) }.choices
    } catch (error: Exception) {
        log("What is left out of Stories cannot be read; the file is kept", error)
        held.value = StoryChoicesRead.Unreadable(error)
        null
    }

    private fun write(next: StoryChoicesKept) {
        file?.write(next)
        kept = next
        behind = false
    }

    /** False when the file cannot be read or written; then nothing changed. */
    fun change(edit: (StoryChoices) -> StoryChoices): Boolean = synchronized(lock) {
        val now = current() ?: return false
        val next = edit(now)
        if (next == now) return true
        try {
            write(kept.copy(choices = next))
            held.value = StoryChoicesRead.Ready(next)
            true
        } catch (error: Exception) {
            log("What is left out of Stories cannot be saved", error)
            false
        }
    }

    /**
     * A change in People is about to be made: [before] and [after] are who has a name. Whoever is joined
     * with somebody who is left out will be left out too; whoever goes is forgotten, and a new name starts
     * fresh, also under a key that was used before. [undoId] is the change's Undo, if it has one. This is
     * written down first and [settle] does it, so that nobody comes back into Stories because Atlas was
     * closed in between. People does not wait for it: a file that cannot be written stops no change there.
     */
    fun beforeReview(before: Set<String>, after: Set<String>, source: String?, target: String?, undoId: String?) =
        prepare(before, after, undoId) { had ->
            (had - (before - after) - (after - before))
                .let { if (source != null && source in had && target != null && target in after) it + target else it }
        }

    /** As [beforeReview], for the Undo [undoId] of such a change. A choice made in between stays as it was made. */
    fun beforeReviewUndo(undoId: String, before: Set<String>, after: Set<String>) = prepare(before, after, null) { had ->
        val last = kept.done?.takeIf { it.undoId == undoId }
        had - last?.added.orEmpty() + last?.out.orEmpty() - (before - after)
    }

    private inline fun prepare(before: Set<String>, after: Set<String>, undoId: String?, plan: (Set<String>) -> Set<String>) {
        if (before == after) return
        synchronized(lock) {
            settle(before)
            val had = current()?.people ?: return
            val has = plan(had)
            if (has == had) return
            val next = kept.copy(open = StoryPeopleMove(undoId, before - after, after - before, had - has, has - had))
            try { write(next) } catch (error: Exception) {
                log("What a change in People does to Stories cannot be written down yet", error)
                kept = next
                behind = true
            }
        }
    }

    /**
     * [names] is who has a name now. What is left out follows the last change in People, if that was made:
     * right after it, and the next time People is read when Atlas was closed in between.
     */
    fun settle(names: Set<String>) {
        synchronized(lock) {
            if (held.value is StoryChoicesRead.NotYet) current()
            val now = (held.value as? StoryChoicesRead.Ready)?.choices ?: return
            val open = kept.open
            if (open == null && !behind) return
            val next = if (open == null || !open.made(names)) kept.copy(open = null) else StoryChoicesKept(
                now.withPeople(now.people - open.out + open.added), done = open.takeIf { it.undoId != null })
            try { write(next) } catch (error: Exception) {
                log("What is left out of Stories did not follow a change in People on disk yet", error)
                // In Atlas it did. The file still has the change as open, until a write succeeds.
                kept = next
                behind = true
            }
            held.value = StoryChoicesRead.Ready(next.choices)
        }
    }

    private fun StoryChoices.withPeople(people: Set<String>) = if (people == this.people) this else StoryChoices(
        all.filter { it !is StoryChoice.Person || it.key in people } + (people - this.people).sorted().map(StoryChoice::Person))
}
