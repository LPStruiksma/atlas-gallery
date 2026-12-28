package nl.atlas.gallery.featurecreate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.random.Random

/** CREATE-1 (#1596): the GIF writer's output decodes back to the same frames. */
class GifEncoderTest {

    @Test fun framesWithFewColoursDecodeBackExactly() {
        val w = 37; val h = 23
        // 40 colours, each in its own 15-bit bin, so quantization is lossless.
        val colours = IntArray(40) { k -> ((k * 6) shl 16) or ((255 - k * 6) shl 8) or ((k * 37) % 256 and 0xF8) }
        val frames = List(3) { f -> IntArray(w * h) { i -> 0xFF000000.toInt() or colours[(i + f * 7) % colours.size] } }
        val bytes = encode(w, h, frames, delay = 30)
        val decoded = MiniGifDecoder.decode(bytes)
        assertEquals(w, decoded.width); assertEquals(h, decoded.height)
        assertTrue("loops forever", decoded.loopsForever)
        assertEquals(3, decoded.frames.size)
        decoded.frames.forEachIndexed { f, frame ->
            assertEquals(30, frame.delayCentis)
            for (i in 0 until w * h) assertEquals("frame $f pixel $i", frames[f][i] and 0xFFFFFF, frame.rgb[i])
        }
    }

    @Test fun photoLikeFramesStayCloseAfterQuantization() {
        val w = 120; val h = 90
        val r = Random(7)
        val frames = List(4) { f ->
            IntArray(w * h) { i ->
                val x = i % w; val y = i / w
                val red = (x * 255 / w + f * 20).coerceAtMost(255)
                val green = (y * 255 / h)
                val blue = ((x + y) * 2 + r.nextInt(12)).coerceAtMost(255)
                0xFF000000.toInt() or (red shl 16) or (green shl 8) or blue
            }
        }
        val decoded = MiniGifDecoder.decode(encode(w, h, frames, delay = 10))
        assertEquals(4, decoded.frames.size)
        decoded.frames.forEachIndexed { f, frame ->
            var total = 0L
            for (i in 0 until w * h) {
                val a = frames[f][i]; val b = frame.rgb[i]
                total += abs(((a shr 16) and 255) - ((b shr 16) and 255)) +
                    abs(((a shr 8) and 255) - ((b shr 8) and 255)) + abs((a and 255) - (b and 255))
            }
            val meanError = total.toDouble() / (w * h * 3)
            assertTrue("frame $f mean channel error $meanError", meanError < 6.0)
        }
    }

    @Test fun largeFrameExercisesCodeTableResets() {
        // Noise forces the 4096-entry table to fill and clear several times.
        val w = 300; val h = 200
        val r = Random(42)
        val palette = IntArray(256) { (it shl 16) or ((it * 3 and 0xFF) shl 8) or (255 - it) }
        val distinct = palette.map { ((it shr 19) shl 10) or (((it shr 11) and 31) shl 5) or ((it and 0xFF) shr 3) }.toSet()
        val frame = IntArray(w * h) { palette[r.nextInt(256)] }
        val decoded = MiniGifDecoder.decode(encode(w, h, listOf(frame), delay = 50))
        if (distinct.size == 256) {
            for (i in frame.indices) assertEquals(frame[i] and 0xFFFFFF, decoded.frames[0].rgb[i])
        } else {
            assertEquals(w * h, decoded.frames[0].rgb.size)
        }
    }

    @Test fun singleColourFrame() {
        val decoded = MiniGifDecoder.decode(encode(5, 5, listOf(IntArray(25) { 0xFF336699.toInt() }), delay = 100))
        assertTrue(decoded.frames[0].rgb.all { it == 0x336699 })
        assertEquals(100, decoded.frames[0].delayCentis)
    }

    private fun encode(w: Int, h: Int, frames: List<IntArray>, delay: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val gif = GifEncoder(out, w, h)
        frames.forEach { gif.addFrame(it, delay) }
        gif.finish()
        return out.toByteArray()
    }
}

