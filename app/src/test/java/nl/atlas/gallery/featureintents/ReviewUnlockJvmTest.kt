package nl.atlas.gallery.featureintents

import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLog
import java.time.Duration

/**
 * Android can lose the request to open the lock screen while it still moves ATLAS away from above
 * it (#2464). The real MainActivity gets a review it may not show there, on a phone that stays locked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReviewUnlockJvmTest {
    @get:Rule val library = ChangingMediaLibrary(emptyList())

    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val keyguard get() = shadowOf(app.getSystemService(KeyguardManager::class.java))

    @Test fun aLostRequestIsMadeAgainAndNotForever() = onALockedPhone {
        assertEquals(1, requests())
        pass(ReviewUnlock.ASK_AGAIN_MILLIS)
        assertEquals("the phone is still locked", 2, requests())
        pass(60_000)
        assertEquals(ReviewUnlock.MOST_REQUESTS, requests())
    }

    @Test fun anOpenedPhoneIsNotAskedAgain() = onALockedPhone {
        keyguard.setKeyguardLocked(false)
        pass(60_000)
        assertEquals(1, requests())
    }

    @Test fun somebodyTypingAPinIsLeftAlone() = onALockedPhone(pin = true) {
        pass(60_000)
        assertEquals(1, requests())
    }

    @Test fun aScreenSwitchedOffStaysLocked() = onALockedPhone {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(false)
        pass(60_000)
        assertEquals(1, requests())
    }

    @Test fun aNewRequestToAtlasEndsTheOldOne() = onALockedPhone { atlas ->
        atlas.newIntent(Intent(Intent.ACTION_MAIN).setClass(app, MainActivity::class.java))
        pass(60_000)
        assertEquals(1, requests())
    }

    private fun onALockedPhone(pin: Boolean = false, body: (ActivityController<MainActivity>) -> Unit) {
        keyguard.setKeyguardLocked(true)
        keyguard.setIsKeyguardSecure(pin)
        ShadowLog.clear()
        // An animation that asks for frame after frame would run the clock on by itself.
        ShadowChoreographer.setPaused(true)
        // Not a photo of the media library, so ATLAS may not show it above the lock screen.
        val review = Intent(ExternalIntentParser.ACTION_REVIEW_SECURE)
            .setClass(app, MainActivity::class.java)
            .setDataAndType(Uri.parse("content://nl.atlas.gallery.test.elsewhere/1"), "image/png")
        Robolectric.buildActivity(MainActivity::class.java, review).use { atlas ->
            atlas.setup()
            val until = System.nanoTime() + 20_000_000_000L
            while (requests() == 0 && System.nanoTime() < until) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            body(atlas)
        }
    }

    private fun pass(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun requests() = ShadowLog.getLogsForTag("AtlasSecureReview")
        .count { it.msg.startsWith("Asking Android to unlock") }
}
