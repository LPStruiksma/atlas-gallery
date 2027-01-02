package nl.atlas.gallery.featureidentity.ui

import android.app.NotificationManager
import android.content.ContentUris
import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.File
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featureidentity.install.IdentityModelInstaller
import nl.atlas.gallery.featureidentity.install.ModelSetInstall
import nl.atlas.gallery.featureidentity.local.IdentityModelManifest
import nl.atlas.gallery.featureidentity.local.IdentityModelStore
import nl.atlas.gallery.openSettingsFromCollections
import nl.atlas.gallery.openSettingsPages
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.testShell
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.waitForNode
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

private const val TAG = "ATLAS_SWAP_1203"

/**
 * #1203: what the one-time download of Swap person does today, in the real MainActivity with the
 * production host, installer and WorkManager: viewer ⋮ > Swap person > a person > Download, Not now,
 * the same person again, then Settings > Swap person and Cancel.
 *
 * Nothing is ever downloaded. The emulator has no network from before the tap until the work is
 * cancelled, and the test does not tap Download while there is one. What the screens say and what
 * the work does is recorded, not judged (logcat tag ATLAS_SWAP_1203, one JSON record in numbered
 * parts, and screenshots), so the test stays valid when #1203 changes them. It only asserts that no
 * download ran and that no model file arrived. Synthetic faces only ([ChooserFixtures]).
 * The report: docs/design/swap-setup-1203/README.md.
 */
