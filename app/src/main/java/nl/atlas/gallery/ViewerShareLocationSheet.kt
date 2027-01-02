package nl.atlas.gallery

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureshare.ShareDerivativeProvider
import nl.atlas.gallery.featureshare.ShareLocationSanitizer
import java.io.File
import java.io.InputStream
import java.text.DateFormat
import java.util.Date

/**
 * SHARE-1A (#1123): "Remove location" before sharing one still photo. Viewer
 * integration only: the verified sanitizer (#1514) makes the copy and the
 * isolated expiring provider (#1124) serves it. While removal is On the
 * original URI is never offered; Off sends the original only by explicit choice.
 */
internal const val SHARE_LOG_TAG = "ATLAS_SHARE"

internal enum class ShareLocationPhase { OFF, PREPARING, READY, NO_LOCATION, UNKNOWN, FAILED, UNSUPPORTED }

internal enum class ShareLocationAction { SHARE, RETRY, NONE }

internal object ShareLocationModel {
    private const val PREFS = "atlas_share_location"
    private const val KEY_REMOVE = "remove_location"

    /** Off initially; only an explicit toggle by the user changes it. */
    fun rememberedRemove(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_REMOVE, false)

    fun rememberRemove(context: Context, remove: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_REMOVE, remove).apply()
    }

    /** Null means the result belongs to a canceled generation and must be ignored. */
    fun phaseFor(result: ShareLocationSanitizer.Result): ShareLocationPhase? = when (result) {
        is ShareLocationSanitizer.Result.Verified ->
            if (result.originalLocation == ShareLocationSanitizer.OriginalLocation.PRESENT) ShareLocationPhase.READY
            else ShareLocationPhase.NO_LOCATION
        // Item changed while reading, or identity/provenance unreadable: not "no location".
        ShareLocationSanitizer.Result.Stale -> ShareLocationPhase.UNKNOWN
        is ShareLocationSanitizer.Result.Declined ->
            if (result.format == ShareLocationSanitizer.Format.UNKNOWN && result.reason.startsWith("source identity"))
                ShareLocationPhase.UNKNOWN else ShareLocationPhase.UNSUPPORTED
        ShareLocationSanitizer.Result.Oversize -> ShareLocationPhase.UNSUPPORTED
        is ShareLocationSanitizer.Result.Failed -> ShareLocationPhase.FAILED
        ShareLocationSanitizer.Result.Canceled -> null
    }

    /**
     * The full record behind a non-verified result (Codex r4909581512): the
     * sanitizer's diagnostic or refusal reason and any identity query failure
     * with its stack, so the user-facing phase never replaces the reason.
     * Null for Verified and Canceled.
     */
    fun diagnostic(result: ShareLocationSanitizer.Result, identityError: Throwable? = null): String? {
        val base = when (result) {
            is ShareLocationSanitizer.Result.Verified, ShareLocationSanitizer.Result.Canceled -> return null
            is ShareLocationSanitizer.Result.Failed -> "Failed: ${result.diagnostic}"
            is ShareLocationSanitizer.Result.Declined -> "Declined ${result.format}: ${result.reason}"
            ShareLocationSanitizer.Result.Stale -> "Stale: source identity changed while reading"
            ShareLocationSanitizer.Result.Oversize -> "Oversize: more than ${ShareLocationSanitizer.MAX_BYTES} bytes"
        }
        return if (identityError == null) base else "$base\nidentity query failed: ${identityError.stackTraceToString()}"
    }

    fun action(phase: ShareLocationPhase): ShareLocationAction = when (phase) {
        ShareLocationPhase.OFF, ShareLocationPhase.READY, ShareLocationPhase.NO_LOCATION -> ShareLocationAction.SHARE
        ShareLocationPhase.UNKNOWN, ShareLocationPhase.FAILED -> ShareLocationAction.RETRY
        ShareLocationPhase.PREPARING, ShareLocationPhase.UNSUPPORTED -> ShareLocationAction.NONE
    }

    /** The bold status line above the switch (share-584-a target); Off has none. */
    fun headline(phase: ShareLocationPhase): String? = when (phase) {
        ShareLocationPhase.OFF -> null
        ShareLocationPhase.PREPARING -> "Preparing a copy without location"
        ShareLocationPhase.READY -> "Copy without location is ready"
        ShareLocationPhase.NO_LOCATION -> "No location found"
        ShareLocationPhase.UNKNOWN -> "Couldn't check the location"
        ShareLocationPhase.FAILED -> "Couldn't prepare a copy without location"
        ShareLocationPhase.UNSUPPORTED -> "Can't make a copy without location"
    }

    fun status(phase: ShareLocationPhase): String = when (phase) {
        ShareLocationPhase.OFF -> "Off: the original file is shared, including any location stored in it."
        ShareLocationPhase.PREPARING -> "Step 1 of 2, removing location. Share stays unavailable until the copy is checked."
        ShareLocationPhase.READY -> "Location was removed and the copy was checked. Your original is unchanged."
        ShareLocationPhase.NO_LOCATION -> "This photo has no location. A checked copy is still shared, not the original."
        ShareLocationPhase.UNKNOWN -> "Location data is unreadable and may still be there. Nothing was shared."
        ShareLocationPhase.FAILED -> "Nothing was shared. Try again, or cancel."
        // Deviation from the target (README): the switch stays usable here, because
        // camera JPEG/HEIC are declined today (#2092) and Off is the only way to share them.
        ShareLocationPhase.UNSUPPORTED ->
            "This file is too large or its format is not supported. Nothing was shared. Turn removal off to share the original."
    }

    /**
     * Whether the Remove location switch can be flipped. Preparing, failed and
     * unknown show the "Stays on for this share" badge instead (target);
     * unsupported keeps the switch (deviation, see [status]).
     */
    fun toggleable(phase: ShareLocationPhase): Boolean = phase != ShareLocationPhase.PREPARING &&
        phase != ShareLocationPhase.FAILED && phase != ShareLocationPhase.UNKNOWN

    fun isError(phase: ShareLocationPhase) =
        phase == ShareLocationPhase.UNKNOWN || phase == ShareLocationPhase.FAILED || phase == ShareLocationPhase.UNSUPPORTED

    sealed interface Dispatch {
        data class Ready(val uri: Uri, val mime: String) : Dispatch
        data class Refused(val reason: String) : Dispatch
    }

    /**
     * Publishes only the verified derivative's bytes; there is no path that
     * reads the original here. The private sanitizer copy is deleted afterwards.
     */
    fun publishVerified(
        verified: ShareLocationSanitizer.Result.Verified,
        publish: (mime: String, size: Long, source: InputStream) -> ShareDerivativeProvider.Companion.PublishResult,
    ): Dispatch = verified.handle.use { handle ->
        try {
            when (val r = handle.open().use { publish(verified.mime, verified.size, it) }) {
                is ShareDerivativeProvider.Companion.PublishResult.Published -> Dispatch.Ready(r.uri, r.mime)
                else -> Dispatch.Refused(r.toString())
            }
        } catch (t: Exception) {
            // A read or store failure refuses with its full record; never the original.
            Dispatch.Refused("${t.javaClass.name}: ${t.message}\n${t.stackTraceToString()}")
        }
    }
}

