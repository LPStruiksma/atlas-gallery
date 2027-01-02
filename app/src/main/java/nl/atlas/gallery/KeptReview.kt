package nl.atlas.gallery

import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicReference
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState

/**
 * The identity-review snapshot last handed out, with the store generation it was read at: every face of the library,
 * its group and the names. The same [state] is reused while that generation holds, so the review screen and its
 * commands compare one reference; a commit replaces it with the reducer's result, which keeps the in-memory Undo
 * journal. A new epoch or a cluster publication starts a fresh snapshot (and drops Undo), as
 * [PeopleClusterReviewState] requires.
 */
internal class LiveReview(val state: PeopleClusterReviewState, val storeGeneration: String) {
    /** Worked out where the review is made, so that no page waits for it. */
    init { state.ignoredGroups }
}

/**
 * #2580: a review takes 100 MB for 339,000 faces, and was kept as long as Atlas ran once a person had been opened.
 * It is held here while it is used. After [letGo] only a page that shows it keeps it in memory, and as long as one
 * does it is still found here, as the same object: an answer given on that page counts.
 */
internal class KeptReview {
    private class LetGo(review: LiveReview) {
        val state = WeakReference(review.state)
        val storeGeneration = review.storeGeneration
    }

    private val kept = AtomicReference<Any?>()

    var review: LiveReview?
        get() = when (val it = kept.get()) {
            is LiveReview -> it
            is LetGo -> it.state.get()?.let { state -> LiveReview(state, it.storeGeneration) }
            else -> null
        }
        set(value) = kept.set(value)

    /** The one this keeps in memory itself. */
    val held: LiveReview? get() = kept.get() as? LiveReview

    /** False when it held none, or another one came meanwhile. */
    fun letGo(): Boolean = held?.let { kept.compareAndSet(it, LetGo(it)) } ?: false
}
