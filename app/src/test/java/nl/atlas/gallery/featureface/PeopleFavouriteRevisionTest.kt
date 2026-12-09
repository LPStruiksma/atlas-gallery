package nl.atlas.gallery.featureface

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** PEOPLE-FAV #1765: synthetic MediaStore changes, no device/private photos. */
class PeopleFavouriteRevisionTest {
    private fun photo() = FaceVisibleMedia(
        uri = "content://media/external_primary/images/media/17",
        volumeName = "external_primary", isVideo = false, id = 17,
        providerVersion = "synthetic-provider", generationModified = 42,
        sizeBytes = 120_000L, modifiedAtSeconds = 1_786_000_000L,
        editorRevision = 0, widthPixels = 1600, heightPixels = 1200,
        orientationDegrees = 0
    )

    @Test fun favouriteAndUnfavouriteGenerationOnlyKeepFaceRevision() {
        val original = photo()
        val favourite = original.copy(generationModified = 43)
        val unfavourite = favourite.copy(generationModified = 44)
        assertEquals(original.toDurableFaceKey(), favourite.toDurableFaceKey())
        assertEquals(original.toDurableFaceKey(), unfavourite.toDurableFaceKey())
    }

    @Test fun renameMoveOrAlbumMetadataChangeKeepsFaceRevision() {
        // MediaStore name/path/album metadata never enters FaceVisibleMedia.
        // Generation is the only content-key field altered by these writes.
        val before = photo()
        val after = before.copy(generationModified = 50)
        assertEquals(before.toDurableFaceKey(), after.toDurableFaceKey())
    }

    @Test fun pixelEditsStillInvalidateSourceRevision() {
        val before = photo().toDurableFaceKey()
        for (edited in listOf(
            photo().copy(sizeBytes = 120_001L),
            photo().copy(modifiedAtSeconds = 1_786_000_001L),
            photo().copy(widthPixels = 1400),
            photo().copy(heightPixels = 1000),
            photo().copy(orientationDegrees = 90),
            photo().copy(editorRevision = 1)
        )) {
            assertNotEquals(before, edited.toDurableFaceKey())
        }
    }

    @Test fun incompletePhotoMetadataKeepsMetadataGenerationStable() {
        val before = photo().copy(generationModified = 0)
        val after = before.copy(generationModified = 60)
        // Missing generation remains an explicit weak revision, but known
        // generation cannot pretend identical provenance without a rescan.
        assertNotEquals(before.toDurableFaceKey(), after.toDurableFaceKey())
    }
}
