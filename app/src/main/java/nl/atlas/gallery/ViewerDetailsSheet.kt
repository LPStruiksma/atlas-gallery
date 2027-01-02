package nl.atlas.gallery

import android.content.Context
import android.net.Uri
import android.os.Build
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import android.provider.MediaStore
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import nl.atlas.gallery.featureaiedit.save.AiEditLineageStore
import nl.atlas.gallery.featureaiedit.save.AiEditDetails
import nl.atlas.gallery.featureaiedit.save.aiEditDetailsFor
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.AtlasPageColor
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasDark
import nl.atlas.gallery.featuredesign.LocalAtlasPhoneDark
import nl.atlas.gallery.featuredesign.AtlasLoadingArc

internal data class ViewerDimensions(val width: Int, val height: Int)

/**
 * Read-only and on-demand: never decodes source image bytes. A revoked
 * MediaStore grant or a provider refusing WIDTH/HEIGHT returns null.
 * Do not cache by URI across changed catalogue/permission epochs.
 */
internal fun viewerQueryDimensions(context: Context, uri: String): ViewerDimensions? {
    val parsed = Uri.parse(uri)
    if (parsed.scheme != "content") return null
    return try {
        context.contentResolver.query(
            parsed,
            arrayOf(MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT),
            null, null, null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val widthIndex = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
            val heightIndex = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
            if (widthIndex < 0 || heightIndex < 0 ||
                cursor.isNull(widthIndex) || cursor.isNull(heightIndex)
            ) return@use null
            val width = cursor.getInt(widthIndex)
            val height = cursor.getInt(heightIndex)
            if (width > 0 && height > 0) ViewerDimensions(width, height) else null
        }
    } catch (_: RuntimeException) {
        // MediaStore providers can throw on stale/revoked URIs or malformed
        // metadata. A missing resolution must never crash the gallery.
        null
    }
}

/**
 * Reads the Resolution row's dimensions. The only production reader is
 * [MediaStoreViewerDimensionsReader]; tests swap it through
 * [LocalViewerDimensionsReader] so UI timing never depends on a
 * cross-process provider lookup (atlas-native#430).
 */
internal fun interface ViewerDimensionsReader {
    suspend fun read(context: Context, uri: String): ViewerDimensions?
}

internal val MediaStoreViewerDimensionsReader = ViewerDimensionsReader { context, uri ->
    withContext(Dispatchers.IO) { viewerQueryDimensions(context, uri) }
}

internal val LocalViewerDimensionsReader =
    staticCompositionLocalOf { MediaStoreViewerDimensionsReader }

/**
 * #458: reads whether this URI is a saved AI edit, from app-private lineage
 * and the current MediaStore grant. Tests swap it through
 * [LocalAiEditDetailsReader] to hold the loading state or fail like a revoked
 * grant; the sheet treats any failure as "no marker".
 */
internal fun interface AiEditDetailsReader {
    suspend fun read(context: Context, uri: String): AiEditDetails?
}

internal val LineageAiEditDetailsReader = AiEditDetailsReader { context, uri ->
    withContext(Dispatchers.IO) {
        val store = AiEditLineageStore(context.applicationContext)
        // Only show media still readable under the current grant.
        fun visible(candidate: String): Boolean = try {
            context.contentResolver.query(
                Uri.parse(candidate), arrayOf(MediaStore.MediaColumns._ID),
                null, null, null
            )?.use { it.moveToFirst() } == true
        } catch (_: RuntimeException) { false }
        aiEditDetailsFor(uri, store.get(uri), store::all, ::visible)
    }
}

internal val LocalAiEditDetailsReader =
    staticCompositionLocalOf { LineageAiEditDetailsReader }

/**
 * Samsung-like ordering: capture date, file name/path, physical file facts,
 * then photo/video camera facts.
 *
 * #details-motion: this is the ONE details surface. The viewer composes it
 * from the first pixel of a swipe-up and keeps the same node until it is
 * closed, so nothing is swapped mid-gesture. Provider reads (dimensions,
 * EXIF, AI lineage) start only once [loadMetadata] is true, i.e. when the
 * user committed to opening Details; a gesture that merely starts never
 * touches MediaStore. Until then the rows come from the catalogue record.
 */