/** MediaStore-backed source with the row identity the sanitizer revalidates. */
private class MediaStoreShareSource(private val context: Context, private val media: MediaRecord) :
    ShareLocationSanitizer.Source {
    /** The query failure behind an unreadable identity, kept for the diagnostic log. */
    @Volatile var identityError: Throwable? = null

    override fun identity(): ShareLocationSanitizer.Identity {
        val uri = Uri.parse(media.uri)
        val cols = buildList {
            add(MediaStore.MediaColumns.SIZE); add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.MIME_TYPE)
            if (Build.VERSION.SDK_INT >= 30) add(MediaStore.MediaColumns.GENERATION_MODIFIED)
        }.toTypedArray()
        identityError = null
        val found = runCatching {
            context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
                if (!c.moveToFirst()) null else ShareLocationSanitizer.Identity(
                    uri = media.uri, rowId = media.id,
                    size = if (c.isNull(0)) null else c.getLong(0),
                    modified = if (c.isNull(1)) null else c.getLong(1),
                    generation = if (cols.size > 3 && !c.isNull(3)) c.getLong(3) else null,
                    declaredMime = c.getString(2), provenanceKnown = ViewerShareHandoff.eligible(media),
                )
            }
        }.onFailure { identityError = it }.getOrNull()
        return found ?: ShareLocationSanitizer.Identity(media.uri, null, null, null, null, null, false)
    }

    override fun open(): InputStream =
        context.contentResolver.openInputStream(Uri.parse(media.uri)) ?: error("source unavailable")
}

