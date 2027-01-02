package nl.atlas.gallery.featurecuration

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.ceil

/**
 * #663: plain words for the clean-up screens (Photo DNA and Declutter), in
 * the tone of Samsung Gallery's own clean-up ("2 duplicates", "1 KB"). Pure
 * strings only: no matching, keeper or Trash rule lives here.
 */

/** "1 file", "2 files", "0 files". */
fun countOf(count: Int, one: String, many: String): String =
    "$count ${if (count == 1) one else many}"

private val SIZE_UNITS = arrayOf("KB", "MB", "GB", "TB")

/**
 * A file size the way a phone shows it: decimal units, whole KB (anything
 * under 1 KB shows as "1 KB", never "0 KB" or bytes), one decimal below
 * 100 MB/GB/TB and whole numbers above. Rounding never shows "1000 KB".
 */
fun cleanupSize(bytes: Long, locale: Locale = Locale.getDefault()): String {
    if (bytes <= 0L) return "0 KB"
    val kb = ceil(bytes / 1000.0).toLong()
    if (kb < 1000L) return "$kb KB"
    var value = bytes / 1_000_000.0
    var unit = 1
    while (true) {
        val decimals = if (value < 100.0) 1 else 0
        val text = String.format(locale, "%.${decimals}f", value)
        val rounded = if (decimals == 1) Math.round(value * 10) / 10.0 else Math.round(value).toDouble()
        if (rounded < 1000.0 || unit == SIZE_UNITS.lastIndex) return "$text ${SIZE_UNITS[unit]}"
        value /= 1000.0
        unit++
    }
}

/** ONE-7 (#1222): the two things Clean up looks for; each has its own page. */
enum class PhotoDnaPart(val title: String, val nothing: String) {
    EXACT("Exact copies", "No exact copies"),
    SIMILAR("Similar photos", "No similar photos")
}

/** Every Photo DNA string a person reads, so tests and screens share them. */
object PhotoDnaCopy {
    const val TITLE = "Photo DNA"
    const val ENTRY_SUBTITLE = "Find duplicate photos. You choose what goes."

    const val NO_ACCESS_STATUS = "No access to your photos"
    const val NO_ACCESS_BODY =
        "Atlas needs access to your photos to find duplicates. Nothing was changed."
    const val SEARCHING = "Looking for duplicates…"
    const val RECHECKING = "Checking the selected files again…"
    /** #42: planning stopped on an error; nothing was changed. */
    const val FAILED_STATUS = "Couldn't finish checking duplicates"
    const val FAILED_BODY =
        "Couldn't finish checking duplicates. Nothing was changed. Try again."
    const val RETRY = "Retry"

    /** "Checked 2 files", plus "· 3 more next time" when a pass was cut short. */
    fun checked(files: Int, deferred: Int): String =
        "Checked ${countOf(files, "file", "files")}" +
            if (deferred > 0) " · $deferred more next time" else ""

    /** Section header for exact copies: "Duplicates · 1 group". */
    fun duplicatesHeader(groups: Int): String =
        "Duplicates · " + countOf(groups, "group", "groups")

    /** The line above a group: "2 copies, up to 1 KB to free". */
    fun groupHeader(copies: Int, freeableBytes: Long, locale: Locale = Locale.getDefault()): String =
        countOf(copies, "copy", "copies") + if (freeableBytes <= 0L) ", nothing to clear"
            else ", up to " + cleanupSize(freeableBytes, locale) + " to free"

    const val KEEP = "Keep"
    const val SELECTED = "Selected"
    const val PROTECTED = "Protected"

    /** Why this copy is kept ([CurationExactGroup.keeperReason]). */
    const val KEEPER_USER = "Keeping the copy you chose"
    const val KEEPER_PEOPLE = "Keeping the copy with people you named"
    const val KEEPER_FAVOURITE = "Keeping your favourite"
    const val KEEPER_PROTECTED_FOLDER = "Keeping the copy in a protected folder"
    const val KEEPER_DEFAULT = "Keep"

