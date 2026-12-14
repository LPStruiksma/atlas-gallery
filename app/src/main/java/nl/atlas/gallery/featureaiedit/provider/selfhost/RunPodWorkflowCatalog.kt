package nl.atlas.gallery.featureaiedit.provider.selfhost

import nl.atlas.gallery.featureaiedit.provider.CapabilityKey
import nl.atlas.gallery.featureaiedit.provider.Delivery
import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featureaiedit.provider.EditJob
import nl.atlas.gallery.featureaiedit.provider.EditOutcome
import nl.atlas.gallery.featureaiedit.provider.FailureKind
import nl.atlas.gallery.featureaiedit.provider.ImageEditProvider
import nl.atlas.gallery.featureaiedit.provider.ImageEditRequest
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featureaiedit.provider.JobSnapshot
import nl.atlas.gallery.featureaiedit.provider.OptionSchema
import nl.atlas.gallery.featureaiedit.provider.OptionValue
import nl.atlas.gallery.featureaiedit.provider.ProviderCapabilities
import nl.atlas.gallery.featureaiedit.provider.RemoteRecovery
import nl.atlas.gallery.featureaiedit.provider.ResizePlan
import kotlin.math.roundToInt

/** One selectable model workflow offered under the RunPod own-GPU service. */
data class RunPodModelSpec(
    val id: String,
    val displayName: String,
    val workflowAsset: String?,
    val schemaAsset: String?
)

/** One typed workflow parameter parsed from a bundled `.schema.json` sidecar. */
data class RunPodOptionDef(
    val key: CapabilityKey,
    val label: String,
    val placeholder: String?,
    val schema: OptionSchema,
    val defaultValue: OptionValue
) {
    fun wireValue(selected: OptionValue?): Any {
        val chosen = selected ?: defaultValue
        return when (chosen) {
            is OptionValue.IntegerValue -> chosen.value
            is OptionValue.DecimalValue -> chosen.value
            is OptionValue.BooleanValue -> chosen.value
            is OptionValue.TextValue -> chosen.value
        }
    }
}

