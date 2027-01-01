package nl.atlas.gallery.testkit

import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureplaces.SameSpotService
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowOs

/**
 * The app reads where every photo was taken, one by one, and goes on when its activity has closed.
 * For a long library that is still busy when a test ends; without an app it fails, in whichever test
 * comes next. A library rule calls this once its activity is closed.
 */
internal fun stopReadingPlaces() {
    val places = SameSpotService.create(RuntimeEnvironment.getApplication())
    val reading = SameSpotService::class.java.getDeclaredField("fill").run {
        isAccessible = true
        get(places) as Job?
    }
    places.forget()
    runBlocking { reading?.join() }
    // The next test is another app: neither its places nor who may read them are those of this one.
    for (kept in listOf(SameSpotService::class.java, Class.forName("nl.atlas.gallery.LibraryPlaces")))
        kept.getDeclaredField("shared").apply { isAccessible = true }.set(null, null)
}

/**
 * Robolectric remembers for the rest of the test process how far every opened file was read. An opened
 * photo leads to its library, and that to the application with all its memory.
 */
internal fun forgetOpenedFiles() {
    ShadowOs::class.java.getDeclaredField("offsetValues").run {
        isAccessible = true
        (get(null) as MutableMap<*, *>).clear()
    }
}