@Composable
internal fun ViewerShareLocationSheet(media: MediaRecord, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var remove by remember { mutableStateOf(ShareLocationModel.rememberedRemove(context)) }
    var attempt by remember { mutableIntStateOf(0) }
    var phase by remember { mutableStateOf(if (remove) ShareLocationPhase.PREPARING else ShareLocationPhase.OFF) }
    var verified by remember { mutableStateOf<ShareLocationSanitizer.Result.Verified?>(null) }
    var dispatching by remember { mutableStateOf(false) }

    // Bound to this item and toggle generation: a new key cancels the old run,
    // and an undispatched private copy is deleted when superseded or dismissed.
    DisposableEffect(media.uri, remove, attempt) {
        onDispose { verified?.handle?.close(); verified = null }
    }
    LaunchedEffect(media.uri, remove, attempt) {
        if (!remove) { phase = ShareLocationPhase.OFF; return@LaunchedEffect }
        phase = ShareLocationPhase.PREPARING
        // The sanitizer runs NonCancellable and cancels itself cooperatively.
        // `owned` holds a verified private copy from the moment the sanitizer
        // returns it until this composition takes it over, so a run cancelled on
        // its way back (withContext throws on return) still deletes the copy.
        val generation = coroutineContext.job
        val source = MediaStoreShareSource(context, media)
        var owned: ShareLocationSanitizer.Result.Verified? = null
        try {
            val result = withContext(Dispatchers.IO + NonCancellable) {
                ShareLocationSanitizer(File(context.cacheDir, "atlas-share-sanitize"))
                    .sanitize(source) { !generation.isActive }
                    .also { owned = it as? ShareLocationSanitizer.Result.Verified }
            }
            ensureActive()
            ShareLocationModel.diagnostic(result, source.identityError)?.let { Log.w(SHARE_LOG_TAG, "${media.uri}: $it") }
            val next = ShareLocationModel.phaseFor(result) ?: return@LaunchedEffect
            verified = owned
            owned = null
            phase = next
        } finally {
            owned?.handle?.close()
        }
    }

    fun share() {
        if (dispatching) return
        if (!remove) {
            // Explicit Off choice: the existing single-item original handoff.
            if (ViewerShareHandoff.launch(context, media) != ViewerShareHandoff.Result.STARTED)
                Toast.makeText(context, "Sharing unavailable for this item", Toast.LENGTH_SHORT).show()
            onDismiss(); return
        }
        val ready = verified ?: return
        verified = null
        dispatching = true
        scope.launch {
            val dispatch = withContext(Dispatchers.IO) {
                ShareLocationModel.publishVerified(ready) { mime, size, src ->
                    ShareDerivativeProvider.publish(context, mime, size, src)
                }
            }
            ensureActive()
            dispatching = false
            when (dispatch) {
                is ShareLocationModel.Dispatch.Ready -> {
                    if (ViewerShareHandoff.launchDerivative(context, dispatch.uri, dispatch.mime) ==
                        ViewerShareHandoff.Result.STARTED) onDismiss()
                    else {
                        Log.w(SHARE_LOG_TAG, "${media.uri}: chooser did not start for ${dispatch.uri}")
                        phase = ShareLocationPhase.FAILED
                    }
                }
                // Never fall back to the original while removal is On.
                is ShareLocationModel.Dispatch.Refused -> {
                    Log.w(SHARE_LOG_TAG, "${media.uri}: provider refused the verified copy: ${dispatch.reason}")
                    phase = ShareLocationPhase.FAILED
                }
            }
        }
    }

    ShareLocationSheetDialog(onDismiss) {
        ShareLocationSheetContent(
            media = media,
            phase = phase,
            remove = remove,
            dispatching = dispatching,
            shareEnabled = ShareLocationModel.action(phase) == ShareLocationAction.SHARE && !dispatching &&
                (!remove || verified != null),
            onToggle = { remove = it; ShareLocationModel.rememberRemove(context, it) },
            onCancel = onDismiss,
            onShare = ::share,
            onRetry = { attempt++ },
        )
    }
}

/**
 * Bottom-anchored modal for the share sheet (share-584-a target): the viewer
 * behind is inert, a tap on the visible scrim, Back or Cancel dismisses.
 */
@Composable
internal fun ShareLocationSheetDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.BottomCenter,
        ) { content() }
    }
}

