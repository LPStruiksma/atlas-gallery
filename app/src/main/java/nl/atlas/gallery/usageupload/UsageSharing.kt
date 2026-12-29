package nl.atlas.gallery.usageupload

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import nl.atlas.gallery.OwnTraceCapture
import nl.atlas.gallery.OwnTraceState

/** What the Settings rows need from the daily upload and the trace recorder; tests pass fakes. */
internal class UsageSharing(
    val upload: StateFlow<UsageUploadState>,
    val trace: StateFlow<OwnTraceState>,
    val setUploadOn: (Boolean) -> Unit,
    /** Stores a pasted key; returns why it could not, or null. */
    val saveKey: suspend (String) -> String?,
    val removeKey: suspend () -> String?,
    val startTrace: () -> Unit,
    val stopTrace: () -> Unit,
    /** Opens the share sheet; returns why it could not, or null. */
    val shareTrace: (Context, File) -> String?
) {
    companion object {
        @Volatile private var app: UsageSharing? = null
        fun forApp(context: Context): UsageSharing = app ?: synchronized(this) {
            app ?: create(context.applicationContext).also { app = it }
        }

        private suspend fun onDisk(action: () -> Unit): String? = withContext(Dispatchers.IO) {
            try { action(); null }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { "${e.javaClass.simpleName}: ${e.message}" }
        }

        private fun create(context: Context): UsageSharing {
            val store = UsageUploadStore.get(context)
            return UsageSharing(
                upload = store.state,
                trace = OwnTraceCapture.state,
                setUploadOn = { on ->
                    store.setOn(on)
                    if (on) UsageUploadWorker.schedule(context) else UsageUploadWorker.cancel(context)
                },
                saveKey = { pasted ->
                    val key = UsageUploadStore.normalizeKey(pasted)
                    if (key == null) "Not a GitHub key. Copy it again: letters, digits and _ only."
                    else onDisk {
                        store.saveKey(key)
                        if (store.state.value.on) UsageUploadWorker.schedule(context)
                    }
                },
                removeKey = { onDisk { store.removeKey() } },
                startTrace = { OwnTraceCapture.start(context) },
                stopTrace = OwnTraceCapture::stop,
                shareTrace = OwnTraceCapture::share)
        }
    }
}
