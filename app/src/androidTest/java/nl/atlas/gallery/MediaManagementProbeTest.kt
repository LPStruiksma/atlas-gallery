package nl.atlas.gallery

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.content.PermissionChecker
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Disposable, synthetic-only platform behavior probe for #1717.
 *
 * scripts/media-probe-ci/manage_media.sh runs this class alone on a fresh AVD per API level,
 * with -e probeSha <checked-out commit>. Without that argument (the ordinary suite) it is skipped.
 * This is not shipping behavior and must not be merged into main.
 */
@RunWith(AndroidJUnit4::class)
class MediaManagementProbeTest {
    /** For the kit's waits only; the probe opens its own activities. */
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val tag = "ATLAS_MANAGE_MEDIA_PROBE"
    private val automation get() = instrumentation.uiAutomation
    private val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private val source = "Pictures/AtlasProbe/"
    private val destination = "Pictures/AtlasProbeMoved/"
    private val sha = InstrumentationRegistry.getArguments().getString("probeSha").orEmpty()
    private var mode = "setup"
    private var operation = "setup"

    private fun record(phase: String, value: Any?) {
        val chunks = value.toString().chunked(700).ifEmpty { listOf("") }
        chunks.forEachIndexed { index, part ->
            Log.i(tag, "sha=$sha api=${Build.VERSION.SDK_INT} mode=$mode operation=$operation " +
                "phase=$phase [${index + 1}/${chunks.size}] $part")
        }
    }

