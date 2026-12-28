package nl.atlas.gallery.featuresearch

import android.util.Log
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureface.durableFaceKeyOrNull
import nl.atlas.gallery.featureface.toFaceVisibleMedia

/**
 * FIND-2 (#181): the items of one screen by address, each with its place in the
 * screen's own order. This is both the membership test of a search inside that
 * screen and the order it can switch to, so the two can never disagree. Worker thread.
 */
internal fun screenPlaces(items: List<MediaRecord>, checkpoint: () -> Unit = {}): Map<String, Int> {
    val places = HashMap<String, Int>(items.size * 2)
    items.forEachIndexed { index, item ->
        if ((index and 511) == 0) checkpoint()
        places.putIfAbsent(item.uri, index)
    }
    return places
}

/** The key [this] photo or video has in Atlas's own indexes, whether or not it is in one; null without a stable identity. */
internal fun MediaRecord.indexKeyOrNull(): String? =
    try { toFaceVisibleMedia(editorRevision = 0L).durableFaceKeyOrNull()?.canonicalMediaKey }
    catch (_: IllegalArgumentException) { null }
    catch (_: IllegalStateException) { null }

/** The keys of the items of one screen, to leave out everything else before it costs anything. Worker thread. */
internal fun screenKeys(
    items: List<MediaRecord>, checkpoint: () -> Unit = {}, keyOf: (MediaRecord) -> String?
): Set<String> {
    val keys = HashSet<String>(items.size * 2)
    items.forEachIndexed { index, item ->
        if ((index and 511) == 0) checkpoint()
        keyOf(item)?.let(keys::add)
    }
    return keys
}

/** A picture that could not be opened, with the words of what stopped it. */
internal class UnreadablePicture(cause: Exception) : RuntimeException(SearchFailure.describe(cause), cause)

/**
 * Why a search by face or with a picture ended without an answer. The words go
 * on screen next to the plain sentence and, with the whole error, into the log:
 * no general label stands in for either.
 */
internal class SearchFailure(private val search: String) {
    var text: String? = null
        private set

    fun because(reason: String) {
        text = reason
        Log.w(TAG, "$search: $reason")
    }

    fun because(error: Throwable) {
        text = describe(error)
        Log.w(TAG, "$search: $text", error)
    }

    companion object {
        private const val TAG = "ATLAS_SEARCH"
        fun describe(error: Throwable): String = if (error is UnreadablePicture) error.message.orEmpty() else
            listOfNotNull(error.javaClass.simpleName, error.message?.takeIf { it.isNotBlank() }).joinToString(": ")
    }
}
