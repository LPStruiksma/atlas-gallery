package nl.atlas.gallery

import android.app.Activity
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeoutException

/** Dedicated fresh-emulator proof, never part of ordinary clipboard/media tests. */
@RunWith(AndroidJUnit4::class)
class ViewerImageRecipientProofTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val context = inst.targetContext
    private val resolver = context.contentResolver
    private val ui get() = inst.uiAutomation
    private val pkg = "nl.atlas.viewerproof.recipient"
    private val component = ComponentName(pkg, "$pkg.RecipientActivity")
    private val instances = mutableSetOf<String>()
    private lateinit var run: String
    private lateinit var head: String
    private lateinit var atlasCert: String
    private lateinit var fixtureCert: String
    private var phase = "setup"
    private data class Row(val uri: Uri, val length: Int, val hash: String, val item: MediaRecord)

    private fun need(ok: Boolean, reason: String) {
        if (!ok) throw AssertionError("proof phase=$phase reason=$reason")
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    private fun row(nonce: String, sibling: Boolean): Row {
        val name = "ATLAS1160-" + nonce + if (sibling) "-sibling.png" else "-selected.png"
        val bytes = ByteArrayOutputStream().use { out ->
            val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(if (sibling) Color.BLUE else Color.RED)
                need(bmp.compress(Bitmap.CompressFormat.PNG, 100, out), "png")
                out.toByteArray()
            } finally { bmp.recycle() }
        }
        val uri = requireNotNull(resolver.insert(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ATLAS-1160-Test/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }))
        try {
            resolver.openOutputStream(uri, "w")!!.use { it.write(bytes) }
            need(resolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }, null, null) == 1, "publish")
            return Row(uri, bytes.size, hash(bytes), MediaRecord(
                ContentUris.parseId(uri), uri.toString(), name, "Pictures/ATLAS-1160-Test/", 1L, 0L, false))
        } catch (e: Throwable) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun ownRead(row: Row) {
        val bytes = resolver.openInputStream(row.uri)!!.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                need(out.size() + n <= 8192, "publisher-size")
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        need(bytes.size == row.length && hash(bytes) == row.hash, "publisher-own-read")
    }

    // Only read-only system metadata, never a shell media/clipboard read.
    private fun metadata(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private fun uidOf(p: String): Int {
        val regex = Regex("^package:" + Regex.escape(p) + "\\s+uid:(\\d+)\\s*$")
        val matches = metadata("pm list packages -U $p").lineSequence()
            .mapNotNull { regex.matchEntire(it.trim()) }.toList()
        need(matches.size == 1, "package-uid")
        return matches.single().groupValues[1].toInt()
    }

    private fun pidOf(p: String): Int {
        val value = metadata("pidof $p").trim()
        need(value.matches(Regex("[1-9][0-9]*")), "package-pid")
        return value.toInt()
    }

    private fun activityDump(): String = metadata("dumpsys activity -a activities")

    private fun records(): Set<String> {
        val pattern = Regex("ActivityRecord\\{([0-9a-fA-F]+)\\s+u\\d+\\s+" +
            Regex.escape(pkg) + "/(?:\\.RecipientActivity|" +
            Regex.escape("$pkg.RecipientActivity") + ")(?:\\s|\\})")
        // Raw dumps are never retained or emitted. Only opaque record IDs.
        val dump = activityDump()
        need(dump.contains("ActivityRecord") && dump.contains(context.packageName), "activity-metadata")
        return pattern.findAll(dump).map { it.groupValues[1] }.toSet()
    }

    private fun resumedRecord(p: String): String? {
        val pattern = Regex("(?:mResumedActivity|topResumedActivity|ResumedActivity)\\s*[:=]\\s*ActivityRecord\\{([0-9a-fA-F]+)\\s+u\\d+\\s+" +
            Regex.escape(p) + "/")
        return pattern.findAll(activityDump()).map { it.groupValues[1] }.toSet().singleOrNull()
    }

    private fun recordGone(id: String): Boolean {
        // Full verbose activity/task dump, including any pending lifecycle
        // records, not just the visible task stack. Reject even a stale
        // reference to the exact former ActivityRecord.
        val dump = activityDump()
        need(dump.contains("ActivityRecord") && dump.contains(context.packageName), "teardown-metadata")
        val stillNamed = Regex("ActivityRecord\\{" + Regex.escape(id) + "(?:\\s|\\})").containsMatchIn(dump)
        return !stillNamed && records().isEmpty() && resumedRecord(context.packageName) != null
    }

    private fun focused(): AccessibilityNodeInfo? {
        val windows = ui.windows.filter {
            it.isActive && it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        val root = windows.singleOrNull()?.root ?: return null
        val active = ui.rootInActiveWindow ?: return null
        return root.takeIf { active.windowId == root.windowId && active.packageName == root.packageName }
    }

    private fun <T : Any> await(reason: String, read: () -> T?): T {
        val deadline = SystemClock.elapsedRealtime() + 20000L
        while (SystemClock.elapsedRealtime() < deadline) {
            read()?.let { return it }
            try {
                ui.executeAndWaitForEvent({}, { e ->
                    e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                    e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                    e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                }, minOf(500L, maxOf(1L, deadline - SystemClock.elapsedRealtime())))
            } catch (_: TimeoutException) { /* bounded metadata/event wait, never retry a read */ }
        }
        throw AssertionError("proof phase=$phase reason=$reason")
    }

    private fun atlas() {
        await("atlas-focus") { focused()?.takeIf { it.packageName?.toString() == context.packageName } }
    }

    private fun nodes(root: AccessibilityNodeInfo, text: String) =
        root.findAccessibilityNodeInfosByText(text).filter { it.isVisibleToUser && it.text?.toString() == text }

    private fun tap(node: AccessibilityNodeInfo) {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        need(!rect.isEmpty, "input-bounds")
        val t = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action,
                rect.centerX().toFloat(), rect.centerY().toFloat(), 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                need(ui.injectInputEvent(event, true), "input")
            } finally { event.recycle() }
        }
    }

    private fun finish() {
        val button = await("finish-button") {
            val root = focused()?.takeIf { it.packageName?.toString() == pkg } ?: return@await null
            nodes(root, "Finish proof").singleOrNull()?.takeIf { it.packageName?.toString() == pkg }
        }
        tap(button)
        atlas()
    }

    private fun control(scenario: ActivityScenario<MainActivity>, nonce: String, action: String,
                        stage: String, selected: Row, sibling: Row) {
        phase = stage
        atlas()
        scenario.onActivity { activity ->
            need(activity.hasWindowFocus(), "control-focus")
            activity.startActivityForResult(Intent("nl.atlas.viewerproof.CONTROL").apply {
                component = this@ViewerImageRecipientProofTest.component
                putExtra("nonce", nonce)
                putExtra("action", action)
                putExtra("phase", stage)
                putExtra("selected", selected.uri.toString())
                putExtra("sibling", sibling.uri.toString())
                putExtra("length", selected.length)
                putExtra("digest", selected.hash)
            }, 1160)
        }
    }

    private fun receipt(nonce: String, action: String, stage: String, row: Row, expected: String,
                        positive: Boolean = false, marker: String = "-", route: String = "-",
                        flags: Int = 0, sensitive: String = "-", record: String = "-"): String {
        phase = stage
        val f = await("recipient-receipt") {
            val root = focused()?.takeIf { it.packageName?.toString() == pkg } ?: return@await null
            val matches = root.findAccessibilityNodeInfosByText("ATLAS1160|").filter {
                it.isVisibleToUser && it.packageName?.toString() == pkg &&
                    it.text?.toString()?.startsWith("ATLAS1160|") == true
            }
            if (matches.isEmpty()) return@await null
            need(matches.size == 1, "duplicate-node")
            matches.single().text.toString().split('|')
        }
        need(f.size == 15 && f[0] == "ATLAS1160" && f[1] == nonce &&
            f[2] == action && f[3] == stage, "receipt-binding")
        need(f[4].matches(Regex("[a-f0-9]{32}")) && instances.add(f[4]), "instance-reuse")
        need(f[5].toIntOrNull() == uidOf(pkg) && f[5].toIntOrNull() != Process.myUid() &&
            uidOf(context.packageName) == Process.myUid(), "uid")
        need(f[6].toIntOrNull() == pidOf(pkg) && f[6].toIntOrNull() != Process.myPid() &&
            pidOf(context.packageName) == Process.myPid(), "pid")
        need(f[7] == Build.VERSION.SDK_INT.toString(), "receipt-api")
        if (f[8].matches(Regex("FAIL_[A-Z_]+"))) need(false, f[8])
        need(f[8] == expected, "recipient-result")
        need(f[9] == (if (positive) "image/png" else "-"), "mime")
        need(f[10] == flags.toString(), "flags")
        need(f[11] == (if (positive) row.length.toString() else "0"), "length")
        need(f[12] == (if (positive) row.hash else "-"), "digest")
        need(f[13] == marker && f[14] == sensitive, "marker-or-sensitive")
        inst.sendStatus(0, Bundle().apply {
            putString("proof", (f + listOf(head, atlasCert, fixtureCert,
                Process.myUid().toString(), Process.myPid().toString(), route, record,
                pkg, context.packageName, expected, row.length.toString(), row.hash,
                when (stage) {
                    "attached" -> "STARTED_UNCONFIRMED"
                    "clipboard" -> "COPIED"
                    else -> "-"
                })).joinToString("|"))
        })
        return f[4]
    }

    private fun select(action: ViewerImageActionHandoff.Action, row: Row): ViewerImageActionHandoff.Selection {
        val result = ViewerImageActionHandoff.eligibility(action, ViewerAccess.LIBRARY, row.item,
            ViewerImageActionHandoff.ResolverProvider(resolver))
        need(result is ViewerImageActionHandoff.Eligibility.Eligible, "helper-eligibility")
        return (result as ViewerImageActionHandoff.Eligibility.Eligible).selection
    }

    private fun system(root: AccessibilityNodeInfo) =
        root.packageName?.toString() in setOf("android", "com.android.intentresolver")

    private fun route(always: Boolean, mustDirect: Boolean): String {
        phase = "B-route"
        val first = await("attach-route") {
            focused()?.takeIf { it.packageName?.toString() == pkg || system(it) }
        }
        if (first.packageName?.toString() == pkg) return if (mustDirect) "default" else "direct"
        need(!mustDirect, "default-showed-resolver")
        tap(await("resolver-target") {
            val root = focused()?.takeIf(::system) ?: return@await null
            nodes(root, "ATLAS recipient proof").singleOrNull()?.takeIf { it.packageName == root.packageName }
        })
        val result = await("resolver-choice") {
            val root = focused() ?: return@await null
            if (root.packageName?.toString() == pkg) return@await "resolver-auto"
            if (!system(root)) return@await null
            val once = nodes(root, "Just once").singleOrNull()?.takeIf { it.isEnabled }
            val permanent = nodes(root, "Always").singleOrNull()
            if (always && permanent != null && !permanent.isEnabled) return@await null
            if (always && permanent != null) {
                tap(permanent); "resolver-always"
            } else if (once != null) {
                tap(once); if (always) "resolver-no-always" else "resolver-once"
            } else null
        }
        await("resolver-recipient") { focused()?.takeIf { it.packageName?.toString() == pkg } }
        return result
    }

    private fun b(s: ActivityScenario<MainActivity>, nonce: String, selected: Row, sibling: Row,
                  always: Boolean, mustDirect: Boolean): String {
        need(records().isEmpty(), "preexisting-activity")
        control(s, nonce, "B", "prearm", selected, sibling)
        receipt(nonce, "B", "prearm", selected, "selected-denied,sibling-denied,no-broad")
        finish()
        await("prearm-destroy") { true.takeIf { records().isEmpty() } }
        ownRead(selected)
        phase = "B-helper"
        s.onActivity {
            need(it.hasWindowFocus(), "publisher-focus")
            need(ViewerImageActionHandoff.launchWallpaper(it,
                select(ViewerImageActionHandoff.Action.WALLPAPER, selected),
                ViewerAccess.LIBRARY, selected.item) ==
                ViewerImageActionHandoff.Outcome.STARTED_UNCONFIRMED, "helper-outcome")
        }
        val route = route(always, mustDirect)
        val record = await("B-record") { resumedRecord(pkg)?.takeIf { records() == setOf(it) } }
        val instance = receipt(nonce, "B", "attached", selected,
            "read,sibling-denied,write-denied,persist-denied,no-broad", true, route = route,
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION, record = record)
        need(records() == setOf(record) && resumedRecord(pkg) == record, "B-record-binding")
        finish()
        phase = "B-teardown"
        await("B-record-removed") { true.takeIf { recordGone(record) } }
        ownRead(selected)
        control(s, nonce, "B", "revoked", selected, sibling)
        receipt(nonce, "B", "revoked", selected, "destroyed,selected-denied,no-broad",
            marker = instance, route = route, record = record)
        finish()
        ownRead(selected); ownRead(sibling)
        return route
    }

    private fun c(s: ActivityScenario<MainActivity>, nonce: String, selected: Row, sibling: Row) {
        control(s, nonce, "C", "prearm", selected, sibling)
        receipt(nonce, "C", "prearm", selected, "selected-denied,sibling-denied,no-broad")
        finish()
        phase = "C-helper"
        s.onActivity {
            need(it.hasWindowFocus(), "publisher-focus")
            need(ViewerImageActionHandoff.copyToClipboard(it,
                select(ViewerImageActionHandoff.Action.CLIPBOARD, selected),
                ViewerAccess.LIBRARY, selected.item) == ViewerImageActionHandoff.Outcome.COPIED, "helper-outcome")
        }
        control(s, nonce, "C", "clipboard", selected, sibling)
        receipt(nonce, "C", "clipboard", selected,
            "preclip-denied,read,sibling-denied,write-denied,no-broad", true,
            sensitive = if (Build.VERSION.SDK_INT >= 33) "true" else "-")
        finish()
        control(s, nonce, "C", "returned", selected, sibling)
        receipt(nonce, "C", "returned", selected, "fresh-read,no-broad", true)
        finish()
        phase = "C-clear"
        s.onActivity {
            need(it.hasWindowFocus(), "clear-focus")
            requireNotNull(it.getSystemService(ClipboardManager::class.java)).clearPrimaryClip()
        }
        ownRead(selected)
        control(s, nonce, "C", "revoked", selected, sibling)
        receipt(nonce, "C", "revoked", selected, "selected-denied,no-broad")
        finish()
        ownRead(selected); ownRead(sibling)
    }

    private fun <T> withRows(mode: String, body: (ActivityScenario<MainActivity>, String, Row, Row) -> T): T {
        val nonce = "$run.$mode." + UUID.randomUUID().toString().replace("-", "")
        val selected = row(nonce, false)
        try {
            val sibling = row(nonce, true)
            try {
                ownRead(selected); ownRead(sibling)
                need(selected.uri != sibling.uri && selected.hash != sibling.hash, "distinct-rows")
                // Existing external-view ActivityScenario entry is a foreground
                // host only; the dormant helper receives synthetic library inputs.
                val intent = Intent(Intent.ACTION_VIEW).setComponent(
                    ComponentName(context, MainActivity::class.java)).setDataAndType(selected.uri, "image/png")
                ActivityScenario.launch<MainActivity>(intent).use { s ->
                    atlas()
                    try { return body(s, nonce, selected, sibling) }
                    finally {
                        if (mode == "C") {
                            if (focused()?.packageName?.toString() == pkg) finish()
                            atlas()
                            s.onActivity { requireNotNull(it.getSystemService(ClipboardManager::class.java)).clearPrimaryClip() }
                        }
                    }
                }
            } finally { resolver.delete(sibling.uri, null, null) }
        } finally { resolver.delete(selected.uri, null, null) }
    }

    @Test fun actualRecipientProof() {
        assumeTrue("dedicated disposable emulator only", args.getString("atlasRecipientProof") == "true")
        run = args.getString("proofRun").orEmpty()
        head = args.getString("proofHead").orEmpty()
        atlasCert = args.getString("publisherCert").orEmpty()
        fixtureCert = args.getString("recipientCert").orEmpty()
        need(run.matches(Regex("[a-f0-9]{32}")) && head.matches(Regex("[a-f0-9]{40}")) &&
            atlasCert.matches(Regex("[a-f0-9]{64}")) && fixtureCert.matches(Regex("[a-f0-9]{64}")) &&
            atlasCert != fixtureCert, "arguments")
        need(Build.VERSION.SDK_INT.toString() == args.getString("proofApi"), "api-argument")
        val mode = args.getString("proofMode")
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        try {
            when (mode) {
                "B-core" -> withRows("Bcore") { s, n, a, sibling -> b(s, n, a, sibling, false, false) }
                "B-default" -> {
                    val established = withRows("Bsetup") { s, n, a, sibling -> b(s, n, a, sibling, true, false) }
                    if (established == "resolver-always") {
                        withRows("Bdefault") { s, n, a, sibling -> b(s, n, a, sibling, false, true) }
                    }
                }
                "C" -> withRows("C", ::c)
                else -> need(false, "mode")
            }
            inst.sendStatus(0, Bundle().apply { putString("proofTerminal", "$run|$head|$mode|PASS") })
        } catch (error: Throwable) {
            val reason = (error as? AssertionError)?.message?.substringAfter("reason=", "")
                ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: "unclassified"
            inst.sendStatus(0, Bundle().apply { putString("proofTerminal", "$run|$head|$mode|FAIL|$phase-$reason") })
            throw AssertionError("recipient-proof failed at $phase-$reason")
        }
    }
}