/** Parsed sidecar schema describing a bundled ComfyUI workflow's typed parameters and metadata. */
data class RunPodWorkflowSchema(
    val id: String,
    val displayName: String,
    val workflowAsset: String,
    val license: String,
    val source: String,
    val verifiedOn: String,
    val requiredModels: List<String>,
    val options: Map<CapabilityKey, RunPodOptionDef>
) {
    val placeholders: Set<String>
        get() = options.values.mapNotNullTo(LinkedHashSet()) { it.placeholder }

    fun advancedParameters(): Map<CapabilityKey, OptionSchema> =
        options.mapValues { it.value.schema }

    fun bindValues(requested: Map<CapabilityKey, OptionValue>): Map<String, Any?> = buildMap {
        for ((key, def) in options) {
            val slot = def.placeholder ?: continue
            put(slot, def.wireValue(requested[key]))
        }
    }

    /**
     * Resolves the schema's optional `size` ("Max input size") option into a positive max edge in
     * pixels, or null when unset or `"original"`.
     */
    fun maxInputEdge(requested: Map<CapabilityKey, OptionValue>): Int? {
        val def = options[CapabilityKey("size")] ?: return null
        val chosen = (requested[CapabilityKey("size")] ?: def.defaultValue) as? OptionValue.TextValue
            ?: return null
        if (chosen.value == "original") return null
        return chosen.value.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * Applies the sidecar `size` cap (longest edge in pixels) onto the admission [basePlan] before
     * source image loading and encoding. Never upscales an image already within the chosen limit.
     */
    fun applyInputSize(
        source: EditImage,
        basePlan: ResizePlan,
        requested: Map<CapabilityKey, OptionValue>
    ): ResizePlan {
        val limit = maxInputEdge(requested) ?: return basePlan
        val (w, h) = when (basePlan) {
            ResizePlan.Keep -> source.width to source.height
            is ResizePlan.Downscale -> basePlan.width to basePlan.height
        }
        if (maxOf(w, h) <= limit) return basePlan
        val targetW: Int
        val targetH: Int
        if (w >= h) {
            targetW = limit
            targetH = (h.toDouble() * limit / w.toDouble()).roundToInt().coerceIn(1, limit)
        } else {
            targetH = limit
            targetW = (w.toDouble() * limit / h.toDouble()).roundToInt().coerceIn(1, limit)
        }
        return ResizePlan.Downscale(targetW, targetH)
    }
}

sealed interface RunPodWorkflowResolution {
    data class Found(
        val modelId: String,
        val displayName: String,
        val workflowJson: String,
        val schema: RunPodWorkflowSchema?
    ) : RunPodWorkflowResolution

    data class Unavailable(
        val modelId: String,
        val displayName: String,
        val reason: String
    ) : RunPodWorkflowResolution
}

/**
 * Pure-Kotlin catalogue and sidecar parser for RunPod ComfyUI workflows (AIE-MULTI-4 / #1847).
 * Android callers pass an AssetManager reader for `ai_edit/workflows/<asset>`; JVM tests pass a
 * file reader for the exact same bundled assets.
 */
object RunPodWorkflowCatalog {
    const val ASSET_DIR = "ai_edit/workflows"

    val QWEN_IMAGE_EDIT_2511 = RunPodModelSpec(
        id = "qwen-image-edit-2511",
        displayName = "Qwen Image Edit 2511",
        workflowAsset = "qwen-image-edit-2511.json",
        schemaAsset = "qwen-image-edit-2511.schema.json"
    )

    val FLUX_KONTEXT_DEV = RunPodModelSpec(
        id = "flux-kontext-dev",
        displayName = "FLUX Kontext dev",
        workflowAsset = "flux-kontext-dev.json",
        schemaAsset = "flux-kontext-dev.schema.json"
    )

    val CUSTOM_WORKFLOW = RunPodModelSpec(
        id = "custom-workflow",
        displayName = "Custom workflow",
        workflowAsset = null,
        schemaAsset = null
    )

    val ALL: List<RunPodModelSpec> = listOf(
        QWEN_IMAGE_EDIT_2511,
        FLUX_KONTEXT_DEV,
        CUSTOM_WORKFLOW
    )

    val DEFAULT: RunPodModelSpec = QWEN_IMAGE_EDIT_2511

    fun specFor(modelId: String?): RunPodModelSpec? {
        val id = modelId?.trim()?.ifBlank { null } ?: return DEFAULT
        return ALL.firstOrNull { it.id == id }
    }

    fun displayName(modelId: String?): String =
        specFor(modelId)?.displayName ?: modelId?.ifBlank { null } ?: DEFAULT.displayName

    fun resolve(
        modelId: String?,
        readAsset: (String) -> String?,
        customWorkflowJson: String? = null
    ): RunPodWorkflowResolution {
        val spec = specFor(modelId)
            ?: return RunPodWorkflowResolution.Unavailable(
                modelId = modelId ?: DEFAULT.id,
                displayName = displayName(modelId),
                reason = "RUNPOD_UNKNOWN_WORKFLOW: Unknown RunPod workflow '$modelId'."
            )
        if (spec == CUSTOM_WORKFLOW) {
            val raw = customWorkflowJson?.trim()?.ifBlank { null }
                ?: return RunPodWorkflowResolution.Unavailable(
                    modelId = spec.id,
                    displayName = spec.displayName,
                    reason = "RUNPOD_CUSTOM_WORKFLOW_MISSING: Paste a ComfyUI API workflow JSON in Settings before editing."
                )
            val problem = RunPodWire.validateWorkflowTemplate(raw)
            if (problem != null) {
                return RunPodWorkflowResolution.Unavailable(
                    modelId = spec.id,
                    displayName = spec.displayName,
                    reason = "RUNPOD_CUSTOM_WORKFLOW_INVALID: $problem"
                )
            }
            return RunPodWorkflowResolution.Found(spec.id, spec.displayName, raw, null)
        }
        val schemaJson = spec.schemaAsset?.let(readAsset)
            ?: return RunPodWorkflowResolution.Unavailable(
                modelId = spec.id,
                displayName = spec.displayName,
                reason = "RUNPOD_SCHEMA_MISSING: Could not read bundled schema '${spec.schemaAsset}'."
            )
        val schema = parseSchema(schemaJson)
            ?: return RunPodWorkflowResolution.Unavailable(
                modelId = spec.id,
                displayName = spec.displayName,
                reason = "RUNPOD_SCHEMA_INVALID: Bundled schema '${spec.schemaAsset}' is malformed."
            )
        val workflowJson = spec.workflowAsset?.let(readAsset)
            ?: return RunPodWorkflowResolution.Unavailable(
                modelId = spec.id,
                displayName = spec.displayName,
                reason = "RUNPOD_WORKFLOW_MISSING: Could not read bundled workflow '${spec.workflowAsset}'."
            )
        val problem = RunPodWire.validateWorkflowTemplate(workflowJson, schema.placeholders)
        if (problem != null) {
            return RunPodWorkflowResolution.Unavailable(
                modelId = spec.id,
                displayName = spec.displayName,
                reason = "RUNPOD_WORKFLOW_INVALID: Bundled workflow '${spec.workflowAsset}' failed validation: $problem"
            )
        }
        return RunPodWorkflowResolution.Found(spec.id, spec.displayName, workflowJson, schema)
    }

    fun parseSchema(json: String): RunPodWorkflowSchema? {
        val root = SelfHostedWire.objectReply(json.toByteArray(Charsets.UTF_8)) ?: return null
        val version = (root["schema_version"] as? Number)?.toInt() ?: return null
        if (version != 1) return null
        val id = (root["id"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val displayName = (root["display_name"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val workflowAsset = (root["workflow_asset"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val license = (root["license"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val source = (root["source"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val verifiedOn = (root["verified_on"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val requiredModels = SelfHostedWire.list(root["required_models"])
            ?.mapNotNull { (it as? String)?.takeIf { s -> s.isNotBlank() } }
            ?: return null
        val rawOptions = SelfHostedWire.map(root["options"]) ?: emptyMap()
        val parsed = LinkedHashMap<CapabilityKey, RunPodOptionDef>()
        for ((name, value) in rawOptions) {
            if (!OPTION_NAME.matches(name) || name == "seed") return null
            val entry = SelfHostedWire.map(value) ?: return null
            val label = (entry["label"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val placeholder = (entry["placeholder"] as? String)?.also {
                if (!PLACEHOLDER.matches(it)) return null
            }
            val (schema, defaultVal) = when (entry["type"] as? String) {
                "integer" -> {
                    val min = (entry["min"] as? Number)?.toLong() ?: return null
                    val max = (entry["max"] as? Number)?.toLong() ?: return null
                    val def = (entry["default"] as? Number)?.toLong() ?: return null
                    if (min > max) return null
                    OptionSchema.IntegerRange(min, max) to OptionValue.IntegerValue(def)
                }
                "decimal" -> {
                    val min = (entry["min"] as? Number)?.toDouble() ?: return null
                    val max = (entry["max"] as? Number)?.toDouble() ?: return null
                    val def = (entry["default"] as? Number)?.toDouble() ?: return null
                    if (!min.isFinite() || !max.isFinite() || min > max) return null
                    OptionSchema.DecimalRange(min, max) to OptionValue.DecimalValue(def)
                }
                "boolean" -> {
                    val def = entry["default"] as? Boolean ?: return null
                    OptionSchema.BooleanFlag to OptionValue.BooleanValue(def)
                }
                "choices" -> {
                    val values = SelfHostedWire.list(entry["values"])
                        ?.mapNotNull { (it as? String)?.takeIf { s -> s.isNotBlank() } }
                        ?.toSet()
                        ?.takeIf { it.isNotEmpty() } ?: return null
                    val def = (entry["default"] as? String) ?: return null
                    OptionSchema.Choices(values) to OptionValue.TextValue(def)
                }
                else -> return null
            }
            if (!schema.accepts(defaultVal)) return null
            if (placeholder == null) {
                if (name != "size" || schema !is OptionSchema.Choices) return null
                if (schema.values.any { it != "original" && (it.toIntOrNull()?.let { n -> n > 0 } != true) }) {
                    return null
                }
            }
            val key = CapabilityKey(name)
            parsed[key] = RunPodOptionDef(key, label, placeholder, schema, defaultVal)
        }
        return RunPodWorkflowSchema(
            id = id,
            displayName = displayName,
            workflowAsset = workflowAsset,
            license = license,
            source = source,
            verifiedOn = verifiedOn,
            requiredModels = requiredModels,
            options = parsed
        )
    }

    private val OPTION_NAME = Regex("[a-z][a-z0-9_]{0,31}")
    private val PLACEHOLDER = Regex("\\{\\{[a-z][a-z0-9_]{0,31}\\}\\}")
}

/**
 * Stand-in when a RunPod profile points to an unconfigured custom workflow or unreadable asset:
 * never substitutes another workflow silently, and reports the exact reason with [Delivery.NOT_SENT].
 */
class UnavailableRunPodProvider(
    endpointId: String,
    modelId: String,
    private val reason: String
) : ImageEditProvider {
    override val id: String = "runpod:$endpointId"
    override val displayName: String = "Your own GPU (RunPod) · $modelId (unavailable)"

    override fun capabilities(): ProviderCapabilities = ProviderCapabilities(
        supportsInstructionEdit = true,
        supportsMaskEdit = false,
        maxReferences = 0,
        maxCandidates = 1,
        supportsMultiTurn = false,
        supportsSeed = false,
        maxInputPixels = 16_777_216,
        maxOutputPixels = 16_777_216,
        aspectRange = null,
        inputFormats = setOf(ImageFormat.PNG, ImageFormat.JPEG),
        outputFormats = setOf(ImageFormat.PNG, ImageFormat.JPEG),
        supportsAsync = true,
        supportsStreaming = false,
        remoteRecovery = RemoteRecovery.NONE
    )

    override fun submit(request: ImageEditRequest): EditJob = object : EditJob {
        override val id: String = "runpod-unavailable"
        override fun poll(): JobSnapshot = JobSnapshot.Completed(
            EditOutcome.Failed(FailureKind.INVALID_REQUEST, false, reason, Delivery.NOT_SENT)
        )
        override fun cancel() = Unit
    }
}
