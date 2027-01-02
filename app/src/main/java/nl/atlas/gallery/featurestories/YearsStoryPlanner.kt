package nl.atlas.gallery.featurestories

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * YEARS-1 (#586): the pure half of a named person's "Through the years" Story.
 *
 * The input is what the People index already knows about the photos of ONE named person: a face
 * the owner confirmed, or a face the engine added above its confidence floor. A face that is only
 * a question ("Same person?") is not a photo of this person and never gets here. No model, no
 * scan, and no guessed age: an age needs the birth date the owner typed.
 */
data class YearsCandidate(
    val uri: String,
    val takenAtMillis: Long,
    /** True for a face the owner confirmed, false for one the engine added above the floor. */
    val confirmed: Boolean,
    /** The stored best-shot face quality (0..1), or null when none was computed. */
    val quality: Float? = null,
    /** The face has fewer pixels than the best-shot size floor: used only when a year has nothing else. */
    val belowSizeFloor: Boolean = false,
    /** Where this person's face is, or null when it is not known: the photo is then shown whole. */
    val face: YearsFace? = null,
    /** Width divided by height as the photo is shown, or null when it is not known. */
    val aspect: Float? = null,
    val isVideo: Boolean = false,
    /** Hidden itself, or in a hidden album. */
    val isHidden: Boolean = false,
    val isTrashed: Boolean = false
)

/**
 * A face in its photo as the photo is shown: fractions of its width and height, 0..1. [eyes] are
 * null when they are not known: only the box then says where the face is.
 */
data class YearsFace(val left: Float, val top: Float, val right: Float, val bottom: Float,
                     val eyes: YearsEyes? = null) {
    init {
        require(listOf(left, top, right, bottom).all { it in 0f..1f } && left < right && top < bottom) {
            "Not a face box: $left,$top,$right,$bottom"
        }
    }
}

/** #2344: both eyes of a [YearsFace], in the same fractions; "right" is the person's own right eye. */
data class YearsEyes(val rightX: Float, val rightY: Float, val leftX: Float, val leftY: Float)

/** One photo of the Story. */
data class YearsFrame(
    val uri: String,
    val takenAtMillis: Long,
    val date: LocalDate,
    /** Whole years on [date]; null without a birth date, or when the photo is from before it. */
    val age: Int?,
    val face: YearsFace?,
    val aspect: Float?,
    /** The best shot of its year: the one the year strip shows. */
    val bestOfYear: Boolean
) {
    val year: Int get() = date.year
    /** "Age 9", "Under 1", or null when no age may be shown. The year is always shown. */
    val ageLabel: String? get() = age?.let { if (it < 1) "Under 1" else "Age $it" }
    /** What [YearsFaceAlignment] needs, or null when this photo can only be shown centred. */
    val alignable: YearsFaceAlignment.Photo? get() = face?.let { f ->
        aspect?.takeIf { it > 0f }?.let { YearsFaceAlignment.Photo(it, f) }
    }
}

/** One stop of the year strip: [first] is the index of the year's first frame. */
data class YearsStop(val year: Int, val first: Int, val count: Int, val best: YearsFrame)

/** The frames of an eligible person, oldest first. Never empty. */
data class YearsStory(val frames: List<YearsFrame>) {
    val stops: List<YearsStop> = frames.withIndex().groupBy { it.value.year }.map { (year, own) ->
        YearsStop(year, own.first().index, own.size, own.first { it.value.bestOfYear }.value)
    }

    /** "2018 to 2026". */
    val range: String get() = "${stops.first().year} to ${stops.last().year}"

    fun stopOf(index: Int): Int = stops.indexOfLast { it.first <= index }.coerceAtLeast(0)

    /**
     * Up to [max] photos spread over the whole Story, first and last included: the row on the person
     * page. One for each year once the years nearly fill it; a few years show more of each.
     */
    fun preview(max: Int): List<YearsFrame> {
        require(max >= 2)
        val from = if (stops.size >= max - 1) stops.map { it.best } else frames
        if (from.size <= max) return from
        return List(max) { from[(it * (from.size - 1) + (max - 1) / 2) / (max - 1)] }
    }
}

object YearsStoryPlanner {
    /** A Story is offered once two different years hold at least four photos each. */
    const val MIN_PHOTOS_PER_YEAR = 4
    const val MIN_YEARS = 2
    const val MAX_PHOTOS_PER_YEAR = 3
    private const val EARLIEST_BIRTH_YEAR = 1900

    /**
     * How many photos each year gives: more years, fewer of each, so that the Story stays a short
     * film (6 photos for two years, 16 for eight, one a year from nine years on).
     */
    fun photosPerYear(years: Int): Int = when {
        years <= 4 -> MAX_PHOTOS_PER_YEAR
        years <= 8 -> 2
        else -> 1
    }

    /**
     * The Story, or null when this person does not get one: hidden or ignored ([leftOut]), or
     * fewer than [MIN_YEARS] years with [MIN_PHOTOS_PER_YEAR] photos. Once a person qualifies, a
     * year with fewer photos is in it too, so no year they were photographed in is skipped.
     */
    fun plan(
        candidates: List<YearsCandidate>,
        zone: ZoneId,
        nowMillis: Long,
        birthDate: LocalDate? = null,
        leftOut: Boolean = false,
        checkpoint: () -> Unit = {}
    ): YearsStory? {
        if (leftOut) return null
        // One hidden or trashed copy keeps every copy of that photo out.
        val blocked = candidates.filter { it.isHidden || it.isTrashed }.mapTo(HashSet()) { it.uri }
        // One entry for each photo: several faces of one person in it count once, the best one wins.
        val best = HashMap<String, Dated>()
        candidates.forEachIndexed { index, c ->
            if ((index and 1023) == 0) checkpoint()
            if (c.isVideo || c.uri in blocked || !c.uri.startsWith("content://")) return@forEachIndexed
            if (c.takenAtMillis <= 0L || c.takenAtMillis > nowMillis) return@forEachIndexed
            val held = best[c.uri]
            if (held != null && byRank.compare(held.photo, c) <= 0) return@forEachIndexed
            best[c.uri] = Dated(c, Instant.ofEpochMilli(c.takenAtMillis).atZone(zone).toLocalDate())
        }
        val years = best.values.groupBy { it.date.year }.toSortedMap()
        if (years.count { it.value.size >= MIN_PHOTOS_PER_YEAR } < MIN_YEARS) return null
        checkpoint()
        val each = photosPerYear(years.size)
        return YearsStory(years.values.flatMap { own ->
            val ranked = own.sortedWith(compareBy(byRank) { it.photo })
            // The best shot of a day first: three shots of one burst are not three moments of a year.
            val days = ranked.distinctBy { it.date }
            val chosen = (days + (ranked - days.toSet())).take(each)
            chosen.sortedWith(compareBy({ it.photo.takenAtMillis }, { it.photo.uri })).map {
                YearsFrame(it.photo.uri, it.photo.takenAtMillis, it.date, ageOn(it.date, birthDate),
                    it.photo.face, it.photo.aspect, bestOfYear = it == ranked.first())
            }
        })
    }

    private data class Dated(val photo: YearsCandidate, val date: LocalDate)

    /** Whole years on [date]; null without a birth date or before it, never a negative age. */
    fun ageOn(date: LocalDate, birthDate: LocalDate?): Int? {
        if (birthDate == null || date.isBefore(birthDate)) return null
        // Somebody born on 29 February has their birthday on 1 March in other years, not a day early.
        val hadBirthday = date.monthValue > birthDate.monthValue ||
            date.monthValue == birthDate.monthValue && date.dayOfMonth >= birthDate.dayOfMonth
        return date.year - birthDate.year - if (hadBirthday) 0 else 1
    }

    /** What the owner may save as a birth date: a real day that is not still to come. */
    fun validBirthDate(date: LocalDate?, today: LocalDate): Boolean =
        date != null && !date.isAfter(today) && date.year >= EARLIEST_BIRTH_YEAR

    /**
     * Large enough faces first, then the best quality (none last), then confirmed before added,
     * then the earliest, then the URI, so that the same photos always give the same Story.
     */
    private val byRank: Comparator<YearsCandidate> = compareBy<YearsCandidate> { it.belowSizeFloor }
        .thenByDescending { it.quality ?: -1f }
        .thenByDescending { it.confirmed }
        .thenBy { it.takenAtMillis }
        .thenBy { it.uri }
}
