package nl.atlas.gallery.featuremedia

import android.content.Context
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.View
import java.io.InputStream
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasTokens

// File length limits protect against a large compressed stream or dimension bomb.
// The ordinary still-image pipeline remains visible if animation is unavailable.
internal const val MAX_ANIMATED_BYTES = 50L * 1024L * 1024L
private const val HEADER_BYTES = 16 * 1024
private const val TAG = "AtlasAnimatedImages"

internal fun mayBeAnimated(media: MediaRecord): Boolean =
    !media.isVideo && media.sizeBytes in 1 until MAX_ANIMATED_BYTES &&
        (media.name.endsWith(".gif", true) || media.name.endsWith(".webp", true))

/** Header confirmation avoids accepting a renamed static WebP as animation. */
internal fun animatedHeader(bytes: ByteArray, length: Int = bytes.size): Boolean {
    if (length < 12 || length > bytes.size) return false
    val gif = length >= 6 && (String(bytes, 0, 6, Charsets.US_ASCII) == "GIF89a" ||
        String(bytes, 0, 6, Charsets.US_ASCII) == "GIF87a")
    if (gif) return hasMultipleGifFrames(bytes, length)
    if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
        String(bytes, 8, 4, Charsets.US_ASCII) != "WEBP") return false
    var i = 12
    while (i + 8 <= length) {
        val fourCc = String(bytes, i, 4, Charsets.US_ASCII)
        val chunkLength = (bytes[i + 4].toLong() and 255L) or
            ((bytes[i + 5].toLong() and 255L) shl 8) or
            ((bytes[i + 6].toLong() and 255L) shl 16) or
            ((bytes[i + 7].toLong() and 255L) shl 24)
        if (fourCc == "ANIM") return true
        if (fourCc == "VP8X" && chunkLength >= 1L && i + 9 <= length &&
            (bytes[i + 8].toInt() and 0x02) != 0) return true
        val next = i.toLong() + 8L + chunkLength + (chunkLength and 1L)
        if (next > length || next <= i) break
        i = next.toInt()
    }
    return false
}

/**
 * GIF has no animated bit in its file header. Walk the bounded header window's
 * image/extension sub-blocks and report animation only after a second image
 * descriptor. A truncated window remains a still-image fallback.
 */
private fun hasMultipleGifFrames(bytes: ByteArray, length: Int): Boolean {
    if (length < 13) return false
    var offset = 13
    val screenPacked = bytes[10].toInt() and 0xff
    if ((screenPacked and 0x80) != 0) {
        val entries = 2 shl (screenPacked and 0x07)
        offset += entries * 3
    }
    if (offset > length) return false

    fun skipSubBlocks(): Boolean {
        while (offset < length) {
            val size = bytes[offset++].toInt() and 0xff
            if (size == 0) return true
            if (offset + size > length) return false
            offset += size
        }
        return false
    }

    var frames = 0
    while (offset < length) {
        when (bytes[offset++].toInt() and 0xff) {
            0x3b -> return false // trailer: one frame only
            0x21 -> {
                if (offset >= length) return false
                offset++ // extension label
                if (!skipSubBlocks()) return false
            }
            0x2c -> {
                if (offset + 9 > length) return false
                val imagePacked = bytes[offset + 8].toInt() and 0xff
                offset += 9
                if ((imagePacked and 0x80) != 0) {
                    val entries = 2 shl (imagePacked and 0x07)
                    offset += entries * 3
                }
                if (offset >= length) return false
                offset++ // LZW minimum code size
                if (!skipSubBlocks()) return false
                frames++
                if (frames >= 2) return true
            }
            else -> return false
        }
    }
    return false
}


/**
 * Streaming header inspection. GIF frame data is stored in sub-blocks and can
 * be much larger than the fixed WebP/header peek, so consume GIF sub-blocks
 * through the existing compressed-file bound instead of treating a 16 KiB
 * prefix as a complete GIF header.
 */
internal fun animatedHeader(input: InputStream): Boolean {
    val prefix = ByteArray(12)
    var prefixSize = 0
    while (prefixSize < prefix.size) {
        val count = input.read(prefix, prefixSize, prefix.size - prefixSize)
        if (count < 0) return false
        if (count == 0) {
            val value = input.read()
            if (value < 0) return false
            prefix[prefixSize++] = value.toByte()
        } else {
            prefixSize += count
        }
    }

    val gif = String(prefix, 0, 6, Charsets.US_ASCII) == "GIF89a" ||
        String(prefix, 0, 6, Charsets.US_ASCII) == "GIF87a"
    if (gif) return hasMultipleGifFrames(input, prefix[10].toInt() and 0xff)

    val bytes = ByteArray(HEADER_BYTES)
    prefix.copyInto(bytes)
    var length = prefix.size
    while (length < bytes.size) {
        val count = input.read(bytes, length, bytes.size - length)
        if (count < 0) break
        if (count == 0) {
            val value = input.read()
            if (value < 0) break
            bytes[length++] = value.toByte()
        } else {
            length += count
        }
    }
    return animatedHeader(bytes, length)
}