    const val REVIEW_SELECTED = "Review selected…"

    /** Section header for look-alikes: "Similar photos · 1 pair". */
    fun similarHeader(pairs: Int): String = "Similar photos · " + countOf(pairs, "pair", "pairs")
    /** The line above a pair: "Pair 1 of 36". */
    fun pairHeader(number: Int, pairs: Int): String = "Pair $number of $pairs"
    const val COMPARE = "Compare photos"
    const val PAIRS_RUNNING = "Checking pairs…"
    const val PAIRS_FAILED = "Atlas couldn't check for pairs."
    /** Access to videos alone. */
    const val PAIRS_NO_PHOTOS = "No access to photos"
    const val SO_FAR = " so far"

    /** Opens the deck with just this group or pair; the same words as the row of Clean up. */
    const val ONE_BY_ONE = "Keep or delete, one by one"
}

/** DNA-B1 (#1198): every string of "Clear all duplicates". */
internal object PhotoDnaClearCopy {
    const val ACTION = "Clear all duplicates"
    const val MOVE = "Move to Trash"
    const val CANCEL = "Cancel"
    const val STOP = "Stop"
    const val DONE = "Done"
    const val OPEN_TRASH = "Open Trash"
    const val NOTHING = "Nothing to clear"
    const val NOTHING_WHY = "Every copy here is one you keep or one that is protected."
    /** Android 10 has no Trash that an app can use. */
    const val TOO_OLD = "Moving to Trash needs Android 11 or newer."
    const val LIMITED = "Selected access only"

    private fun number(n: Int) = NumberFormat.getIntegerInstance().format(n)
    private fun count(n: Int, one: String, many: String) = "${number(n)} ${if (n == 1) one else many}"

    fun extra(copies: Int, bytes: Long, soFar: Boolean): String =
        count(copies, "extra copy", "extra copies") + (if (soFar) PhotoDnaCopy.SO_FAR else "") + ", " + cleanupSize(bytes)

    /** Above the groups of the review. [asked]: files that Android asks about, 0 where it does not ask. */
    fun notes(protectedCopies: Int, soFar: Boolean, asked: Int): List<String> = listOfNotNull(
        if (protectedCopies == 0) "Keeps one of each." else
            "Keeps one of each, and ${count(protectedCopies, "protected copy", "protected copies")}.",
        if (soFar) "Some files are not checked yet, so there can be more copies." else null,
        when (val times = (asked + 199) / 200) {
            0, 1 -> null
            2 -> "Android will ask twice."
            else -> "Android will ask ${number(times)} times."
        })

    fun groupTitle(going: Int): String = if (going == 0) "Nothing goes to Trash"
        else count(going, "copy goes", "copies go") + " to Trash"
    fun groupLines(row: PhotoDnaClearRow): List<String> = listOf("Keeps this one") + stays(row)
    private fun stays(row: PhotoDnaClearRow) = listOfNotNull(
        row.protectedCopies.takeIf { it > 0 }?.let { count(it, "protected copy stays", "protected copies stay") },
        row.leftOut.takeIf { it > 0 }?.let { count(it, "copy left out", "copies left out") })
    fun spokenGroup(row: PhotoDnaClearRow): String =
        (listOf(groupTitle(row.going.size), "Keeps ${row.keeper.title}") + stays(row)).joinToString(". ") + "."
    fun untouched(groups: Int): String = if (groups == 1) "1 more group stays as it is. Its copies are all protected."
        else "${number(groups)} more groups stay as they are. Their copies are all protected."
    fun total(files: Int, bytes: Long): String = if (files == 0) "No files chosen"
        else count(files, "file goes", "files go") + " to Trash, " + cleanupSize(bytes)

