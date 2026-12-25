package nl.atlas.gallery

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import nl.atlas.gallery.featureorganization.HiddenUndoMessages
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages

/** What the phone remembers of the offer: it comes once, also after a restart. */
internal interface MediaManagementOfferStore {
    var yeses: Int
    var used: Boolean
}

internal class PreferencesMediaManagementOfferStore(context: Context) : MediaManagementOfferStore {
    private val file by lazy { context.getSharedPreferences("atlas_media_management", Context.MODE_PRIVATE) }
    override var yeses: Int
        get() = file.getInt("yeses", 0)
        set(value) { file.edit().putInt("yeses", value).apply() }
    override var used: Boolean
        get() = file.getBoolean("offered", false)
        set(value) { file.edit().putBoolean("offered", value).apply() }
}

/**
 * #1648: Atlas points once at the switch in Settings, to someone Android has asked often enough
 * to know the question. It follows a success, and waits until that result has left the screen.
 */
@Stable
internal class MediaManagementOffer(
    private val store: MediaManagementOfferStore,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {
    /** When the success was that the offer may follow; null: nothing to offer. */
    private var after by mutableStateOf<Long?>(null)
    val waiting: Boolean get() = after != null

    fun answeredYes() {
        if (!store.used && store.yeses < YESES) store.yeses++
    }

    /** Photos were deleted, restored or moved, and the message that says so is up. */
    fun succeeded() {
        if (!store.used && store.yeses >= YESES) after = clock()
    }

    /** The user takes that success back, so what follows it is another result. */
    fun withdraw() { after = null }

    /** True once ever: the caller shows the offer now. Too long after the success it waits for the next. */
    fun take(state: MediaManagementState): Boolean {
        val since = after ?: return false
        after = null
        if (state != MediaManagementState.OFF || clock() - since > STALE_MILLIS || store.used) return false
        store.used = true
        return true
    }

    companion object {
        const val YESES = 3
        const val STALE_MILLIS = 60_000L
        /** Between a result that leaves and the offer in its place. */
        const val PAUSE_MILLIS = 700L
        const val TEXT = "Tired of this question? Let Atlas delete and move without asking."
    }
}

/**
 * Puts the offer in the app's one message place, only while nothing else is there and nothing lies
 * over the page. Draws nothing itself. A page that is not on screen has no host, so offers nothing.
 */
@Composable
internal fun MediaManagementOfferHost(
    messages: SelectionResultMessages,
    hidden: HiddenUndoMessages,
    blocked: () -> Boolean
) {
    val media = currentMediaManagement()
    if (!media.offer.waiting) return
    val context = LocalContext.current
    val window = LocalWindowInfo.current
    val latestBlocked by rememberUpdatedState(blocked)
    LaunchedEffect(media, messages, hidden) {
        // A dialog, a sheet and Android's own windows take the focus.
        snapshotFlow { window.isWindowFocused && messages.current == null && hidden.current == null && !latestBlocked() }
            .collectLatest { free ->
                if (!free) return@collectLatest
                delay(MediaManagementOffer.PAUSE_MILLIS)
                if (media.offer.take(media.now())) messages.show(MediaManagementOffer.TEXT, passing = true,
                    secondAction = SelectionResultAction("Not now", "atlas-media-management-not-now") { },
                    action = SelectionResultAction("Turn on", "atlas-media-management-turn-on") {
                        media.open(context)
                        media.problem?.let { messages.show("Android's screen did not open: $it") }
                    })
            }
    }
}
