package nl.atlas.gallery.featureeditor.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.NameFieldFocus
import nl.atlas.gallery.featuredesign.rememberNameFieldText
import nl.atlas.gallery.featureeditor.engine.EditHistory
import nl.atlas.gallery.featureeditor.engine.EditOperation
import nl.atlas.gallery.featureeditor.engine.EditRecipe
import nl.atlas.gallery.featureeditor.engine.RecipeJson
import nl.atlas.gallery.featureeditor.filter.AtlasFilterCatalogue
import nl.atlas.gallery.featureeditor.filter.CustomFilterStore
import nl.atlas.gallery.featureeditor.filter.FilterFromPhoto
import nl.atlas.gallery.featureeditor.filter.LabColourTransfer
import nl.atlas.gallery.featureeditor.filter.LabStatistics
import nl.atlas.gallery.featureeditor.render.FilterEditorAssets
import nl.atlas.gallery.featureeditor.render.Lut3D
import java.io.File
import java.io.InputStream
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * EDIT-15 (#916): the Filters panel of the Atlas Editor. Layout, copy and states follow the
 * passed paper preflight (docs/design/editor-panels/README.md "Filters", filters.svg) and the
 * bound brief (#916 issuecomment-7674438489).
 *
 * Every change is one EditOperation.Filter through the shell's one EditHistory, so Undo, Redo,
 * Compare and the one editor Save cover it; this file never writes the photo.
 */

/** One look in the film: an Atlas catalogue look or a user's look made from a photo. */
internal data class FilterLook(
    val id: String,
    val hash: String?,
    val name: String,
    /** Strength in `0..1` a fresh pick and Reset use. */
    val defaultStrength: Double,
    val custom: Boolean = false,
)

internal object FilterLooks {
    /** The shipped Atlas looks, in catalogue order (unranked), pinned to their SHA-256. */
    val catalogue: List<FilterLook> = AtlasFilterCatalogue.looks.map {
        FilterLook(it.id, it.sha256, it.displayName, it.previewStrength)
    }

    /** A user's look at full strength: the reference photo's colour, as made. */
    const val CUSTOM_DEFAULT_STRENGTH = 1.0
    const val CUSTOM_PREFIX = "custom-"
    private val lutFile = Regex("[0-9a-f]{64}\\.lut")

    /** The user's saved looks in [directory] (CustomFilterStore's), oldest first. */
    fun saved(directory: File, store: CustomFilterStore): List<FilterLook> =
        (directory.listFiles { f -> f.isFile && lutFile.matches(f.name) } ?: emptyArray())
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
            .map { f ->
                val hash = f.name.removeSuffix(".lut")
                FilterLook(CUSTOM_PREFIX + hash, hash, store.readName(hash) ?: "My filter", CUSTOM_DEFAULT_STRENGTH, custom = true)
            }
}

/** The look the photo shows now: the last Filter step of the recipe. Null lutId is Original. */
internal fun activeFilter(recipe: EditRecipe): EditOperation.Filter? =
    recipe.operations.lastOrNull { it is EditOperation.Filter } as EditOperation.Filter?

/** What a pasted recipe turned out to be. */
internal sealed interface PasteOutcome {
    data class Apply(val op: EditOperation.Filter) : PasteOutcome
    /** [message] is the user's line; [detail] keeps the original reason for diagnostics. */
    data class Refused(val message: String, val detail: String, val cause: Throwable? = null) : PasteOutcome
}

/**
 * The Filters panel's edits as pure functions of the history, so a JVM test drives every one.
 * Each returns null when the tap changes nothing (no history entry for a no-op).
 */
internal object FilterEdits {
    fun pick(history: EditHistory, look: FilterLook?): EditOperation.Filter? {
        val active = activeFilter(history.current)
        if (look == null) {
            return if (active?.lutId == null) null else EditOperation.Filter(history.nextId("filter"), null)
        }
        if (active?.lutId == look.id) return null
        return EditOperation.Filter(history.nextId("filter"), look.id, look.hash, look.defaultStrength)
    }

    /**
     * The live strength step while the slider moves: it keeps the id of a pending Filter step,
     * so a whole drag stays one entry when the shell commits it.
     */
    fun strength(history: EditHistory, percent: Int): EditOperation.Filter? {
        val active = activeFilter(history.current) ?: return null
        val lutId = active.lutId ?: return null
        val value = percent.coerceIn(0, 100) / 100.0
        val pending = history.pending as? EditOperation.Filter
        val id = pending?.id ?: history.nextId("filter")
        return EditOperation.Filter(id, lutId, active.lutHash, value)
    }

    fun reset(history: EditHistory, look: FilterLook?): EditOperation.Filter? {
        val active = activeFilter(history.current) ?: return null
        val lutId = active.lutId ?: return null
        if (look == null || look.id != lutId || active.strength == look.defaultStrength) return null
        return EditOperation.Filter(history.nextId("filter"), lutId, active.lutHash, look.defaultStrength)
    }

    /** The current look as a recipe the user can paste onto another photo; null on Original. */
    fun copy(history: EditHistory): String? {
        val active = activeFilter(history.committed)?.takeIf { it.lutId != null } ?: return null
        val base = history.base
        return RecipeJson.encode(EditRecipe(base.sourceWidth, base.sourceHeight, listOf(active.copy(id = "filter-1"))))
    }

    /**
     * Reads [text] as an Atlas recipe and takes its look. [known] says whether this phone has
     * the look's table (a catalogue look, or a saved user look with that exact content).
     */
    fun paste(history: EditHistory, text: String?, known: (lutId: String, hash: String?) -> Boolean): PasteOutcome {
        if (text.isNullOrBlank()) return PasteOutcome.Refused("Nothing to paste. Copy a recipe first.", "clipboard empty")
        val recipe = try {
            RecipeJson.decode(text)
        } catch (e: Exception) {
            return PasteOutcome.Refused("That isn't an Atlas filter recipe.", e.toString(), e)
        }
        val op = activeFilter(recipe)?.takeIf { it.lutId != null }
            ?: return PasteOutcome.Refused("That recipe has no filter.", "recipe has no Filter step with a look")
        op.validate()?.let { return PasteOutcome.Refused("That isn't an Atlas filter recipe.", it) }
        if (!known(op.lutId!!, op.lutHash)) {
            return PasteOutcome.Refused("That filter isn't on this phone.", "unknown look ${op.lutId} hash ${op.lutHash}")
        }
        val active = activeFilter(history.current)
        if (active?.lutId == op.lutId && active.lutHash == op.lutHash && active.strength == op.strength) {
            return PasteOutcome.Refused("This photo already has that filter.", "same look and strength")
        }
        return PasteOutcome.Apply(EditOperation.Filter(history.nextId("filter"), op.lutId, op.lutHash, op.strength))
    }
}

/** A film thumbnail: the current photo through one look, or why it can't show. */
internal sealed interface FilterThumb {
    data object Loading : FilterThumb
    data class Ready(val image: ImageBitmap) : FilterThumb
    data class Unavailable(val reason: String) : FilterThumb
}

/** The From photo flow. */
internal sealed interface ReferenceStep {
    data object Idle : ReferenceStep
    /** Reading the chosen photo and making the look. */
    data object Making : ReferenceStep
    /** A look is made; the user names it (or cancels and nothing changes). */
    class Naming(val lut: ByteArray, val suggestedName: String) : ReferenceStep
    /** The chosen photo couldn't be read or the look couldn't be kept; [detail] is the raw reason. */
    data class Failed(val message: String, val detail: String) : ReferenceStep
}

/** Everything the stateless panel draws. */
internal data class FiltersPanelUi(
    val looks: List<FilterLook>,
    val original: ImageBitmap? = null,
    val thumbs: Map<String, FilterThumb> = emptyMap(),
    /** Null: Original. */
    val selectedId: String? = null,
    val strength: Double = 0.0,
    val reference: ReferenceStep = ReferenceStep.Idle,
    /** An invalid paste, shown inline; history is unchanged. */
    val pasteProblem: String? = null,
    val menuOpen: Boolean = false,
    val canCopy: Boolean = false,
    /** Null when Paste is available; otherwise why not, read out with the disabled item. */
    val pasteUnavailable: String? = null,
    val enabled: Boolean = true,
) {
    val selected: FilterLook? get() = looks.firstOrNull { it.id == selectedId }
    val hasSavedLooks: Boolean get() = looks.any { it.custom }
    val strengthPercent: Int get() = (strength * 100).roundToInt()
    val canReset: Boolean get() = selected?.let { (it.defaultStrength * 100).roundToInt() != strengthPercent } == true
}

internal interface FiltersPanelActions {
    fun fromPhoto() {}
    fun pick(look: FilterLook?) {}
    fun strength(percent: Int) {}
    fun strengthDone() {}
    fun reset() {}
    fun menu(open: Boolean) {}
    fun copyRecipe() {}
    fun pasteRecipe() {}
    fun dismissProblem() {}
    fun saveName(name: String) {}
    fun cancelName() {}
}

private val ThumbSize = 64.dp
private val TileWidth = 76.dp

/** EDIT-15 Filters panel, stateless: film, strength row, overflow and the From photo states. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FiltersPanel(ui: FiltersPanelUi, actions: FiltersPanelActions, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val count = ui.looks.size + 1
    val density = LocalDensity.current
    val tileWidth = TileWidth * density.fontScale.coerceIn(1f, 1.6f)
    val film = rememberScrollState()
    // Keep the chosen look in view (opening on a filtered photo, Undo, Paste): centre its tile.
    val selectedIndex = ui.looks.indexOfFirst { it.id == ui.selectedId }.let { if (it < 0) 0 else it + 1 }
    LaunchedEffect(selectedIndex, film.maxValue) {
        with(density) {
            val step = (tileWidth + 8.dp).toPx()
            val target = 12.dp.toPx() + step * (selectedIndex + 1) + tileWidth.toPx() / 2 - film.viewportSize / 2f
            film.scrollTo(target.roundToInt().coerceIn(0, film.maxValue))
        }
    }
    Column(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp).testTag("atlas-filters-panel")) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(film).padding(horizontal = 12.dp)
                .testTag("atlas-filters-film"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FromPhotoTile(ui, actions, tileWidth)
            LookTile(
                name = "Original", index = 1, count = count, thumb = ui.original?.let { FilterThumb.Ready(it) } ?: FilterThumb.Loading,
                selected = ui.selectedId == null, strengthPercent = null, enabled = ui.enabled,
                tag = "atlas-filters-tile-original", width = tileWidth, onClick = { actions.pick(null) },
            )
            ui.looks.forEachIndexed { i, look ->
                val thumb = ui.thumbs[look.id] ?: FilterThumb.Loading
                LookTile(
                    name = look.name, index = i + 2, count = count, thumb = thumb,
                    selected = ui.selectedId == look.id,
                    strengthPercent = if (ui.selectedId == look.id) ui.strengthPercent else null,
                    enabled = ui.enabled && thumb !is FilterThumb.Unavailable,
                    tag = "atlas-filters-tile-${look.id}", width = tileWidth, onClick = { actions.pick(look) },
                )
            }
        }
        InlineMessage(ui, actions)
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalArrangement = Arrangement.Center,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val look = ui.selected
            if (look != null) {
                Text("Strength", style = MaterialTheme.typography.labelLarge, color = colors.onSurface,
                    modifier = Modifier.align(Alignment.CenterVertically))
                Slider(
                    value = ui.strengthPercent.toFloat(), valueRange = 0f..100f,
                    onValueChange = { actions.strength(it.roundToInt()) },
                    onValueChangeFinished = actions::strengthDone,
                    enabled = ui.enabled,
                    modifier = Modifier.weight(1f).widthIn(min = 120.dp).heightIn(min = 48.dp)
                        .align(Alignment.CenterVertically)
                        .semantics {
                            contentDescription = "${look.name} strength"
                            stateDescription = "${ui.strengthPercent} percent"
                        }
                        .testTag("atlas-filters-strength"),
                )
                Text(
                    ui.strengthPercent.toString(), style = MaterialTheme.typography.labelLarge, color = colors.onSurface,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(min = 32.dp).align(Alignment.CenterVertically)
                        .clearAndSetSemantics {}.testTag("atlas-filters-strength-value"),
                )
                TextButton(
                    onClick = actions::reset, enabled = ui.enabled && ui.canReset,
                    modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically).testTag("atlas-filters-reset"),
                ) { Text("Reset") }
            } else {
                Text(
                    if (ui.hasSavedLooks) "Pick a look for this photo." else "No saved filters yet. Create one from a photo.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f).align(Alignment.CenterVertically).padding(vertical = 12.dp)
                        .testTag("atlas-filters-hint"),
                )
            }
            Box(Modifier.align(Alignment.CenterVertically)) {
                IconButton(
                    onClick = { actions.menu(true) }, enabled = ui.enabled,
                    modifier = Modifier.size(48.dp).testTag("atlas-filters-more"),
                ) { Icon(Icons.Filled.MoreVert, "More filter options") }
                DropdownMenu(expanded = ui.menuOpen, onDismissRequest = { actions.menu(false) }) {
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text("Copy recipe")
                                if (!ui.canCopy) Text("Pick a look to copy it", style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        onClick = actions::copyRecipe, enabled = ui.canCopy,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-filters-copy"),
                    )
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text("Paste recipe")
                                ui.pasteUnavailable?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        },
                        onClick = actions::pasteRecipe, enabled = ui.pasteUnavailable == null,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-filters-paste"),
                    )
                }
            }
        }
    }
    val naming = ui.reference as? ReferenceStep.Naming
    if (naming != null) NameFilterDialog(naming.suggestedName, actions)
}

@Composable
private fun FromPhotoTile(ui: FiltersPanelUi, actions: FiltersPanelActions, width: androidx.compose.ui.unit.Dp) {
    val colors = MaterialTheme.colorScheme
    val making = ui.reference == ReferenceStep.Making
    Column(
        Modifier.width(width).heightIn(min = 48.dp)
            .selectable(selected = false, enabled = ui.enabled && !making, onClick = actions::fromPhoto)
            .semantics(mergeDescendants = true) {
                contentDescription = "From photo, make a filter from one of your photos"
                if (making) stateDescription = "Making filter"
            }
            .testTag("atlas-filters-from-photo"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(ThumbSize).clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            // No spinner: the step is short and the message row says what runs (no endless motion).
            Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null,
                tint = if (making) colors.onSurfaceVariant.copy(alpha = 0.5f) else colors.primary)
        }
        Text("From photo", style = MaterialTheme.typography.labelMedium, color = colors.onSurface,
            maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp).clearAndSetSemantics {})
    }
}

@Composable
private fun LookTile(
    name: String,
    index: Int,
    count: Int,
    thumb: FilterThumb,
    selected: Boolean,
    strengthPercent: Int?,
    enabled: Boolean,
    tag: String,
    width: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.width(width).heightIn(min = 48.dp)
            .selectable(selected = selected, enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = "$name, filter, $index of $count"
                stateDescription = buildString {
                    append(if (selected) "selected" else "not selected")
                    if (strengthPercent != null) append(", strength $strengthPercent percent")
                    if (thumb is FilterThumb.Unavailable) append(", preview unavailable")
                    if (thumb == FilterThumb.Loading) append(", preview loading")
                }
            }
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(ThumbSize).clearAndSetSemantics {}) {
            val shape = RoundedCornerShape(8.dp)
            when (thumb) {
                is FilterThumb.Ready -> Image(
                    thumb.image, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(shape),
                )
                FilterThumb.Loading -> Box(Modifier.fillMaxSize().clip(shape).background(colors.surfaceContainerHigh))
                is FilterThumb.Unavailable -> Box(
                    Modifier.fillMaxSize().clip(shape).background(colors.surfaceContainerHigh).padding(4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Preview unavailable", style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            // Quiet Frame v3 signature: the held sphere on the chosen tile's corner, 2 dp halo.
            if (selected) AtlasSelectionSphere(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp))
        }
        Text(
            name, style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.primary else colors.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp).clearAndSetSemantics {},
        )
        if (strengthPercent != null) Text(
            strengthPercent.toString(), style = MaterialTheme.typography.labelSmall, color = colors.primary,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
private fun InlineMessage(ui: FiltersPanelUi, actions: FiltersPanelActions) {
    val failed = ui.reference as? ReferenceStep.Failed
    val text = when {
        failed != null -> failed.message
        ui.reference == ReferenceStep.Making -> "Making a filter from your photo…"
        ui.pasteProblem != null -> ui.pasteProblem
        else -> return
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("atlas-filters-message"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
        if (failed != null) {
            TextButton(onClick = actions::fromPhoto, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-filters-choose-another")) {
                Text("Choose another photo")
            }
        }
        if (failed != null || ui.pasteProblem != null) {
            TextButton(onClick = actions::dismissProblem, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-filters-dismiss")) {
                Text("Dismiss")
            }
        }
    }
}

/** Names of a user look: CustomFilterStore's rule (1 to 64 characters, no control characters). */
internal fun validFilterName(name: String): Boolean {
    val t = name.trim()
    return t.isNotEmpty() && t.length <= 64 && t.none { it.isISOControl() }
}

@Composable
private fun NameFilterDialog(suggested: String, actions: FiltersPanelActions) {
    var name by rememberSaveable(suggested) { mutableStateOf(suggested) }
    // #1647: the suggested name opens selected with the keyboard up, so typing replaces it.
    val field = rememberNameFieldText(name)
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = actions::cancelName,
        title = { Text("Name filter") },
        text = {
            OutlinedTextField(
                value = field.value, onValueChange = { next -> field.edit(next) { name = it.take(64) } },
                singleLine = true,
                label = { Text("Filter name") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    if (validFilterName(name)) actions.saveName(name.trim())
                    else defaultKeyboardAction(ImeAction.Done)
                }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("atlas-filters-name-field"),
            )
            NameFieldFocus(focus)
        },
        confirmButton = {
            TextButton(onClick = { actions.saveName(name.trim()) }, enabled = validFilterName(name),
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-filters-name-save")) { Text("Save filter") }
        },
        dismissButton = {
            TextButton(onClick = actions::cancelName, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-filters-name-cancel")) {
                Text("Cancel")
            }
        },
        modifier = Modifier.testTag("atlas-filters-name-dialog"),
    )
}

// ---------------------------------------------------------------------------------------------
// Stateful host
// ---------------------------------------------------------------------------------------------

/** Opens the scoped system photo picker for one reference photo (no media permission). */
internal fun interface ReferencePicker {
    fun pick(onResult: (Uri?) -> Unit)

    /**
     * A photo the picker delivered after the activity was recreated while it was open (rotation),
     * when the callback of [pick] no longer exists; null when there is none. Taking it clears it.
     */
    fun takeDelivered(): Uri? = null
}

/** Where Copy recipe puts the text and Paste recipe reads it. */
internal interface RecipeClipboard {
    fun hasText(): Boolean
    fun read(): String?
    fun write(text: String)
}

/**
 * What the panel needs from the app: the packaged LUTs, the app-private user-look folder
 * (CustomFilterStore's, under filesDir) and a reference-photo decoder.
 */
internal class FiltersEnvironment(
    val openAsset: (String) -> InputStream,
    val storeDirectory: File,
    val decodeReference: suspend (Uri) -> Bitmap,
) {
    val store = CustomFilterStore(storeDirectory)

    /** True when this phone has the table [lutId] names, with exactly [hash] when given. */
    fun knows(lutId: String, hash: String?): Boolean {
        if (lutId.startsWith(FilterLooks.CUSTOM_PREFIX)) {
            val h = hash ?: return false
            return lutId == FilterLooks.CUSTOM_PREFIX + h && store.read(h) != null
        }
        val look = AtlasFilterCatalogue.find(lutId) ?: return false
        return hash == null || hash == look.sha256
    }

    companion object {
        fun filtersDirectory(context: Context) = File(context.filesDir, "editor-filters")

        fun of(context: Context): FiltersEnvironment {
            val app = context.applicationContext
            return FiltersEnvironment({ app.assets.open(it) }, filtersDirectory(app)) { uri ->
                withContext(Dispatchers.IO) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val long = maxOf(info.size.width, info.size.height)
                        if (long > REFERENCE_DECODE_EDGE) decoder.setTargetSampleSize(long / REFERENCE_DECODE_EDGE)
                    }
                }
            }
        }

        private const val REFERENCE_DECODE_EDGE = 512
    }
}

