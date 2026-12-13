package nl.atlas.gallery.featurealbums

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.util.Log
import android.os.Build
import nl.atlas.gallery.MainActivity

/**
 * SYS-1: the launcher owns shortcut approval and placement.
 * The intent contains stable MediaStore album identity, not a cover URI or
 * a position in the currently filtered collection.
 */
internal object AlbumShortcuts {
    const val ACTION_OPEN_ALBUM = "nl.atlas.gallery.action.OPEN_ALBUM"
    const val EXTRA_VOLUME = "nl.atlas.gallery.shortcut.volume"
    const val EXTRA_PATH = "nl.atlas.gallery.shortcut.path"
    const val SHORTCUT_PREFIX = "album:"

    fun routeFrom(intent: Intent?): AlbumBucketKey? {
        if (intent?.action != ACTION_OPEN_ALBUM) return null
        return try {
            decode(intent.action, intent.getStringExtra(EXTRA_VOLUME),
                intent.getStringExtra(EXTRA_PATH))
        } catch (error: RuntimeException) {
            Log.w("AtlasAlbumShortcut", "Shortcut intent could not be decoded", error)
            null
        }
    }

    /** Largest centred square inside a width x height image (no stretching). */
    data class SquareCrop(val left: Int, val top: Int, val side: Int)

    fun squareCrop(width: Int, height: Int): SquareCrop {
        val side = minOf(width, height).coerceAtLeast(1)
        return SquareCrop((width - side) / 2, (height - side) / 2, side)
    }

    /** A shortcut waits for the grant-bound publication requested by the current Activity. */
    fun publicationIsFreshForShortcut(publicationEpoch: Long, requiredTicket: Long): Boolean =
        publicationEpoch >= requiredTicket

    /** JVM-testable decoder; Android Intent is only a transport for these strings. */
    fun decode(action: String?, volume: String?, path: String?): AlbumBucketKey? {
        if (action != ACTION_OPEN_ALBUM || volume == null || path == null) return null
        if (!validVolume(volume) || !validPath(path)) return null
        return AlbumBucketKey(volume, path)
    }

    fun validVolume(value: String): Boolean =
        value.matches(Regex("[A-Za-z0-9_-]{1,80}"))

    fun validPath(value: String): Boolean = value.isEmpty() || (
        value.isNotBlank() && value.length <= 2048 &&
            value.endsWith("/") && !value.startsWith("/") &&
            value.none { it == '\u0000' || it == '\u0001' } &&
            value.split('/').dropLast(1).all { it.isNotBlank() && it != "." && it != ".." }
        )

    fun launchIntent(context: Context, album: AlbumBucketKey): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_ALBUM
            putExtra(EXTRA_VOLUME, album.volumeName)
            putExtra(EXTRA_PATH, album.relativePath)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    fun requestPin(context: Context, album: AlbumSummary): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        if (!validVolume(album.volumeName) || !validPath(album.relativePath)) return false
        return try {
            val manager = context.getSystemService(ShortcutManager::class.java) ?: return false
            if (!manager.isRequestPinShortcutSupported) return false
            val key = AlbumBucketKey(album.volumeName, album.relativePath)
            val shortcutId = SHORTCUT_PREFIX + key.volumeName + ":" +
                java.security.MessageDigest.getInstance("SHA-256")
                    .digest(key.relativePath.toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
            val icon = album.coverMedia?.takeIf { !it.isVideo }?.let { record ->
                // Bound decode memory even for a 200-megapixel library photo.
                context.contentResolver.openInputStream(android.net.Uri.parse(record.uri))?.use { stream ->
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(stream, null, options)
                    val longest = maxOf(options.outWidth, options.outHeight)
                    if (longest <= 0) null else {
                        val sample = (longest / 192).coerceAtLeast(1)
                        context.contentResolver.openInputStream(android.net.Uri.parse(record.uri))
                            ?.use { second ->
                                BitmapFactory.decodeStream(second, null,
                                    BitmapFactory.Options().apply { inSampleSize = sample })
                            }
                    }
                }
            }?.let { bitmap ->
                // Centre-crop to a square first: scaling a 4:3 cover straight to 192x192 squashes it.
                val crop = squareCrop(bitmap.width, bitmap.height)
                val square = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.side, crop.side)
                val scaled = Bitmap.createScaledBitmap(square, 192, 192, true)
                Icon.createWithBitmap(scaled)
            } ?: Icon.createWithResource(context, nl.atlas.gallery.R.mipmap.ic_launcher)
            val title = album.title.ifBlank { "Album" }
            val info = ShortcutInfo.Builder(context, shortcutId)
                .setShortLabel(title.take(40))
                .setLongLabel(title.take(100))
                .setIcon(icon)
                .setIntent(launchIntent(context, key))
                .build()
            manager.requestPinShortcut(info, null)
        } catch (error: Exception) {
            Log.e("AtlasAlbumShortcut", "Pinned shortcut request failed", error)
            false
        }
    }
}
