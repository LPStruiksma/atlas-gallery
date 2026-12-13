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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.contentDescription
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
import nl.atlas.gallery.featuredesign.darkGalleryColors
import nl.atlas.gallery.featuredesign.AtlasTokens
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
    onOpenAlbum: ((ViewerAlbumLink) -> Unit)? = null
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
    Column(
        modifier.fillMaxSize().verticalScroll(scrollState)
            .padding(horizontal = 24.dp)
            .then(if (fullScreen) Modifier.windowInsetsPadding(
                WindowInsets.statusBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Top)) else Modifier)
            .padding(top = 20.dp, bottom = 36.dp)
    ) {
            Text("Details", color = AtlasTokens.Colors.Dark.BrandText,
                style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            capture?.let {
                val headline = remember(it) {
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(Date(it))
                }
                // #1653 rev 2: the day opens only when Pictures files this
                // item under a day (a capture time), never for "modified".
                val openDay = if (actionsEnabled && onOpenDay != null &&
                    media.takenAtMillis > 0L) { { onOpenDay(media) } } else null
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        headline,
                        style = MaterialTheme.typography.headlineSmall,
                        // Copies exactly the text on screen.
                        modifier = Modifier.weight(1f, fill = false)
                            .testTag("atlas-details-capture-date")
                            .copyOnLongPress(actionsEnabled, headline, ::copyValue, onTap = openDay)
                    )
                    if (openDay != null) {
                        DetailsOpenChevron("Open this day", "atlas-details-open-day", openDay)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            // SAME-SPOT (#1774): straight under the date, above the file rows.
            if (sameSpot != null && sameSpot.currentUri == media.uri && onOpenSameSpotVisit != null) {
                SameSpotDetailsSection(sameSpot, { visit -> onOpenSameSpotVisit(sameSpot, visit) },
                    enabled = actionsEnabled)
            }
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

            // #553 preserved: the same interactive People section and callbacks.
            photoPeople?.let { ViewerPhotoPeopleSection(media, it) }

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

/**
 * The details surface itself: the viewer's black ground, continuing below
 * the photo (Quiet Frame: viewer ground #000000), with the Details rows on
 * it. No sheet window, scrim, handle or corner shape that could change
 * between the drag and the settled state. The rows' scroll viewport ends
 * above the navigation bar while the ground runs to the screen edge (#680).
 * [contentAlpha] is read in the draw phase only, so a drag never recomposes
 * the rows (Samsung fades its rows in over the second half of the slide).
 */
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
    onOpenAlbum: ((ViewerAlbumLink) -> Unit)? = null
) {
    MaterialTheme(colorScheme = darkGalleryColors, typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Box(modifier.background(VIEWER_DETAILS_GROUND)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
                ViewerDetailsContent(media, photoPeople, loadMetadata,
                    modifier = Modifier.graphicsLayer { alpha = contentAlpha() }
                        .testTag("atlas-details-content"),
                    actionsEnabled = actionsEnabled, onOpenFolder = onOpenFolder,
                    fullScreen = fullScreen, onOpenDay = onOpenDay, onRename = onRename,
                    sameSpot = sameSpot, onOpenSameSpotVisit = onOpenSameSpotVisit,
                    inAlbums = inAlbums, onOpenAlbum = onOpenAlbum)
            }
        }
    }
}

/** Quiet Frame viewer ground: the details continue the viewer's black. */
internal val VIEWER_DETAILS_GROUND = Color.Black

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

/** #458: the one user-facing phrase for a saved AI edit (Details and Photo DNA). */
internal const val AI_EDITED_LABEL = "Edited with AI"
