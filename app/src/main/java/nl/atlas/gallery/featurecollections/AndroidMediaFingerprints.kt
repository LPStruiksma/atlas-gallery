package nl.atlas.gallery.featurecollections

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import nl.atlas.gallery.MediaRecord
import java.io.FileInputStream
import java.nio.ByteBuffer

/**
 * ORG-1 (#1567): reads the bounded [MediaFingerprinter] samples of a record
 * through its own MediaStore URI, read-only. No new permission is asked for.
 *
 * Android blanks location tags in the bytes of photos the app does not own
 * unless the media-location permission is held, so the byte view follows that
 * permission and is stored with every fingerprint.
 */
object AndroidMediaFingerprints {
    fun currentView(context: Context): MediaByteView =
        if (context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) ==
            PackageManager.PERMISSION_GRANTED) MediaByteView.ORIGINAL else MediaByteView.REDACTED

    /**
     * Without [MediaStore.setRequireOriginal] Android hands out redacted bytes
     * for files another app owns even when the permission is held, so the
     * label would not match the bytes. The ORIGINAL view asks for the original.
     */
    private fun readUri(text: String, view: MediaByteView): Uri {
        val uri = Uri.parse(text)
        return if (view == MediaByteView.ORIGINAL) MediaStore.setRequireOriginal(uri) else uri
    }

    /** Null with the raw reason logged when the file cannot be read right now. Call off the main thread. */
    fun of(context: Context, record: MediaRecord, view: MediaByteView, checkActive: () -> Unit = {}): MediaFingerprint? {
        if (record.sizeBytes <= 0L) return null
        return sample(context, record.uri, view, record.sizeBytes, if (record.isVideo) "video" else "photo", checkActive)
    }

    /** The same sample when no catalogue record describes the bytes yet; the size is the file's own. */
    fun ofUri(context: Context, uri: String, view: MediaByteView): MediaFingerprint? =
        sample(context, uri, view, null, "photo") {}

    private fun sample(context: Context, uri: String, view: MediaByteView, knownSize: Long?, kind: String,
        checkActive: () -> Unit): MediaFingerprint? {
        if (view != currentView(context)) return null
        return try {
            context.contentResolver.openFileDescriptor(readUri(uri, view), "r")?.use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { stream ->
                    val channel = stream.channel
                    // The provider's size can lag the file; a short sample then yields no fingerprint.
                    MediaFingerprinter.fingerprint(knownSize ?: channel.size(), view, { offset, buffer, length ->
                        val target = ByteBuffer.wrap(buffer, 0, length)
                        var position = offset
                        while (target.hasRemaining()) {
                            val read = channel.read(target, position)
                            if (read <= 0) break
                            position += read
                        }
                        length - target.remaining()
                    }, checkActive).also {
                        if (it == null) Log.w("ATLAS_COLLECTIONS", "Fingerprint sample of a $kind came back short: " +
                            "catalogue ${knownSize ?: "unknown"} bytes, file ${channel.size()} bytes")
                    }
                }
            }
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            Log.w("ATLAS_COLLECTIONS", "Fingerprint read failed for a $kind of ${knownSize ?: "unknown"} bytes", failure)
            null
        }
    }
}
