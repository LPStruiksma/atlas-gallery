package nl.atlas.gallery.featuregrid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import nl.atlas.gallery.MediaRecord

/** A list of photos and the publication it came with: the same one only when both are, by identity. */
internal class GridPhotos(val items: List<MediaRecord>, val epoch: Long) {
    val key = GridCatalogIdentity(items, epoch)
}

/**
 * #2303: what a grid draws while other photos take over on the same page. [next] is laid out
 * beside the [shown] ones, which stay on screen until [show]: the page is never empty in between.
 */
internal class KeptPhotos<P : Any>(first: GridPhotos) {
    var shown by mutableStateOf(first)
        private set
    private var layout: P? = null
    private var steady: PlaceMark? = null

    /** The photos the host has now, while they still wait for their layout. */
    fun next(given: GridPhotos): GridPhotos? = given.takeIf { it.key != shown.key }

    /** [marks] are the photos that [next] was placed by ([marksFor]); null when it was not. */
    fun show(next: GridPhotos, layout: P, marks: List<PlaceMark>?) {
        this.layout = layout
        steady = marks?.firstOrNull()
        shown = next
    }

    /**
     * #576: what to place the next photos by, of those [onScreen] in reading order. The one that kept its height
     * the last time comes first for as long as it stands there. Each photo that comes in above moves the others a
     * column on; with every time another first photo the page would creep.
     */
    fun marksFor(onScreen: List<PlaceMark>): List<PlaceMark> {
        val last = steady ?: return onScreen
        val stands = onScreen.any { it.uri == last.uri && kotlin.math.abs(it.topPx - last.topPx) <= 1 }
        return if (stands) listOf(last) + onScreen else onScreen
    }

    /** The layout [shown] came with, once: later the page may have another size or order. */
    fun takeLayout(): P? = layout.also { layout = null }
}

/**
 * [scope] names what photos may stay under: the access, the hidden photos and the order. Under another
 * scope, without one, and when [given] is empty or replaces an empty list, [given] is shown at once.
 */
@Composable
internal fun <P : Any> rememberKeptPhotos(given: GridPhotos, scope: Any?): KeptPhotos<P> =
    remember(scope, given.takeIf { scope == null || it.items.isEmpty() }) { KeptPhotos(given) }

@Composable
internal fun rememberGridPhotos(items: List<MediaRecord>, epoch: Long): GridPhotos =
    remember(GridCatalogIdentity(items, epoch)) { GridPhotos(items, epoch) }
