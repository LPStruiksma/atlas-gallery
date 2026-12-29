package nl.atlas.gallery.featureorganization

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.TransactionTooLargeException

/**
 * Most items in one Share. Sharing hands every item to another app inside one
 * Android message, so unlike Trash, Favourite, Copy and Move it cannot go in
 * rounds: a second share sheet would be a second share.
 *
 * Issue #1196 measured a direct share to one receiver on API 30, 33 and 35: it
 * failed above about 515 KB of message, at 1,693 to 2,116 items. Android's
 * share sheet carries the item list once more, and neither the share sheet nor
 * the receiving apps on real phones were measured, so the earlier limit stays.
 */
const val MAX_BATCH_SHARE_ITEMS = 500

/** Room kept below the measured 515 KB for the share sheet's own data and the receiver. */
const val MAX_BATCH_SHARE_BYTES = 400_000

/** An item in the stream list, the clip and the share sheet's copy of the clip. */
private const val SHARE_COPIES = 3
/** Android's own fields around one address, rounded up from the measured 244 to 304 bytes per item. */
private const val SHARE_ITEM_OVERHEAD_BYTES = 128

enum class BatchShareLimit { NONE, COUNT, SIZE }

/** Estimated size of the share message: addresses are plain ASCII, one byte per character. */
fun batchShareBytes(uris: Collection<String>): Int {
    var bytes = 0L
    for (uri in uris) bytes += SHARE_COPIES * (uri.length + SHARE_ITEM_OVERHEAD_BYTES).toLong()
    return bytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

/** Known before the tap. A selection over the count never has its addresses read. */
fun batchShareLimit(uris: Collection<String>): BatchShareLimit = when {
    uris.size > MAX_BATCH_SHARE_ITEMS -> BatchShareLimit.COUNT
    batchShareBytes(uris) > MAX_BATCH_SHARE_BYTES -> BatchShareLimit.SIZE
    else -> BatchShareLimit.NONE
}

/** Why Share is off, or null when it is available. */
fun batchShareLimitText(limit: BatchShareLimit): String? = when (limit) {
    BatchShareLimit.NONE -> null
    BatchShareLimit.COUNT -> "Share up to $MAX_BATCH_SHARE_ITEMS items at a time."
    BatchShareLimit.SIZE -> "These selected items are too large to share together."
}

/** What Android said when the share sheet did not open. Nothing was shared and the selection stays. */
fun batchShareFailureText(failure: Exception): String =
    if (failure is TransactionTooLargeException || failure.cause is TransactionTooLargeException)
        checkNotNull(batchShareLimitText(BatchShareLimit.SIZE))
    else "Couldn't open sharing. Nothing was shared. Reason: $failure"

/** The share itself: every item once, with read access for the chosen app only. */
fun batchShareIntent(uris: List<String>, anyVideo: Boolean, anyPhoto: Boolean): Intent {
    require(uris.isNotEmpty()) { "Nothing to share" }
    val items = ArrayList(uris.map(Uri::parse))
    val send = if (items.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, items[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, items)
    }
    send.type = when {
        !anyPhoto -> "video/*"
        !anyVideo -> "image/*"
        else -> "*/*"
    }
    // Read-only, per-URI grants for the chosen target app only.
    send.clipData = ClipData.newRawUri(null, items[0]).also { clip ->
        for (i in 1 until items.size) clip.addItem(ClipData.Item(items[i]))
    }
    return send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}
