package nl.atlas.gallery.featureeditor.tools.ai

import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.NormRect
import nl.atlas.gallery.featureeditor.engine.PatchSpace
import nl.atlas.gallery.featureeditor.engine.PatchTool
import nl.atlas.gallery.featureeditor.engine.RecipeJson
import nl.atlas.gallery.featureeditor.engine.isContentHash
import java.security.MessageDigest

/**
 * Editor-side adapter for the AI tools (EDIT-5, `docs/editor/AI_TOOLS.md`).
 *
 * The editor host owns history and Save. An AI tool (AI Edit, Swap person, LaMa Erase) gets a
 * frozen [AiToolSnapshot] of the *current working image* and returns an ephemeral
 * [AiToolCandidate]. Only [AiToolHost.accept] (the user's **Use edit**) turns a candidate into
 * history, and then as exactly **one** output-space [EditOperation.RasterPatch]. That way Undo,
 * Redo, Compare, Revert and Save work as they do for every other tool, and no nested saver runs.
 * Pure Kotlin: no Android, no I/O, no network.
 */

/** Whether a tool's pixels are made on the device or by a provider the user chose explicitly. */
enum class ProcessingClass(val key: String) { LOCAL("local"), EXTERNAL_PROVIDER("external-provider") }

/** The three editor-hosted AI tools. Fixed options, never ranked suggestions. */
enum class AiToolKind(val patchTool: PatchTool, val processing: ProcessingClass, val label: String) {
    AI_EDIT(PatchTool.AI_EDIT, ProcessingClass.EXTERNAL_PROVIDER, "Edit with AI"),
    FACE_SWAP(PatchTool.FACE_SWAP, ProcessingClass.LOCAL, "Swap person"),
    ERASE(PatchTool.ERASE, ProcessingClass.LOCAL, "Erase"),
}

/** Half-open pixel rectangle `[left,right) x [top,bottom)` in the top-left working grid. */
data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    fun isWithin(w: Int, h: Int): Boolean = left >= 0 && top >= 0 && left < right && top < bottom && right <= w && bottom <= h
    fun normalizedIn(w: Int, h: Int): NormRect =
        NormRect(left.toDouble() / w, top.toDouble() / h, right.toDouble() / w, bottom.toDouble() / h)
}

/**
 * What a tool is allowed to see: the rendered working image at one exact recipe revision.
 * [recipeRevision] is a SHA-256 over the committed recipe; [workingChecksum] the content hash of
 * the rendered working raster ([workingWidth] x [workingHeight], orientation baked in).
 */
data class AiToolSnapshot(
    val contractVersion: Int,
    val sessionId: String,
    val operationId: String,
    val kind: AiToolKind,
    val sourceFingerprint: String,
    val recipeRevision: String,
    val workingWidth: Int,
    val workingHeight: Int,
    val workingChecksum: String,
)

/**
 * A tool's provisional result. Its raster ([contentHash], [width] x [height]) and optional mask
 * are already in the host's private content-addressed store. With [region] null it is a
 * full-frame replacement of the working image; else it covers exactly [region].
 */
data class AiToolCandidate(
    val sessionId: String,
    val operationId: String,
    val recipeRevision: String,
    val kind: AiToolKind,
    val contentHash: String,
    val width: Int,
    val height: Int,
    val region: PixelRect? = null,
    val maskHash: String? = null,
    val processing: ProcessingClass = kind.processing,
)

/**
 * Privacy-safe provenance of an accepted patch (#458). It carries no prompt, person, identity,
 * path, URI, account or location: only what the contract allows.
 */
data class AiPatchProvenance(
    val schemaVersion: Int,
    val operationId: String,
    val tool: AiToolKind,
    val processing: ProcessingClass,
    val contentHash: String,
    val maskHash: String?,
    val workingRevision: String,
    val pixelWidth: Int,
    val pixelHeight: Int,
    val fullFrame: Boolean,
) {
    /** Human-readable marker for app surfaces. */
    val label: String get() = AI_LABEL
    /** IPTC Digital Source Type the saved file must carry (not a C2PA/authenticity claim). */
    val digitalSourceType: String get() = DIGITAL_SOURCE_TYPE

    companion object {
        const val SCHEMA_VERSION = 1
        const val AI_LABEL = "Edited with AI"
        const val DIGITAL_SOURCE_TYPE =
            "http://cv.iptc.org/newscodes/digitalsourcetype/compositeWithTrainedAlgorithmicMedia"
    }
}

/**
 * The outcome of checking one stored asset. A failure keeps its specific reason and the
 * original diagnostic text (exception class and message, observed hash), so a missing file,
 * a workspace violation, an undecodable file and a hash mismatch stay distinguishable all the
 * way to the refusal. [detail] must never carry pixel bytes, a prompt or a credential.
 */
sealed interface AiAssetCheck {
    data class Verified(val width: Int, val height: Int) : AiAssetCheck
    data class Missing(val detail: String) : AiAssetCheck
    data class OutsideWorkspace(val detail: String) : AiAssetCheck
    data class Undecodable(val detail: String) : AiAssetCheck
    data class HashMismatch(val actualHash: String, val detail: String = "") : AiAssetCheck
}

