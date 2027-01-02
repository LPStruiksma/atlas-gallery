package nl.atlas.gallery.featuredesign

import nl.atlas.gallery.featuredesign.CollectionSourceState.FAILED
import nl.atlas.gallery.featuredesign.CollectionSourceState.LOADING
import nl.atlas.gallery.featuredesign.CollectionSourceState.READY
import nl.atlas.gallery.inventoryLoad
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

    @Test fun failedReloadOverRetainedRowsIsFailedWithRetryNotReady() {
        // Codex finding on #1835: retained previews must not hide a failed refresh.
        assertEquals(FAILED, nativePeopleSourceState(rosterPresent = true, failed = true, rowsShown = true))
        assertEquals(CollectionsLoadView(CollectionLoad.READY, READY, FAILED),
            view(READY, READY, nativePeopleSourceState(true, failed = true, rowsShown = true)))
    }

    @Test fun nativePeopleSourceStateCoversEveryCase() {
        assertEquals(READY, nativePeopleSourceState(rosterPresent = false, failed = true, rowsShown = false))
        assertEquals(READY, nativePeopleSourceState(rosterPresent = true, failed = false, rowsShown = true))
        assertEquals(LOADING, nativePeopleSourceState(rosterPresent = true, failed = false, rowsShown = false))
        assertEquals(FAILED, nativePeopleSourceState(rosterPresent = true, failed = true, rowsShown = false))
    }

    /** #2385: a failed read is told only while the page waits for it, and never over a newer one on screen. */
    @Test fun theLibraryIsReadyLoadingOrFailed() {
        assertEquals(CollectionLoad.READY, inventoryLoad(granted = true, failed = 3, awaited = 3, shown = 1))
        assertEquals(CollectionLoad.LOADING, inventoryLoad(granted = false, failed = 0, awaited = 0, shown = 0))
        assertEquals(CollectionLoad.LOADING, inventoryLoad(granted = false, failed = 2, awaited = 3, shown = 1))
        assertEquals(CollectionLoad.LOADING, inventoryLoad(granted = false, failed = 3, awaited = 3, shown = 4))
        assertEquals(CollectionLoad.FAILED, inventoryLoad(granted = false, failed = 3, awaited = 3, shown = 3))
    }
}