@Composable
internal fun ViewerDetailsContent(
    media: MediaRecord,
    /** #553: who is in the photo; null (or no faces) hides the People row. */
    photoPeople: ViewerPhotoPeople? = null,
    loadMetadata: Boolean = true,
    scrollState: ScrollState = rememberScrollState(),
    modifier: Modifier = Modifier,
    actionsEnabled: Boolean = true,
    onOpenFolder: ((MediaRecord) -> Unit)? = null,
    /** Only the settled full-screen details evidence surface needs the top inset. */
    fullScreen: Boolean = false,
    /** #1653 rev 2: the date headline opens that day; null keeps it plain text. */
    onOpenDay: ((MediaRecord) -> Unit)? = null,
    onRename: ((MediaRecord) -> Unit)? = null,
    /** SAME-SPOT (#1774): earlier visits known when Details opened; null shows nothing. */
    sameSpot: nl.atlas.gallery.featureplaces.SameSpotResult? = null,
    onOpenSameSpotVisit: ((nl.atlas.gallery.featureplaces.SameSpotResult, MediaRecord) -> Unit)? = null,
    /** ORG-2 (#1568): the albums (lists) this item is in; empty hides "In albums". */
    inAlbums: List<ViewerAlbumLink> = emptyList(),
    onOpenAlbum: ((ViewerAlbumLink) -> Unit)? = null,
    /** DESIGN-8 (#142): a known place name; null leaves the headline to the date. */
    place: String? = null,
    /** NOTE-1 (#2414): what the person wrote about it, or the way to do so; null has none. */
    memory: (@Composable () -> Unit)? = null,
    /** DESIGN-8 (#142): the named actions and "More from this evening", between People and the facts. */
    actions: (@Composable () -> Unit)? = null,
    sameTime: (@Composable () -> Unit)? = null
) {
    val context = LocalContext.current
    val dimensionsReader = LocalViewerDimensionsReader.current
    val metadataReader = LocalViewerMetadataReader.current
    val facts = remember(media) { viewerDetailsFacts(media) }
    val haptics = LocalHapticFeedback.current
    fun copyValue(value: String) {
        if (!actionsEnabled || value.isBlank()) return
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("Photo detail", value))
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
        } catch (failure: RuntimeException) {
            android.util.Log.w("AtlasViewerDetails", "Clipboard write failed", failure)
        }
    }
    // #458: ordinary Details render at once; the AI marker is added in place
    // once app-private lineage confirms it. Any failure means no marker.
    val aiEditReader = LocalAiEditDetailsReader.current
    // Read once per photo and reader. A surface grabbed while closing drops
    // loadMetadata and regains it on reopen; the known answer is kept rather
    // than cleared and re-read, so the marker row never blinks out (#682).
    var aiEdit by remember(media.uri, aiEditReader) { mutableStateOf<AiEditDetails?>(null) }
    var aiEditRead by remember(media.uri, aiEditReader) { mutableStateOf(false) }
    LaunchedEffect(media.uri, aiEditReader, loadMetadata) {
        if (!loadMetadata || aiEditRead) return@LaunchedEffect
        aiEdit = try {
            aiEditReader.read(context, media.uri)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        aiEditRead = true
    }
    var dimensions by remember(media.uri, media.modifiedAtSeconds) {
        mutableStateOf<ViewerDimensions?>(null)
    }
    var queryFinished by remember(media.uri, media.modifiedAtSeconds) {
        mutableStateOf(false)
    }
    var metadata by remember(media.uri, media.modifiedAtSeconds, media.generationModified) {
        mutableStateOf<ViewerExtendedMetadata?>(null)
    }
    LaunchedEffect(media.uri, media.modifiedAtSeconds, dimensionsReader, loadMetadata) {
        if (!loadMetadata || queryFinished) return@LaunchedEffect
        dimensions = dimensionsReader.read(context, media.uri)
        queryFinished = true
    }
    LaunchedEffect(media.uri, media.modifiedAtSeconds, media.generationModified,
        metadataReader, loadMetadata) {
        if (!loadMetadata || metadata != null) return@LaunchedEffect
        metadata = metadataReader.read(context, media)
    }
    val displayedDimensions = dimensions ?: media.takeIf {
        it.widthPixels > 0 && it.heightPixels > 0
    }?.let { ViewerDimensions(it.widthPixels, it.heightPixels) }
    val capture = viewerCaptureDateMillis(facts, metadata)
    val cameraRows = if (media.isVideo) emptyList() else viewerCameraRows(metadata)
    val videoRows = if (media.isVideo) {
        viewerVideoRows(metadata, media.durationMillis)
    } else emptyList()
    // #2605: all rows came in the frame in which a swipe up began, and it lasted four times as long as it may.
    val built = rememberBuildSteps(DETAILS_STEPS, whole = scrollState.value > 0)
    Column(
        modifier.fillMaxSize().verticalScroll(scrollState)
            .padding(horizontal = VIEWER_SHEET_MARGIN)
            .then(if (fullScreen) Modifier.windowInsetsPadding(
                WindowInsets.statusBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Top)) else Modifier)
            .padding(top = if (fullScreen) 20.dp else 0.dp, bottom = 36.dp)
    ) {
            // #1653 rev 2: the day opens only when Pictures files this
            // item under a day (a capture time), never for "modified".
            val openDay = if (actionsEnabled && onOpenDay != null && capture != null &&
                media.takenAtMillis > 0L) { { onOpenDay(media) } } else null
            ViewerSheetHeader(
                remember(place, capture, facts.filename) { viewerSheetTitle(place, capture, facts.filename) },
                // Copies exactly the text on screen.
                lineModifier = { line, isDate -> copyOnLongPress(actionsEnabled, line, ::copyValue,
                    onTap = openDay.takeIf { isDate }) },
                openDay = openDay?.let { { DetailsOpenChevron("Open this day", "atlas-details-open-day", it) } })
            // #553 preserved: the same interactive People section and callbacks.
            // Keyed by the photo: nobody of the last one is named under this one while its own are looked up.
            val people = key(media.uri) { photoPeople?.let { rememberViewerPhotoPeople(media, it) } }
            BuildStep(built, 1) {
                if (photoPeople != null && people != null && people.found.isNotEmpty()) key(media.uri) {
                    Spacer(Modifier.height(12.dp))
                    ViewerPhotoPeopleSection(media, people.found, photoPeople)
                }
                memory?.invoke()
                Spacer(Modifier.height(if (memory == null) 16.dp else 8.dp))
                actions?.let { it(); Spacer(Modifier.height(20.dp)) }
            }
            BuildStep(built, 2) {
                sameTime?.let { it(); Spacer(Modifier.height(24.dp)) }
                // SAME-SPOT (#1774): above the file rows; it may arrive late, so nothing
                // a finger is heading for sits under it.
                if (sameSpot != null && sameSpot.currentUri == media.uri && onOpenSameSpotVisit != null) key(media.uri) {
                    SameSpotDetailsSection(sameSpot, { visit -> onOpenSameSpotVisit(sameSpot, visit) },
                        enabled = actionsEnabled)
                    Spacer(Modifier.height(24.dp))
                }
            }
            BuildStep(built, 3) {
                Text("Details", color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(4.dp))
                ViewerDetailRow("Name", facts.filename, actionsEnabled, ::copyValue,
                    onOpen = if (actionsEnabled && onRename != null) { { onRename(media) } } else null,
                    openLabel = "Rename file", openTag = "atlas-details-rename-file")
                if (aiEdit?.editedWithAi == true) ViewerAiEditedRow()
                aiEdit?.group?.let { group ->
                    if (group.originalUri == media.uri) {
                        ViewerDetailRow("AI versions (${group.editedUris.size})", "Saved AI edits", actionsEnabled, ::copyValue)
                    } else {
                        ViewerDetailRow("Edited from…", "Original photo (AI edit)", actionsEnabled, ::copyValue)
                    }
                }
                facts.relativeFolder?.let { folder ->
                    ViewerDetailRow("Path", folder, actionsEnabled, ::copyValue,
                        onOpen = if (actionsEnabled && onOpenFolder != null) {
                            { onOpenFolder(media) }
                        } else null, openLabel = "Open folder",
                        openTag = "atlas-details-open-folder", folderIcon = true)
                }
                facts.fileSize?.let { ViewerDetailRow("Size", it, actionsEnabled, ::copyValue) }
                val resolution = when {
                    displayedDimensions != null ->
                        "${displayedDimensions.width} × ${displayedDimensions.height}"
                    !queryFinished -> "Reading…"
                    else -> "Unavailable"
                }
                // The loading arc sits in the value line, so the row's divider stays below it.
                val resolutionLoading: (@Composable () -> Unit)? =
                    if (resolution != "Reading…") null else {
                        {
                            AtlasLoadingArc(progress = null, tag = "atlas-details-resolution-loading")
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                ViewerDetailRow("Resolution", resolution,
                    actionsEnabled && displayedDimensions != null, ::copyValue,
                    leading = resolutionLoading)
                viewerMegapixels(displayedDimensions)?.let { ViewerDetailRow("Megapixels", it, actionsEnabled, ::copyValue) }

            }
            BuildStep(built, 4) {
                if (people?.notChecked == true) PhotoPeopleNotChecked()

                if (cameraRows.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("Camera details", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("atlas-details-camera"))
                    cameraRows.forEach { ViewerDetailRow(it.label, it.value, actionsEnabled, ::copyValue) }
                }
                if (videoRows.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text("Video details", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.testTag("atlas-details-video"))
                    videoRows.forEach { ViewerDetailRow(it.label, it.value, actionsEnabled, ::copyValue) }
                }
                Spacer(Modifier.height(12.dp))
                ViewerDetailRow("Type", facts.kind, actionsEnabled, ::copyValue)
                // #1653 rev 2: on Android an album is its folder (bucket), so it
                // opens the same album page as Path.
                ViewerDetailRow("Album", facts.album, actionsEnabled, ::copyValue,
                    onOpen = if (actionsEnabled && onOpenFolder != null &&
                        facts.relativeFolder != null && facts.album.isNotBlank()) {
                        { onOpenFolder(media) }
                    } else null, openLabel = "Open album", openTag = "atlas-details-open-album")
                // ORG-2 (#1568): one row, absent when the item is in no album.
                if (inAlbums.isNotEmpty()) ViewerInAlbumsRow(inAlbums,
                    onOpen = if (actionsEnabled) onOpenAlbum else null)
                facts.modifiedAtMillis?.let {
                    ViewerDetailRow("Date modified", remember(it) {
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                            .format(Date(it))
                    }, actionsEnabled, ::copyValue)
                }
            }
    }
}

/**
 * The details surface itself: the Editorial page (paper or black, whichever
 * the phone uses) with a grab bar and the Details content, under the photo or,
 * in landscape, beside it (DESIGN-8 #142). The rows' scroll viewport ends
 * above the navigation bar while the ground runs to the screen edge (#680).
 * [contentAlpha] is read in the draw phase only, so a drag never recomposes
 * the rows (Samsung fades its rows in over the second half of the slide).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ViewerDetailsSurface(
    media: MediaRecord,
    modifier: Modifier = Modifier,
    photoPeople: ViewerPhotoPeople? = null,
    loadMetadata: Boolean = true,
    contentAlpha: () -> Float = { 1f },
    actionsEnabled: Boolean = true,
    onOpenFolder: ((MediaRecord) -> Unit)? = null,
    fullScreen: Boolean = false,
    onOpenDay: ((MediaRecord) -> Unit)? = null,
    onRename: ((MediaRecord) -> Unit)? = null,
    sameSpot: nl.atlas.gallery.featureplaces.SameSpotResult? = null,
    onOpenSameSpotVisit: ((nl.atlas.gallery.featureplaces.SameSpotResult, MediaRecord) -> Unit)? = null,
    inAlbums: List<ViewerAlbumLink> = emptyList(),
    onOpenAlbum: ((ViewerAlbumLink) -> Unit)? = null,
    place: String? = null,
    memory: (@Composable () -> Unit)? = null,
    /** NOTE-1 (#2414): the memory being typed; it has the sheet to itself. */
    typing: (@Composable (Modifier) -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    sameTime: (@Composable () -> Unit)? = null,
    /** Null (a surface that cannot be hidden) draws no grab bar. */
    onHide: (() -> Unit)? = null,
    /** The drag of the grab bar; the rows only scroll. */
    handleModifier: Modifier = Modifier,
    /** Landscape: the sheet stands at the right edge, so its left side has no window inset. */
    beside: Boolean = false
) {
    AtlasGalleryTheme(dark = LocalAtlasPhoneDark.current ?: LocalAtlasDark.current) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            val ground = AtlasPageColor
            // Counted while hidden too, so toggling the bars never moves a row.
            val edges = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).only(
                WindowInsetsSides.Bottom +
                    if (beside) WindowInsetsSides.Right else WindowInsetsSides.Horizontal)
            Column(modifier
                // The navigation band under the rows is the sheet's too: a touch there never reaches the photo.
                .pointerInput(Unit) {}
                // Past the bottom edge as well: the sheet's top follows a page swipe.
                .drawBehind { drawRoundRect(ground, size = Size(size.width, size.height * 2f),
                    cornerRadius = CornerRadius(AtlasTokens.Radii.Slab.toPx())) }
                .windowInsetsPadding(edges)) {
                if (onHide != null) ViewerSheetHandle(onHide, handleModifier)
                // #2592: the rows stay from photo to photo and only say something else; built again they were
                // most of the frame in which the next photo arrives. What one photo has of its own (where the
                // rows are scrolled to, its people, an open memory) is keyed by it, here and in the content.
                val scroll = key(media.uri) { rememberScrollState() }
                if (typing != null) key(media.uri) {
                    typing(Modifier.weight(1f).padding(horizontal = VIEWER_SHEET_MARGIN))
                }
                else Box(Modifier.weight(1f).graphicsLayer {
                    alpha = contentAlpha()
                    // #2605: hardly anything here lies over something else, so the rows fade one by one. As one
                    // they were drawn into a picture as large as the sheet first, in every frame of the fade.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }) {
                    ViewerDetailsContent(media, photoPeople, loadMetadata, scroll,
                        modifier = Modifier.testTag("atlas-details-content"),
                        actionsEnabled = actionsEnabled, onOpenFolder = onOpenFolder,
                        fullScreen = fullScreen, onOpenDay = onOpenDay, onRename = onRename,
                        sameSpot = sameSpot, onOpenSameSpotVisit = onOpenSameSpotVisit,
                        inAlbums = inAlbums, onOpenAlbum = onOpenAlbum,
                        place = place, memory = memory, actions = actions, sameTime = sameTime)
                    // More below: the last rows fade into the page.
                    if (scroll.canScrollForward) Box(Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth().height(28.dp)
                        .background(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground))))
                }
            }
        }
    }
}