/** Which of a candidate's stored assets a refusal is about. */
enum class AiAssetRole { RASTER, MASK }

/** A failed asset check, as carried by [AiAcceptResult.Refused]. */
data class AiAssetFailure(val role: AiAssetRole, val contentHash: String, val check: AiAssetCheck)

/** The host's content-addressed store, as far as acceptance needs it. */
fun interface AiPatchAssets {
    /** Checks the stored asset with [contentHash]: its pixel size, or the specific reason it can't be used. */
    fun check(contentHash: String): AiAssetCheck
}

/** Why a candidate was refused. History is unchanged in every case. */
enum class AiRejection {
    NOT_OPEN, WRONG_SESSION, ALREADY_RESOLVED, STALE_REVISION, WRONG_TOOL, PENDING_EDIT,
    MALFORMED_HASH, ASSET_MISSING, ASSET_OUTSIDE_WORKSPACE, ASSET_UNDECODABLE, ASSET_HASH_MISMATCH,
    SIZE_MISMATCH, UPSCALED, ASPECT_CHANGED, REGION_OUT_OF_BOUNDS, MASK_MISMATCH, PROCESSING_MISMATCH,
}

sealed interface AiAcceptResult {
    data class Applied(val history: EditHistory, val patch: EditOperation.RasterPatch, val provenance: AiPatchProvenance) : AiAcceptResult
    /** [asset] is set for the four ASSET_* reasons and keeps the store's original diagnostics. */
    data class Refused(val why: AiRejection, val asset: AiAssetFailure? = null) : AiAcceptResult
}

/**
 * One editing session's gate for AI tools. Thread-safe: concurrent double taps, late worker
 * callbacks and resumed deliveries are serialised, and an operation is resolved (accepted or
 * cancelled) at most once. Operation ids are never reused.
 */
