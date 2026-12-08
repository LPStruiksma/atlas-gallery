package nl.atlas.gallery.featuremedia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimatedImagesHeaderTest {
    @Test
    fun recognizesBothGifHeaderVersions() {
        assertTrue(animatedHeader(gifHeader("GIF87a")))
        assertTrue(animatedHeader(gifHeader("GIF89a")))
    }

    @Test
    fun recognizesAnimatedWebpExtendedHeaderFlag() {
        assertTrue(animatedHeader(webpVp8x(animationFlag = 0x02)))
    }

    @Test
    fun recognizesAnimatedWebpAnimationChunk() {
        val bytes = ByteArray(26)
        "RIFF".toByteArray(Charsets.US_ASCII).copyInto(bytes, 0)
        bytes[4] = 18
        "WEBP".toByteArray(Charsets.US_ASCII).copyInto(bytes, 8)
        "ANIM".toByteArray(Charsets.US_ASCII).copyInto(bytes, 12)
        bytes[16] = 6
        assertTrue(animatedHeader(bytes))
    }

    @Test
    fun rejectsStaticWebpAndUnrelatedData() {
        assertFalse(animatedHeader(webpVp8x(animationFlag = 0)))
        assertFalse(animatedHeader("not an image".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun rejectsTruncatedWebpContainer() {
        assertFalse(animatedHeader("RIFF".toByteArray(Charsets.US_ASCII) + byteArrayOf(1, 2, 3, 4)))
    }

    private fun gifHeader(signature: String): ByteArray = ByteArray(13).apply {
        signature.toByteArray(Charsets.US_ASCII).copyInto(this, 0)
    }

    private fun webpVp8x(animationFlag: Int): ByteArray = ByteArray(30).apply {
        "RIFF".toByteArray(Charsets.US_ASCII).copyInto(this, 0)
        this[4] = 22
        "WEBP".toByteArray(Charsets.US_ASCII).copyInto(this, 8)
        "VP8X".toByteArray(Charsets.US_ASCII).copyInto(this, 12)
        this[16] = 10
        this[20] = animationFlag.toByte()
    }
}
