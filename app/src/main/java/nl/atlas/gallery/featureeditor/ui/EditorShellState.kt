package nl.atlas.gallery.featureeditor.ui

import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation

/**
 * EDIT-4 (#634): the Atlas Editor shell as plain data, so every state the design board names
 * (opening, compare, dirty Back, Save menu, saving, save failed, unavailable, decode error,
 * Revert) is a value a JVM test can drive and a screenshot test can render.
 *
 * The shell owns no pixels and no tools: tools (M2 to M5) only ever call [edit] with an
 * [EditOperation] through the one [EditHistory], and Save always writes [EditHistory.committed].
 */
internal data class EditorShellState(
    val open: EditorOpen = EditorOpen.Opening,
    /** Null until the photo is open. */
    val history: EditHistory? = null,
    /** An unchanged Atlas Save of this photo exists, so Revert can restore its original bytes. */
    val canRevertFile: Boolean = false,
    val save: EditorSave = EditorSave.Idle,
    val dialog: EditorDialog = EditorDialog.None,
    val saveMenuOpen: Boolean = false,
    /** The open tool panel (EDIT-15 onward); null shows the photo with only the tool tabs. */
    val tool: EditorTool? = null,
    /** Multi-operation user actions from [editAll] (EDIT-16), so Undo and Redo move them as one step. */
) {
    val isDirty: Boolean get() = history?.isDirty == true
    val isBusy: Boolean get() = save is EditorSave.Saving || save == EditorSave.Reverting ||
        (open as? EditorOpen.Interrupted)?.resolving == true
    val canUndo: Boolean get() = !isBusy && history?.canUndo == true
    val canRedo: Boolean get() = !isBusy && history?.canRedo == true
    val canSave: Boolean get() = open == EditorOpen.Ready && isDirty && !isBusy
    val canSaveCopy: Boolean get() = canSave
    val showRevert: Boolean get() = open == EditorOpen.Ready && canRevertFile
    val showCompare: Boolean get() = open == EditorOpen.Ready && isDirty
    val comparing: Boolean get() = history?.comparing == true

    fun opened(history: EditHistory, canRevertFile: Boolean) = copy(
        open = EditorOpen.Ready, history = history, canRevertFile = canRevertFile,
        save = EditorSave.Idle, dialog = EditorDialog.None, saveMenuOpen = false,
    )

    fun failedToOpen(reason: EditorOpen) = copy(open = reason, history = null, save = EditorSave.Idle)

    /** The user chose to finish the interrupted write. */
    fun resolvingInterrupted(): EditorShellState {
        val o = open as? EditorOpen.Interrupted ?: return this
        return if (!o.canFinish) this else copy(open = o.copy(resolving = true))
    }

    fun reopening() = copy(open = EditorOpen.Opening, dialog = EditorDialog.None, saveMenuOpen = false)

    /** The one way tools change the picture. Ignored while a save or revert runs. */
    fun edit(op: EditOperation): EditorShellState {
        val h = history ?: return this
        if (isBusy) return this
        return copy(history = h.apply(op))
    }

    /**
     * One user action made of several operations (EDIT-16 Decorate: Forward/Back re-adds layers in
     * their new order). All apply at once and one [undo] or [redo] moves the whole batch. The batch
     * is read from the operation ids ([batchAtTop]), which travel with the history through
     * rotation and a reopened recipe, so it needs no state of its own.
     */
    fun editAll(ops: List<EditOperation>): EditorShellState {
        if (ops.size <= 1) return ops.firstOrNull()?.let(::edit) ?: this
        val h = history ?: return this
        if (isBusy) return this
        return copy(history = ops.fold(h) { acc, op -> acc.apply(op) })
    }

    /** Drops a live change of [previewEdit] (a drag cancelled or about to be committed by [edit]). */
    fun cancelEdit(): EditorShellState {
        val h = history ?: return this
        return copy(history = h.cancelPending())
    }

    /**
     * A live, uncommitted change (a slider being dragged): it shows on the photo but is no
     * history entry until [commitEdit], so one drag is one Undo step. Ignored while busy.
     */
    fun previewEdit(op: EditOperation): EditorShellState {
        val h = history ?: return this
        if (isBusy) return this
        return copy(history = h.preview(op))
    }

    /** Turns the live change of [previewEdit] into one history entry. */
    fun commitEdit(): EditorShellState {
        val h = history ?: return this
        return copy(history = h.commit())
    }

    /**
     * Opens [tool]'s panel; selecting the open tool closes it. Tools whose panel has not merged
     * yet ([EditorTool.available] false) stay closed.
     */
    fun selectTool(tool: EditorTool): EditorShellState = when {
        !tool.available || open != EditorOpen.Ready -> this
        this.tool == tool -> copy(tool = null, history = history?.commit())
        else -> copy(tool = tool, history = history?.commit())
    }

    fun undo(): EditorShellState {
        if (!canUndo) return this
        val h = history!!
        val n = if (h.pending != null) 1 else batchAtTop(h.applied)
        return copy(history = (1..n).fold(h) { acc, _ -> acc.undo() })
    }

    fun redo(): EditorShellState {
        if (!canRedo) return this
        val h = history!!
        val n = batchAtTop(h.redoStack)
        return copy(history = (1..n).fold(h) { acc, _ -> acc.redo() })
    }

    /** Press-and-hold compare (preview or the Compare button). Never changes the recipe. */
    fun compare(on: Boolean): EditorShellState {
        val h = history ?: return this
        if (on && !showCompare) return this
        return copy(history = h.setComparing(on))
    }

    fun openSaveMenu(open: Boolean) = copy(saveMenuOpen = open && canSaveCopy)

    fun startSave(mode: EditorSaveMode): EditorShellState =
        if (!canSave) this else copy(save = EditorSave.Saving(mode), saveMenuOpen = false, history = history!!.commit().setComparing(false))

    fun saveFailed(mode: EditorSaveMode, why: SaveProblem = SaveProblem.FAILED) = copy(save = EditorSave.Failed(mode, why))
    /** EDIT-3 could not confirm whether an earlier copy request published a copy. */
    fun copyUnresolved() = copy(save = EditorSave.CopyUnresolved)
    fun copyOffered() = copy(save = EditorSave.CopyOffered)
    fun saveDismissed() = copy(save = EditorSave.Idle)

    fun askRevert() = if (!showRevert || isBusy) this else copy(dialog = EditorDialog.Revert, saveMenuOpen = false)
    fun startRevert() = copy(dialog = EditorDialog.None, save = EditorSave.Reverting)
    fun revertFailed() = copy(save = EditorSave.RevertFailed)
    /** The photo changed outside Atlas after its Save: Revert needs the user's explicit yes. */
    fun askRevertChangedOutside() = copy(save = EditorSave.Idle, dialog = EditorDialog.RevertChangedOutside)

    fun dismissDialog() = copy(dialog = EditorDialog.None)

    /**
     * Cancel, gesture Back and system Back all land here. A dirty recipe asks
     * "Discard changes?" (Keep editing is the default); a clean one closes at once.
     */
    fun back(): Pair<EditorShellState, Boolean> = when {
        dialog != EditorDialog.None -> copy(dialog = EditorDialog.None) to false
        saveMenuOpen -> copy(saveMenuOpen = false) to false
        isBusy -> this to false // a Save in flight finishes or fails first
        save != EditorSave.Idle -> copy(save = EditorSave.Idle) to false
        isDirty -> copy(dialog = EditorDialog.Discard, history = history!!.setComparing(false)) to false
        else -> this to true
    }
}