    const val CHECKING = "Checking the files again"
    const val NOTHING_YET = "Nothing has moved yet."
    fun checking(checked: Int, of: Int): String = "$CHECKING, ${number(checked)} of ${number(of)}"
    fun checkingMore(next: Int, last: Boolean, asks: Boolean): String = "Checking the ${if (last) "last" else "next"} " +
        (if (next == 1) "file." else "${number(next)} files.") + if (asks) " Then Android asks again." else ""

    const val NOTHING_MOVED = "Nothing moved"
    fun moved(files: Int, of: Int): String = if (files == of) count(files, "file", "files") + " in Trash"
        else "${number(files)} of ${number(of)} in Trash"
    /** Protected copies and those left out stay too, so not "one of each". */
    const val COMPLETE = "The copies you keep are still in Pictures. You can restore the others from Trash."
    fun left(files: Int): String = count(files, "file", "files") + " did not move"
    fun uncertain(files: Int): String = count(files, "file is", "files are") + " uncertain"
    const val UNCERTAIN_WHY = "Android did not say where they are. Look in Trash before you clear more."

    /** Why it ended before everything moved. */
    fun why(step: PhotoDnaClearStep.Outcome): String {
        val first = step.moved == 0 && step.uncertain == 0
        val stopped = if (first) ", so Atlas stopped." else ". Atlas stopped before Android asked again."
        val why = when (val end = step.end) {
            PhotoDnaClearEnd.Complete -> return COMPLETE
            is PhotoDnaClearEnd.No -> when {
                end.refusal != null -> "Android did not move them. ${end.refusal}."
                end.number == 1 -> "You cancelled when Android asked."
                end.number == 2 -> "You cancelled the second time Android asked."
                end.number == 3 -> "You cancelled the third time Android asked."
                else -> "You cancelled when Android asked again."
            }
            is PhotoDnaClearEnd.Stopped -> if (end.asking) "You stopped while Android asked."
                else "You stopped before Android asked again."
            is PhotoDnaClearEnd.Check -> because(end.cause, step.file?.title ?: "A file") + stopped
            PhotoDnaClearEnd.LeftInPictures -> "Android left them in Pictures."
            PhotoDnaClearEnd.Mismatch -> "Android's answer did not match what it moved. Atlas stopped."
            PhotoDnaClearEnd.Uncertain -> "Atlas stopped because other files are uncertain."
            is PhotoDnaClearEnd.Failed -> "Atlas stopped: ${end.reason}"
        }
        if (!first) return why
        return why + if (!step.allInPictures) " Atlas moved nothing."
            else if (step.total == 1) " The file is still in Pictures." else " All ${number(step.total)} files are still in Pictures."
    }

    private fun because(cause: PhotoDnaBulkPlan.StopCause, name: String): String = when (cause) {
        PhotoDnaBulkPlan.StopCause.KEEPER_MISSING -> "$name is a copy to keep, and it is gone"
        PhotoDnaBulkPlan.StopCause.KEEPER_CHANGED -> "$name is a copy to keep, and it changed after you looked at it"
        PhotoDnaBulkPlan.StopCause.MEMBER_MISSING -> "$name is gone"
        PhotoDnaBulkPlan.StopCause.REVISION_CHANGED, PhotoDnaBulkPlan.StopCause.SIZE_CHANGED,
        PhotoDnaBulkPlan.StopCause.DIGEST_CHANGED -> "$name changed after you looked at it"
        PhotoDnaBulkPlan.StopCause.COPY_PROTECTED -> "$name is protected now"
        PhotoDnaBulkPlan.StopCause.SCOPE_CHANGED -> "Your photos or Atlas's access to them changed"
        PhotoDnaBulkPlan.StopCause.DUPLICATE_LIVE_URI, PhotoDnaBulkPlan.StopCause.INVALID_CONFIRMATION ->
            "Some files no longer match your review"
        PhotoDnaBulkPlan.StopCause.UNREADABLE -> "$name could not be read"
    }
}