class AiToolHost(
    val sessionId: String,
    private val sourceFingerprint: String,
    private val newOperationId: () -> String,
) {
    private val lock = Any()
    private var open: AiToolSnapshot? = null
    private val resolved = HashSet<String>()
    private val provenance = LinkedHashMap<String, AiPatchProvenance>()

    init {
        require(sessionId.isNotBlank() && sourceFingerprint.isNotBlank())
    }

    /** The open snapshot, if a tool is running. */
    val current: AiToolSnapshot? get() = synchronized(lock) { open }

    /**
     * Opens [kind] on the working image rendered from [history]'s committed recipe. Any earlier
     * unresolved operation is cancelled first, so its result can never commit. Refuses while a
     * live (uncommitted) native edit is pending, because the working image would be ambiguous.
     */
    fun open(kind: AiToolKind, history: EditHistory, workingWidth: Int, workingHeight: Int, workingChecksum: String): AiToolSnapshot {
        require(history.pending == null) { "Commit or cancel the pending edit first" }
        require(workingWidth > 0 && workingHeight > 0) { "Working size must be positive" }
        require(isContentHash(workingChecksum)) { "Working checksum is malformed" }
        synchronized(lock) {
            open?.let { resolved += it.operationId }
            var id = newOperationId()
            while (id.isBlank() || id in resolved || id in provenance) id = newOperationId()
            return AiToolSnapshot(
                contractVersion = CONTRACT_VERSION,
                sessionId = sessionId,
                operationId = id,
                kind = kind,
                sourceFingerprint = sourceFingerprint,
                recipeRevision = revisionOf(history),
                workingWidth = workingWidth,
                workingHeight = workingHeight,
                workingChecksum = workingChecksum,
            ).also { open = it }
        }
    }

    /** Back / Discard: the operation can no longer commit. Returns false if it was not open. */
    fun cancel(operationId: String): Boolean = synchronized(lock) {
        val snap = open?.takeIf { it.operationId == operationId } ?: return false
        resolved += snap.operationId
        open = null
        true
    }

    /**
     * **Use edit.** Validates [candidate] against the open snapshot and the *current* [history]
     * and, only if everything matches, returns the history with exactly one output-space patch
     * appended. Any refusal leaves the operation open (so the user can still Discard), except
     * when it was already resolved.
     */
    fun accept(candidate: AiToolCandidate, history: EditHistory, assets: AiPatchAssets): AiAcceptResult = synchronized(lock) {
        fun no(why: AiRejection) = AiAcceptResult.Refused(why)
        fun assetNo(role: AiAssetRole, hash: String, check: AiAssetCheck) = AiAcceptResult.Refused(
            when (check) {
                is AiAssetCheck.Missing -> AiRejection.ASSET_MISSING
                is AiAssetCheck.OutsideWorkspace -> AiRejection.ASSET_OUTSIDE_WORKSPACE
                is AiAssetCheck.Undecodable -> AiRejection.ASSET_UNDECODABLE
                is AiAssetCheck.HashMismatch -> AiRejection.ASSET_HASH_MISMATCH
                is AiAssetCheck.Verified -> error("not a failure")
            },
            AiAssetFailure(role, hash, check),
        )
        if (candidate.sessionId != sessionId) return no(AiRejection.WRONG_SESSION)
        if (candidate.operationId in resolved) return no(AiRejection.ALREADY_RESOLVED)
        val snap = open ?: return no(AiRejection.NOT_OPEN)
        if (snap.operationId != candidate.operationId) return no(AiRejection.NOT_OPEN)
        if (candidate.kind != snap.kind) return no(AiRejection.WRONG_TOOL)
        if (candidate.processing != snap.kind.processing) return no(AiRejection.PROCESSING_MISMATCH)
        if (history.pending != null) return no(AiRejection.PENDING_EDIT)
        if (candidate.recipeRevision != snap.recipeRevision || revisionOf(history) != snap.recipeRevision) {
            return no(AiRejection.STALE_REVISION)
        }
        if (!isContentHash(candidate.contentHash) || (candidate.maskHash != null && !isContentHash(candidate.maskHash))) {
            return no(AiRejection.MALFORMED_HASH)
        }
        if (candidate.width <= 0 || candidate.height <= 0) return no(AiRejection.SIZE_MISMATCH)
        val stored = when (val c = assets.check(candidate.contentHash)) {
            is AiAssetCheck.Verified -> c
            else -> return assetNo(AiAssetRole.RASTER, candidate.contentHash, c)
        }
        if (stored.width != candidate.width || stored.height != candidate.height) return no(AiRejection.SIZE_MISMATCH)

        val region = candidate.region
        val (targetW, targetH) = if (region == null) {
            snap.workingWidth to snap.workingHeight
        } else {
            if (!region.isWithin(snap.workingWidth, snap.workingHeight)) return no(AiRejection.REGION_OUT_OF_BOUNDS)
            region.width to region.height
        }
        // Never label a smaller result as native resolution by stretching it up, and never
        // silently stretch a changed aspect ratio. A lower-resolution same-aspect result is
        // allowed; its native size is recorded on the patch.
        if (candidate.width > targetW || candidate.height > targetH) return no(AiRejection.UPSCALED)
        if (!sameAspect(candidate.width, candidate.height, targetW, targetH)) return no(AiRejection.ASPECT_CHANGED)
        if (candidate.maskHash != null) {
            val mask = when (val c = assets.check(candidate.maskHash)) {
                is AiAssetCheck.Verified -> c
                else -> return assetNo(AiAssetRole.MASK, candidate.maskHash, c)
            }
            if (mask.width != candidate.width || mask.height != candidate.height) return no(AiRejection.MASK_MISMATCH)
        }

        val patch = EditOperation.RasterPatch(
            id = history.nextId("ai"),
            tool = snap.kind.patchTool,
            contentHash = candidate.contentHash,
            rect = region?.normalizedIn(snap.workingWidth, snap.workingHeight) ?: NormRect.FULL,
            pixelWidth = candidate.width,
            pixelHeight = candidate.height,
            maskHash = candidate.maskHash,
            space = PatchSpace.OUTPUT,
        )
        val next = history.apply(patch)
        val record = AiPatchProvenance(
            schemaVersion = AiPatchProvenance.SCHEMA_VERSION,
            operationId = snap.operationId,
            tool = snap.kind,
            processing = snap.kind.processing,
            contentHash = candidate.contentHash,
            maskHash = candidate.maskHash,
            workingRevision = snap.recipeRevision,
            pixelWidth = candidate.width,
            pixelHeight = candidate.height,
            fullFrame = region == null,
        )
        resolved += snap.operationId
        provenance[patch.id] = record
        open = null
        AiAcceptResult.Applied(next, patch, record)
    }

    /** Provenance of the accepted patch with recipe operation [patchId], if this session made it. */
    fun provenanceOf(patchId: String): AiPatchProvenance? = synchronized(lock) { provenance[patchId] }

    /**
     * True when [history]'s committed recipe contains an AI patch, so Save must apply the #458
     * "Edited with AI" label and Digital Source Type. Undone patches don't count.
     */
    fun requiresAiLabel(history: EditHistory): Boolean =
        history.committed.operations.any { it is EditOperation.RasterPatch && it.tool in AI_PATCH_TOOLS }

    companion object {
        const val CONTRACT_VERSION = 1
        private val AI_PATCH_TOOLS = AiToolKind.entries.map { it.patchTool }.toSet()

        /** SHA-256 over the canonical JSON of the committed recipe (what the working image renders). */
        fun revisionOf(history: EditHistory): String {
            val bytes = RecipeJson.encode(history.committed).toByteArray(Charsets.UTF_8)
            return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }

        /** Same aspect within one pixel of rounding on the smaller side. */
        internal fun sameAspect(w: Int, h: Int, targetW: Int, targetH: Int): Boolean {
            val expectedH = h.toLong() * targetW
            val actualH = targetH.toLong() * w
            return kotlin.math.abs(expectedH - actualH) <= maxOf(targetW, targetH).toLong()
        }
    }
}