@RunWith(AndroidJUnit4::class)
class SwapSetupBaselineEvidenceTest {
    private val offline = NoDownloads()
    private val fixtures = ChooserFixtures("setup-1203", plainNewest = 0, faceNewer = 5)
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark = false, fontScale = 1f)).around(offline).around(fixtures).around(compose)

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val report = JSONObject()
    private val steps = JSONArray()
    private val started = SystemClock.uptimeMillis()

    private fun inChooser(what: SemanticsMatcher) = what and hasAnyAncestor(hasTestTag("swap-choose-sheet"))

    /** What [tag] says now, what the work and the disk say, and a picture of it. */
    private fun observe(step: String, tag: String) {
        compose.awaitScreenStill(step)
        val says = JSONArray()
        collect(compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode(), says)
        steps.put(JSONObject().put("step", step).put("atMillis", SystemClock.uptimeMillis() - started)
            .put("screen", says).put("work", offline.work()).put("installer", installer().state.value.toString())
            .put("modelFiles", offline.modelFiles()).put("network", offline.connected())
            .put("notifications", context.getSystemService(NotificationManager::class.java).activeNotifications.size))
        saveUiEvidence("swap1203-$step.png")
    }

    private fun installer() = IdentityModelInstaller.get(context)

    private fun collect(node: SemanticsNode, out: JSONArray) {
        val c = node.config
        val parts = listOfNotNull(
            c.getOrNull(SemanticsProperties.TestTag)?.let { "tag=$it" },
            c.getOrNull(SemanticsProperties.Text)?.joinToString()?.let { "text=$it" },
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()?.let { "desc=$it" },
            c.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.let { "progress=${it.current}" }
        )
        if (parts.isNotEmpty()) out.put(parts.joinToString(" "))
        node.children.forEach { collect(it, out) }
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun openSwapPerson() {
        compose.waitForNode(hasTestTag("atlas-viewer-more"), 30_000L)
        compose.tap(hasTestTag("atlas-viewer-more"))
        compose.waitForNode(hasTestTag("atlas-viewer-swap-person"), 20_000L)
        compose.tap(hasTestTag("atlas-viewer-swap-person"))
        compose.waitForNode(hasTestTag("swap-choose-photos"), 60_000L)
    }

    /** The sheet reads the disk and WorkManager off the main thread: give both time to speak. */
    private fun watch(label: String, ms: Long, look: () -> Unit = {}) {
        val until = SystemClock.uptimeMillis() + ms
        compose.awaitThat(label, timeoutMs = ms + 15_000L) { look(); SystemClock.uptimeMillis() >= until }
    }

    @Test fun setupBaseline() {
        try {
            journey()
        } finally {
            // Kept also when a step fails: then it says how far the journey came.
            report.put("fixture", fixtures.report).put("offline", offline.report).put("steps", steps)
                .put("installerLog", JSONArray(testShell("logcat -d -v time -s AtlasModelInstall:V WM-WorkerWrapper:V")
                    .lines().filter { it.isNotBlank() }))
            val parts = report.toString().chunked(LOG_PART_CHARS)
            parts.forEachIndexed { i, part -> Log.i(TAG, "part ${i + 1}/${parts.size} $part") }
        }
    }

    private fun journey() {
        val set = ModelSetInstall(IdentityModelStore(context.noBackupFilesDir) { _, _ -> error("This test reads the disk only") },
            IdentityModelManifest.entries, context.noBackupFilesDir) { StatFs(context.noBackupFilesDir.path).availableBytes }
        report.put("before", JSONObject().put("installed", set.installed()).put("blocked", set.blocked())
            .put("downloadBytes", set.totalBytes).put("peakBytesNeeded", set.peakBytesNeeded())
            .put("availableBytes", StatFs(context.noBackupFilesDir.path).availableBytes).put("enoughSpace", set.enoughSpace())
            .put("modelFiles", offline.modelFiles()).put("work", offline.work()))
        assertFalse("no model is installed on a test phone", set.installed())
        offline.goOffline()

        compose.waitForNode(hasTestTag("atlas-nav-photos"))
        var source: SemanticsMatcher? = null
        compose.awaitThat("a fixture photo in the timeline", timeoutMs = 60_000L) {
            source = fixtures.newer.map { tile(it) }.firstOrNull { compose.exists(it) }
            source != null
        }
        compose.tap(source!!)

        // A person to pick, made from three photos.
        openSwapPerson()
        compose.tap(hasTestTag("swap-choose-photos"))
        fixtures.newer.take(3).forEachIndexed { i, uri ->
            compose.tap(inChooser(tile(uri)), timeoutMs = 60_000L) {
                compose.exists(hasTestTag("swap-choose-count") and hasText("${i + 1} chosen", substring = true))
            }
        }
        compose.tap(hasTestTag("swap-choose-next")) { compose.exists(hasTestTag("swap-name-page")) }
        compose.typeText(hasTestTag("swap-name-field"), PERSON)
        compose.tap(hasTestTag("swap-name-done"), timeoutMs = 60_000L) { compose.exists(hasTestTag("swap-setup-sheet")) }
        observe("offer", "swap-setup-sheet")

        // Download, without a connection.
        assertFalse("there is a network, so Download is not tapped; ${offline.report}", offline.connected())
        val tapped = SystemClock.uptimeMillis()
        val running = hasTestTag("swap-setup-progress")
        val failed = hasTestTag("swap-setup-failed")
        compose.tap(hasTestTag("swap-setup-download"), timeoutMs = 20_000L) { compose.exists(running) || compose.exists(failed) }
        var failedAt = -1L
        var workAt = -1L
        watch("the sheet after Download", AFTER_DOWNLOAD_MS) {
            val now = SystemClock.uptimeMillis() - tapped
            if (failedAt < 0 && compose.exists(failed)) failedAt = now
            if (workAt < 0 && offline.work().length() > 0) workAt = now
        }
        report.put("afterDownload", JSONObject().put("watchedMillis", AFTER_DOWNLOAD_MS)
            .put("failedAfterMillis", failedAt).put("workSeenAfterMillis", workAt))
        observe("after-download", "swap-setup-sheet")

        // Not now, and the same person once more.
        compose.tap(hasTestTag("swap-setup-not-now")) { !compose.exists(hasTestTag("swap-person-flow")) }
        report.put("workAfterNotNow", offline.work())
        openSwapPerson()
        val person = hasTestTag("swap-person-tile") and hasContentDescription(PERSON)
        compose.waitForNode(person)
        observe("person-again", "swap-person-sheet")
        compose.tap(person, timeoutMs = 60_000L) {
            compose.exists(hasTestTag("swap-setup-sheet"))
        }
        observe("reopened", "swap-setup-sheet")
        compose.tap(hasTestTag("swap-setup-not-now")) { !compose.exists(hasTestTag("swap-person-flow")) }

        // The same download in Settings.
        back()
        compose.waitForNode(hasTestTag("atlas-nav-albums"), 30_000L)
        compose.openSettingsFromCollections()
        compose.openSettingsPages("atlas-settings-swap-person")
        compose.waitForNode(hasTestTag("atlas-settings-swap-screen"))
        observe("settings-open", "atlas-settings-swap-screen")
        val cancel = hasTestTag("atlas-settings-swap-cancel")
        if (compose.exists(cancel)) {
            compose.tap(cancel, timeoutMs = 20_000L) { compose.exists(hasTestTag("atlas-settings-swap-download")) }
            observe("settings-cancelled", "atlas-settings-swap-screen")
        } else report.put("settingsCancel", "There was no Cancel: the screen of settings-open says why.")

        assertFalse("no download ran: ${offline.seen}", WorkInfo.State.RUNNING.name in offline.seen)
        assertEquals("no model file arrived", "[]", offline.modelFiles().toString())
    }

    private fun tile(uri: Uri) = hasTestTag("atlas-timeline-media-${ContentUris.parseId(uri)}")

    private companion object {
        const val LOG_PART_CHARS = 3_000
        const val PERSON = "Noor"
        /** The owner saw the sheet fail at once (2026-11): long enough to see that happen, or not. */
        const val AFTER_DOWNLOAD_MS = 8_000L
    }
}

