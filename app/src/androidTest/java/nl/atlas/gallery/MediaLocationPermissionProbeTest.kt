package nl.atlas.gallery

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.net.Uri
import android.content.ContentUris
import android.provider.MediaStore
import java.io.FileNotFoundException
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
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicReference

/** The CI driver owns permission changes outside the instrumented process. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS)
annotation class MediaLocationProbeOnly

/**
 * Observation checkpoint, not production consent. The picker mode measures actual selected-row scope.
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

    private fun capture(mode: String, phase: String, root: AccessibilityNodeInfo?) {
        val hierarchy = tree(root)
        writeUiEvidenceFile("diag-1460-$mode-$phase.txt", hierarchy.toByteArray())
        screenshot(mode, phase)
    }

    private fun nodes(root: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        if (root == null) return emptyList()
        return listOf(root) + (0 until root.childCount).flatMap { nodes(root.getChild(it)) }
    }

    // System Settings and the permission controller are outside Compose's clock.
    // Wake on accessibility changes, with a bounded recheck for quiet windows.
    private fun <T : Any> awaitAccessibility(description: String, attempt: () -> T?): T {
        val changes = Semaphore(0)
        automation.setOnAccessibilityEventListener { changes.release() }
        try {
            val deadline = SystemClock.elapsedRealtime() + 30_000L
            while (SystemClock.elapsedRealtime() < deadline) {
                changes.drainPermits()
                attempt()?.let { return it }
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining > 0) changes.tryAcquire(minOf(remaining, 250L), TimeUnit.MILLISECONDS)
            }
            error("$description; root:\n${tree(automation.rootInActiveWindow)}")
        } finally {
            automation.setOnAccessibilityEventListener(null)
        }
    }

    private fun waitRoot(description: String, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo =
        awaitAccessibility("$description did not appear") {
            automation.rootInActiveWindow?.takeIf(predicate)
        }

    private fun click(node: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = node
        while (target != null) {
            if (target.isClickable && target.isEnabled &&
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            target = target.parent
        }
        error("No actionable ancestor for ${tree(node)}; root:\n${tree(automation.rootInActiveWindow)}")
    }

    private fun selectOne(scenario: ActivityScenario<MainActivity>) {
        val callback = CountDownLatch(1)
        lateinit var launcher: ActivityResultLauncher<Array<String>>
        scenario.onActivity { activity ->
            launcher = activity.activityResultRegistry.register(
                "atlas-location-picker-probe", ActivityResultContracts.RequestMultiplePermissions()
            ) { result ->
                record("picker", "media callback", "$result ${state()}")
                callback.countDown()
            }
            launcher.launch(arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ))
        }
        try {
            val choice = waitRoot("Selected photos permission choice") { root ->
                nodes(root).any { it.viewIdResourceName?.endsWith(":id/permission_allow_selected_button") == true }
            }
            capture("picker", "picker-choice", choice)
            click(nodes(choice).first { it.viewIdResourceName?.endsWith(":id/permission_allow_selected_button") == true })
            val grid = waitRoot("Photo picker thumbnail grid") { root ->
                nodes(root).any { it.viewIdResourceName?.endsWith(":id/icon_thumbnail") == true }
            }
            capture("picker", "picker-grid", grid)
            // Never infer which row was selected from grid order: verify access to both URIs.
            click(nodes(grid).first { it.viewIdResourceName?.endsWith(":id/icon_thumbnail") == true })
            val confirmation = waitRoot("Photo picker confirmation") { root ->
                nodes(root).any { isPickerConfirm(it) }
            }
            capture("picker", "picker-result", confirmation)
            click(nodes(confirmation).first { isPickerConfirm(it) })
            assertTrue("No selected-media callback; root:\n${tree(automation.rootInActiveWindow)}",
                callback.await(30, TimeUnit.SECONDS))
            assertFalse("Picker must not grant full photos", granted(Manifest.permission.READ_MEDIA_IMAGES))
            assertFalse("Picker must not grant full videos", granted(Manifest.permission.READ_MEDIA_VIDEO))
            assertTrue("Actual picker must grant selected-only access", granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
        } finally {
            scenario.onActivity { launcher.unregister() }
        }
    }

    private fun isPickerConfirm(node: AccessibilityNodeInfo): Boolean {
        val id = node.viewIdResourceName.orEmpty()
        val label = node.text?.toString().orEmpty()
        return node.isEnabled && (id.endsWith(":id/button_add") ||
            id.endsWith(":id/button_apply") || label == "Done" ||
            label.startsWith("Add (") || label.startsWith("Allow ("))
    }

    private fun readableRows(uris: List<Uri>): List<Uri> = uris.filter { uri ->
        try {
            val opened = context.contentResolver.openInputStream(uri)?.use { it.read() != -1 } == true
            record("picker", "row access", "$uri readable=$opened")
            opened
        } catch (failure: SecurityException) {
            Log.i("ATLAS_LOCATION1460", "picker row access $uri", failure)
            false
        } catch (failure: FileNotFoundException) {
            Log.i("ATLAS_LOCATION1460", "picker row access $uri", failure)
            false
        }
    }

    // Settings Compose rows may change between the captured snapshot and the action.
    // Resolve the clickable row from a fresh root instead of walking stale label parents.
    private fun clickSettingsRow(label: String) {
        awaitAccessibility("Settings row '$label' could not be clicked") {
            val root = automation.rootInActiveWindow
            val row = nodes(root).firstOrNull { candidate ->
                candidate.isClickable && candidate.isEnabled &&
                    nodes(candidate).any { it.text?.toString() == label }
            }
            if (row == null) null
            else if (row.performAction(AccessibilityNodeInfo.ACTION_CLICK)) Unit
            else {
                record("settings", "row action rejected", "$label; root:\n${tree(root)}")
                null
            }
        }
    }

    private fun observeSettings(mode: String) {
        // Launch the real app-details Settings page from the synthetic test.
        // No permission is changed here; the UI hierarchy is the observation.
        shell("am start -W -a ${Settings.ACTION_APPLICATION_DETAILS_SETTINGS} -d package:${context.packageName}")
        try {
            val app = waitRoot("App details Settings") { root ->
                root.packageName?.toString() == "com.android.settings" &&
                    nodes(root).any { it.text?.toString() == "Permissions" }
            }
            capture(mode, "settings-app", app)
            clickSettingsRow("Permissions")
            val permissions = waitRoot("App permissions Settings") { root ->
                nodes(root).any { it.text?.toString() == "App permissions" }
            }
            capture(mode, "settings-permissions", permissions)
            record(mode, "settings observation", tree(permissions))
            clickSettingsRow("Photos and videos")
            val detail = waitRoot("Photos and videos permission detail") { root ->
                root.packageName?.toString()?.endsWith("permissioncontroller") == true &&
                    nodes(root).none { it.text?.toString() == "App permissions" } &&
                    nodes(root).any {
                        it.text?.toString()?.startsWith("Photos and videos") == true ||
                            it.contentDescription?.toString()?.startsWith("Photos and videos") == true
                    }
            }
            capture(mode, "settings-photo-detail", detail)
            record(mode, "settings photo detail", tree(detail))
            record(mode, "settings grant state (unchanged by probe)", state())
            shell("input keyevent 4")
        } finally {
            shell("input keyevent 4")
            shell("input keyevent 4")
            // Back alone can leave Settings on screen. The suite after this probe then
            // took it as its baseline app, and waited for it before every test once
            // Settings had crashed (#2187). Start the suite from the home screen.
            shell("am force-stop com.android.settings")
            shell("input keyevent KEYCODE_HOME")
        }
    }

    @Test fun explicitRequestObservation() {
        assertEquals("API 35 observation only", 35, Build.VERSION.SDK_INT)
        val mode = requireNotNull(InstrumentationRegistry.getArguments().getString("atlasMediaLocationMode"))
        assertTrue(mode in listOf("full", "partial", "denied", "picker"))
        record(mode, "initial", state())
        assertFalse("Probe must start without location grant", granted(permission))
        assertEquals(mode == "full", granted(Manifest.permission.READ_MEDIA_IMAGES))
        if (mode != "full") assertEquals(mode == "partial", granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))

        val name = "atlas_location1460_${java.util.UUID.randomUUID()}.png"
        val remote = "/sdcard/DCIM/Camera/$name"
        val secondRemote = "/sdcard/DCIM/Camera/atlas_location1460_second_${java.util.UUID.randomUUID()}.png"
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
            val fixtureUris = mutableListOf(ContentUris.withAppendedId(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                ContentUris.parseId(requireNotNull(uri.get()))
            ))
            if (mode == "picker") {
                val secondBitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
                val secondBytes = try {
                    secondBitmap.eraseColor(Color.RED)
                    ByteArrayOutputStream().also {
                        check(secondBitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }.toByteArray()
                } finally { secondBitmap.recycle() }
                val secondPipes = automation.executeShellCommandRw("dd of=$secondRemote")
                ParcelFileDescriptor.AutoCloseOutputStream(secondPipes[1]).use { it.write(secondBytes) }
                record(mode, "second fixture write", ParcelFileDescriptor.AutoCloseInputStream(secondPipes[0]).use { it.bufferedReader().readText() })
                assertEquals(secondBytes.size.toString(), shell("stat -c %s $secondRemote").trim())
                val secondScanned = CountDownLatch(1)
                val secondUri = AtomicReference<Uri>()
                android.media.MediaScannerConnection.scanFile(context, arrayOf(secondRemote), null) { _, result ->
                    secondUri.set(result)
                    secondScanned.countDown()
                }
                assertTrue("Second fixture scan did not complete", secondScanned.await(30, TimeUnit.SECONDS))
                fixtureUris += ContentUris.withAppendedId(
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    ContentUris.parseId(requireNotNull(secondUri.get()))
                )
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val beforeScope = if (mode == "picker") {
                    selectOne(scenario)
                    readableRows(fixtureUris).also {
                        assertEquals("Picker selection must expose exactly one synthetic fixture", 1, it.size)
                    }
                } else emptyList()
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
                    if (mode == "picker") {
                        assertEquals("Location request must not change picker row scope", beforeScope, readableRows(fixtureUris))
                        assertFalse("Location request must not widen full photo access", granted(Manifest.permission.READ_MEDIA_IMAGES))
                        assertFalse("Location request must not widen full video access", granted(Manifest.permission.READ_MEDIA_VIDEO))
                    }
                    instrumentation.waitForIdleSync()
                    screenshot(mode, "after")
                    scenario.onActivity { activity ->
                        record(mode, "after", "${state()} rationale=${activity.shouldShowRequestPermissionRationale(permission)}")
                    }
                } finally {
                    scenario.onActivity { launcher.unregister() }
                }
            }
            if (mode == "denied" || mode == "picker") observeSettings(mode)
        } finally {
            if (mode == "picker") {
                shell("rm -f $secondRemote")
                shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$secondRemote")
            }
            shell("rm -f $remote")
            shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$remote")
        }
    }
}