/**
 * The scoped system photo picker. Call it from a composable that stays composed while the editor
 * is open (the editor host), so its registration and a result delivered after the activity was
 * recreated survive; such a result waits in [ReferencePicker.takeDelivered] (saved state).
 */
@Composable
internal fun rememberSystemReferencePicker(): ReferencePicker {
    var callback by remember { mutableStateOf<((Uri?) -> Unit)?>(null) }
    var delivered by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val cb = callback
        callback = null
        if (cb != null) cb(uri) else if (uri != null) delivered = uri.toString()
    }
    return remember(launcher) {
        object : ReferencePicker {
            override fun pick(onResult: (Uri?) -> Unit) {
                callback = onResult
                launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }

            override fun takeDelivered(): Uri? = delivered?.let(Uri::parse).also { delivered = null }
        }
    }
}

@Composable
internal fun rememberSystemRecipeClipboard(): RecipeClipboard {
    val context = LocalContext.current
    return remember(context) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        object : RecipeClipboard {
            override fun hasText() = cm?.hasPrimaryClip() == true &&
                cm.primaryClipDescription?.hasMimeType("text/*") == true
            override fun read(): String? = cm?.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(context)?.toString()
            override fun write(text: String) { cm?.setPrimaryClip(ClipData.newPlainText("Atlas filter recipe", text)) }
        }
    }
}

