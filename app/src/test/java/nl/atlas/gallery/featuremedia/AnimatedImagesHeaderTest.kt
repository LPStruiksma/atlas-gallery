package nl.atlas.gallery.featuremedia

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimatedImagesHeaderTest {
    @Test
    fun recognizesBothGifHeaderVersionsWhenTheyContainMultipleFrames() {
        assertTrue(animatedHeader(gif("GIF87a", frames = 2)))
        assertTrue(animatedHeader(gif("GIF89a", frames = 2)))
    }

    @Test
    fun doesNotMarkSingleFrameGifAsAnimated() {
        assertFalse(animatedHeader(gif("GIF89a", frames = 1)))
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
    fun rejectsLengthBeyondAvailableHeaderBytes() {
        assertFalse(animatedHeader(byteArrayOf(1, 2, 3, 4), length = 100))
    }

    @Test
    fun rejectsTruncatedWebpContainer() {
        assertFalse(animatedHeader("RIFF".toByteArray(Charsets.US_ASCII) + byteArrayOf(1, 2, 3, 4)))
    }

    private fun gif(signature: String, frames: Int): ByteArray {
        val frame = byteArrayOf(
            0x2c, 0, 0, 0, 0, 1, 0, 1, 0, 0, // image separator + descriptor
            2, 0 // LZW minimum code size + empty image-data terminator
        )
        return signature.toByteArray(Charsets.US_ASCII) +
            byteArrayOf(1, 0, 1, 0, 0, 0, 0) + // logical screen descriptor, no color table
            ByteArray(frame.size * frames) { index -> frame[index % frame.size] } +
            byteArrayOf(0x3b) // trailer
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
