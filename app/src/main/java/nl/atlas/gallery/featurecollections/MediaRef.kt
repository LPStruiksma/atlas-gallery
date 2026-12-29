package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaDateSource
import nl.atlas.gallery.MediaRecord

/**
 * ORG-0 (#1565): a lasting way to say "this photo" that does not depend on one
 * MediaStore row number alone.
 *
 * A MediaStore row id is a cheap locator that can be reused even before
 * the provider is reset or the library moves to another phone, and
 * after a reset the same number can name a different photo. A reference
 * therefore keeps four independent kinds of evidence, from cheapest to
 * strongest: the row, where the file was, what its metadata said and a small
 * fingerprint of its bytes. [MediaRefResolver] decides which evidence is
 * strong enough to follow a photo and when to say "unsure" instead.
 *
 * Pure Kotlin: no Android types, no file access.
 */
data class MediaRef(
    /** Random, portable id. Stable across phones and export files; never derived from the photo. */
    val uid: String,
    val isVideo: Boolean,
    val row: MediaRowLocator,
    val path: MediaPathHint,
    val signature: MediaSignature,
    /** Null until the background fingerprint pass has read the file. */
    val fingerprint: MediaFingerprint? = null,
    /** Local only. The ledger verifies the installation before restoring this binding. */
    val binding: LocalRowBinding? = null,
    /**
     * Local only, never exported. The bytes Atlas itself put in this row over the
     * proven photo (Save or Revert in the editor), until a catalogue shows them.
     */
    val ownWrite: MediaFingerprint? = null
) {
    init {
        require(uid.length in 8..64 && uid.all { it.isLetterOrDigit() || it == '-' }) { "Invalid reference uid" }
    }

    companion object {
        /** Binds a reference to a record of the current authorized catalogue. */
        fun of(record: MediaRecord, uid: String, fingerprint: MediaFingerprint? = null): MediaRef = MediaRef(
            uid = uid,
            isVideo = record.isVideo,
            row = MediaRowLocator(record.volumeName, record.id, record.providerVersion),
            path = MediaPathHint(record.relativePath, record.name),
            signature = MediaSignature.of(record),
            fingerprint = fingerprint,
            binding = LocalRowBinding.of(record)
        )
    }
}

data class LocalRowBinding(val generationModified: Long, val modifiedAtSeconds: Long) {
    /** False without a row generation (Android 10): an unchanged row then says nothing about the bytes. */
    val provesRow: Boolean get() = generationModified > 0

    companion object {
        /** Null when the provider gives no version. */
        fun of(record: MediaRecord): LocalRowBinding? =
            if (record.providerVersion.isNullOrBlank()) null
            else LocalRowBinding(record.generationModified, record.modifiedAtSeconds)
    }
}

/** A locator only. A provider can recycle the id without changing its version. */
data class MediaRowLocator(val volumeName: String, val mediaId: Long, val providerVersion: String?)

/** Where the file was. A hint: files get renamed and moved. */
data class MediaPathHint(val relativePath: String, val displayName: String)

/**
 * Cheap metadata that survives a move. [takenAtMillis] counts as evidence only
 * when it came from the capture date; a date that fell
 * back to "modified" or "added" changes when a file is copied.
 */
data class MediaSignature(
    val sizeBytes: Long,
    val takenAtMillis: Long,
    val takenIsCaptureEvidence: Boolean,
    val widthPixels: Int,
    val heightPixels: Int,
    val durationMillis: Long
) {
    companion object {
        fun of(record: MediaRecord): MediaSignature = MediaSignature(
            sizeBytes = record.sizeBytes,
            takenAtMillis = record.takenAtMillis,
            // Only a date the camera wrote. A date read from the file name
            // repeats the name and proves nothing the name did not.
            takenIsCaptureEvidence = record.dateSource == MediaDateSource.TAKEN,
            widthPixels = record.widthPixels,
            heightPixels = record.heightPixels,
            durationMillis = record.durationMillis
        )
    }

    /**
     * Same size and, where both sides know them, the same capture time, pixel
     * size and duration. Unknown fields never count for or against.
     */
    fun agreesWith(other: MediaSignature): Boolean {
        if (sizeBytes <= 0L || sizeBytes != other.sizeBytes) return false
        if (takenIsCaptureEvidence && other.takenIsCaptureEvidence &&
            takenAtMillis != other.takenAtMillis) return false
        if (widthPixels > 0 && other.widthPixels > 0 && heightPixels > 0 && other.heightPixels > 0) {
            val same = widthPixels == other.widthPixels && heightPixels == other.heightPixels
            // Some providers report a rotated photo with swapped sides.
            val swapped = widthPixels == other.heightPixels && heightPixels == other.widthPixels
            if (!same && !swapped) return false
        }
        if (durationMillis > 0L && other.durationMillis > 0L && durationMillis != other.durationMillis) return false
        return true
    }

    /** True when this signature can tell two different files apart by more than size. */
    val isDiscriminating: Boolean
        get() = sizeBytes > 0L && takenIsCaptureEvidence && takenAtMillis > 0L

    /**
     * Stronger than [agreesWith]: both sides carry a camera-written capture
     * time and the two are equal. An unknown or weak date on either side is
     * not agreement here.
     */
    fun provesSameCapture(other: MediaSignature): Boolean =
        isDiscriminating && other.isDiscriminating &&
            takenAtMillis == other.takenAtMillis && agreesWith(other)
}

/**
 * Which bytes a fingerprint was computed from. Android hands an app without
 * the media-location permission a copy with the location tags blanked, so the
 * same file can read differently before and after that permission is granted.
 * Different digests from different views therefore say nothing; equal ones are the same bytes.
 */
enum class MediaByteView { REDACTED, ORIGINAL }

/**
 * A sampled content fingerprint (see [MediaFingerprinter]). Equal fingerprints
 * from the same [view] mean the same bytes for every practical purpose;
 * different fingerprints mean different bytes.
 */
data class MediaFingerprint(
    val algorithm: String,
    val view: MediaByteView,
    val sizeBytes: Long,
    val sha256Hex: String
) {
    init {
        require(sizeBytes > 0L) { "A fingerprint needs a positive size" }
        require(sha256Hex.length == 64 && sha256Hex.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Fingerprint digest must be 64 lowercase hex characters"
        }
    }

    /** Null when the two cannot be compared (other algorithm or byte view). */
    fun sameContentAs(other: MediaFingerprint): Boolean? =
        if (algorithm != other.algorithm || view != other.view) null
        else sizeBytes == other.sizeBytes && sha256Hex == other.sha256Hex

    /**
     * True when the sampled bytes are equal whatever view they were read in: a
     * photo without location tags reads the same in both. False proves nothing
     * when the views differ.
     */
    fun sameSampleAs(other: MediaFingerprint): Boolean =
        algorithm == other.algorithm && sizeBytes == other.sizeBytes && sha256Hex == other.sha256Hex
}