/**
 * Takes the emulator's network away and gives it back. Afterwards, in this order: the install work
 * is cancelled, the people the test made are deleted, the network returns. While the work is not
 * known to be over the network stays away: a test never fetches the production files.
 */
private class NoDownloads : TestRule {
    val report = JSONObject()
    /** Every state the work was seen in. */
    val seen = LinkedHashSet<String>()
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = IdentityModelInstaller.workName(IdentityModelManifest.entries)
    private val manager get() = WorkManager.getInstance(context)
    private var off = false

    fun connected(): Boolean = context.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    fun work(): JSONArray = JSONArray().also { out ->
        manager.getWorkInfosForUniqueWork(name).get().forEach { info ->
            seen += info.state.name
            out.put(JSONObject().put("state", info.state.name).put("attempts", info.runAttemptCount)
                .put("needsNetwork", info.constraints.requiredNetworkType.name).put("stopReason", info.stopReason)
                .put("progress", info.progress.keyValueMap.toString()).put("output", info.outputData.keyValueMap.toString()))
        }
    }

    fun modelFiles(): JSONArray = JSONArray().also { out ->
        File(context.noBackupFilesDir, IdentityModelStore.DIR).walkTopDown().filter { it.isFile }
            .forEach { out.put("${it.name} ${it.length()}") }
    }

    fun goOffline() {
        report.put("wifiBefore", testShell("settings get global wifi_on")).put("dataBefore", testShell("settings get global mobile_data"))
        off = true
        testShell("svc wifi disable")
        testShell("svc data disable")
        val gone = within(30_000L) { !connected() }
        report.put("offlineBeforeTap", gone)
        if (!gone) report.put("connectivity", testShell("dumpsys connectivity --short"))
        check(gone) { "The emulator kept a network, so the download cannot be prevented: $report" }
    }

    override fun apply(base: Statement, description: Description) = object : Statement() {
        override fun evaluate() {
            val people = AtlasSwapPersonHost.profileStore(context)
            val before = people.profiles().map { it.id }.toSet()
            val problems = listOfNotNull(
                runCatching { base.evaluate() }.exceptionOrNull(),
                runCatching { people.profiles().map { it.id }.filterNot { it in before }.forEach(people::deleteProfile) }.exceptionOrNull(),
                runCatching(::restore).exceptionOrNull())
            val first = problems.firstOrNull() ?: return
            problems.drop(1).forEach(first::addSuppressed)
            throw first
        }
    }

    private fun restore() {
        manager.cancelUniqueWork(name).result.get()
        check(within(30_000L) { manager.getWorkInfosForUniqueWork(name).get().all { it.state.isFinished } }) {
            "The install work is still there, so the network stays off: ${work()}"
        }
        if (!off) return
        if (report.optString("wifiBefore") != "0") testShell("svc wifi enable")
        if (report.optString("dataBefore") != "0") testShell("svc data enable")
        val returned = within(60_000L) { connected() }
        Log.i(TAG, "restored: work ${work()}, network back $returned, $report")
    }

    private fun within(ms: Long, condition: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (!condition()) {
            if (SystemClock.uptimeMillis() > end) return false
            // As in InstallNotificationEvidenceTest: a short turn for the rest of the phone.
            runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.waitForIdle(250, 500) }
        }
        return true
    }
}
