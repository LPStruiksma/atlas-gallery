package nl.atlas.gallery

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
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
 *
 * #1782: `cmd statusbar expand-notifications` is fire-and-forget. Right after [DisplayPrefsRule]
 * switches night mode and font scale, System UI is still rebuilding its views and can drop the
 * request: the old check then timed out on the launcher with the notification only in the status
 * bar. The test now waits for the real shade window to be open (re-asking while it is not), only
 * then looks for the content, and on teardown collapses the shade and waits until it is gone so a
 * failure never leaves it over the next test. A timeout reports whether the shade ever opened,
 * every window, and the raw window-manager record of the NotificationShade window.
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
        // notify() is asynchronous: expand only once the system lists the notification as posted.
        val deadline = SystemClock.uptimeMillis() + 10_000L
        while (manager.activeNotifications.none { it.id == EVIDENCE_ID }) {
            check(SystemClock.uptimeMillis() < deadline) {
                "notification $EVIDENCE_ID never became active; active ids " +
                    manager.activeNotifications.map { it.id }
            }
            runCatching { interactiveUiAutomation().waitForIdle(100, 500) }
        }
    }

    @After fun clear() {
        collapseShade()
        manager.cancel(EVIDENCE_ID)
    }

    private fun shade(name: String, vararg texts: String) {
        saveUiEvidence("v17-803-shade-$name-$suffix.png") { awaitShadeText(*texts) }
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

        private const val TAG = "ATLAS_EVIDENCE"
        private const val SYSTEM_UI = "com.android.systemui"
        private const val REASK_MS = 2_000L

        /** One accessibility window as seen by the test: type, title, package, bounds and its texts. */
        data class SeenWindow(
            val type: Int, val title: String, val pkg: String, val bounds: Rect,
            val focused: Boolean, val texts: List<String>
        ) {
            override fun toString() =
                "${typeName(type)} '$title' $pkg $bounds${if (focused) " focused" else ""} texts=$texts"
        }

        fun typeName(type: Int) = when (type) {
            AccessibilityWindowInfo.TYPE_APPLICATION -> "app"
            AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
            AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "ime"
            else -> "type$type"
        }

        /**
         * What the test could see: the windows it read, and the failure (with its stack trace)
         * if reading them threw, e.g. while System UI rebuilds. A snapshot with a failure is
         * unknown, never proof that the shade is closed.
         */
        data class Snapshot(val windows: List<SeenWindow>, val failure: Throwable?) {
            override fun toString() = if (failure == null) windows.toString()
            else "$windows (window read failed: ${Log.getStackTraceString(failure)})"
        }

        fun windows(): Snapshot {
            val read = mutableListOf<SeenWindow>()
            val failure = runCatching {
                interactiveUiAutomation().windows.forEach { w ->
                    val root = w.root
                    val texts = buildList { collect(root, this, 0) }
                    read += SeenWindow(
                        w.type, w.title?.toString() ?: "-", root?.packageName?.toString() ?: "?",
                        Rect().also { w.getBoundsInScreen(it) }, w.isFocused, texts
                    )
                }
            }.exceptionOrNull()
            if (failure != null) Log.w(TAG, "v17-803 window read failed after ${read.size} window(s)", failure)
            return Snapshot(read, failure)
        }

        /**
         * The expanded shade: a System UI window titled as the notification shade, or a System UI
         * window at least half as tall as the tallest window on screen (the status and navigation
         * bars are thin strips). Collapsed, the shade window is hidden and absent from this list.
         */
        fun shadeWindow(seen: List<SeenWindow>): SeenWindow? {
            val tallest = seen.maxOfOrNull { it.bounds.height() } ?: return null
            return seen.firstOrNull { w ->
                w.pkg == SYSTEM_UI && (
                    w.title.replace(" ", "").contains("notificationshade", ignoreCase = true) ||
                        (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && w.bounds.height() * 2 >= tallest)
                    )
            }
        }

        /** Raw window-manager record of the shade window, logged whole (in chunks) on any timeout. */
        fun logRawShadeState(label: String) {
            val raw = runCatching { testShell("dumpsys window NotificationShade") }
                .getOrElse { "dumpsys window NotificationShade failed: ${Log.getStackTraceString(it)}" }
            Log.e(TAG, "v17-803 $label raw `dumpsys window NotificationShade` (${raw.length} chars) follows")
            raw.chunked(3_000).forEachIndexed { i, part -> Log.e(TAG, "v17-803 raw[$i] $part") }
        }

        /**
         * #1782: asks for the shade (always once, then again while it is seen closed) until System
         * UI's shade window is open, then waits until every
         * text is in that System UI shade (never the status-bar icon alone). Re-asks at most every
         * [REASK_MS]; between looks it waits for the
         * accessibility stream to go quiet. Fails with whether the shade ever opened, every window,
         * and the raw shade record.
         */
        fun awaitShadeText(vararg texts: String) {
            val label = "shade shows ${texts.toList()}"
            val deadline = SystemClock.uptimeMillis() + 15_000L
            var asks = 0
            var lastAsk = 0L
            var everOpen = false
            var seen: Snapshot
            while (true) {
                if (asks == 0) {
                    testShell("cmd statusbar expand-notifications")
                    asks++
                    lastAsk = SystemClock.uptimeMillis()
                    runCatching { interactiveUiAutomation().waitForIdle(100, 1_000) }
                }
                seen = windows()
                val shade = shadeWindow(seen.windows)
                if (shade != null) {
                    everOpen = true
                    val shadeTexts = seen.windows.filter { it.pkg == SYSTEM_UI }.flatMap { it.texts }
                    if (texts.all { t -> shadeTexts.any { it.contains(t) } }) {
                        Log.i(TAG, "v17-803 $label held after $asks expand request(s); shade window $shade")
                        return
                    }
                } else if (seen.failure == null && SystemClock.uptimeMillis() - lastAsk >= REASK_MS) {
                    if (asks > 0) Log.w(TAG, "v17-803 shade still closed after expand request $asks; asking again")
                    testShell("cmd statusbar expand-notifications")
                    asks++
                    lastAsk = SystemClock.uptimeMillis()
                }
                if (SystemClock.uptimeMillis() > deadline) break
                runCatching { interactiveUiAutomation().waitForIdle(100, 1_000) }
            }
            val now = when {
                shadeWindow(seen.windows) != null -> "open"
                seen.failure != null -> "unknown (window read failed)"
                else -> "closed"
            }
            val state = "shade window $now at timeout, " +
                "ever open=$everOpen, expand requests=$asks"
            Log.e(TAG, "v17-803 $label never held; $state; windows: $seen")
            logRawShadeState(label)
            error("$label never held; $state; windows: $seen")
        }

        /**
         * Collapses the shade and waits until its window is gone, re-asking while it stays open,
         * so a failed test never leaves the shade over the next one (#1782 cascade). Logs, never
         * throws: teardown must not hide the test's own failure.
         */
        fun collapseShade() {
            val deadline = SystemClock.uptimeMillis() + 10_000L
            var asks = 0
            var lastAsk = 0L
            while (true) {
                if (asks == 0 || SystemClock.uptimeMillis() - lastAsk >= REASK_MS) {
                    testShell("cmd statusbar collapse")
                    asks++
                    lastAsk = SystemClock.uptimeMillis()
                }
                runCatching { interactiveUiAutomation().waitForIdle(100, 1_000) }
                val seen = windows()
                if (seen.failure == null && shadeWindow(seen.windows) == null) {
                    if (asks > 1) Log.w(TAG, "v17-803 shade closed after $asks collapse requests")
                    return
                }
                if (SystemClock.uptimeMillis() > deadline) {
                    Log.e(TAG, "v17-803 shade not confirmed closed after $asks collapse requests; windows: $seen")
                    logRawShadeState("collapse")
                    return
                }
            }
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