internal enum class EditorSaveMode { IN_PLACE, COPY }

/** Operation ids of one [EditorShellState.editAll] action: first and last applied, and how many. */
/**
 * Decorate gives every operation of one user action the same base id (`deco-7`, `deco-7.1`,
 * `deco-7.2`, ...; DecorateEdits.Ids) and every action a fresh base. The batch on top of [stack]
 * (applied or redo; both end with the next step) is the run of operations sharing that base.
 */
private val BATCH_ID = Regex("""^(deco-\d+)(?:\.\d+)?$""")

internal fun batchAtTop(stack: List<EditOperation>): Int {
    val base = stack.lastOrNull()?.id?.let { BATCH_ID.matchEntire(it)?.groupValues?.get(1) } ?: return 1
    var n = 0
    for (op in stack.asReversed()) {
        if (BATCH_ID.matchEntire(op.id)?.groupValues?.get(1) == base) n++ else break
    }
    return n.coerceAtLeast(1)
}

internal sealed interface EditorOpen {
    /** Decoding; the hairline runs and the count reads 00 / 01. */
    data object Opening : EditorOpen
    data object Ready : EditorOpen
    /** Access was revoked or the item is gone: "Photo unavailable". */
    data object Unavailable : EditorOpen
    /** The file could not be decoded: "Couldn't open photo". */
    data object DecodeFailed : EditorOpen
    /**
     * An earlier Atlas Save of this photo was interrupted and EDIT-3 could not settle it on its own
     * (`EditorSaver.recover` conflict). The user chooses: finish writing the edit (only with an
     * [observedSha] to check against) or leave the photo as it is. [resolving] while the write runs.
     */
    data class Interrupted(val observedSha: String?, val resolving: Boolean = false) : EditorOpen {
        val canFinish: Boolean get() = observedSha != null && !resolving
    }
}

internal sealed interface EditorSave {
    data object Idle : EditorSave
    data class Saving(val mode: EditorSaveMode) : EditorSave
    data class Failed(val mode: EditorSaveMode, val why: SaveProblem = SaveProblem.FAILED) : EditorSave
    /** A copy request whose result EDIT-3 cannot prove: Try again (same request) or Stop. */
    data object CopyUnresolved : EditorSave
    /** The format can't be written in place (HEIF and similar): offer Save as copy. */
    data object CopyOffered : EditorSave
    data object Reverting : EditorSave
    data object RevertFailed : EditorSave
}

/** Why a Save stopped. [SOURCE_CHANGED]: another app changed the photo; it was reopened. */
internal enum class SaveProblem { FAILED, CONSENT_DECLINED, SOURCE_CHANGED }

internal enum class EditorDialog { None, Discard, Revert, RevertChangedOutside }

/**
 * The tool categories of the EDIT-0 layout. Each stays a disabled tab until its panel unit
 * (M2 to M5, AI per EDIT-5) merges; no tab shows controls that do nothing. A panel unit sets its
 * entry's [available] and adds its panel to the host's tool slot; the shell needs no other change.
 */
internal enum class EditorTool(
    val label: String,
    val tag: String,
    val available: Boolean = false,
    /** The panel draws the photo itself (a stage you draw on) and takes the preview's place. */
    val ownsStage: Boolean = false,
) {
    TRANSFORM("Transform", "transform"),
    ADJUST("Adjust", "adjust"),
    FILTERS("Filters", "filters", available = true), // EDIT-15 (#916)
    DECORATE("Decorate", "decorate", available = true, ownsStage = true), // EDIT-16 (#917)
    AI("AI", "ai"),
}

/** How the editor closed, for the viewer to refresh the right photo. */
internal sealed interface EditorExit {
    data object Cancelled : EditorExit
    data class SavedInPlace(val uri: String) : EditorExit
    data class SavedCopy(val uri: String) : EditorExit
}
