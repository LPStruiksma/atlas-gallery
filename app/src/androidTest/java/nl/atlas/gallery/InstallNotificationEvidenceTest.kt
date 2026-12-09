package nl.atlas.gallery

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import java.util.UUID
import nl.atlas.gallery.featureidentity.install.IdentityModelInstallWorker
import nl.atlas.gallery.featureidentity.install.InstallState
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.testShell
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * BRAND-V17 (#803): the Swap person model-download notification exactly as the worker builds it
 * ([IdentityModelInstallWorker.buildNotification]), posted to the real System UI shade on the
 * CI emulator. Nothing is downloaded: the states carry synthetic byte counts, and Cancel holds
 * WorkManager's cancel intent for a random id that matches no work.
 *
 * Evidence (scripts/ui-evidence.d/803-model-notification.txt): shade with the downloading and
 * checking states in light and dark at 100% and 200% font. The channel is IMPORTANCE_LOW (unchanged),
 * so Android files it under Silent and shows no status-bar icon; the mark is seen in the shade header.
 */
abstract class InstallNotificationJourney(private val dark: Boolean, private val fontScale: Float) {
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(DisplayPrefsRule(dark, fontScale))

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val suffix get() = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    private fun post(state: InstallState) {
        testShell("pm grant ${context.packageName} ${Manifest.permission.POST_NOTIFICATIONS}")
        check(manager.areNotificationsEnabled()) { "notifications still disabled after pm grant" }
        val cancel = WorkManager.getInstance(context).createCancelPendingIntent(UUID.randomUUID())
        val notification = IdentityModelInstallWorker.buildNotification(context, state, cancel)
        assertEquals("Lapis accent", IdentityModelInstallWorker.ACCENT, notification.color)
        assertNotEquals(
            "small icon is no longer the platform download arrow",
            android.R.drawable.stat_sys_download, notification.smallIcon.let { runCatching { it.resId }.getOrDefault(0) }
        )
        manager.notify(EVIDENCE_ID, notification)
    }

    @After fun clear() {
        testShell("cmd statusbar collapse")
        manager.cancel(EVIDENCE_ID)
    }

    private fun shade(name: String, vararg texts: String) {
        testShell("cmd statusbar expand-notifications")
        saveUiEvidence("v17-803-shade-$name-$suffix.png") { awaitSystemText(*texts) }
    }

    @Test fun downloading() {
        post(InstallState.Downloading(12_400_000, 40_200_000))
        shade("downloading", "Downloading Swap person", "12 of 41 MB", "Cancel")
    }

    @Test fun checkingFiles() {
        post(InstallState.Verifying)
        shade("checking", "Downloading Swap person", "Checking files", "Cancel")
    }

    private companion object {
        const val EVIDENCE_ID = 80317

        /** Waits until every text is on screen in some window (System UI's shade), or fails naming what is missing. */
        fun awaitSystemText(vararg texts: String) =
            awaitSystem("shade shows ${texts.toList()}") { seen -> texts.all { t -> seen.any { it.contains(t) } } }

        /**
         * Polls every window's text until [condition] holds; between looks it waits for the
         * accessibility stream to go quiet (an outcome, not a fixed time). Fails with what was seen.
         */
        fun awaitSystem(label: String, condition: (List<String>) -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 10_000L
            var seen: List<String>
            while (true) {
                val automation = interactiveUiAutomation()
                val roots = runCatching { automation.windows.mapNotNull { it.root } }.getOrDefault(emptyList())
                seen = buildList { roots.forEach { collect(it, this, 0) } }
                if (condition(seen)) return
                if (SystemClock.uptimeMillis() > deadline) break
                runCatching { automation.waitForIdle(100, 1_000) }
            }
            Log.e("ATLAS_EVIDENCE", "v17-803 $label never held; windows showed $seen")
            error("$label never held; windows showed $seen")
        }

        fun collect(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
            if (node == null || depth > 40) return
            node.text?.let { out += it.toString() }
            node.contentDescription?.let { out += it.toString() }
            for (i in 0 until node.childCount) collect(node.getChild(i), out, depth + 1)
        }
    }
}

@RunWith(AndroidJUnit4::class)
class InstallNotificationLight100EvidenceTest : InstallNotificationJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class InstallNotificationDark100EvidenceTest : InstallNotificationJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class InstallNotificationLight200EvidenceTest : InstallNotificationJourney(dark = false, fontScale = 2f)

@RunWith(AndroidJUnit4::class)
class InstallNotificationDark200EvidenceTest : InstallNotificationJourney(dark = true, fontScale = 2f)
