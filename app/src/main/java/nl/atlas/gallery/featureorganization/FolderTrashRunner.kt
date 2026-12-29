package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featuretrash.TrashPlan
import nl.atlas.gallery.featuretrash.TrashRowState
import java.text.NumberFormat

/**
 * #1854: Delete folder. A fresh folder scope and membership become one exact
 * URI set for Android's own createTrashRequest; what happened is then counted
 * from the provider's IS_TRASHED flags, never from the dialog. Nothing here
 * deletes, moves or chunks anything.
 */
class FolderTrashRunner(
    private val scope: (AlbumBucketKey) -> AlbumManageScope,
    private val members: (AlbumBucketKey) -> List<MediaRecord>,
    private val log: (String) -> Unit = {}
) {
    /** Call off the main thread, right before asking Android for consent. */
    fun plan(folder: AlbumBucketKey): FolderTrashPlan {
        val records = members(folder)
        return when (val decision = planAlbumTrash(scope(folder), records, TrashPlan.MAX_BATCH)) {
            is AlbumManageDecision.Refused -> {
                log("plan refused ${decision.reason.name} items=${records.size}")
                FolderTrashPlan.Refused(decision.reason)
            }
            is AlbumManageDecision.Accepted -> {
                log("plan accepted items=${records.size}")
                FolderTrashPlan.Accepted(decision.plan.uris, records.count { it.isVideo })
            }
        }
    }
}

sealed interface FolderTrashPlan {
    data class Accepted(val uris: List<String>, val videos: Int) : FolderTrashPlan
    data class Refused(val reason: AlbumManageRefusal) : FolderTrashPlan
}

/** What the provider says about the exact planned set after Android answered. */
data class FolderTrashOutcome(
    val total: Int,
    val videos: Int,
    /** Confirmed IS_TRASHED: the only items Undo may restore. */
    val trashed: List<String>,
    /** Confirmed still in place. */
    val stayed: Int,
    /** Gone or unreadable: neither claimed trashed nor claimed kept. */
    val unknown: Int,
    /** False when Android's dialog was not answered with Allow. */
    val consented: Boolean
)

fun folderTrashOutcome(
    uris: List<String>,
    videos: Int,
    states: Map<String, TrashRowState>,
    consented: Boolean
): FolderTrashOutcome {
    val trashed = uris.filter { states[it] == TrashRowState.TRASHED }
    val stayed = uris.count { states[it] == TrashRowState.ACTIVE }
    return FolderTrashOutcome(uris.size, videos, trashed, stayed,
        uris.size - trashed.size - stayed, consented)
}

/** The one snackbar line after Android's dialog. */
fun folderTrashMessage(folderName: String, outcome: FolderTrashOutcome): String {
    val number = NumberFormat.getIntegerInstance()
    val done = outcome.trashed.size
    if (done == 0 && outcome.unknown == 0) {
        return if (outcome.consented) "Nothing was moved to Trash. Your folder is unchanged"
        else "Delete canceled · your folder is unchanged"
    }
    if (done == outcome.total) {
        val kinds = TrashPlan.kindsLabel(outcome.total - outcome.videos, outcome.videos)
        return "Moved $kinds from $folderName to Trash"
    }
    val noun = when (outcome.videos) {
        0 -> if (outcome.total == 1) "photo" else "photos"
        outcome.total -> if (outcome.total == 1) "video" else "videos"
        else -> "items"
    }
    val parts = mutableListOf("Moved ${number.format(done)} of ${number.format(outcome.total)} $noun to Trash.")
    if (outcome.stayed > 0) parts += "${number.format(outcome.stayed)} stayed in $folderName."
    if (outcome.unknown > 0) parts += "${number.format(outcome.unknown)} not confirmed."
    return parts.joinToString(" ")
}
