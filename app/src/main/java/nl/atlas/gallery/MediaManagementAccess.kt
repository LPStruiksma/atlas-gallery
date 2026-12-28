package nl.atlas.gallery

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.ViewConfiguration
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Whether Android lets Atlas delete, restore and move photos without its own question (#1648). */
internal enum class MediaManagementState {
    /** Below Android 12, not asked for in Atlas's manifest, or the phone has no screen for it. */
    UNAVAILABLE,
    /** Android asks each time. */
    OFF,
    /** Android answers yes by itself, at once and without a window. */
    ON
}

/**
 * The one place that knows that state. Android can take the permission back at any time, so
 * [state] is only for drawing: whoever is about to act reads [now].
 */
@Stable
internal class MediaManagement(
    private val read: () -> MediaManagementState,
    private val openScreen: (Context) -> Unit,
    val offer: MediaManagementOffer
) {
    /** As Android last said it: on every return to Atlas, and at each [now]. */
    var state by mutableStateOf(read())
        private set
    /** Why Android's screen did not open, in its own words; null when it did. */
    var problem by mutableStateOf<String?>(null)
        private set

    fun now(): MediaManagementState = read().also { state = it }

    /** True when nothing but Atlas itself stands between a tap and the change. */
    fun silent(): Boolean = now() == MediaManagementState.ON

    /** Android's own screen, where only the user turns it on or off. */
    fun open(context: Context) {
        problem = try {
            openScreen(context)
            null
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Android's media management screen did not open", failure)
            failure.toString()
        }
    }

    /**
     * Android's answer to a delete or a restore it did not do, for the sentence that says so. Null
     * while it asks: then the No was the user's own.
     */
    fun refusal(resultCode: Int): String? =
        if (resultCode != Activity.RESULT_OK && silent()) "Android returned result code $resultCode" else null

    private var nextPhotoAt: Long? = null

    /** An open photo went to Trash and the next one took its place. */
    fun nextPhotoShown() { nextPhotoAt = if (silent()) SystemClock.uptimeMillis() else null }

    /**
     * True for a tap on Delete that came too soon to be meant for the photo that is there now: the
     * second one of an impatient user. While Android asks, its window is between the two.
     */
    fun meantForTheLastPhoto(): Boolean =
        nextPhotoAt?.let { SystemClock.uptimeMillis() - it < ViewConfiguration.getDoubleTapTimeout() } == true

    /** The user said yes to Android's own question for a delete, a restore or a move. */
    fun answeredYes() {
        if (now() != MediaManagementState.ON) offer.answeredYes()
    }

    companion object {
        private const val TAG = "ATLAS_MEDIA_MANAGEMENT"

        fun of(context: Context): MediaManagement {
            val app = context.applicationContext
            return MediaManagement(
                read = { readMediaManagement(app) },
                openScreen = { it.startActivity(mediaManagementScreen(app)) },
                offer = MediaManagementOffer(PreferencesMediaManagementOfferStore(app)))
        }
    }
}

/**
 * An app that does not ask for the permission in its manifest can't get it, so that comes first.
 * Then Android's own answer: a phone without the screen can still have it on.
 */
internal fun readMediaManagement(context: Context): MediaManagementState = when {
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> MediaManagementState.UNAVAILABLE
    !asksToManageMedia(context) -> MediaManagementState.UNAVAILABLE
    MediaStore.canManageMedia(context) -> MediaManagementState.ON
    context.packageManager.resolveActivity(mediaManagementScreen(context), 0) == null ->
        MediaManagementState.UNAVAILABLE
    else -> MediaManagementState.OFF
}

@RequiresApi(Build.VERSION_CODES.S)
private fun asksToManageMedia(context: Context): Boolean = context.packageManager
    .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
    .requestedPermissions.orEmpty().contains(Manifest.permission.MANAGE_MEDIA)

@RequiresApi(Build.VERSION_CODES.S)
private fun mediaManagementScreen(context: Context) =
    Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.fromParts("package", context.packageName, null))

internal val LocalMediaManagement = staticCompositionLocalOf<MediaManagement?> { null }

/** The app's one [MediaManagement]; a screen that is shown on its own reads Android itself. */
@Composable
internal fun currentMediaManagement(): MediaManagement {
    val context = LocalContext.current
    return LocalMediaManagement.current ?: remember(context) { MediaManagement.of(context) }
}

/** Gives [content] this [media], read anew each time Atlas is in front again. */
@Composable
internal fun WithMediaManagement(media: MediaManagement, content: @Composable () -> Unit) {
    LifecycleResumeEffect(media) {
        media.now()
        onPauseOrDispose { }
    }
    CompositionLocalProvider(LocalMediaManagement provides media, content = content)
}
