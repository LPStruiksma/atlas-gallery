package nl.atlas.gallery

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle

/**
 * SHARE-1BC-H (#1153): dormant boundary for two viewer actions on *one* still
 * photo, B "Set as wallpaper" and C "Copy". Nothing in the app calls it yet;
 * viewer wiring belongs to the parent unit #1127. See
 * `docs/product/VIEWER_IMAGE_ACTION_HANDOFF.md`.
 *
 * Contract, for each action on its own:
 * - Only a current [ViewerAccess.LIBRARY] still, never a video, whose URI is a
 *   single MediaStore image row (`content://media/<volume>/images/media/<id>`)
 *   matching the record's id. No other authority, no collection, no file path.
 * - The item must open for read, and `ContentResolver.getType` on that exact
 *   URI must return one of the action's own allowlisted concrete types. Null,
 *   wildcard, non-image, off-list or otherwise malformed types are refused. No
 *   filename inference, no model MIME field.
 * - Activation re-checks everything against the *current* inputs. A different
 *   item or access is [Outcome.STALE] (dismiss, nothing happens); a changed type
 *   is [Outcome.UNSUPPORTED]; an item that no longer opens is
 *   [Outcome.UNREADABLE]. Only then is the single platform call made.
 * - No logging (no URI ever reaches a log), no bitmap or path export, no write,
 *   persistable or prefix grant, no clipboard read.
 */
internal object ViewerImageActionHandoff {
    enum class Action { WALLPAPER, CLIPBOARD }

    /** B's initial allowlist. Independent of C's even though the sets match today. */
    val WALLPAPER_MIME_TYPES: Set<String> = setOf(
        "image/jpeg", "image/png", "image/webp", "image/heif", "image/heic", "image/avif"
    )

    /** C's initial allowlist. Independent of B's even though the sets match today. */
    val CLIPBOARD_MIME_TYPES: Set<String> = setOf(
        "image/jpeg", "image/png", "image/webp", "image/heif", "image/heic", "image/avif"
    )

    fun allowedTypes(action: Action): Set<String> = when (action) {
        Action.WALLPAPER -> WALLPAPER_MIME_TYPES
        Action.CLIPBOARD -> CLIPBOARD_MIME_TYPES
    }

    /** The two provider facts read on the exact selected URI. */
    interface Provider {
        /** `ContentResolver.getType` on exactly [uri]. May throw. */
        fun typeOf(uri: String): String?

        /** Opens [uri] for read and closes it again; no bytes are kept. May throw. */
        fun canRead(uri: String): Boolean
    }

    internal class ResolverProvider(private val resolver: ContentResolver) : Provider {
        override fun typeOf(uri: String): String? = resolver.getType(Uri.parse(uri))

        override fun canRead(uri: String): Boolean =
            resolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
    }

    enum class Unsupported { ACCESS, VIDEO, URI, TYPE }

    /** What one action may do with what the viewer shows now. */
    sealed interface Eligibility {
        data class Eligible(val selection: Selection) : Eligibility
        data class Refused(val reason: Unsupported) : Eligibility
        /** The current item does not open for read: an error, not a hidden action. */
        data object Unreadable : Eligibility
    }

    /** One eligible item for one action, kept by the caller until activation. */
    class Selection internal constructor(
        val action: Action,
        val access: ViewerAccess,
        val mediaId: Long,
        val uri: String,
        val mimeType: String
    )

    enum class Outcome {
        /** The platform accepted the launch. Not proof that a wallpaper was set. */
        STARTED_UNCONFIRMED,

        /** The clipboard service accepted the clip. Not proof of any paste. */
        COPIED,

        /** Selection no longer matches the current item or access: dismiss, nothing ran. */
        STALE,

        /** Not (or no longer) an eligible type, URI, access or action. Nothing ran. */
        UNSUPPORTED,

        /** The current item no longer opens for read, or the launch was denied read. */
        UNREADABLE,

        /** The direct launch found no activity for ACTION_ATTACH_DATA. */
        MISSING_HANDLER,

        /** No clipboard service: refused before any write was attempted. */
        CLIPBOARD_UNAVAILABLE,

        /** The clipboard write threw: whether the clip changed is unknown. */
        CLIPBOARD_UNCONFIRMED
    }

    // content://media/<volume>/images/media/<positive id>, nothing else: no
    // user id or port in the authority, no query, no fragment, no extra segment.
    private val MEDIASTORE_IMAGE_ITEM =
        Regex("^content://media/[a-z0-9_-]+/images/media/([1-9][0-9]{0,18})$")

    fun isSingleMediaStoreImage(uri: String, mediaId: Long): Boolean {
        val id = MEDIASTORE_IMAGE_ITEM.matchEntire(uri)?.groupValues?.get(1)?.toLongOrNull()
        return id != null && id > 0L && id == mediaId
    }

    fun isAllowedType(action: Action, type: String?): Boolean =
        type != null && type in allowedTypes(action)

    fun eligibility(
        action: Action,
        access: ViewerAccess?,
        item: MediaRecord?,
        provider: Provider
    ): Eligibility {
        if (access != ViewerAccess.LIBRARY || item == null) {
            return Eligibility.Refused(Unsupported.ACCESS)
        }
        if (item.isVideo) return Eligibility.Refused(Unsupported.VIDEO)
        val uri = item.uri
        if (!isSingleMediaStoreImage(uri, item.id)) return Eligibility.Refused(Unsupported.URI)
        val readable = try {
            provider.canRead(uri)
        } catch (_: Exception) {
            false
        }
        if (!readable) return Eligibility.Unreadable
        val type = try {
            provider.typeOf(uri)
        } catch (_: Exception) {
            return Eligibility.Unreadable
        }
        if (!isAllowedType(action, type)) return Eligibility.Refused(Unsupported.TYPE)
        return Eligibility.Eligible(Selection(action, access, item.id, uri, type!!))
    }

