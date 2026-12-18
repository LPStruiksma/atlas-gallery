package nl.atlas.gallery

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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

    fun status(phase: ShareLocationPhase): String = when (phase) {
        ShareLocationPhase.OFF -> "The original photo is shared as is, including any location it contains."
        ShareLocationPhase.PREPARING -> "Preparing a copy without location…"
        ShareLocationPhase.READY -> "Location removed. A verified copy will be shared; your original is unchanged."
        ShareLocationPhase.NO_LOCATION -> "No location found. A verified copy without location data will be shared; your original is unchanged."
        ShareLocationPhase.UNKNOWN -> "Couldn't confirm this photo's location data. Nothing will be shared until it's checked again."
        ShareLocationPhase.FAILED -> "Couldn't prepare a copy without location. Try again, or cancel."
        ShareLocationPhase.UNSUPPORTED -> "Location can't be removed safely from this file type or size. Turn removal off to share the original, or cancel."
    }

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

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = if (ShareLocationModel.isError(phase)) BorderStroke(2.dp, MaterialTheme.colorScheme.error) else null,
            modifier = Modifier.safeDrawingPadding().padding(16.dp).widthIn(max = 560.dp).fillMaxWidth()
                .testTag("atlas-share-location-sheet"),
        ) {
            Column(Modifier.padding(vertical = 16.dp)) {
                ShareSheetHeader(media)
                val scroll = rememberScrollState()
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 8.dp)
                        .testTag("atlas-share-location-body")
                ) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(value = remove, enabled = !dispatching, role = Role.Switch) {
                                remove = it; ShareLocationModel.rememberRemove(context, it)
                            }.testTag("atlas-share-remove-location"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Remove location", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Switch(checked = remove, onCheckedChange = null)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (phase == ShareLocationPhase.PREPARING || dispatching) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                        }
                        Text(
                            ShareLocationModel.status(phase),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (ShareLocationModel.isError(phase)) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("atlas-share-location-status-${phase.name.lowercase()}"),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-share-location-cancel")) {
                        Text("Cancel")
                    }
                    when (ShareLocationModel.action(phase)) {
                        ShareLocationAction.RETRY -> Button(
                            onClick = { attempt++ },
                            modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp).testTag("atlas-share-location-retry"),
                        ) { Text("Retry") }
                        ShareLocationAction.SHARE, ShareLocationAction.NONE -> if (phase != ShareLocationPhase.UNSUPPORTED) Button(
                            onClick = ::share,
                            enabled = ShareLocationModel.action(phase) == ShareLocationAction.SHARE && !dispatching &&
                                (!remove || verified != null),
                            modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp).testTag("atlas-share-location-share"),
                        ) { Text("Share") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareSheetHeader(media: MediaRecord) {
    val context = LocalContext.current
    val thumb by produceState<Bitmap?>(null, media.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(Uri.parse(media.uri), Size(256, 256), null) }.getOrNull()
        }
    }
    Row(Modifier.padding(horizontal = 20.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("Share photo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(media.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (media.takenAtMillis > 0L) Text(
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(media.takenAtMillis)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
