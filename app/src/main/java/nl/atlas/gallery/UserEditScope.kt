package nl.atlas.gallery

import androidx.compose.runtime.compositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureorganization.SelectionResultMessages

/**
 * User-confirmed writes belong to the process, never to the route from which
 * the user tapped Save. Only reads, searches, previews and screen animations
 * belong to a route's cancellation scope.
 */
internal class UserEditScope(
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val report: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    fun <T> submit(
        label: String,
        write: suspend () -> T,
        completed: (T) -> Unit = {},
        failed: (Throwable) -> Unit = {}
    ): Job = scope.launch {
        try {
            val result = withContext(io) { write() }
            completed(result)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // Full record (class, message, causes, suppressed, stack) goes to logcat first;
            // the snackbar text is only the short user-facing echo.
            runCatching { android.util.Log.e("AtlasUserEdit", "$label failed", error) }
            report("$label failed: ${error.javaClass.name}: ${error.message}")
            failed(error)
        }
    }

    /** The process lifetime ends at Application.onTerminate (or process death). */
    fun close() { scope.coroutineContext[Job]?.cancel() }

    companion object {
        /** Process-wide fallback for hosts that do not provide the app-owned instance (tests, previews). */
        val fallback: UserEditScope by lazy { UserEditScope() }
    }
}

/** All screen routes share the app-owned instance, not a remembered route job. */
internal val LocalUserEdits = compositionLocalOf { UserEditScope.fallback }

/** The latest Activity's result host; the edit scope itself survives recreation. */
internal class UserEditFeedback {
    private var sink: SelectionResultMessages? = null
    private var pending: String? = null

    @Synchronized fun attach(messages: SelectionResultMessages) {
        sink = messages
        pending?.let { messages.show(it) }
        pending = null
    }

    @Synchronized fun detach(messages: SelectionResultMessages) {
        if (sink === messages) sink = null
    }

    @Synchronized fun show(message: String) {
        val current = sink
        if (current == null) pending = message else current.show(message)
    }
}
