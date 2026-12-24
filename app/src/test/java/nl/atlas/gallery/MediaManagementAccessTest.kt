package nl.atlas.gallery

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * #1648: what Atlas reads from Android about deleting and moving without its question, with the
 * permission in the manifest and without it, and when it offers that once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaManagementAccessTest {
    private val app = RuntimeEnvironment.getApplication()
    private val screen = ComponentName("com.android.settings", "com.android.settings.ManageMedia")

    private fun manifestAsks(asks: Boolean) {
        val info = shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName)
        val others = info.requestedPermissions.orEmpty().filter { it != Manifest.permission.MANAGE_MEDIA }
        info.requestedPermissions = (if (asks) others + Manifest.permission.MANAGE_MEDIA else others).toTypedArray()
    }

    private fun phoneHasTheScreen() = shadowOf(app.packageManager).run {
        addActivityIfNotPresent(screen)
        addIntentFilterForActivity(screen, IntentFilter(Settings.ACTION_REQUEST_MANAGE_MEDIA).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataScheme("package")
        })
    }

    private fun android(allows: Boolean) = shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(
        checkNotNull(AppOpsManager.permissionToOp(Manifest.permission.MANAGE_MEDIA)), app.applicationInfo.uid,
        app.packageName, if (allows) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED)

    @Test fun withoutTheManifestLineThereIsNothingToTurnOn() {
        manifestAsks(false)
        phoneHasTheScreen()
        android(allows = true)
        assertEquals(MediaManagementState.UNAVAILABLE, readMediaManagement(app))
    }

    @Test fun aPhoneWithoutTheScreenHasNoSwitchUnlessItIsOnAlready() {
        manifestAsks(true)
        android(allows = false)
        assertEquals(MediaManagementState.UNAVAILABLE, readMediaManagement(app))
        android(allows = true)
        assertEquals("nothing is asked then, whatever Settings can open", MediaManagementState.ON, readMediaManagement(app))
    }

    @Test @Config(sdk = [30]) fun belowAndroid12ItDoesNotExist() {
        manifestAsks(true)
        phoneHasTheScreen()
        assertEquals(MediaManagementState.UNAVAILABLE, readMediaManagement(app))
    }

    @Test fun everyLookIsANewOne() {
        manifestAsks(true)
        phoneHasTheScreen()
        android(allows = false)
        val media = MediaManagement.of(app)
        assertEquals(MediaManagementState.OFF, media.state)
        android(allows = true)
        assertEquals("only what was last read", MediaManagementState.OFF, media.state)
        assertTrue(media.silent())
        assertEquals(MediaManagementState.ON, media.state)
        android(allows = false)
        assertFalse("taken back outside Atlas", media.silent())
        assertEquals(MediaManagementState.OFF, media.state)
    }

    @Test fun openGoesToAndroidsScreenForAtlasAndKeepsWhyItDidNot() {
        val activity = Robolectric.setupActivity(Activity::class.java)
        val media = MediaManagement.of(app)
        media.open(activity)
        val sent = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_MANAGE_MEDIA, sent.action)
        assertEquals("package:${app.packageName}", sent.dataString)
        assertNull(media.problem)

        val broken = MediaManagement({ MediaManagementState.OFF },
            { throw android.content.ActivityNotFoundException("No Activity found to handle Intent") },
            MediaManagementOffer(Kept()))
        broken.open(activity)
        assertEquals("android.content.ActivityNotFoundException: No Activity found to handle Intent", broken.problem)
    }

    private class Kept(override var yeses: Int = 0, override var used: Boolean = false) : MediaManagementOfferStore

    private var state = MediaManagementState.OFF
    private var time = 0L
    private fun media(store: MediaManagementOfferStore) =
        MediaManagement({ state }, {}, MediaManagementOffer(store) { time })
    private fun MediaManagement.success() { answeredYes(); offer.succeeded() }
    private fun MediaManagement.offered() = offer.take(now())

    @Test fun theOfferComesAfterTheThirdYesAndNeverAgain() {
        val store = Kept()
        val media = media(store)
        media.success()
        media.success()
        assertFalse(media.offer.waiting)
        assertFalse(media.offered())
        media.answeredYes()
        assertFalse("a yes alone is no success", media.offer.waiting)
        media.offer.succeeded()
        assertTrue(media.offered())
        assertFalse(media.offered())
        media.success()
        assertFalse("shown is used up", media.offer.waiting)
        val restarted = media(store)
        restarted.success()
        assertFalse(restarted.offer.waiting)
    }

    @Test fun thePhoneRemembersItAcrossARestart() {
        val first = MediaManagementOffer(PreferencesMediaManagementOfferStore(app))
        repeat(2) { first.answeredYes() }
        val second = MediaManagementOffer(PreferencesMediaManagementOfferStore(app))
        second.answeredYes()
        second.succeeded()
        assertTrue(second.take(MediaManagementState.OFF))
        val third = MediaManagementOffer(PreferencesMediaManagementOfferStore(app))
        third.succeeded()
        assertFalse(third.waiting)
    }

    @Test fun onlyOfferedWhereItHelpsAndWhileItFits() {
        val store = Kept(yeses = 3)
        val media = media(store)
        for (other in listOf(MediaManagementState.ON, MediaManagementState.UNAVAILABLE)) {
            state = other
            media.offer.succeeded()
            assertFalse("$other", media.offered())
        }
        state = MediaManagementState.OFF
        media.offer.succeeded()
        time += MediaManagementOffer.STALE_MILLIS + 1
        assertFalse("too long after it", media.offered())
        media.offer.succeeded()
        media.offer.withdraw()
        assertFalse("taken back with Undo", media.offered())
        assertFalse("none of these used it up", store.used)
        media.offer.succeeded()
        assertTrue(media.offered())
    }

    @Test fun whatAndroidDidNotAskIsNotCounted() {
        val store = Kept()
        state = MediaManagementState.ON
        repeat(5) { media(store).success() }
        assertEquals(0, store.yeses)
    }
}