/**
 * Long-press copy that leaves the value plain text: no click action, so TalkBack
 * does not announce a button with a do-nothing double-tap. The custom "Copy"
 * action is the non-gesture route.
 */
private fun Modifier.copyOnLongPress(
    enabled: Boolean, value: String, onCopy: (String) -> Unit,
    /** #1653 rev 2: a tappable value also opens its place on a plain tap. */
    onTap: (() -> Unit)? = null
): Modifier = if (!enabled) this else this
    .pointerInput(value, onTap) {
        detectTapGestures(onTap = onTap?.let { open -> { _ -> open() } },
            onLongPress = { onCopy(value) })
    }
    .semantics { onLongClick(label = "Copy") { onCopy(value); true } }

/**
 * #1653 rev 2: the one look for every tappable Details value (EDITORIAL: ink
 * text, a quiet chevron, no link blue). The chevron is a 48 dp target of its
 * own, so TalkBack offers the open action by name next to the value's Copy.
 */
@Composable
private fun DetailsOpenChevron(label: String, tag: String, onOpen: () -> Unit) {
    IconButton(onClick = onOpen, modifier = Modifier
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .semantics { contentDescription = label }
        .testTag(tag)) {
        Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ViewerDetailRow(
    label: String, value: String, actionsEnabled: Boolean = false,
    onCopy: (String) -> Unit = {}, onOpen: (() -> Unit)? = null,
    openLabel: String = "Open", openTag: String = "atlas-details-open-$label",
    folderIcon: Boolean = false,
    leading: (@Composable () -> Unit)? = null
) {
    val copy = actionsEnabled && value.isNotBlank()
    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            leading?.invoke()
            if (onOpen != null && folderIcon) {
                Icon(Icons.Outlined.Folder, contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(value, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f, fill = false)
                    .copyOnLongPress(copy, value, onCopy, onTap = onOpen)
                    .testTag("atlas-details-value-$label"))
            if (onOpen != null) DetailsOpenChevron(openLabel, openTag, onOpen)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/**
 * ORG-2 (#1568): "In albums", one label over each album's name. Every name is
 * tappable text in the Details look (ink text and a quiet 48 dp chevron, no
 * link blue) and opens that album above the viewer.
 */
@Composable
private fun ViewerInAlbumsRow(albums: List<ViewerAlbumLink>, onOpen: ((ViewerAlbumLink) -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp).testTag("atlas-details-in-albums")) {
        Text("In albums", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(3.dp))
        albums.forEach { album ->
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.heightIn(min = if (onOpen != null) 48.dp else 0.dp)) {
                Text(album.title, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false)
                        .then(if (onOpen != null) Modifier.pointerInput(album) {
                            detectTapGestures(onTap = { onOpen(album) })
                        } else Modifier)
                        .testTag("atlas-details-in-album-name"))
                if (onOpen != null) DetailsOpenChevron("Open ${album.title}",
                    "atlas-details-open-in-album") { onOpen(album) }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/**
 * #458: one plain-text row, read by TalkBack as the whole phrase. Not a
 * button and not colour-coded; it sits between Name and "Edited from…".
 */
@Composable
private fun ViewerAiEditedRow() {
    // One TalkBack stop that reads the whole phrase.
    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)
        .semantics(mergeDescendants = true) {}
        .testTag("atlas-details-ai-edited")) {
        Text(AI_EDITED_LABEL, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** The title comes first; then people and buttons, the row of photos, the facts of the file, the rest. */
private const val DETAILS_STEPS = 4

/** #458: the one user-facing phrase for a saved AI edit (Details and Photo DNA). */
internal const val AI_EDITED_LABEL = "Edited with AI"