/**
 * The Filters panel wired to the shell: [history] is the shell's one history; [commit] makes one
 * history entry, [preview] shows a live slider step, [commitPending] ends the drag. [photo] is the
 * editor's upright proxy; thumbnails and From photo read it, never the file.
 */
@Composable
internal fun FiltersPanelHost(
    history: EditHistory,
    photo: Bitmap?,
    enabled: Boolean,
    commit: (EditOperation) -> Unit,
    preview: (EditOperation) -> Unit,
    commitPending: () -> Unit,
    environment: FiltersEnvironment = LocalContext.current.let { ctx -> remember(ctx) { FiltersEnvironment.of(ctx) } },
    picker: ReferencePicker = rememberSystemReferencePicker(),
    clipboard: RecipeClipboard = rememberSystemRecipeClipboard(),
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val thumbPx = with(density) { ThumbSize.roundToPx() }.coerceAtLeast(16)
    val latestHistory by rememberUpdatedState(history)

    var savedVersion by remember { mutableIntStateOf(0) }
    var saved by remember { mutableStateOf<List<FilterLook>>(emptyList()) }
    LaunchedEffect(environment, savedVersion) {
        saved = withContext(Dispatchers.IO) {
            runCatching { FilterLooks.saved(environment.storeDirectory, environment.store) }
                .onFailure { Log.w(TAG, "saved filters unreadable", it) }.getOrDefault(emptyList())
        }
    }
    val looks = remember(saved) { FilterLooks.catalogue + saved }

    val base = remember(photo, thumbPx) { photo?.let { squareThumb(it, thumbPx) } }
    val original = remember(base) { base?.asImageBitmap() }
    val thumbAssets = remember(environment) {
        FilterEditorAssets(environment.openAsset, environment.store, reportLoadFailure = { Log.w(TAG, "filter table load failed", it) })
    }
    val thumbLock = remember { Mutex() }
    var thumbs by remember(base) { mutableStateOf<Map<String, FilterThumb>>(emptyMap()) }
    LaunchedEffect(base, looks) {
        val b = base ?: return@LaunchedEffect
        for (look in looks) {
            if (thumbs[look.id] is FilterThumb.Ready) continue
            val thumb = withContext(Dispatchers.Default) {
                thumbLock.withLock {
                    try {
                        val lut = thumbAssets.lut(look.id, look.hash)
                        if (lut == null) FilterThumb.Unavailable("table for ${look.id} missing or altered")
                        else FilterThumb.Ready(applyLut(b, lut, look.defaultStrength.toFloat()).asImageBitmap())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "thumbnail for ${look.id} failed", e)
                        FilterThumb.Unavailable(e.toString())
                    }
                }
            }
            thumbs = thumbs + (look.id to thumb)
        }
    }

    var reference by remember { mutableStateOf<ReferenceStep>(ReferenceStep.Idle) }
    var pasteProblem by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var pasteUnavailable by remember { mutableStateOf<String?>(null) }

    val active = activeFilter(history.current)
    val ui = FiltersPanelUi(
        looks = looks, original = original, thumbs = thumbs,
        selectedId = active?.lutId, strength = active?.strength ?: 0.0,
        reference = reference, pasteProblem = pasteProblem, menuOpen = menuOpen,
        canCopy = activeFilter(history.committed)?.lutId != null,
        pasteUnavailable = pasteUnavailable, enabled = enabled,
    )

    fun makeFromReference(uri: Uri) {
        val source = base ?: return
        reference = ReferenceStep.Making
        scope.launch {
            reference = try {
                val bytes = withContext(Dispatchers.Default) {
                    val ref = environment.decodeReference(uri)
                    val refStats = labStatistics(ref)
                    FilterFromPhoto.derive(labStatistics(source), refStats)
                }
                ReferenceStep.Naming(bytes, "My filter ${saved.size + 1}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The working edit is untouched: nothing reached the history.
                Log.w(TAG, "reference photo unreadable: $uri", e)
                ReferenceStep.Failed("Couldn't read that photo.", e.toString())
            }
        }
    }

    val actions = object : FiltersPanelActions {
        override fun fromPhoto() {
            pasteProblem = null
            reference = ReferenceStep.Idle
            // Cancelled: null, and nothing changes (no message, no history entry).
            picker.pick { uri -> if (uri != null) makeFromReference(uri) }
        }

        override fun pick(look: FilterLook?) {
            pasteProblem = null
            commitPending()
            FilterEdits.pick(latestHistory, look)?.let(commit)
        }

        override fun strength(percent: Int) {
            FilterEdits.strength(latestHistory, percent)?.let(preview)
        }

        override fun strengthDone() = commitPending()

        override fun reset() {
            commitPending()
            val look = looks.firstOrNull { it.id == activeFilter(latestHistory.current)?.lutId }
            FilterEdits.reset(latestHistory, look)?.let(commit)
        }

        override fun menu(open: Boolean) {
            if (open) pasteUnavailable = if (clipboard.hasText()) null else "Nothing copied yet"
            menuOpen = open
        }

        override fun copyRecipe() {
            menuOpen = false
            FilterEdits.copy(latestHistory)?.let(clipboard::write)
        }

        override fun pasteRecipe() {
            menuOpen = false
            commitPending()
            val text = clipboard.read()
            scope.launch {
                val outcome = withContext(Dispatchers.IO) { FilterEdits.paste(latestHistory, text, environment::knows) }
                when (outcome) {
                    // The id comes from the history as it is now: the user may have picked a look
                    // while the recipe was being checked.
                    is PasteOutcome.Apply -> {
                        pasteProblem = null
                        commitPending()
                        commit(outcome.op.copy(id = latestHistory.nextId("filter")))
                    }
                    is PasteOutcome.Refused -> {
                        Log.w(TAG, "paste refused: ${outcome.detail}", outcome.cause)
                        pasteProblem = outcome.message
                    }
                }
            }
        }

        override fun dismissProblem() {
            pasteProblem = null
            if (reference is ReferenceStep.Failed) reference = ReferenceStep.Idle
        }

        override fun saveName(name: String) {
            val naming = reference as? ReferenceStep.Naming ?: return
            reference = ReferenceStep.Making
            scope.launch {
                try {
                    val stored = withContext(Dispatchers.IO) { environment.store.save(naming.lut, name) }
                    reference = ReferenceStep.Idle
                    savedVersion++
                    commitPending()
                    commit(EditOperation.Filter(latestHistory.nextId("filter"), stored.id, stored.sha256, FilterLooks.CUSTOM_DEFAULT_STRENGTH))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "user filter not kept", e)
                    reference = ReferenceStep.Failed("Couldn't keep the filter.", e.toString())
                }
            }
        }

        override fun cancelName() { reference = ReferenceStep.Idle }
    }

    // A reference chosen while the activity was being recreated: make the look now.
    LaunchedEffect(base) {
        if (base != null) picker.takeDelivered()?.let(::makeFromReference)
    }

    FiltersPanel(ui, actions)
}

