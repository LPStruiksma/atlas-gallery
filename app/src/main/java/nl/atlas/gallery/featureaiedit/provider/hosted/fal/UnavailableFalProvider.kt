package nl.atlas.gallery.featureaiedit.provider.hosted.fal

import nl.atlas.gallery.featureaiedit.provider.*

/** A saved model that fal no longer lists is never silently replaced or billed as another model. */
class UnavailableFalProvider(private val endpoint: String, private val reason: String) : ImageEditProvider {
    override val id: String = "fal:$endpoint"
    override val displayName: String = "fal.ai · $endpoint (unavailable)"
    override fun capabilities(): ProviderCapabilities = ProviderCapabilities(
        supportsInstructionEdit = false, supportsMaskEdit = false, maxReferences = 0,
        maxCandidates = 1, supportsMultiTurn = false, supportsSeed = false,
        maxInputPixels = 1, maxOutputPixels = 1, aspectRange = null,
        inputFormats = emptySet(), outputFormats = emptySet(),
        supportsAsync = false, supportsStreaming = false
    )
    override fun submit(request: ImageEditRequest): EditJob = object : EditJob {
        override val id: String = "fal-unavailable"
        override fun poll(): JobSnapshot = JobSnapshot.Completed(
            EditOutcome.Failed(FailureKind.INVALID_REQUEST, false,
                "FAL_MODEL_UNAVAILABLE: $endpoint: $reason", Delivery.NOT_SENT))
        override fun cancel() = Unit
    }
}
