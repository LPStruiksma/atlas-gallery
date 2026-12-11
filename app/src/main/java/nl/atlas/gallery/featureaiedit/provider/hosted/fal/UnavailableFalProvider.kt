package nl.atlas.gallery.featureaiedit.provider.hosted.fal

import nl.atlas.gallery.featureaiedit.provider.*

/** A saved model that fal no longer lists is never silently replaced or billed as another model. */
class UnavailableFalProvider(private val endpoint: String, private val reason: String) : ImageEditProvider {
    override val id: String = "fal:$endpoint"
    override val displayName: String = "fal.ai · $endpoint (unavailable)"
    /**
     * Deliberately plannable (non-empty formats, real pixel bounds): a request must get past
     * output planning and admission so [submit] can report the specific reason, instead of the
     * editor showing a generic failure. Nothing is ever sent.
     */
    override fun capabilities(): ProviderCapabilities = ProviderCapabilities(
        supportsInstructionEdit = true, supportsMaskEdit = false, maxReferences = 0,
        maxCandidates = 1, supportsMultiTurn = false, supportsSeed = false,
        maxInputPixels = 2048L * 2048L, maxOutputPixels = 2048L * 2048L, aspectRange = null,
        inputFormats = setOf(ImageFormat.PNG, ImageFormat.JPEG),
        outputFormats = setOf(ImageFormat.PNG, ImageFormat.JPEG),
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
