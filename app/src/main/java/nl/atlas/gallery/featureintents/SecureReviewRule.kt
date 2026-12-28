package nl.atlas.gallery.featureintents

internal sealed interface SecureReviewItem {
    data class Row(val addedSeconds: Long, val trashed: Boolean) : SecureReviewItem
    data object NoRow : SecureReviewItem
    data object Unreadable : SecureReviewItem
    data object NotMediaStore : SecureReviewItem
}

internal enum class SecureReviewDecision {
    FRESH, TOO_OLD, FUTURE, TRASHED, NO_ROW, UNREADABLE, NOT_MEDIA_STORE
}

internal object SecureReviewRule {
    // MediaStore DATE_ADDED is in epoch seconds, independent of the file's EXIF date.
    fun decide(item: SecureReviewItem, nowSeconds: Long): SecureReviewDecision = when (item) {
        SecureReviewItem.NotMediaStore -> SecureReviewDecision.NOT_MEDIA_STORE
        SecureReviewItem.NoRow -> SecureReviewDecision.NO_ROW
        SecureReviewItem.Unreadable -> SecureReviewDecision.UNREADABLE
        is SecureReviewItem.Row -> when {
            item.trashed -> SecureReviewDecision.TRASHED
            item.addedSeconds > nowSeconds -> SecureReviewDecision.FUTURE
            item.addedSeconds < nowSeconds - 600L -> SecureReviewDecision.TOO_OLD
            else -> SecureReviewDecision.FRESH
        }
    }
}