private const val TAG = "AtlasFilters"

/** Centre square of [photo], [edge] px: the same crop for Original and every look. */
internal fun squareThumb(photo: Bitmap, edge: Int): Bitmap {
    val src = if (photo.config == Bitmap.Config.HARDWARE) photo.copy(Bitmap.Config.ARGB_8888, false) else photo
    val side = min(src.width, src.height)
    val crop = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(crop, edge, edge, true)
    if (crop !== src && crop !== scaled) crop.recycle()
    return if (scaled.config == Bitmap.Config.ARGB_8888) scaled else scaled.copy(Bitmap.Config.ARGB_8888, false)
}

/**
 * [lut] at [strength] on encoded sRGB pixels: the look's own lattice lookup mixed with the
 * input, as AtlasLut.sample does (the design evidence pipeline, README "Filters").
 */
internal fun applyLut(source: Bitmap, lut: Lut3D, strength: Float): Bitmap {
    val w = source.width; val h = source.height
    val px = IntArray(w * h)
    source.getPixels(px, 0, w, 0, 0, w, h)
    val out = FloatArray(3)
    for (i in px.indices) {
        val c = px[i]
        val r = ((c shr 16) and 0xff) / 255f
        val g = ((c shr 8) and 0xff) / 255f
        val b = (c and 0xff) / 255f
        lut.sample(r, g, b, out)
        val nr = r + (out[0] - r) * strength
        val ng = g + (out[1] - g) * strength
        val nb = b + (out[2] - b) * strength
        px[i] = (c and 0xff000000.toInt()) or (unit(nr) shl 16) or (unit(ng) shl 8) or unit(nb)
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

private fun unit(v: Float) = (v * 255f).roundToInt().coerceIn(0, 255)

/** Lab summary of up to 64 x 64 samples of [bitmap] (FilterFromPhoto keeps no pixels). */
internal fun labStatistics(bitmap: Bitmap): LabStatistics {
    val w = min(64, bitmap.width).coerceAtLeast(1)
    val h = min(64, bitmap.height).coerceAtLeast(1)
    val small = if (bitmap.width == w && bitmap.height == h && bitmap.config != Bitmap.Config.HARDWARE) bitmap
    else Bitmap.createScaledBitmap(
        if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap, w, h, true,
    )
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    val rgb = px.map { c ->
        doubleArrayOf(((c shr 16) and 0xff) / 255.0, ((c shr 8) and 0xff) / 255.0, (c and 0xff) / 255.0)
    }
    return LabColourTransfer.statistics(rgb)
}