/** The first 12 bytes were already consumed; scan GIF data up to the file bound. */
private fun hasMultipleGifFrames(input: InputStream, screenPacked: Int): Boolean {
    var consumed = 12L

    fun readByte(): Int? {
        if (consumed >= MAX_ANIMATED_BYTES) return null
        val value = input.read()
        if (value < 0) return null
        consumed++
        return value
    }

    fun readExactly(count: Int): ByteArray? {
        val result = ByteArray(count)
        for (index in result.indices) {
            val value = readByte() ?: return null
            result[index] = value.toByte()
        }
        return result
    }

    fun skipExactly(count: Int): Boolean {
        var remaining = count
        val buffer = ByteArray(8 * 1024)
        while (remaining > 0) {
            if (consumed >= MAX_ANIMATED_BYTES) return false
            val request = minOf(buffer.size, remaining.toLong().coerceAtMost(
                MAX_ANIMATED_BYTES - consumed
            ).toInt())
            val read = input.read(buffer, 0, request)
            if (read < 0) return false
            if (read == 0) {
                if (readByte() == null) return false
                remaining--
            } else {
                consumed += read
                remaining -= read
            }
        }
        return true
    }

    fun skipSubBlocks(): Boolean {
        while (true) {
            val size = readByte() ?: return false
            if (size == 0) return true
            if (!skipExactly(size)) return false
        }
    }

    // The logical screen descriptor's first six bytes were in the prefix.
    // Its final aspect-ratio byte is still unread.
    if (readByte() == null) return false
    if ((screenPacked and 0x80) != 0) {
        val entries = 2 shl (screenPacked and 0x07)
        if (!skipExactly(entries * 3)) return false
    }

    var frames = 0
    while (consumed < MAX_ANIMATED_BYTES) {
        when (val marker = readByte() ?: return false) {
            0x3b -> return false // Trailer before a second descriptor.
            0x21 -> {
                if (readByte() == null) return false // Extension label.
                if (!skipSubBlocks()) return false
            }
            0x2c -> {
                val descriptor = readExactly(9) ?: return false
                val imagePacked = descriptor[8].toInt() and 0xff
                if ((imagePacked and 0x80) != 0) {
                    val entries = 2 shl (imagePacked and 0x07)
                    if (!skipExactly(entries * 3)) return false
                }
                if (readByte() == null) return false // LZW minimum code size.
                if (!skipSubBlocks()) return false
                frames++
                if (frames >= 2) return true
            }
            else -> {
                // Preserve the exact unexpected marker in the caller's log.
                Log.w(TAG, "animated GIF header inspection stopped at marker 0x" + marker.toString(16))
                return false
            }
        }
    }
    return false
}

/** Inspect the resolver-opened stream from byte zero; do not consume a prefix first. */
internal fun inspectAnimatedMediaHeader(input: InputStream): Boolean = animatedHeader(input)

/** Header verdicts by uri + size + modified time, so scrolling back re-reads nothing. */
private val animatedVerdicts = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>) = size > 512
}

internal suspend fun isAnimatedMedia(context: Context, media: MediaRecord): Boolean {
    if (!mayBeAnimated(media)) return false
    val key = "${media.uri}|${media.sizeBytes}|${media.modifiedAtSeconds}"
    synchronized(animatedVerdicts) { animatedVerdicts[key] }?.let { return it }
    val verdict = inspectAnimatedMedia(context, media) ?: return false
    synchronized(animatedVerdicts) { animatedVerdicts[key] = verdict }
    return verdict
}