    /** Either the exact URI and type to hand over, or the outcome that ends the attempt. */
    sealed interface Activation {
        data class Ready(val uri: String, val mimeType: String) : Activation
        data class Stop(val outcome: Outcome) : Activation
    }

    fun revalidate(
        selection: Selection,
        action: Action,
        access: ViewerAccess?,
        item: MediaRecord?,
        provider: Provider
    ): Activation {
        if (selection.action != action) return Activation.Stop(Outcome.UNSUPPORTED)
        if (access != selection.access || item == null ||
            item.id != selection.mediaId || item.uri != selection.uri
        ) {
            return Activation.Stop(Outcome.STALE)
        }
        return when (val now = eligibility(action, access, item, provider)) {
            is Eligibility.Refused -> Activation.Stop(Outcome.UNSUPPORTED)
            Eligibility.Unreadable -> Activation.Stop(Outcome.UNREADABLE)
            is Eligibility.Eligible ->
                if (now.selection.mimeType != selection.mimeType) {
                    Activation.Stop(Outcome.UNSUPPORTED)
                } else {
                    Activation.Ready(selection.uri, selection.mimeType)
                }
        }
    }

    /** How a direct launch failure maps to an outcome. */
    fun launchFailure(error: RuntimeException): Outcome = when (error) {
        is ActivityNotFoundException -> Outcome.MISSING_HANDLER
        is SecurityException -> Outcome.UNREADABLE
        else -> throw error
    }

    private const val LABEL = "Selected ATLAS photo"

    /**
     * Same value as `ClipDescription.EXTRA_IS_SENSITIVE` (API 33). Kept as a
     * literal so older devices never touch the newer field; the instrumented
     * test checks the two match.
     */
    internal const val SENSITIVE_EXTRA = "android.content.extra.IS_SENSITIVE"

    /**
     * B: one implicit ACTION_ATTACH_DATA, the exact URI and concrete type, a
     * matching single-item ClipData and a read grant only. No chooser wrapper,
     * no target app, no handler lookup: Android picks via its resolver or an
     * existing default.
     */
    fun attachDataIntent(uri: Uri, mimeType: String): Intent =
        Intent(Intent.ACTION_ATTACH_DATA).apply {
            setDataAndType(uri, mimeType)
            clipData = ClipData(ClipDescription(LABEL, arrayOf(mimeType)), ClipData.Item(uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    /**
     * C: one URI item whose description names only the concrete type. No grant
     * flag: the clipboard service gives readers its own temporary read access.
     * [markSensitive] (API 33+) hides the system "copied" photo preview; it is
     * not access control.
     */
    fun clipboardClip(uri: Uri, mimeType: String, markSensitive: Boolean): ClipData {
        val description = ClipDescription(LABEL, arrayOf(mimeType))
        if (markSensitive) {
            description.extras = PersistableBundle().apply { putBoolean(SENSITIVE_EXTRA, true) }
        }
        return ClipData(description, ClipData.Item(uri))
    }

    /** B on explicit user activation, from an Activity (no new-task launch). */
    fun launchWallpaper(
        activity: Activity,
        selection: Selection,
        access: ViewerAccess?,
        item: MediaRecord?
    ): Outcome = launchWallpaper(
        selection, access, item, ResolverProvider(activity.contentResolver)
    ) { activity.startActivity(it) }

    internal fun launchWallpaper(
        selection: Selection,
        access: ViewerAccess?,
        item: MediaRecord?,
        provider: Provider,
        start: (Intent) -> Unit
    ): Outcome {
        val ready = when (val a = revalidate(selection, Action.WALLPAPER, access, item, provider)) {
            is Activation.Stop -> return a.outcome
            is Activation.Ready -> a
        }
        val intent = attachDataIntent(Uri.parse(ready.uri), ready.mimeType)
        return try {
            start(intent)
            Outcome.STARTED_UNCONFIRMED
        } catch (e: ActivityNotFoundException) {
            launchFailure(e)
        } catch (e: SecurityException) {
            launchFailure(e)
        }
    }

    /** C on explicit user activation. Never reads or restores the old clip; never retries. */
    fun copyToClipboard(
        context: Context,
        selection: Selection,
        access: ViewerAccess?,
        item: MediaRecord?
    ): Outcome {
        val manager = context.getSystemService(ClipboardManager::class.java)
        val write: ((ClipData) -> Unit)? = manager?.let { m -> { clip -> m.setPrimaryClip(clip) } }
        return copyToClipboard(
            selection, access, item, ResolverProvider(context.contentResolver), write,
            markSensitive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        )
    }

    internal fun copyToClipboard(
        selection: Selection,
        access: ViewerAccess?,
        item: MediaRecord?,
        provider: Provider,
        write: ((ClipData) -> Unit)?,
        markSensitive: Boolean
    ): Outcome {
        val ready = when (val a = revalidate(selection, Action.CLIPBOARD, access, item, provider)) {
            is Activation.Stop -> return a.outcome
            is Activation.Ready -> a
        }
        if (write == null) return Outcome.CLIPBOARD_UNAVAILABLE
        val clip = clipboardClip(Uri.parse(ready.uri), ready.mimeType, markSensitive)
        return try {
            write(clip)
            Outcome.COPIED
        } catch (_: RuntimeException) {
            Outcome.CLIPBOARD_UNCONFIRMED
        }
    }
}
