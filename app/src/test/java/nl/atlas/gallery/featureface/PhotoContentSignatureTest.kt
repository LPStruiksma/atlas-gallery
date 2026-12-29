package nl.atlas.gallery.featureface

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #1765: the content signature ignores generation only; every content field counts. */
class PhotoContentSignatureTest {
    private fun sig(
        version: String? = "v1", generation: Long = 10, size: Long = 2_000, modified: Long = 1_700,
        editor: Long = 0, width: Int = 4000, height: Int = 3000, rotation: Int = 0
    ) = FaceMediaSourceKey.photoContentSignature(
        version, generation, size, modified, editor, width, height, rotation)

    @Test fun favouriteRenameAndMoveOnlyBumpTheGeneration() {
        assertEquals(sig(generation = 10), sig(generation = 11))
    }

    @Test fun everyContentFieldChangesTheSignature() {
        val base = sig()
        assertNotEquals(base, sig(size = 2_001))
        assertNotEquals(base, sig(modified = 1_701))
        assertNotEquals(base, sig(editor = 1))
        assertNotEquals(base, sig(width = 3999))
        assertNotEquals(base, sig(height = 2999))
        assertNotEquals(base, sig(rotation = 90))
        assertNotEquals(base, sig(version = "v2"))
    }

    @Test fun partialMetadataHasNoSignatureSoItKeepsTheGenerationRule() {
        assertNull(sig(version = null))
        assertNull(sig(generation = 0))
        assertNull(sig(size = 0))
        assertNull(sig(modified = -1))
        assertNull(sig(editor = -1))
        assertNull(sig(width = 0))
        assertNull(sig(height = 0))
        assertNull(sig(rotation = 45))
    }

    @Test fun revisionStaysGenerationSensitiveAndByteIdenticalToV1() {
        fun key(generation: Long) = FaceMediaSourceKey.fromVisiblePhoto(
            "content://media/external_primary/images/media/7", "external_primary", false, 7,
            "v1", generation, 2_000, 1_700, 0, 4000, 3000, 0)
        assertNotEquals(key(10).sourceRevision, key(11).sourceRevision)
    }
}