/** null when the stream could not be read: not cached, so a later look retries. */
private suspend fun inspectAnimatedMedia(context: Context, media: MediaRecord): Boolean? =
    withContext(Dispatchers.IO) {
        try {
            val input = context.contentResolver.openInputStream(Uri.parse(media.uri))
            if (input == null) {
                Log.e(TAG, "animated media header inspection returned no input stream")
                null
            } else input.use { stream ->
                inspectAnimatedMediaHeader(stream)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.e(TAG, "animated media header inspection failed", failure)
            null
        }
    }

internal fun motionDisabled(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 26 &&
        !android.animation.ValueAnimator.areAnimatorsEnabled()) return true
    return try {
        Settings.Global.getFloat(context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (failure: Exception) {
        Log.e(TAG, "reading system animation preference failed", failure)
        false
    }
}

/** Opaque, passive mark; does not consume tile gestures. */
@Composable
internal fun AnimatedImageBadge(
    modifier: Modifier = Modifier,
    dark: Boolean = false,
    availableWidthDp: Int = 80
) {
    if (availableWidthDp < 44) return
    val ground = if (dark) AtlasTokens.Colors.Dark.Surface else AtlasTokens.Colors.Light.Surface
    val ink = if (dark) AtlasTokens.Colors.Dark.Ink else AtlasTokens.Colors.Light.Ink
    Box(modifier.padding(3.dp).clip(RoundedCornerShape(4.dp))
        .background(ground)
        .semantics { contentDescription = "Animated image" }
        .testTag("atlas-animated-image-badge")) {
        Text("GIF", Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            color = ink, style = MaterialTheme.typography.labelSmall,
            maxLines = 1)
    }
}

@RequiresApi(28)
private fun decodeAnimated(context: Context, media: MediaRecord): AnimatedImageDrawable? {
    if (media.sizeBytes !in 1 until MAX_ANIMATED_BYTES) return null
    return try {
        val drawable = ImageDecoder.decodeDrawable(
            ImageDecoder.createSource(context.contentResolver, Uri.parse(media.uri))) {
                decoder, info, _ ->
                // Guard decoded pixel count as well as compressed byte count.
                if (info.size.width.toLong() * info.size.height > 32_000_000L)
                    decoder.setTargetSampleSize(4)
            }
        drawable as? AnimatedImageDrawable
    } catch (failure: Exception) {
        Log.e(TAG, "animated media decode failed", failure)
        null
    }
}

/**
 * Shared by the photo (inside the zoom layer) and its reduced-motion toggle
 * (viewer chrome, outside the zoom layer), so the control never scales with
 * the photo or sits under the system navigation bar (#1590 review).
 */
@Stable
class AnimatedViewerState internal constructor() {
    internal var drawable by mutableStateOf<AnimatedImageDrawable?>(null)
    internal var requested by mutableStateOf(false)
    internal var reduced by mutableStateOf(false)
    /** True while a decoded animation waits on the user's explicit Play. */
    val showsToggle: Boolean get() = reduced && drawable != null
}

@Composable
fun rememberAnimatedViewerState(uri: String): AnimatedViewerState = remember(uri) { AnimatedViewerState() }

/** The caller mounts only the single settled foreground item. */
@Composable
internal fun AnimatedViewerImage(media: MediaRecord, state: AnimatedViewerState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var foreground by remember(owner) { mutableStateOf(
        owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    val reduced = motionDisabled(context)
    SideEffect { state.reduced = reduced }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            foreground = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    // Unmounted (page lost focus): the chrome toggle must not outlive the animation.
    DisposableEffect(state) {
        onDispose {
            state.drawable?.stop()
            state.drawable = null
            state.requested = false
        }
    }
    // A canceled decode must not publish after focus/lifecycle leaves this page.
    LaunchedEffect(media.uri, foreground) {
        if (foreground) {
            val loaded = withContext(Dispatchers.IO) {
                decodeAnimated(context.applicationContext, media)
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            state.drawable = loaded
        } else {
            state.drawable?.stop()
            state.drawable = null
            state.requested = false
        }
    }
    val drawable = state.drawable
    val playing = foreground && (!reduced || state.requested) && drawable != null
    DisposableEffect(drawable, playing) {
        if (playing) drawable?.start() else drawable?.stop()
        onDispose { drawable?.stop() }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (drawable != null) {
            AndroidView(factory = { android.widget.ImageView(it).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                contentDescription = "Animated image"
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            } }, update = {
                it.contentDescription = "Animated image"
                it.setImageDrawable(drawable)
            },
                modifier = Modifier.fillMaxSize().testTag("atlas-animation-playing"))
        }
    }
}

/**
 * Reduced motion: the explicit "Play animation" opt-in. The caller places it in
 * the viewer chrome above the filmstrip and action pill, clear of the system bars.
 * White on the viewer scrim (the viewer ground is black in both themes), 48 dp.
 */
@Composable
fun AnimatedPlayToggle(state: AnimatedViewerState, modifier: Modifier = Modifier) {
    if (!state.showsToggle) return
    TextButton(onClick = { state.requested = !state.requested },
        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(AtlasTokens.Colors.Viewer.Scrim)
            .testTag("atlas-animation-toggle")) {
        Text(if (state.requested) "Pause animation" else "Play animation",
            style = MaterialTheme.typography.labelLarge)
    }
}
