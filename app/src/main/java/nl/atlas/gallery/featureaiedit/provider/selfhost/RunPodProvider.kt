package nl.atlas.gallery.featureaiedit.provider.selfhost

import nl.atlas.gallery.featureaiedit.network.*
import nl.atlas.gallery.featureaiedit.provider.*
import nl.atlas.gallery.featureaiedit.provider.hosted.*
import java.io.File
import java.io.FileInputStream
import java.util.Base64
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * RunPod serverless bridge for a user-owned worker-comfyui v5 endpoint.
 * Only the selected image, instruction and optional selected mask leave this device.
 * Caller-supplied endpoint IDs are validated path components; API host is fixed.
 * No generated /run request is retried, and accepted jobs resume by ID.
 */
class RunPodProvider(
    endpointId: String,
    private val apiKey: () -> String?,
    private val workflowJson: String,
    private val images: SourceImageLoader,
    outputDirectory: File,
    private val transport: EditHttpTransport = EditHttpTransport(),
    private val pollWaitMs: Long = 1_000L,
    private val pollIntervalMs: Long = 1_500L,
    private val jobTimeoutMs: Long = 600_000L,
    private val executor: Executor? = null,
    private val modelId: String = "custom-workflow",
    private val sidecar: RunPodWorkflowSchema? = null
) : ImageEditProvider {
    private val endpoint = requireNotNull(RunPodWire.endpointId(endpointId)) { "Invalid endpoint ID" }
    private val config = EditHttpConfig(
        baseUrl = requireNotNull(RunPodWire.baseUrl(endpoint)),
        allowedHosts = setOf(RunPodWire.HOST), maxAttempts = 2,
        overallTimeoutMs = 120_000L
    )
    private val results = HostedResultStore(outputDirectory)
    private val serial = AtomicLong(0)
    private val workflowHasMask = workflowJson.contains("\"{{mask}}\"")
    private val workflowHasSeed = workflowJson.contains("\"{{seed}}\"")
    override val id: String = "runpod:$endpoint"
    override val displayName: String = "Your own GPU (RunPod)"

    init {
        require(workflowJson.toByteArray(Charsets.UTF_8).size in 1..1_000_000)
        require(SelfHostedWire.objectReply(workflowJson.toByteArray(Charsets.UTF_8)) != null)
        require(pollWaitMs in 1..60_000 && pollIntervalMs in 1..10_000 &&
            jobTimeoutMs in 1..3_600_000)
        require(Regex("[A-Za-z0-9._/-]{1,128}").matches(modelId))
    }

    override fun capabilities(): ProviderCapabilities = ProviderCapabilities(
        supportsInstructionEdit = true, supportsMaskEdit = workflowHasMask,
        maxReferences = 0, maxCandidates = 1, supportsMultiTurn = false,
        supportsSeed = workflowHasSeed, maxInputPixels = 16_777_216,
        maxOutputPixels = 16_777_216, aspectRange = null,
        inputFormats = setOf(ImageFormat.PNG, ImageFormat.JPEG),
        outputFormats = setOf(ImageFormat.PNG, ImageFormat.JPEG),
        supportsAsync = true, supportsStreaming = false,
        advancedParameters = sidecar?.advancedParameters() ?: emptyMap(),
        remoteRecovery = RemoteRecovery.QUERY_BY_PERSISTED_ID
    )

    override fun submit(request: ImageEditRequest): EditJob = submit(request, SubmitJournal.NONE)

    override fun submit(request: ImageEditRequest, journal: SubmitJournal): EditJob {
        val local = "runpod-" + serial.incrementAndGet()
        val admission = ImageEditRequestValidator.validate(request, capabilities())
        if (admission is Admission.Rejected) return immediate(local,
            EditOutcome.Failed(FailureKind.INVALID_REQUEST, false, admission.reason.name, Delivery.NOT_SENT))
        val remote = AtomicReference<String?>()
        return HostedEditJob(local, pollWaitMs, executor,
            work = { ctx ->
                run(local, request, (admission as Admission.Accepted).plan, ctx, remote, journal)
            },
            onCancel = {
                val key = apiKey()
                if (remote.get() != null && !key.isNullOrBlank()) cancelRemote(remote.get()!!, key)
            })
    }

    override fun resume(handle: RemoteHandle): EditJob? {
        if (handle.providerId != id || handle.endpoint != endpoint ||
            SelfHostedWire.safeId(handle.remoteId) != handle.remoteId ||
            handle.candidates != 1) return null
        val local = "runpod-" + serial.incrementAndGet()
        return HostedEditJob(local, pollWaitMs, executor,
            work = { ctx ->
                val key = apiKey()
                if (key.isNullOrBlank()) EditOutcome.Failed(FailureKind.CANNOT_CHECK, false, "NO_API_KEY")
                else follow(local, handle.remoteId, key, ctx, resumed = true)
            },
            onCancel = {
                val key = apiKey()
                if (!key.isNullOrBlank()) cancelRemote(handle.remoteId, key)
            })
    }

    private fun run(local: String, request: ImageEditRequest, plan: EditExecutionPlan,
                    ctx: HostedWorkContext, remote: AtomicReference<String?>,
                    journal: SubmitJournal): EditOutcome {
        val key = apiKey()?.takeIf { it.isNotBlank() }
            ?: return EditOutcome.Failed(FailureKind.AUTH, false, "NO_API_KEY", Delivery.NOT_SENT)
        if (!results.isUsable)
            return EditOutcome.Failed(FailureKind.SERVER, false, "NO_RESULT_DIRECTORY", Delivery.NOT_SENT)
        val sourcePlan = sidecar?.applyInputSize(request.source, plan.source, request.options) ?: plan.source
        if (request.mask != null && sourcePlan !is ResizePlan.Keep) {
            return EditOutcome.Failed(
                FailureKind.INVALID_REQUEST, false,
                RejectionReason.UNSAFE_MASK_RESIZE.name, Delivery.NOT_SENT
            )
        }
        val source = SelfHostedWire.selected(images, request.source, sourcePlan)
            ?: return EditOutcome.Failed(FailureKind.INVALID_REQUEST, false, "SOURCE_UNREADABLE", Delivery.NOT_SENT)
        val mask = if (request.mask != null) {
            SelfHostedWire.selected(images, request.mask, ResizePlan.Keep)
                ?: return EditOutcome.Failed(FailureKind.INVALID_REQUEST, false, "MASK_UNREADABLE", Delivery.NOT_SENT)
        } else null
        val extraValues = sidecar?.bindValues(request.options) ?: emptyMap()
        val workflow = RunPodWire.workflow(workflowJson, "source.png", request.instruction,
            if (mask == null) null else "mask.png",
            (request.options[CapabilityKey("seed")] as? OptionValue.IntegerValue)?.value ?: 0L,
            extraValues)
            ?: return EditOutcome.Failed(FailureKind.INVALID_REQUEST, false, "WORKFLOW_INVALID", Delivery.NOT_SENT)
        fun imagePayload(name: String, image: EncodedImage) =
            mapOf("name" to name, "image" to Base64.getEncoder().encodeToString(image.bytes))
        val imageList = mutableListOf(imagePayload("source.png", source))
        if (mask != null) imageList.add(imagePayload("mask.png", mask))
        val json = SelfHostedWire.json(mapOf("input" to mapOf("workflow" to workflow, "images" to imageList)))
        val payloadBytes = json.toByteArray(Charsets.UTF_8)
        if (payloadBytes.size > RunPodWire.MAX_RUN_PAYLOAD_BYTES) {
            return EditOutcome.Failed(
                FailureKind.INVALID_REQUEST, false,
                "RUNPOD_PAYLOAD_TOO_LARGE: ${payloadBytes.size} bytes exceeds ${RunPodWire.MAX_RUN_PAYLOAD_BYTES} byte /run limit",
                Delivery.NOT_SENT
            )
        }
        if (ctx.isCancelled) return EditOutcome.Cancelled
        val permitted = try { journal.beforeSend() } catch (failure: Exception) {
            return EditOutcome.Failed(FailureKind.UNKNOWN, false,
                "JOURNAL_UNAVAILABLE: ${failure.javaClass.name}: ${failure.message}", Delivery.NOT_SENT)
        }
        if (!permitted || ctx.isCancelled) return EditOutcome.Cancelled
        val response = transport.execute(config, EditHttpRequest(
            EditHttpMethod.POST, "run", EditHttpBody.Json(payloadBytes)
        ), EditHttpAuth.Bearer(key), ctx.cancellation)
        val id = when (response) {
            EditHttpResult.Cancelled -> return EditOutcome.Cancelled
            is EditHttpResult.Failed -> return httpFailure("RUN", response, key)
            is EditHttpResult.Success -> RunPodWire.jobId(SelfHostedWire.objectReply(response.bytes).orEmpty())
                ?: return EditOutcome.Failed(FailureKind.UNKNOWN, false,
                    "SUBMIT_ID_MISSING: HTTP ${response.status}, bytes=${response.bytes.size}",
                    Delivery.UNCERTAIN)
        }
        remote.set(id)
        try { journal.remoteAccepted(RemoteHandle(this.id, endpoint, id)) }
        catch (failure: Exception) {
            cancelRemote(id, key)
            return EditOutcome.Failed(FailureKind.UNKNOWN, false,
                "JOURNAL_UNAVAILABLE: ${failure.javaClass.name}: ${failure.message}")
        }
        return follow(local, id, key, ctx)
    }

    private fun follow(local: String, remoteId: String, key: String, ctx: HostedWorkContext,
                       resumed: Boolean = false): EditOutcome {
        val deadline = System.nanoTime() + jobTimeoutMs * 1_000_000L
        while (!ctx.isCancelled && System.nanoTime() < deadline) {
            val scratch = results.newScratchFile(local)
            val reply = transport.execute(config,
                EditHttpRequest(EditHttpMethod.GET, "status/$remoteId"),
                EditHttpAuth.Bearer(key), ctx.cancellation, downloadTo = scratch,
                maxReplyBytes = EditHttpTransport.MAX_REPLY_CEILING)
            val root = when (reply) {
                EditHttpResult.Cancelled -> { scratch.delete(); return EditOutcome.Cancelled }
                is EditHttpResult.Failed -> {
                    scratch.delete()
                    if (resumed && reply.status in setOf(401, 403, 404))
                        return EditOutcome.Failed(FailureKind.CANNOT_CHECK, false,
                            formatHttpFailure("LOOKUP_REFUSED", reply, key))
                    return httpFailure("STATUS", reply, key, afterAccepted = true)
                }
                is EditHttpResult.Success -> HostedJsonFile.parseOrNull(scratch).let { SelfHostedWire.map(it) }
                    ?: run {
                        val byteCount = scratch.length()
                        scratch.delete()
                        return EditOutcome.Failed(FailureKind.SERVER, false,
                            "INVALID_STATUS_REPLY: HTTP ${reply.status}, bytes=$byteCount")
                    }
            }
            val state = RunPodWire.status(root)
            if (state != "COMPLETED") scratch.delete()
            when (state) {
                "IN_QUEUE" -> {
                    ctx.reportStartingGpu(true)
                    ctx.reportProgress(0.0)
                }
                "IN_PROGRESS" -> {
                    ctx.reportStartingGpu(false)
                    ctx.reportProgress(0.5)
                }
                "COMPLETED" -> {
                    ctx.reportStartingGpu(false)
                    val imagesList = SelfHostedWire.list(SelfHostedWire.map(root["output"])?.get("images"))
                    val image = imagesList?.singleOrNull()?.let { SelfHostedWire.map(it) }
                    if (image?.get("type") != "base64") {
                        scratch.delete()
                        return EditOutcome.Failed(FailureKind.SERVER, false,
                            "INVALID_RESULT_IMAGE: expected single v5 output.images[] entry with type=base64",
                            Delivery.ANSWERED)
                    }
                    val data = image["data"]
                    val output = results.newDownloadTarget(local, 0)
                    val written = when (data) {
                        is LargeJsonString -> decodeLargeBase64(data, output, 32_000_000L)
                        is String -> {
                            val bytes = RunPodWire.outputImage(root)
                            if (bytes == null) false
                            else try { output.writeBytes(bytes); true } catch (_: Exception) { false }
                        }
                        else -> false
                    }
                    scratch.delete()
                    if (!written) {
                        output.delete()
                        return EditOutcome.Failed(FailureKind.SERVER, false,
                            "INVALID_RESULT_IMAGE: malformed or oversized base64 payload",
                            Delivery.ANSWERED)
                    }
                    val result = results.finalizeFile(output, capabilities().maxOutputPixels)
                        ?: run {
                            output.delete()
                            return EditOutcome.Failed(FailureKind.SERVER, false,
                                "UNREADABLE_IMAGE: output bytes did not validate as a supported image",
                                Delivery.ANSWERED)
                        }
                    if (ctx.isCancelled) {
                        File(result.handle).delete()
                        return EditOutcome.Cancelled
                    }
                    return EditOutcome.Success(listOf(result), modelId, "worker-comfyui-v5")
                }
                "FAILED", "CANCELLED", "TIMED_OUT" -> {
                    ctx.reportStartingGpu(false)
                    val raw = rawRunPodError(root)
                    return when (RunPodWire.terminalOutcome(state)) {
                        "cancelled" -> EditOutcome.Cancelled
                        "timeout" -> EditOutcome.Failed(FailureKind.TIMEOUT, false,
                            "RUNPOD_TIMED_OUT: $raw", Delivery.ANSWERED)
                        else -> EditOutcome.Failed(FailureKind.SERVER, false,
                            "RUNPOD_FAILED: $raw", Delivery.ANSWERED)
                    }
                }
                else -> return EditOutcome.Failed(FailureKind.SERVER, false,
                    "UNKNOWN_RUNPOD_STATUS: " + SelfHostedWire.json(root))
            }
            if (!ctx.pause(pollIntervalMs)) return EditOutcome.Cancelled
        }
        return if (ctx.isCancelled) EditOutcome.Cancelled
        else EditOutcome.Failed(FailureKind.TIMEOUT, true, "RUNPOD_TIMEOUT")
    }

    /** Retains RunPod's exact raw error text (plain string verbatim, or structured JSON). */
    private fun rawRunPodError(root: Map<String, Any?>): String = when (val err = root["error"]) {
        is String -> err
        null -> SelfHostedWire.json(root)
        else -> SelfHostedWire.json(err)
    }

    /**
     * Maps transport kind/retryable/delivery via [hostedFailure] while retaining RunPod's full
     * non-secret HTTP failure context (status, code, phase, decoded error body).
     */
    private fun httpFailure(
        operation: String,
        failure: EditHttpResult.Failed,
        apiKey: String,
        afterAccepted: Boolean = false
    ): EditOutcome.Failed = hostedFailure(failure, afterAccepted = afterAccepted)
        .copy(message = formatHttpFailure("RUNPOD_${operation}_HTTP", failure, apiKey))

    private fun formatHttpFailure(
        prefix: String,
        failure: EditHttpResult.Failed,
        apiKey: String
    ): String {
        val rawBody = if (failure.errorBody.isNotEmpty()) {
            val decoded = String(failure.errorBody, Charsets.UTF_8)
            val safe = if (apiKey.isNotEmpty() && decoded.contains(apiKey)) {
                decoded.replace(apiKey, "[CREDENTIAL_OMITTED]")
            } else {
                decoded
            }
            ", body=$safe"
        } else {
            ""
        }
        return "$prefix: status=${failure.status}, code=${failure.code}, phase=${failure.phase}$rawBody"
    }

    /** Strips an optional PNG/JPEG data-URI prefix before streaming base64 into [target]. */
    private fun decodeLargeBase64(data: LargeJsonString, target: File, maxBytes: Long): Boolean {
        val header = ByteArray(32)
        val read = try {
            FileInputStream(data.file).use { stream ->
                var skipped = 0L
                while (skipped < data.offset) {
                    val n = stream.skip(data.offset - skipped)
                    if (n <= 0) return false
                    skipped += n
                }
                stream.read(header, 0, minOf(header.size.toLong(), data.length).toInt())
            }
        } catch (_: Exception) { return false }
        if (read <= 0) return false
        val startText = String(header, 0, read, Charsets.US_ASCII)
        val prefixLen = when {
            startText.startsWith("data:image/png;base64,") -> "data:image/png;base64,".length
            startText.startsWith("data:image/jpeg;base64,") -> "data:image/jpeg;base64,".length
            else -> 0
        }
        val slice = if (prefixLen == 0) data
        else LargeJsonString(data.file, data.offset + prefixLen, data.length - prefixLen)
        return slice.decodeBase64To(target, maxBytes)
    }

    private fun cancelRemote(remoteId: String, key: String) {
        transport.execute(config, EditHttpRequest(EditHttpMethod.POST,
            "cancel/$remoteId", EditHttpBody.Json("{}".toByteArray())),
            EditHttpAuth.Bearer(key))
    }

    private fun immediate(local: String, outcome: EditOutcome): EditJob =
        HostedEditJob(local, pollWaitMs, Executor { it.run() }, work = { outcome })
}
