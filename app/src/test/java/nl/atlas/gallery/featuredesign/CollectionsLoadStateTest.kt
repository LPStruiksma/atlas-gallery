package nl.atlas.gallery.featuredesign

import nl.atlas.gallery.featuredesign.CollectionSourceState.FAILED
import nl.atlas.gallery.featuredesign.CollectionSourceState.LOADING
import nl.atlas.gallery.featuredesign.CollectionSourceState.READY
import org.junit.Assert.assertEquals
import org.junit.Test

/** COLL-LOAD-1 (#1798): one late or failed source never fails the whole page. */
class CollectionsLoadStateTest {
    private fun view(albums: CollectionSourceState, reviewed: CollectionSourceState,
                     native: CollectionSourceState, inventory: CollectionLoad = CollectionLoad.READY) =
        collectionsLoadView(inventory, albums, reviewed, native)

    @Test fun allReadyIsReady() {
        assertEquals(CollectionsLoadView(CollectionLoad.READY, READY, READY),
            view(READY, READY, READY))
    }

    @Test fun staleNativePeopleWhileAlbumsReadyShowsAlbumsAndLoadingPeople() {
        // The owner's case: a People roster moved on during a scan. Albums are there.
        val v = view(albums = READY, reviewed = READY, native = LOADING)
        assertEquals(CollectionLoad.READY, v.page)
        assertEquals(LOADING, v.people)
    }

    @Test fun nativePeopleFailureAloneIsAPeopleLineNotAPageFailure() {
        val v = view(albums = READY, reviewed = READY, native = FAILED)
        assertEquals(CollectionsLoadView(CollectionLoad.READY, READY, FAILED), v)
    }

    @Test fun albumFailureWithPeopleReadyIsPartial() {
        val v = view(albums = FAILED, reviewed = READY, native = READY)
        assertEquals(CollectionsLoadView(CollectionLoad.READY, FAILED, READY), v)
    }

    @Test fun onlyEverySourceFailingFailsThePage() {
        assertEquals(CollectionLoad.FAILED, view(FAILED, READY, FAILED).page)
        assertEquals(CollectionLoad.FAILED, view(FAILED, FAILED, READY).page)
    }

    @Test fun pageWaitsOnlyWhileNothingIsReady() {
        assertEquals(CollectionLoad.LOADING, view(LOADING, LOADING, READY).page)
        assertEquals(CollectionLoad.LOADING, view(LOADING, READY, LOADING).page)
        // A failed source next to a loading one: the page waits, the failure keeps its line.
        assertEquals(CollectionsLoadView(CollectionLoad.LOADING, LOADING, FAILED),
            view(LOADING, READY, FAILED))
        assertEquals(CollectionLoad.READY, view(LOADING, READY, READY).page)
    }

    @Test fun inventoryStateStillGovernsThePage() {
        assertEquals(CollectionLoad.FAILED,
            view(READY, READY, READY, inventory = CollectionLoad.FAILED).page)
        assertEquals(CollectionLoad.LOADING,
            view(READY, READY, READY, inventory = CollectionLoad.LOADING).page)
    }
}
