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
    StoryKind.FAVORITES -> "Favorites"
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

/** App-private, never shared storage. It has keys, dates, kinds and the title of a theme or group; no photo and no name of a person. */
class StoryChoicesFile(private val file: File) {
    companion object {
        fun inFilesDir(filesDir: File) = StoryChoicesFile(filesDir.resolve("stories/left-out-v1.txt"))
    }

    fun read(): StoryChoices = if (file.exists()) StoryChoicesCodec.decode(file.readText()) else StoryChoices()

    /** The earlier file stays when this fails. */
    fun write(choices: StoryChoices) {
        val folder = file.absoluteFile.parentFile!!
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create ${folder.path}")
        val next = File.createTempFile(".left-out-", ".tmp", folder)
        try {
            next.outputStream().use { it.write(StoryChoicesCodec.encode(choices).toByteArray()); it.fd.sync() }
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

    fun encode(choices: StoryChoices): String = buildString {
        append(HEADER).append('\n')
        for (one in choices.all) append(when (one) {
            is StoryChoice.Person -> "person\t${one.key.packed()}"
            is StoryChoice.Day -> "day\t${one.date}"
            is StoryChoice.Kind -> "kind\t${one.kind.name}"
            is StoryChoice.Story -> "story\t${one.key.packed()}\t${one.title.packed()}"
        }).append('\n')
        append("end\t").append(choices.all.size).append('\n')
    }

    fun decode(text: String): StoryChoices {
        val lines = text.removeSuffix("\n").split('\n')
        require(lines.first() == HEADER) { "Unknown header" }
        val all = lines.subList(1, lines.size - 1).mapIndexed { at, line ->
            val fields = line.split('\t')
            fun field(index: Int) = requireNotNull(fields.getOrNull(index)) { "Field $index is missing in line ${at + 2}" }
            when (fields[0]) {
                "person" -> StoryChoice.Person(field(1).unpacked())
                "day" -> StoryChoice.Day(LocalDate.parse(field(1)))
                "kind" -> StoryChoice.Kind(StoryKind.valueOf(field(1)))
                "story" -> StoryChoice.Story(field(1).unpacked(), field(2).unpacked())
                else -> throw IllegalArgumentException("Unknown entry in line ${at + 2}")
            }
        }
        require(lines.last() == "end\t${all.size}") { "The end says something else than ${all.size} entries" }
        return StoryChoices(all)
    }
}

/**
 * The one place that holds, reads and writes the choices. [state] is what the file says: it changes only
 * after a write succeeded. Every function that reads or writes blocks: never on the main thread. [file]
 * null keeps everything in memory (tests that are about something else).
 */
class StoryChoicesHolder(private val file: StoryChoicesFile?, private val log: (String, Throwable) -> Unit = { _, _ -> }) {
    private val lock = Any()
    private val held = MutableStateFlow<StoryChoicesRead>(
        if (file == null) StoryChoicesRead.Ready(StoryChoices()) else StoryChoicesRead.NotYet)
    val state: StateFlow<StoryChoicesRead> = held.asStateFlow()

    /** The last change in People that touched the choices, for its Undo. */
    private class Taken(val undoId: String, val before: Set<String>, val after: Set<String>)
    private var taken: Taken? = null

    fun load() { synchronized(lock) { if (held.value !is StoryChoicesRead.Ready) current() } }

    private fun current(): StoryChoices? = (held.value as? StoryChoicesRead.Ready)?.choices ?: try {
        checkNotNull(file).read().also { held.value = StoryChoicesRead.Ready(it) }
    } catch (error: Exception) {
        log("What is left out of Stories cannot be read; the file is kept", error)
        held.value = StoryChoicesRead.Unreadable(error)
        null
    }

    /** False when the file cannot be read or written; then nothing changed. */
    fun change(edit: (StoryChoices) -> StoryChoices): Boolean = synchronized(lock) {
        val now = current() ?: return false
        val next = edit(now)
        if (next == now) return true
        try {
            file?.write(next)
            held.value = StoryChoicesRead.Ready(next)
            true
        } catch (error: Exception) {
            log("What is left out of Stories cannot be saved", error)
            false
        }
    }

    /**
     * A change in People was accepted: [before] and [after] are who had a name. Whoever was joined with
     * somebody who is left out is left out now too; whoever is gone is forgotten, and a new name starts
     * fresh, also under a key that was used before. [undoId] is the change's Undo, if it has one.
     */
    fun afterReview(before: Set<String>, after: Set<String>, source: String?, target: String?, undoId: String?): Unit = synchronized(lock) {
        taken = null
        val gone = before - after
        val new = after - before
        if (gone.isEmpty() && new.isEmpty()) return
        val had = current()?.people.orEmpty()
        val has = (had - gone - new).let { if (source != null && source in had && target != null && target in after) it + target else it }
        if (has == had) return
        if (undoId != null) taken = Taken(undoId, had, has)
        change { it.withPeople(has) }
        Unit
    }

    /** The Undo [undoId] of such a change was accepted. A choice made in between stays as it was made. */
    fun afterReviewUndo(undoId: String): Unit = synchronized(lock) {
        val last = taken?.takeIf { it.undoId == undoId }
        taken = null
        if (last != null) change { now -> now.withPeople(now.people - (last.after - last.before) + (last.before - last.after)) }
        Unit
    }

    private fun StoryChoices.withPeople(people: Set<String>) = StoryChoices(
        all.filter { it !is StoryChoice.Person || it.key in people } + (people - this.people).sorted().map(StoryChoice::Person))
}