    private fun shell(command: String, input: ByteArray? = null): String {
        // Through sh when stdin is free: executeShellCommandRw drops stderr, where `content` says what failed.
        val pipes = automation.executeShellCommandRw(if (input == null) "sh" else command)
        return ParcelFileDescriptor.AutoCloseInputStream(pipes[0]).bufferedReader().use { reader ->
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use {
                    it.write(input ?: "$command 2>&1\n".toByteArray())
                }
            } catch (failure: Throwable) {
                record(command, reader.readText())
                throw failure
            }
            reader.readText().also { record(command, it) }
        }
    }

    private fun fixture(name: String): Uri {
        // Only the producer runs as com.android.shell. No grant-bearing Intent crosses to Atlas.
        shell("content insert --uri $collection --bind _display_name:s:$name " +
            "--bind mime_type:s:image/png --bind relative_path:s:$source --bind is_pending:i:0")
        return requireNotNull(resolver.query(collection, arrayOf(MediaColumns._ID),
            "${MediaColumns.DISPLAY_NAME}=?", arrayOf(name), null)).use {
            check(it.count == 1 && it.moveToFirst()) { "Expected one shell fixture $name, found ${it.count}" }
            ContentUris.withAppendedId(collection, it.getLong(0))
        }
    }

    private data class Row(val name: String, val path: String, val trashed: Int, val favorite: Int,
                           val owner: String?, val size: Long)

    private fun state(uri: Uri): Row? {
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        val projection = arrayOf(MediaColumns.DISPLAY_NAME, MediaColumns.RELATIVE_PATH,
            MediaColumns.IS_TRASHED, MediaColumns.IS_FAVORITE, MediaColumns.OWNER_PACKAGE_NAME, MediaColumns.SIZE)
        return requireNotNull(resolver.query(uri, projection, args, null)).use {
            if (!it.moveToFirst()) null else Row(it.getString(0), it.getString(1), it.getInt(2),
                it.getInt(3), it.getString(4), it.getLong(5))
        }
    }

    private fun hasWrite(uri: Uri) = context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun verifyPermissions(managed: Boolean, permissions: List<String>) {
        shell("appops get ${context.packageName} MANAGE_MEDIA")
        val effective = permissions.associateWith { PermissionChecker.checkSelfPermission(context, it) }
        val canManage = MediaStore.canManageMedia(context)
        record("permissions", "effective=$effective canManageMedia=$canManage")
        check(canManage == managed && effective.values.all { it == PermissionChecker.PERMISSION_GRANTED })
    }

    private fun request(activity: ComponentActivity, pending: PendingIntent): Boolean {
        record("pendingIntent", "$pending creator=${pending.creatorPackage} uid=${pending.creatorUid}")
        val results = LinkedBlockingQueue<ActivityResult>()
        val observer = automation
        val info = requireNotNull(observer.serviceInfo)
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        observer.serviceInfo = info
        compose.awaitThat("the Atlas window before the request") {
            observer.rootInActiveWindow?.packageName?.toString() == context.packageName
        }
        instrumentation.runOnMainSync {
            val launcher = activity.activityResultRegistry.register(
                "probe-$operation", ActivityResultContracts.StartIntentSenderForResult()
            ) { result ->
                record("callback", "resultCode=${result.resultCode} data=${result.data}")
                results.add(result)
            }
            launcher.launch(IntentSenderRequest.Builder(pending).build())
        }
        var shown = false
        var samples = 0
        val deadline = SystemClock.elapsedRealtime() + 30_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val root = observer.rootInActiveWindow
            if (root != null) samples++
            if (!shown && root != null && root.packageName?.toString() == pending.creatorPackage) {
                val allow = root.findAccessibilityNodeInfosByViewId("android:id/button1")
                    .firstOrNull { it.isVisibleToUser && it.isEnabled && it.isClickable }
                if (allow != null) {
                    shown = true
                    record("dialog", "shown package=${root.packageName} positive=${allow.text} node=$allow")
                    check(allow.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "Click failed: $allow" }
                }
            }
            val result = results.poll(50, TimeUnit.MILLISECONDS) ?: continue
            @Suppress("DEPRECATION")
            val failure = result.data?.getSerializableExtra(
                ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION)
            if (failure is Throwable) throw failure
            check(result.resultCode == Activity.RESULT_OK) { "Request failed: $result shown=$shown" }
            record("dialog", "shown=$shown accessibleSamples=$samples")
            check(shown || samples > 0) { "No accessible window during request" }
            return shown
        }
        error("No callback within 30s shown=$shown root=${observer.rootInActiveWindow}")
    }

    private fun exercise(uri: Uri, name: String) {
        val bytes = ByteArrayOutputStream().use { output ->
            val image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            image.eraseColor(android.graphics.Color.CYAN)
            check(image.compress(Bitmap.CompressFormat.PNG, 100, output))
            output.toByteArray()
        }
        shell("content write --uri $uri", bytes)
        val producer = shell("content query --uri $uri --projection _id:owner_package_name:_display_name")
        check(producer.contains("_display_name=$name") &&
            !producer.contains("owner_package_name=${context.packageName}")) { "Unexpected producer row: $producer" }
        // The provider may rescan asynchronously when the shell closes the file.
        var initial: Row? = null
        compose.awaitThat("the provider to know the size of $name") {
            initial = state(uri)
            initial?.size == bytes.size.toLong()
        }
        record("fixture", "uri=$uri row=$initial")
        // OWNER_PACKAGE_NAME can be hidden from the receiver on newer releases.
        check(initial?.let { it.name == name && it.owner != context.packageName && it.path == source &&
            it.favorite == 0 && it.trashed == 0 } == true) { "Unexpected fixture: $initial" }
        if (operation == "restore") shell("content update --uri $uri --bind is_trashed:i:1")
        val before = state(uri)
        val priorGrant = hasWrite(uri)
        record("before", "uri=$uri row=$before writeGrant=$priorGrant")
        check(!priorGrant && before?.trashed == (if (operation == "restore") 1 else 0))

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var host: ComponentActivity
            scenario.onActivity { host = it }
            val pending = when (operation) {
                "trash", "restore" -> MediaStore.createTrashRequest(resolver, listOf(uri), operation == "trash")
                "permanentDelete" -> MediaStore.createDeleteRequest(resolver, listOf(uri))
                "favorite" -> MediaStore.createFavoriteRequest(resolver, listOf(uri), true)
                "moveWrite", "favoriteWrite" -> MediaStore.createWriteRequest(resolver, listOf(uri))
                else -> error(operation)
            }
            val shown = request(host, pending)
            if (operation == "moveWrite" || operation == "favoriteWrite") {
                val granted = hasWrite(uri)
                record("writeGrant", granted)
                check(granted)
                val value = ContentValues().apply {
                    if (operation == "moveWrite") put(MediaColumns.RELATIVE_PATH, destination)
                    else put(MediaColumns.IS_FAVORITE, 1)
                }
                val rows = resolver.update(uri, value, null, null)
                record("updatedRows", rows)
                check(rows == 1)
            }
            val after = state(uri)
            record("after", "uri=$uri row=$after")
            check(when (operation) {
                "trash" -> after?.trashed == 1
                "restore" -> after?.trashed == 0
                "permanentDelete" -> after == null &&
                    shell("content query --uri $uri --projection _id").trim() == "No result found."
                "moveWrite" -> after?.path == destination
                else -> after?.favorite == 1
            }) { "Postcondition failed: $after" }
            record("outcome", if (shown) "confirmed after dialog" else "silent: RESULT_OK without interaction")
        }
    }

    @Test fun recordMediaManagementOperations() {
        assumeTrue("Dedicated disposable emulator run only", sha.isNotEmpty() &&
            (Build.HARDWARE.contains("ranchu", true) || Build.HARDWARE.contains("goldfish", true)) &&
            (Build.FINGERPRINT.contains("generic", true) || Build.PRODUCT.contains("sdk", true)))
        check(sha.matches(Regex("[0-9a-f]{40}")) && Build.VERSION.SDK_INT >= 31)
        record("image", "fingerprint=${Build.FINGERPRINT} package=${context.packageName} uid=${Process.myUid()}")
        check(context.packageName == "nl.atlas.gallery")
        check(shell("id -u").trim() == "2000") { "Expected shell producer" }
        val permissions = if (Build.VERSION.SDK_INT >= 33) {
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        val required = permissions + Manifest.permission.ACCESS_MEDIA_LOCATION
        required.forEach { automation.grantRuntimePermission(context.packageName, it) }
        val failures = mutableListOf<String>()
        try {
            for (managed in listOf(false, true)) {
                mode = if (managed) "allow" else "control"
                operation = "setup"
                shell("appops set ${context.packageName} MANAGE_MEDIA ${if (managed) "allow" else "default"}")
                for (action in listOf("trash", "restore", "permanentDelete", "moveWrite", "favorite", "favoriteWrite")) {
                    operation = action
                    try {
                        verifyPermissions(managed, required)
                        val name = "atlas-probe-${UUID.randomUUID()}-$action.png"
                        val uri = fixture(name)
                        try {
                            exercise(uri, name)
                        } finally {
                            runCatching { record("finalState", state(uri)) }
                                .onFailure { record("finalState failure", it.stackTraceToString()) }
                            runCatching {
                                shell("content delete --uri $uri")
                                check(state(uri) == null) { "Fixture remains at $uri" }
                            }.onFailure {
                                record("cleanup failure", it.stackTraceToString())
                                failures.add("$mode/$action cleanup")
                            }
                        }
                    } catch (failure: Throwable) {
                        record("failed or unobserved", failure.stackTraceToString())
                        failures.add("$mode/$action")
                    }
                }
            }
        } finally {
            operation = "cleanup"
            shell("appops set ${context.packageName} MANAGE_MEDIA default")
        }
        check(failures.isEmpty()) { "Incomplete observations: $failures" }
    }
}
