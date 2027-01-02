package nl.atlas.gallery

import androidx.activity.BackEventCompat
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.GalleryNavigation

/** How one page change between two stack states moves (FLOW-7A #1592). */
internal enum class PageMove { NONE, PUSH, POP }

/**
 * NAV-1's stack decides the move, never the old flags: deeper is a push,
 * shallower a pop; a slab tap (reset), a tab switch on a root and an edit of
 * the shown page cut, as before.
 */
internal fun pageMove(before: GalleryNavigation, after: GalleryNavigation, reset: Boolean): PageMove = when {
    reset || before == after -> PageMove.NONE
    after.depth > before.depth -> PageMove.PUSH
    after.depth < before.depth -> PageMove.POP
    else -> PageMove.NONE
}

/**
 * Where the two layers are at one point of a page move (the storyboard on
 * #1592): [under] is the page beneath, [over] the page on top. Offsets are
 * fractions of the page width.
 */
internal data class PageFrame(val underX: Float, val underAlpha: Float, val overX: Float, val overAlpha: Float)

/** Forward at [t] (0..1): the old page drifts back and dims, the new one slides in from the right. */
internal fun pushFrame(t: Float) = PageFrame(
    underX = -AtlasMotion.PAGE_UNDER_SHIFT * t, underAlpha = 1f - (1f - AtlasMotion.PAGE_UNDER_ALPHA) * t,
    overX = AtlasMotion.PAGE_OVER_SHIFT * (1f - t), overAlpha = t)

/** Back at [t] (0..1), also a predictive Back gesture at its progress: the exact reverse. */
internal fun popFrame(t: Float) = pushFrame(1f - t)

/**
 * FLOW-7A (#1592): page motion for the whole app. The shown page draws
 * through one [GraphicsLayer]; just before NAV-1's stack changes page
 * ([GalleryViewModel.onNavWillMove]) the layer is copied to a bitmap, so the
 * page being left can move while the new one, already live at its kept
 * scroll position, moves in. The page under each pushed entry is kept as it
 * was left, so a predictive Back gesture shows it beneath the finger.
 * The slab is outside the layer (Scaffold bottom bar): one owner, never moved.
 */
internal class PageMotion(private val vm: GalleryViewModel, private val reduced: () -> Boolean) {
    internal var layer: GraphicsLayer? = null
    private var layerOrigin = Offset.Zero
    private var layerFrame = 0L
    private var frame = 0L

    /** The page being left, captured just before the stack changed. */
    private var leaving: ImageBitmap? = null
    private var leavingOrigin = Offset.Zero
    /** The page under each pushed entry, as it was left (index = depth - 1). */
    private val unders = ArrayList<Pair<ImageBitmap, Offset>?>()

    private var seen: GalleryNavigation = vm.navView.value
    private var seenResets = vm.navResets

    var move by mutableStateOf(PageMove.NONE); private set
    private var moving: Pair<ImageBitmap, Offset>? = null
    /** Progress of [move], 0..1; [start] is where a predictive gesture left it. */
    var t by mutableFloatStateOf(1f); private set
    private var start = 0f
    /** Runs moves; set by [rememberPageMotion]. Moves start from draw, so the host never recomposes. */
    internal var scope: CoroutineScope? = null
    private var job: Job? = null

    /** Predictive Back gesture progress (0 = at rest), and whether a gesture is showing. */
    var back by mutableFloatStateOf(0f); private set
    var backing by mutableStateOf(false); private set

    internal fun attach(): () -> Unit {
        vm.onNavWillMove = ::capture
        return { if (vm.onNavWillMove == ::capture) vm.onNavWillMove = null }
    }

    /** Copies the shown page; called synchronously before any page write lands. */
    private fun capture() {
        val l = layer
        if (reduced() || l == null || layerFrame != frame || l.size.width <= 0) { leaving = null; return }
        // LayerSnapshotV28 renders through a Picture without suspending (minSdk 29).
        // The snapshot is the page at rest, not where a gesture last drew it.
        l.alpha = 1f
        l.translationX = 0f
        var shot: ImageBitmap? = null
        GlobalScope.launch(start = CoroutineStart.UNDISPATCHED) {
            shot = runCatching { l.toImageBitmap() }.onFailure {
                // The move then cuts; keep why, with what was being copied.
                Log.w("AtlasPageMotion", "page capture failed: layer ${l.size}, frame $frame, " +
                    "nav depth ${vm.navView.value.depth}, page ${vm.navView.value.current.page}", it)
            }.getOrNull()
        }
        if (shot == null) Log.w("AtlasPageMotion", "page capture gave no image (layer ${l.size}, frame $frame)")
        leaving = shot
        leavingOrigin = layerOrigin
    }

