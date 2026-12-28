package nl.atlas.gallery.featureintents

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.CancellationException
import nl.atlas.gallery.galleryItemHintOrNull

/** Copies an Android [Intent] into [ExternalIntentFacts]; all decisions stay in the parser. */
internal object ExternalIntentReader {
    fun facts(intent: Intent?): ExternalIntentFacts {
        if (intent == null) return ExternalIntentFacts(null, null, null)
        // A hostile or buggy caller can send a Parcelable that fails to unparcel:
        // read each field on its own and treat a failure as absent.
        // Only item 0: a text-only or null-URI first item must stay a refusal,
        // never be skipped so that a later item takes its place.
        val firstClip = runCatching {
            intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri?.toString()
        }.getOrNull()
        return ExternalIntentFacts(
            action = intent.action,
            dataUri = runCatching { intent.data?.toString() }.getOrNull(),
            type = runCatching { intent.type }.getOrNull(),
            firstClipUri = firstClip,
            allowMultiple = runCatching {
                intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
            }.getOrDefault(false),
            extraMimeTypes = runCatching {
                intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList()
            }.getOrNull()
        )
    }

    fun entry(intent: Intent?): ExternalEntry = ExternalIntentParser.parse(facts(intent))
}

/** Read only the requested item. A readable row alone does not prove its file opens. */
internal fun readSecureReviewItem(resolver: ContentResolver, address: String): SecureReviewItem {
    val uri = Uri.parse(address)
    val hint = galleryItemHintOrNull(uri) ?: return SecureReviewItem.NotMediaStore
    val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED)
    return try {
        // Android 10 predates MediaStore trash. Later versions normally filter it out.
        val projection = if (Build.VERSION.SDK_INT >= 30) columns + MediaStore.MediaColumns.IS_TRASHED
            else columns
        val row = resolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return SecureReviewItem.NoRow
            if (cursor.isNull(0) || cursor.getLong(0) != hint.id || cursor.isNull(1) ||
                (Build.VERSION.SDK_INT >= 30 && cursor.isNull(2))) return SecureReviewItem.Unreadable
            SecureReviewItem.Row(cursor.getLong(1), Build.VERSION.SDK_INT >= 30 && cursor.getInt(2) != 0)
        } ?: return SecureReviewItem.Unreadable
        if (!row.trashed) {
            resolver.openAssetFileDescriptor(uri, "r")?.use { } ?: return SecureReviewItem.Unreadable
        }
        row
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        // Provider messages can contain the private URI.
        Log.w("AtlasSecureReview", "MediaStore read failed: ${failure.javaClass.name}")
        SecureReviewItem.Unreadable
    }
}

/** What [ExternalItemProbe] learned about a caller's URI, read on IO. */
internal sealed interface ExternalItemProbeResult {
    data class Readable(
        val uri: String,
        val kind: ExternalMediaKind,
        val displayName: String?,
        val sizeBytes: Long
    ) : ExternalItemProbeResult

    /** No grant, revoked grant, missing provider, or not a photo/video. Never a crash. */
    data object Unreadable : ExternalItemProbeResult
}

/**
 * Checks, before anything is drawn, that ATLAS can really open the caller's item
 * and that the provider says it is a photo or video. Only the item itself is
 * touched: no MediaStore query, no library scan, no permission request.
 */
internal object ExternalItemProbe {
    fun probe(resolver: ContentResolver, entry: ExternalEntry.Viewer): ExternalItemProbeResult {
        val uri = runCatching { Uri.parse(entry.uri) }.getOrNull()
            ?: return ExternalItemProbeResult.Unreadable
        return try {
            // The provider's own type wins; the caller's declared type is only a fallback.
            val resolved = runCatching { resolver.getType(uri) }.getOrNull()
            val kind = ExternalIntentParser.mediaKindOf(resolved)
                ?: ExternalIntentParser.mediaKindOf(entry.declaredType)?.takeIf { resolved == null }
                ?: return ExternalItemProbeResult.Unreadable
            // Opening proves the grant is live (a revoked grant throws SecurityException).
            resolver.openAssetFileDescriptor(uri, "r")?.use { } ?: return ExternalItemProbeResult.Unreadable
            var name: String? = null
            var size = 0L
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                    null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameColumn >= 0 && !cursor.isNull(nameColumn)) name = cursor.getString(nameColumn)
                        if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
                    }
                }
            }
            ExternalItemProbeResult.Readable(entry.uri, kind, name?.takeIf { it.isNotBlank() }, size)
        } catch (stopped: kotlinx.coroutines.CancellationException) {
            throw stopped
        } catch (_: Exception) {
            ExternalItemProbeResult.Unreadable
        }
    }
}
