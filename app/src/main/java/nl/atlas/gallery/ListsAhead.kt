package nl.atlas.gallery

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import java.lang.ref.WeakReference
import java.util.IdentityHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurepersistence.HiddenMedia

/**
 * #2312: the lists on screen, made again for the next library before that library is shown.
 *
 * The order, the hidden albums, an open album and the album cards are steps that each work off the
 * main thread, one on the outcome of the other. They used to start when the next library was
 * already there, so for as long as they took Pictures, Albums and an open folder were empty, each
 * time a photo was added, changed or removed.
 *
 * Now every step on screen tells here what it made, and how to make it again from the next library
 * ([ListAhead.KeepAhead]). [prepare] does that just before the library is published, and on the
 * frame it arrives each step finds its outcome waiting ([ListAhead.ready]). It takes it only when
 * it is made from the very list the step has to work on, for the same order, place and hidden
 * items; anything else it works out itself, as before.
 *
 * Main thread only; the work itself is not.
 */
internal class ListsAhead(
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val nanoTime: () -> Long = System::nanoTime
) {
    private val steps = LinkedHashSet<ListAhead>()
    private var heldUp = WeakReference<List<MediaRecord>>(null)
    private var heldUpSince = 0L

    fun enter(step: ListAhead) { steps.add(step) }
    fun leave(step: ListAhead) { steps.remove(step) }

    /** Makes the lists on screen again from [next], which takes the place of the published [shown]. */
    suspend fun prepare(shown: List<MediaRecord>, next: List<MediaRecord>) {
        // The same library once more: what is on screen is right already.
        if (shown === next) return
        // An empty page has nothing to keep; it fills as soon as it can.
        if (shown.isEmpty() || next.isEmpty() || heldUpTooLong(shown)) return waitFor(emptyMap())
        val waiting = steps.mapNotNullTo(ArrayList()) { step ->
            step.remake?.let { Waiting(step, step.made, it) }
        }
        waitFor(try {
            withContext(dispatcher) {
                val worker = currentCoroutineContext()
                remakeAll(waiting, Remade(next) { worker.ensureActive() })
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Each step works its list out itself then, and shows its own failure.
            Log.w("ATLAS_SCAN", "event=lists_not_ahead items=${next.size}", failure)
            emptyMap()
        })
    }

    private fun waitFor(outcomes: Map<ListAhead, Outcome>) = steps.forEach { it.wait(outcomes[it]) }

    /** A library that changes again and again while its lists are made is not kept back for them. */
    private fun heldUpTooLong(shown: List<MediaRecord>): Boolean {
        if (heldUp.get() !== shown) {
            heldUp = WeakReference(shown)
            heldUpSince = nanoTime()
        }
        return nanoTime() - heldUpSince > PATIENCE_NANOS
    }

    private class Waiting(val step: ListAhead, val made: Any?, val remake: Remade.() -> Outcome?)

    /** A step works on what another made, and the screen does not register them in that order. */
    private fun remakeAll(waiting: ArrayList<Waiting>, remade: Remade): Map<ListAhead, Outcome> {
        val outcomes = HashMap<ListAhead, Outcome>()
        do {
            val before = waiting.size
            val each = waiting.iterator()
            while (each.hasNext()) {
                val now = each.next()
                val outcome = now.remake(remade) ?: continue
                now.made?.let { remade.put(it, outcome.made) }
                outcomes[now.step] = outcome
                each.remove()
            }
        } while (waiting.isNotEmpty() && waiting.size < before)
        return outcomes
    }

    /** What a step made: [result] for itself, [made] for the steps that work on it. */
    class Outcome(val result: Any, val made: Any = result)

    /** What is there of [nextLibrary] so far, by what is on screen now. */
    class Remade(val nextLibrary: List<MediaRecord>, val checkActive: () -> Unit) {
        private val remade = IdentityHashMap<Any, Any>()

        internal fun put(made: Any, next: Any) { remade[made] = next }

        /** The next library's version of [made], or null when it is not made (yet). */
        @Suppress("UNCHECKED_CAST")
        fun <T : Any> nextOf(made: T): T? = remade[made] as T?
    }

    private companion object { const val PATIENCE_NANOS = 2_000_000_000L }
}

/** One step's place in [ListsAhead]. */
internal class ListAhead {
    internal var made: Any? = null
    internal var remake: (ListsAhead.Remade.() -> ListsAhead.Outcome?)? = null
    private var next: ListsAhead.Outcome? = null
    private var shown = false

    internal fun wait(outcome: ListsAhead.Outcome?) { next = outcome; shown = false }

    /** What was made ahead for this step; the step checks that it fits before it takes it. */
    fun ready(): Any? = next?.result

    /**
     * [made]: what this step made for the screen as it is, null while it is still at work.
     * [remake] makes it again off the main thread, or returns null when what it works on is not
     * made ahead. Null: this step is not on screen.
     */
    @Composable
    fun KeepAhead(made: Any?, remake: (ListsAhead.Remade.() -> ListsAhead.Outcome?)?) = SideEffect {
        keep(made, remake)
    }

    internal fun keep(made: Any?, remake: (ListsAhead.Remade.() -> ListsAhead.Outcome?)?) {
        this.made = made
        this.remake = remake
        val onScreen = next != null && next?.made === made
        // It was shown and no longer is, for instance because access was taken back: let it go.
        if (shown && !onScreen) next = null
        shown = onScreen
    }
}

/** The lists of the screen this is in; null where no library is followed (a test of one screen). */
internal val LocalListsAhead = staticCompositionLocalOf<ListsAhead?> { null }

@Composable
internal fun rememberListAhead(): ListAhead {
    val lists = LocalListsAhead.current
    val step = remember(lists) { ListAhead() }
    DisposableEffect(lists, step) {
        lists?.enter(step)
        onDispose { lists?.leave(step) }
    }
    return step
}

/**
 * The library without the hidden photos: the first step, which every list on screen works on. It
 * follows no earlier step, so it also fits when the library changed twice between two frames.
 */
private class VisibleMedia(val library: CatalogSourceKey, val hidden: Set<String>, val media: List<MediaRecord>)

internal fun ListAhead.visibleOrNull(library: CatalogSourceKey, hidden: Set<String>): List<MediaRecord>? =
    (ready() as? VisibleMedia)?.takeIf { it.library == library && it.hidden == hidden }?.media

internal fun visibleRemake(hidden: Set<String>): ListsAhead.Remade.() -> ListsAhead.Outcome? = {
    HiddenMedia.visible(nextLibrary, hidden).let {
        ListsAhead.Outcome(VisibleMedia(CatalogSourceKey(nextLibrary), hidden, it), it)
    }
}

@Composable
internal fun ListAhead.KeepVisibleAhead(hidden: Set<String>?, media: List<MediaRecord>) =
    KeepAhead(media, hidden?.let(::visibleRemake))
