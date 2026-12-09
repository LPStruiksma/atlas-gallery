package nl.atlas.gallery

import android.app.Activity
import android.app.Instrumentation
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Disposable, synthetic-only platform behavior probe for #1717.
 *
 * CI must grant appops MANAGE_MEDIA before running. Every operation emits the
 * raw callback result, PendingIntent identity and full exception, and attempts
 * to observe a system permission dialog (without clicking or dismissing it).
 * This is not shipping behavior and must not be merged into main.
 */
@RunWith(AndroidJUnit4::class)
class MediaManagementProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val tag = "ATLAS_MANAGE_MEDIA_PROBE"

    private fun fixture(name: String): android.net.Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "atlas-probe-${System.nanoTime()}-$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AtlasProbe/")
            put(MediaStore.Images.Media.IS_PENDING, 0)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        resolver.openOutputStream(uri)!!.use { stream ->
            // Minimal valid one-pixel PNG, synthetic, no owner media.
            stream.write(android.util.Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Y9m1lUAAAAASUVORK5CYII=",
                android.util.Base64.DEFAULT))
        }
        return uri
    }

    private fun record(operation: String, phase: String, value: Any?) {
        Log.i(tag, "api=${Build.VERSION.SDK_INT} operation=$operation phase=$phase value=$value")
    }

    private fun request(operation: String, make: () -> PendingIntent) {
        try {
            val pending = make()
            record(operation, "pendingIntent", pending)
            val monitor = instrumentation.addMonitor(
                "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity", null, false)
            try {
                // Activity result and any OS confirmation are both evidence.
                val activity = instrumentation.startActivitySync(
                    Intent(context, ProbeResultActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ) as ProbeResultActivity
                activity.execute(pending, operation)
                instrumentation.waitForIdleSync()
                record(operation, "result", activity.resultLog)
                record(operation, "dialogMonitorHits", monitor.hits)
                activity.finish()
            } finally {
                instrumentation.removeMonitor(monitor)
            }
        } catch (e: Throwable) {
            Log.e(tag, "api=${Build.VERSION.SDK_INT} operation=$operation exception", e)
        }
    }

    @Test fun recordMediaManagementOperations() {
        assertTrue("MANAGE_MEDIA requires API 31+", Build.VERSION.SDK_INT >= 31)
        record("grant", "canManageMedia", MediaStore.canManageMedia(context))
        val uri = fixture("source")
        try {
            request("trash") { MediaStore.createTrashRequest(resolver, listOf(uri), true) }
            request("restore") { MediaStore.createTrashRequest(resolver, listOf(uri), false) }
            request("moveWrite") { MediaStore.createWriteRequest(resolver, listOf(uri)) }
            request("favorite") { MediaStore.createFavoriteRequest(resolver, listOf(uri), true) }
            request("favoriteWrite") { MediaStore.createWriteRequest(resolver, listOf(uri)) }
            try {
                val value = ContentValues().apply { put(MediaStore.Images.Media.IS_FAVORITE, 1) }
                record("favoriteSet", "updatedRows", resolver.update(uri, value, null, null))
            } catch (e: Throwable) {
                Log.e(tag, "api=${Build.VERSION.SDK_INT} operation=favoriteSet exception", e)
            }
            request("permanentDelete") { MediaStore.createDeleteRequest(resolver, listOf(uri)) }
        } finally {
            try { resolver.delete(uri, null, null) } catch (e: Throwable) {
                Log.e(tag, "api=${Build.VERSION.SDK_INT} operation=cleanup exception", e)
            }
        }
    }
}

/** Internal-only activity to receive each PendingIntent result. */
class ProbeResultActivity : Activity() {
    var resultLog: String = "not-returned"
    fun execute(pendingIntent: PendingIntent, name: String) {
        try {
            startIntentSenderForResult(pendingIntent.intentSender, 710, null, 0, 0, 0)
        } catch (e: Throwable) {
            resultLog = "launch-exception: ${e.stackTraceToString()}"
            Log.e("ATLAS_MANAGE_MEDIA_PROBE", "operation=$name launch exception", e)
        }
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        resultLog = "requestCode=$requestCode resultCode=$resultCode data=$data"
        Log.i("ATLAS_MANAGE_MEDIA_PROBE", resultLog)
    }
}