/**
 * The sheet itself, stateless so every phase renders the same way in the
 * viewer and in evidence. Three zones: pinned identity (title, 102 dp fitted
 * thumbnail, name and date), a scroll region (status first, then the Remove
 * location row) and pinned actions. Landscape puts the identity in a left column.
 */
@Composable
internal fun ShareLocationSheetContent(
    media: MediaRecord,
    phase: ShareLocationPhase,
    remove: Boolean,
    dispatching: Boolean,
    shareEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onShare: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val alert = ShareLocationModel.isError(phase)
    val alertFocus = remember { FocusRequester() }
    LaunchedEffect(phase) { if (alert) runCatching { alertFocus.requestFocus() } }
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        val landscape = maxWidth > maxHeight
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.padding(12.dp).widthIn(max = if (landscape) 920.dp else 560.dp).fillMaxWidth()
                // The sheet consumes its own taps so only the scrim dismisses.
                .pointerInput(Unit) { detectTapGestures { } }
                .semantics { isTraversalGroup = true }
                .testTag("atlas-share-location-sheet"),
        ) {
            val scrollRegion: @Composable (Modifier) -> Unit = { m ->
                Column(
                    m.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)
                        .testTag("atlas-share-location-body"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val status = @Composable { ShareStatusBlock(phase, alertFocus) }
                    val row = @Composable { RemoveLocationRow(phase, remove, enabled = !dispatching, onToggle) }
                    if (phase == ShareLocationPhase.OFF) { row(); status() } else { status(); row() }
                }
            }
            val actions = @Composable { ShareSheetActions(phase, shareEnabled, onCancel, onShare, onRetry) }
            if (landscape) {
                Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    // Fixed left column; it scrolls on its own if 200 % text outgrows the height.
                    Column(Modifier.width(220.dp).verticalScroll(rememberScrollState())) {
                        ShareSheetTitle()
                        Spacer(Modifier.height(12.dp))
                        ShareSheetIdentity(media, stacked = true)
                    }
                    Column(Modifier.weight(1f)) {
                        scrollRegion(Modifier.weight(1f, fill = false))
                        Spacer(Modifier.height(12.dp))
                        actions()
                    }
                }
            } else {
                Column(Modifier.padding(20.dp)) {
                    ShareSheetTitle()
                    Spacer(Modifier.height(12.dp))
                    ShareSheetIdentity(media, stacked = false)
                    Spacer(Modifier.height(12.dp))
                    scrollRegion(Modifier.weight(1f, fill = false))
                    Spacer(Modifier.height(12.dp))
                    actions()
                }
            }
        }
    }
}

