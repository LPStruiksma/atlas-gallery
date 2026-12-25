package nl.atlas.gallery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.TransactionTooLargeException
import android.util.Log

/**
 * Copies [report] and returns what to tell the person (#2331). Android takes no clip above about
 * 1 MB and throws instead, which a report with a long freeze record can reach. [instead] then says
 * where the whole report still goes.
 */
internal fun copyReport(
    context: Context, name: String, report: String, instead: String = "",
    write: (ClipData) -> Unit = { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(it) }
): String = try {
    write(ClipData.newPlainText("ATLAS ${name.lowercase()}", report))
    "$name copied"
} catch (refused: RuntimeException) {
    Log.w("ATLAS_PERF", "event=report_not_copied report=$name characters=${report.length}", refused)
    val tooLarge = generateSequence<Throwable>(refused) { it.cause }.any { it is TransactionTooLargeException }
    (if (tooLarge) "Too large to copy." else "Android could not copy this.") + if (instead.isEmpty()) "" else " $instead"
}
