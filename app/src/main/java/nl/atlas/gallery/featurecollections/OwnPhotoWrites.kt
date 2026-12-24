package nl.atlas.gallery.featurecollections

/**
 * ORG-FIX-a (#1584): Atlas's editor is about to replace, or has replaced, the
 * bytes of a photo that may be in an album. Without this an album only sees
 * other bytes at the old place and sets the photo aside.
 *
 * Both calls block; call off the main thread. They touch album rows only.
 */
interface OwnPhotoWrites {
    /** [current] is what the row holds now, unredacted; [next] is what will replace it. */
    fun beforeWrite(volumeName: String, mediaId: Long, uri: String, current: ByteArray, next: ByteArray)

    /** The row was read back and holds exactly [written]. Safe to repeat, also after a restart. */
    fun afterWrite(volumeName: String, mediaId: Long, uri: String, written: ByteArray)
}