@Composable
private fun ShareSheetTitle() {
    Text(
        "Share photo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun ShareSheetIdentity(media: MediaRecord, stacked: Boolean) {
    val context = LocalContext.current
    val thumb by produceState<Bitmap?>(null, media.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(Uri.parse(media.uri), Size(320, 320), null) }.getOrNull()
        }
    }
    val box = @Composable {
        // Fitted whole, never centre-cropped, so the user can tell which item goes out.
        Box(
            Modifier.size(102.dp).clip(RoundedCornerShape(8.dp)).background(shareSheetRaised())
                .padding(3.dp).testTag("atlas-share-location-thumbnail"),
            contentAlignment = Alignment.Center,
        ) {
            thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
    }
    val text = @Composable { m: Modifier ->
        Column(m) {
            Text(media.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (media.takenAtMillis > 0L) Text(
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(media.takenAtMillis)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (stacked) Column(Modifier.semantics(mergeDescendants = true) {}) {
        box(); Spacer(Modifier.height(10.dp)); text(Modifier)
    } else Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        box(); Spacer(Modifier.width(14.dp)); text(Modifier.weight(1f).padding(top = 4.dp))
    }
}

/**
 * Status first in the scroll region. An alert (failed, unknown, unsupported)
 * is outlined, never colour-only, announced assertively and takes focus first.
 */
@Composable
private fun ShareStatusBlock(phase: ShareLocationPhase, alertFocus: FocusRequester) {
    val alert = ShareLocationModel.isError(phase)
    val headline = ShareLocationModel.headline(phase)
    val ink = MaterialTheme.colorScheme.onSurface
    Column(
        Modifier.fillMaxWidth()
            .then(if (alert) Modifier.border(2.dp, ink, RoundedCornerShape(16.dp)) else Modifier)
            .then(if (alert) Modifier.focusRequester(alertFocus).focusable() else Modifier)
            .semantics(mergeDescendants = true) {
                liveRegion = if (alert) LiveRegionMode.Assertive else LiveRegionMode.Polite
                if (alert) traversalIndex = -1f
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("atlas-share-location-status-${phase.name.lowercase()}"),
    ) {
        if (headline != null) Row(verticalAlignment = Alignment.Top) {
            ShareStatusGlyph(phase, Modifier.padding(top = 1.dp).size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(headline, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = ink)
        }
        if (headline != null) Spacer(Modifier.height(4.dp))
        Text(ShareLocationModel.status(phase), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ShareStatusGlyph(phase: ShareLocationPhase, modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    when (phase) {
        ShareLocationPhase.PREPARING -> {
            // Quiet Frame loading vocabulary: the held sphere on its arc (still, so evidence settles).
            val arc = MaterialTheme.colorScheme.onSurfaceVariant
            val sphere = MaterialTheme.colorScheme.primary
            Canvas(modifier) {
                val stroke = size.minDimension * 0.13f
                val r = size.minDimension / 2 - stroke
                val c = Offset(size.width / 2, size.height / 2 + stroke)
                drawArc(arc, startAngle = 160f, sweepAngle = 220f, useCenter = false,
                    topLeft = Offset(c.x - r, c.y - r), size = androidx.compose.ui.geometry.Size(2 * r, 2 * r),
                    style = Stroke(stroke, cap = StrokeCap.Round))
                val a = Math.toRadians(-60.0)
                drawCircle(sphere, r * 0.38f, Offset(c.x + r * kotlin.math.cos(a).toFloat(), c.y + r * kotlin.math.sin(a).toFloat()))
            }
        }
        ShareLocationPhase.READY, ShareLocationPhase.NO_LOCATION -> Icon(Icons.Outlined.CheckCircle, null, modifier, tint = ink)
        ShareLocationPhase.UNKNOWN -> Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, modifier, tint = ink)
        ShareLocationPhase.FAILED, ShareLocationPhase.UNSUPPORTED -> Icon(Icons.Outlined.ErrorOutline, null, modifier, tint = ink)
        ShareLocationPhase.OFF -> Unit
    }
}

@Composable
private fun RemoveLocationRow(phase: ShareLocationPhase, remove: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val interactive = ShareLocationModel.toggleable(phase)
    val sub = if (interactive) (if (remove) "On" else "Off") else "Stays on for this share"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
            .background(shareSheetRaised())
            .then(
                if (interactive) Modifier.toggleable(value = remove, enabled = enabled, role = Role.Switch, onValueChange = onToggle)
                else Modifier.semantics(mergeDescendants = true) {}
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("atlas-share-remove-location"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Remove location", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        if (interactive) Switch(checked = remove, onCheckedChange = null, enabled = enabled)
        else Box(
            Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary)
                .padding(horizontal = 16.dp, vertical = 6.dp).testTag("atlas-share-location-badge"),
        ) {
            Text("On", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun ShareSheetActions(
    phase: ShareLocationPhase,
    shareEnabled: Boolean,
    onCancel: () -> Unit,
    onShare: () -> Unit,
    onRetry: () -> Unit,
) {
    val pill = RoundedCornerShape(50)
    val quiet = ButtonDefaults.buttonColors(
        containerColor = shareSheetRaised(),
        contentColor = MaterialTheme.colorScheme.onSurface,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = onCancel, shape = pill, colors = quiet,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("atlas-share-location-cancel")) {
            Text("Cancel", fontWeight = FontWeight.Bold)
        }
        when (ShareLocationModel.action(phase)) {
            ShareLocationAction.RETRY -> Button(onClick = onRetry, shape = pill,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("atlas-share-location-retry")) {
                Text("Try again", fontWeight = FontWeight.Bold)
            }
            ShareLocationAction.SHARE, ShareLocationAction.NONE -> if (phase != ShareLocationPhase.UNSUPPORTED) Button(
                onClick = onShare, enabled = shareEnabled, shape = pill,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("atlas-share-location-share"),
            ) { Text("Share", fontWeight = FontWeight.Bold) }
        }
    }
}

/** Raised fill for the row, thumbnail box and Cancel: a tint of the ink, visible on light and dark sheets. */
@Composable
private fun shareSheetRaised() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