    /** Draw-time check: what the stack did since the last frame (no recomposition). */
    private fun observe() {
        val now = vm.navView.value
        if (now === seen) return
        val resets = vm.navResets
        val kind = pageMove(seen, now, resets != seenResets)
        val before = seen
        seen = now
        seenResets = resets
        val shot = leaving?.let { it to leavingOrigin }
        leaving = null
        when (kind) {
            PageMove.PUSH -> {
                while (unders.size < before.depth) unders.add(null)
                while (unders.size > before.depth) unders.removeAt(unders.size - 1)
                repeat(now.depth - before.depth) { unders.add(shot) }
            }
            else -> while (unders.size > now.depth) unders.removeAt(unders.size - 1)
        }
        if (kind == PageMove.NONE && now.depth == 0) unders.clear()
        if (kind == PageMove.NONE || shot == null || reduced()) {
            move = PageMove.NONE; backing = false; back = 0f; t = 1f
            return
        }
        start = if (kind == PageMove.POP && backing) back else 0f
        backing = false
        back = 0f
        moving = shot
        move = kind
        t = start
        job?.cancel()
        job = scope?.launch { animate() }
    }

    /** Runs the move started by [observe], frame by frame (draw invalidation only). */
    private suspend fun animate() {
        val ms = if (move == PageMove.PUSH) AtlasMotion.PAGE_PUSH_MS else AtlasMotion.PAGE_POP_MS
        val from = start
        val duration = ((1f - from) * ms * 1_000_000L).toLong().coerceAtLeast(1L)
        val t0 = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val f = ((now - t0).toFloat() / duration).coerceIn(0f, 1f)
            t = from + (1f - from) * AtlasMotion.PageEase.transform(f)
            if (f >= 1f) break
        }
        move = PageMove.NONE
        moving = null
        t = 1f
    }

    /** True when Back from here would pop a page that has a kept image under it. */
    val canPreview: Boolean get() = !reduced() && vm.navView.value.depth > 0 && unders.lastOrNull() != null

    fun backProgress(event: BackEventCompat) { backing = true; back = event.progress.coerceIn(0f, 1f) }

    /** After a completed gesture whose Back did not change the stack, the preview goes away. */
    fun backDone() {
        if (vm.navView.value == seen) { backing = false; back = 0f }
    }

    suspend fun cancelBack() = withContext(NonCancellable) {
        val from = back
        val t0 = withFrameNanos { it }
        val duration = (from * AtlasMotion.PAGE_POP_MS * 1_000_000L).toLong().coerceAtLeast(1L)
        while (backing) {
            val now = withFrameNanos { it }
            val f = ((now - t0).toFloat() / duration).coerceIn(0f, 1f)
            back = from * (1f - AtlasMotion.PageEase.transform(f))
            if (f >= 1f) break
        }
        backing = false
        back = 0f
    }

    internal fun recorded(origin: Offset) {
        layerOrigin = origin
        layerFrame = frame
    }

    /** Draws the page and, while it moves, the image of the page it left or returns to. */
    internal fun DrawScope.drawPage(layer: GraphicsLayer, origin: Offset) {
        frame++
        observe()
        recorded(origin)
        val w = size.width
        val m = move
        val image = moving
        val under = unders.lastOrNull()
        when {
            m == PageMove.PUSH && image != null -> {
                val f = pushFrame(t)
                drawShot(image.first, image.second - origin, f.underX * w, f.underAlpha)
                drawLive(layer, f.overX * w, f.overAlpha)
            }
            m == PageMove.POP && image != null -> {
                val f = popFrame(t)
                drawLive(layer, f.underX * w, f.underAlpha)
                drawShot(image.first, image.second - origin, f.overX * w, f.overAlpha)
            }
            backing && under != null -> {
                val f = popFrame(back)
                drawShot(under.first, under.second - origin, f.underX * w, f.underAlpha)
                drawLive(layer, f.overX * w, f.overAlpha)
            }
            else -> drawLive(layer, 0f, 1f)
        }
    }

    private fun DrawScope.drawLive(layer: GraphicsLayer, x: Float, alpha: Float) {
        layer.alpha = alpha
        layer.translationX = x
        drawLayer(layer)
    }

    private fun DrawScope.drawShot(image: ImageBitmap, at: Offset, x: Float, alpha: Float) {
        if (alpha <= 0f) return
        withTransform({ translate(at.x + x, at.y) }) { drawImage(image, alpha = alpha) }
    }
}