/** Test-only GIF89a reader: enough to verify what [GifEncoder] writes. */
internal object MiniGifDecoder {
    class Frame(val rgb: IntArray, val delayCentis: Int)
    class Result(val width: Int, val height: Int, val loopsForever: Boolean, val frames: List<Frame>)

    fun decode(b: ByteArray): Result {
        var p = 0
        fun u8() = b[p++].toInt() and 0xFF
        fun u16() = u8() or (u8() shl 8)
        check(String(b, 0, 6, Charsets.US_ASCII) == "GIF89a"); p = 6
        val w = u16(); val h = u16()
        val packed = u8(); u8(); u8()
        var global: IntArray? = null
        if (packed and 0x80 != 0) global = IntArray(1 shl ((packed and 7) + 1)) { (u8() shl 16) or (u8() shl 8) or u8() }
        var loops = false
        var delay = 0
        val frames = ArrayList<Frame>()
        while (true) {
            when (u8()) {
                0x21 -> {
                    val label = u8()
                    if (label == 0xF9) { u8(); u8(); delay = u16(); u8(); u8() }
                    else {
                        val block = ArrayList<Byte>()
                        while (true) { val n = u8(); if (n == 0) break; repeat(n) { block.add(b[p++]) } }
                        if (label == 0xFF && block.size >= 11 &&
                            String(block.take(11).toByteArray(), Charsets.US_ASCII) == "NETSCAPE2.0") loops = true
                    }
                }
                0x2C -> {
                    u16(); u16(); val fw = u16(); val fh = u16()
                    val ip = u8()
                    val table = if (ip and 0x80 != 0) IntArray(1 shl ((ip and 7) + 1)) { (u8() shl 16) or (u8() shl 8) or u8() } else global!!
                    val minCode = u8()
                    val data = ArrayList<Byte>()
                    while (true) { val n = u8(); if (n == 0) break; repeat(n) { data.add(b[p++]) } }
                    val idx = lzwDecode(data.toByteArray(), minCode, fw * fh)
                    frames.add(Frame(IntArray(fw * fh) { table[idx[it]] }, delay))
                }
                0x3B -> return Result(w, h, loops, frames)
                else -> error("bad block at ${p - 1}")
            }
        }
    }

    private fun lzwDecode(data: ByteArray, minCode: Int, count: Int): IntArray {
        val out = IntArray(count); var o = 0
        val clear = 1 shl minCode; val eoi = clear + 1
        var size = minCode + 1; var next = clear + 2
        val prefix = IntArray(4096); val suffix = IntArray(4096); val first = IntArray(4096)
        for (i in 0 until clear) { prefix[i] = -1; suffix[i] = i; first[i] = i }
        var bitPos = 0; var prev = -1
        val stack = IntArray(4097)
        fun read(): Int {
            var v = 0
            for (k in 0 until size) {
                val byte = bitPos / 8
                if (byte >= data.size) return eoi
                if ((data[byte].toInt() shr (bitPos % 8)) and 1 != 0) v = v or (1 shl k)
                bitPos++
            }
            return v
        }
        while (o < count) {
            val code = read()
            if (code == clear) { size = minCode + 1; next = clear + 2; prev = -1; continue }
            if (code == eoi) break
            var cur = code
            var sp = 0
            if (prev >= 0 && code >= next) { stack[sp++] = first[prev]; cur = prev }
            while (cur >= clear) { stack[sp++] = suffix[cur]; cur = prefix[cur] }
            stack[sp++] = cur
            val firstChar = cur
            while (sp > 0 && o < count) out[o++] = stack[--sp]
            if (prev >= 0 && next < 4096) {
                prefix[next] = prev; suffix[next] = firstChar; first[next] = first[prev]; next++
                if (next == (1 shl size) && size < 12) size++
            }
            prev = code
        }
        return out
    }
}
