package nl.atlas.gallery.featureidentity.install

import org.junit.Assert.assertEquals
import org.junit.Test

/** BRAND-V17 (#803): the notification says real megabytes, never more than counted. */
class InstallNotificationCopyTest {
    @Test fun wholeMegabytesOfTheRealTotal() {
        assertEquals("12 of 41 MB", IdentityModelInstallWorker.progressText(12_400_000, 40_200_000))
    }

    @Test fun startAndEnd() {
        assertEquals("0 of 41 MB", IdentityModelInstallWorker.progressText(0, 41_000_000))
        assertEquals("41 of 41 MB", IdentityModelInstallWorker.progressText(41_000_000, 41_000_000))
    }

    @Test fun doneNeverExceedsTotalAndTinyTotalsReadOneMegabyte() {
        assertEquals("1 of 1 MB", IdentityModelInstallWorker.progressText(5_000_000, 300_000))
        assertEquals("0 of 1 MB", IdentityModelInstallWorker.progressText(0, 0))
    }

    @Test fun accentIsLapisBrandFill() {
        assertEquals(0xFF2639C9.toInt(), IdentityModelInstallWorker.ACCENT)
    }
}