/** One stack-driven page motion per ViewModel host. */
@Composable
internal fun rememberPageMotion(vm: GalleryViewModel): PageMotion {
    val context = LocalContext.current
    val motion = remember(vm) { PageMotion(vm) { AtlasMotion.animationsDisabled(context) } }
    DisposableEffect(motion) { val detach = motion.attach(); onDispose { detach() } }
    val scope = rememberCoroutineScope()
    motion.scope = scope
    return motion
}

/** The page motion a stack page's own Back belongs to (set by [PageLayer]). */
internal val LocalPageMotion = staticCompositionLocalOf<PageMotion?> { null }

/** The shown page, drawn through [motion]'s layer. Its content stays one live page. */
@Composable
internal fun PageLayer(motion: PageMotion, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().pageLayer(motion)) {
        CompositionLocalProvider(LocalPageMotion provides motion) { content() }
    }
}

/**
 * Back that leaves a stack page from inside it (Find similar, Face search):
 * predictive like the root handler when [preview], a plain handler outside a
 * [PageLayer]. An internal step that stays on the same page passes preview = false.
 */
@Composable
internal fun PageBack(enabled: Boolean = true, preview: Boolean = true, onBack: () -> Unit) {
    val motion = LocalPageMotion.current
    if (motion == null) BackHandler(enabled, onBack) else PageBackHandler(motion, enabled, preview, onBack)
}

/**
 * #2687: the page a photo was opened from stays composed under it. Back is the photo's then, also when
 * the library changes under it and a part of the page is composed anew.
 */
internal val LocalPageCovered = compositionLocalOf { false }

/** A search field under a photo lets go of the keyboard, as it did when its page went away. */
@Composable
internal fun LetsGoOfFocusUnderPhoto() {
    val focus = LocalFocusManager.current
    val covered = LocalPageCovered.current
    LaunchedEffect(covered) { if (covered) focus.clearFocus() }
}

/** Back of a page that a photo can be opened from. */
@Composable
internal fun CoverableBackHandler(enabled: Boolean = true, onBack: () -> Unit) =
    BackHandler(enabled && !LocalPageCovered.current, onBack)

/** [PageLayer] as a modifier, for a page root that is already a layout. */
@Composable
internal fun Modifier.pageLayer(motion: PageMotion): Modifier {
    val layer = rememberGraphicsLayer()
    var origin by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(layer) {
        motion.layer = layer
        onDispose { if (motion.layer === layer) motion.layer = null }
    }
    return this
        .onGloballyPositioned { origin = it.positionInWindow() }
        .drawWithContent {
            motion.layer = layer
            layer.record { this@drawWithContent.drawContent() }
            with(motion) { drawPage(layer, origin) }
        }
}

/**
 * Back for a page that NAV-1 pops: follows the finger when the page under it
 * is known (predictive Back, #1592), settles back on a cancel without
 * touching any state, and runs [onBack] exactly once on a completed gesture
 * or a button press. Other Back owners (dialogs, viewer, selection) keep
 * their own handlers, which win while they are active.
 */
@Composable
internal fun PageBackHandler(motion: PageMotion, enabled: Boolean, preview: Boolean, onBack: () -> Unit) {
    PredictiveBackHandler(enabled && !LocalPageCovered.current) { events ->
        val showing = preview && motion.canPreview
        try {
            events.collect { if (showing) motion.backProgress(it) }
        } catch (cancelled: CancellationException) {
            if (showing) motion.cancelBack()
            throw cancelled
        }
        onBack()
        if (showing) motion.backDone()
    }
}

