package nl.atlas.gallery

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LazyStoreAdmissionTest {
    @Test fun openIsLazyBackgroundOnlyAndSingleFlight() {
        val executor = Executors.newSingleThreadExecutor { work -> Thread(work, "test-store-io") }
        try {
            val opens = AtomicInteger()
            val caller = Thread.currentThread().id
            var opener = caller
            val holder = LazyStoreAdmission(executor) {
                opener = Thread.currentThread().id
                opens.incrementAndGet()
                "ready"
            }

            assertEquals(0, opens.get())
            assertEquals("ready", holder.get())
            assertEquals("ready", holder.get())
            assertEquals(1, opens.get())
            assertNotEquals(caller, opener)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun unusedHolderDoesNotStartWhenInspected() {
        val opens = AtomicInteger()
        val holder = LazyStoreAdmission(Runnable::run) { opens.incrementAndGet() }

        assertFalse(holder.getIfStarted() != null)
        assertEquals(0, opens.get())
    }

    @Test fun failedAdmissionIsRetriedByALaterCall() {
        val attempts = AtomicInteger()
        val holder = LazyStoreAdmission(Runnable::run) {
            if (attempts.incrementAndGet() == 1) throw IllegalStateException("storage full")
            "ready"
        }

        try {
            holder.get()
            org.junit.Assert.fail("first admission should fail")
        } catch (_: IllegalStateException) { }
        assertEquals("ready", holder.get())
        assertEquals(2, attempts.get())
    }
}
