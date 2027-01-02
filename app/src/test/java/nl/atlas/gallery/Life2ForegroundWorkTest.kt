package nl.atlas.gallery

import androidx.work.NetworkType
import java.util.Locale
import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featureface.work.ManualPeopleScanScheduler
import nl.atlas.gallery.featureface.work.ManualScanNotificationState
import nl.atlas.gallery.featureface.work.PeopleScanWorkScheduler
import nl.atlas.gallery.featureface.work.manualScanNotificationText
import nl.atlas.gallery.featureface.work.manualScanProgressLine
import nl.atlas.gallery.featureperf.ForegroundWaitOutcome
import nl.atlas.gallery.featureperf.awaitForegroundReturn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LIFE-2 (#1794): JVM tests for expedited WorkRequest definitions, One Atlas
 * sentence-case notification copy, and foreground-return waiting before the
 * five FEEL-1 smoothness steps.
 */
class Life2ForegroundWorkTest {

    @Test fun manualScanCopyUsesOneAtlasFindingFacesAndNoMiddleDots() {
        val us = Locale.US
        val nl = Locale.forLanguageTag("nl-NL")
        assertEquals("Preparing face scan", manualScanProgressLine(0, 0, us))
        assertEquals("Finding faces, 12,340 of 271,000", manualScanProgressLine(12_340, 271_000, us))
        assertEquals("Finding faces, 12.340 of 271.000", manualScanProgressLine(12_340, 271_000, nl))

        assertEquals("Preparing face scan", manualScanNotificationText(ManualScanNotificationState(preparing = true), us))
        assertEquals("12,340 of 271,000", manualScanNotificationText(ManualScanNotificationState(12_340, 271_000), us))
        assertEquals("Stopping face scan", manualScanNotificationText(ManualScanNotificationState(12_340, 271_000, stopping = true), us))
        assertFalse(manualScanProgressLine(12_340, 271_000, us).contains("·"))
    }

    @Test fun speedTestNotificationTextIsPlainSentenceCaseWithoutMiddleDots() {
        assertEquals("Preparing speed test", speedTestNotificationText(SpeedTestNotificationState(preparing = true)))
        assertEquals("Step 2 of 17", speedTestNotificationText(SpeedTestNotificationState(step = 2, steps = 17)))
        assertEquals(
            "Return to Atlas for on-screen steps",
            speedTestNotificationText(SpeedTestNotificationState(step = 13, steps = 17, waitingForForeground = true))
        )
        assertEquals("Stopping speed test", speedTestNotificationText(SpeedTestNotificationState(step = 2, steps = 17, stopping = true)))
        assertFalse(speedTestNotificationText(SpeedTestNotificationState(step = 2, steps = 17)).contains("·"))
    }

    @Test fun expeditedManualAndSpeedTestRequestsKeepChargingOnlyBackgroundPolicyIntact() {
        val background = PeopleScanWorkScheduler.request().workSpec
        assertTrue("background scan stays charging-only", background.constraints.requiresCharging())
        assertTrue(background.constraints.requiresBatteryNotLow())
        assertTrue(background.constraints.requiresStorageNotLow())

        val manual = ManualPeopleScanScheduler.request().workSpec
        assertTrue("manual scan runs expedited", manual.expedited)
        assertFalse("manual scan works on battery", manual.constraints.requiresCharging())
        assertTrue(manual.constraints.requiresStorageNotLow())
        assertEquals(NetworkType.NOT_REQUIRED, manual.constraints.requiredNetworkType)
        assertTrue("no media or opt-in data in WorkManager input", manual.input.keyValueMap.isEmpty())

        val speed = SpeedTestWorkScheduler.request().workSpec
        assertTrue("speed test runs expedited", speed.expedited)
        assertFalse(speed.constraints.requiresCharging())
        assertEquals(NetworkType.NOT_REQUIRED, speed.constraints.requiredNetworkType)
        assertTrue("no media data in WorkManager input", speed.input.keyValueMap.isEmpty())
    }

    @Test fun smoothnessStepsWaitForForegroundReturnInsteadOfSkippingImmediately() = runBlocking {
        var now = 0L
        var polls = 0
        var waitingNotified = 0
        val outcome = awaitForegroundReturn(
            notShownReason = {
                if (polls < 3) "Atlas not on screen (state=CREATED: screen off or another app in front)"
                else null
            },
            stopRequested = { false },
            timeoutMs = 10_000L,
            pollMs = 250L,
            clockMs = { now },
            onWaiting = { waitingNotified++ },
            sleep = { ms -> polls++; now += ms }
        )
        assertEquals(ForegroundWaitOutcome.Ready(waited = true), outcome)
        assertEquals(1, waitingNotified)
        assertEquals(3, polls)
    }

    @Test fun smoothnessForegroundWaitHonorsStopImmediately() = runBlocking {
        var now = 0L
        var stopped = false
        val outcome = awaitForegroundReturn(
            notShownReason = { "Atlas not on screen (state=CREATED)" },
            stopRequested = { stopped },
            timeoutMs = 60_000L,
            pollMs = 250L,
            clockMs = { now },
            sleep = { ms -> now += ms; stopped = true }
        )
        assertEquals(ForegroundWaitOutcome.Stopped, outcome)
    }

    @Test fun smoothnessForegroundWaitRetainsRawReasonOnTimeout() = runBlocking {
        var now = 0L
        val outcome = awaitForegroundReturn(
            notShownReason = { "Atlas not on screen (state=CREATED: screen off or another app in front)" },
            stopRequested = { false },
            timeoutMs = 1_000L,
            pollMs = 250L,
            clockMs = { now },
            sleep = { ms -> now += ms }
        )
        assertTrue(outcome is ForegroundWaitOutcome.TimedOut)
        val reason = (outcome as ForegroundWaitOutcome.TimedOut).reason
        assertTrue(reason.contains("state=CREATED"))
        assertTrue(reason.contains("after waiting 1 s"))
    }
}
