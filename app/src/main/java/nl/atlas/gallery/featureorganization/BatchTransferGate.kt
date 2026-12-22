package nl.atlas.gallery.featureorganization

/**
 * #783: what a Copy/Move target tap may do. The tap must always end in a
 * transfer attempt or visible feedback, never a silent return. There is no
 * item limit here (#1196): the round coordinator splits a large batch, and
 * Share's own limit says nothing about copying or moving.
 */
enum class BatchTransferGate { IGNORE, SELECTION_CHANGED, ACCESS_CHANGED, PROCEED }

fun gateBatchTransfer(
    selection: GalleryBatchSelection?,
    operating: Boolean,
    accessCurrent: Boolean,
    sdkOk: Boolean
): BatchTransferGate = when {
    !sdkOk || operating -> BatchTransferGate.IGNORE
    selection == null || selection.count == 0 -> BatchTransferGate.SELECTION_CHANGED
    !accessCurrent -> BatchTransferGate.ACCESS_CHANGED
    else -> BatchTransferGate.PROCEED
}
