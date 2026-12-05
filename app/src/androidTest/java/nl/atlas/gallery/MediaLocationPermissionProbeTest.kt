package nl.atlas.gallery

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** The CI driver owns permission changes outside the instrumented process. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class MediaLocationProbeOnly

/**
 * Observation checkpoint, not production consent or partial-picker acceptance.
 * No real media, no production Copy invocation, and no shell grant of location.
 */
@MediaLocationProbeOnly
@RunWith(AndroidJUnit4::class)
class MediaLocationPermissionProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation = instrumentation.uiAutomation
    private val permission = Manifest.permission.ACCESS_MEDIA_LOCATION

    private fun granted(name: String) =
        context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED

    private fun record(mode: String, phase: String, detail: String) {
        Log.i("ATLAS_LOCATION1460", "$mode $phase: $detail")
    }

    private fun state() = listOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        permission
    ).joinToString { "$it=${granted(it)}" }

    private fun screenshot(mode: String, phase: String) {
        val bitmap = requireNotNull(automation.takeScreenshot()) { "No screenshot: $mode $phase" }
        try {
            val bytes = ByteArrayOutputStream().also {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }.toByteArray()
            // Diagnostic PNGs are intentionally separate from the declared UI acceptance set.
            writeUiEvidenceFile("diag-1460-$mode-$phase.png", bytes)
        } finally {
            bitmap.recycle()
        }
    }

    private fun tree(node: AccessibilityNodeInfo?, depth: Int = 0): String {
        if (node == null) return ""
        return buildString {
            append(" ".repeat(depth))
            appendLine("pkg=${node.packageName} id=${node.viewIdResourceName} text=${node.text} desc=${node.contentDescription} clickable=${node.isClickable}")
            for (i in 0 until node.childCount) append(tree(node.getChild(i), depth + 1))
        }
    }

    private fun shell(command: String): String {
        val pipes = automation.executeShellCommandRwe(command)
        ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).close()
        val stdout = ParcelFileDescriptor.AutoCloseInputStream(pipes[0]).use { it.bufferedReader().readText() }
        val stderr = ParcelFileDescriptor.AutoCloseInputStream(pipes[2]).use { it.bufferedReader().readText() }
        record("fixture", command, "stdout=$stdout stderr=$stderr")
        check(stderr.isBlank()) { "$command: stdout=$stdout stderr=$stderr" }
        return stdout
    }

    @Test fun explicitRequestObservation() {
        assertEquals("API 35 observation only", 35, Build.VERSION.SDK_INT)
        val mode = requireNotNull(InstrumentationRegistry.getArguments().getString("atlasMediaLocationMode"))
        assertTrue(mode in listOf("full", "partial", "denied"))
        record(mode, "initial", state())
        assertFalse("Probe must start without location grant", granted(permission))
        assertEquals(mode == "full", granted(Manifest.permission.READ_MEDIA_IMAGES))
        if (mode != "full") assertEquals(mode == "partial", granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))

        val name = "atlas_location1460_${java.util.UUID.randomUUID()}.png"
        val remote = "/sdcard/DCIM/Camera/$name"
        try {
            val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
            val bytes = try {
                bitmap.eraseColor(Color.BLUE)
                ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
            } finally { bitmap.recycle() }
            shell("mkdir -p /sdcard/DCIM/Camera")
            val pipes = automation.executeShellCommandRw("dd of=$remote")
            ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use { it.write(bytes) }
            record(mode, "fixture write", ParcelFileDescriptor.AutoCloseInputStream(pipes[0]).use { it.bufferedReader().readText() })
            assertEquals(bytes.size.toString(), shell("stat -c %s $remote").trim())
            // The foreign fixture is shell-owned; partial here is the selected-only
            // permission-bit state, not a claim that a photo was selected in the picker.
            val scanned = CountDownLatch(1)
            val uri = AtomicReference<android.net.Uri>()
            android.media.MediaScannerConnection.scanFile(context, arrayOf(remote), null) { _, result ->
                uri.set(result)
                scanned.countDown()
            }
            assertTrue("Synthetic fixture scan did not complete", scanned.await(30, TimeUnit.SECONDS))
            checkNotNull(uri.get()) { "Synthetic fixture scan returned no URI" }
            record(mode, "fixture URI", uri.get().toString())
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val callback = CountDownLatch(1)
                val result = AtomicReference<Boolean>()
                lateinit var launcher: ActivityResultLauncher<String>
                scenario.onActivity { activity ->
                    record(mode, "before", "${state()} rationale=${activity.shouldShowRequestPermissionRationale(permission)}")
                    launcher = activity.activityResultRegistry.register(
                        "atlas-location-probe", ActivityResultContracts.RequestPermission()
                    ) { value ->
                        result.set(value)
                        record(mode, "callback", "result=$value ${state()}")
                        callback.countDown()
                    }
                }
                try {
                    instrumentation.waitForIdleSync()
                    screenshot(mode, "before")
                    scenario.onActivity { launcher.launch(permission) }

                    val deadline = SystemClock.elapsedRealtime() + 30_000L
                    var dialogSeen = false
                    while (callback.count > 0 && SystemClock.elapsedRealtime() < deadline) {
                        val root = automation.rootInActiveWindow
                        val pkg = root?.packageName?.toString().orEmpty()
                        if (root != null && pkg.endsWith("permissioncontroller")) {
                            val hierarchy = tree(root)
                            if (!dialogSeen) {
                                dialogSeen = true
                                writeUiEvidenceFile("diag-1460-$mode-dialog.txt", hierarchy.toByteArray())
                                screenshot(mode, "dialog")
                            }
                            val allow = root.findAccessibilityNodeInfosByViewId("$pkg:id/permission_allow_button")
                                .firstOrNull { it.isEnabled && it.isClickable }
                            if (allow != null) {
                                check(allow.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                    "System Allow action failed: $hierarchy"
                                }
                                break
                            }
                        }
                        // Wait for the actual result, not a guessed duration of an animation.
                        callback.await(100, TimeUnit.MILLISECONDS)
                    }
                    assertTrue("No permission result; root:\n${tree(automation.rootInActiveWindow)}",
                        callback.await(30, TimeUnit.SECONDS))
                    record(mode, "observed", "dialogSeen=$dialogSeen result=${result.get()} ${state()}")
                    assertEquals("Callback must match current grant", result.get(), granted(permission))
                    instrumentation.waitForIdleSync()
                    screenshot(mode, "after")
                    scenario.onActivity { activity ->
                        record(mode, "after", "${state()} rationale=${activity.shouldShowRequestPermissionRationale(permission)}")
                    }
                } finally {
                    scenario.onActivity { launcher.unregister() }
                }
            }
        } finally {
            shell("rm -f $remote")
            shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$remote")
        }
    }
}
