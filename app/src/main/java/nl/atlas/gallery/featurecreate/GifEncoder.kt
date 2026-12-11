package nl.atlas.gallery.featurecreate

import java.io.OutputStream

/**
 * CREATE-1 (#1596): a pure-Kotlin animated GIF89a writer. No Android types, so the
 * JVM tests decode its output back and compare frames.
 *
 * Every frame carries its own 256-colour table from [MedianCutQuantizer] (no
 * dithering, so a still area stays still between frames). The file loops forever
 * (NETSCAPE2.0 extension). Frames are full-size and replace each other.
 */
class GifEncoder(
    private val out: OutputStream,
    val width: Int,
    val height: Int
) {
    private var started = false
    private var finished = false
    var framesWritten = 0
        private set

    init {
        require(width in 1..0xFFFF && height in 1..0xFFFF) { "GIF size out of range: ${width}x$height" }
    }

    /** [argb] is row-major, [width] × [height]. [delayCentis] is 1 to 65535 hundredths of a second. */
    fun addFrame(argb: IntArray, delayCentis: Int) {
        check(!finished) { "GIF already finished" }
        require(argb.size == width * height) { "Frame has ${argb.size} pixels, expected ${width * height}" }
        if (!started) writeHeader()
        val (palette, indices) = MedianCutQuantizer.quantize(argb)
        // Graphic control extension: disposal 1 (leave in place), no transparency.
        out.write(0x21); out.write(0xF9); out.write(4)
        out.write(0x04)
        writeShort(delayCentis.coerceIn(1, 0xFFFF))
        out.write(0); out.write(0)
        // Image descriptor with a local 256-entry colour table.
        out.write(0x2C)
        writeShort(0); writeShort(0); writeShort(width); writeShort(height)
        out.write(0x80 or 0x07)
        for (k in 0 until 256) {
            val c = if (k < palette.size) palette[k] else 0
            out.write((c shr 16) and 0xFF); out.write((c shr 8) and 0xFF); out.write(c and 0xFF)
        }
        LzwEncoder(indices).encode(out)
        framesWritten++
    }

    fun finish() {
        if (finished) return
        if (!started) writeHeader()
        out.write(0x3B)
        out.flush()
        finished = true
    }

    private fun writeHeader() {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(width); writeShort(height)
        out.write(0x70) // no global colour table, 8-bit colour resolution
        out.write(0); out.write(0)
        // NETSCAPE2.0: loop forever.
        out.write(0x21); out.write(0xFF); out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3); out.write(1); writeShort(0); out.write(0)
        started = true
    }

    private fun writeShort(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
}

/**
 * Median cut over a 15-bit (5 bits per channel) histogram. Returns up to 256 RGB
 * colours (0xRRGGBB) and one palette index per pixel. Colour averages use the real
 * 8-bit values, so a frame with 256 or fewer distinct colours (each in its own
 * 15-bit bin) round-trips exactly.
 */
object MedianCutQuantizer {
    fun quantize(argb: IntArray, maxColors: Int = 256): Pair<IntArray, ByteArray> {
        val count = IntArray(32768)
        val sumR = LongArray(32768); val sumG = LongArray(32768); val sumB = LongArray(32768)
        for (p in argb) {
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
            val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            count[key]++; sumR[key] += r.toLong(); sumG[key] += g.toLong(); sumB[key] += b.toLong()
        }
        var used = 0
        for (c in count) if (c > 0) used++
        val keys = IntArray(used)
        run { var j = 0; for (k in 0 until 32768) if (count[k] > 0) keys[j++] = k }
        // A box is a [from, to) range of `keys`, sorted along its widest channel when split.
        val boxes = ArrayList<IntArray>()
        if (used > 0) boxes.add(intArrayOf(0, used))
        while (boxes.size < maxColors) {
            var best = -1; var bestScore = 0L
            for ((i, box) in boxes.withIndex()) {
                if (box[1] - box[0] < 2) continue
                val score = range(keys, box).first.toLong() * pixels(keys, box, count)
                if (score > bestScore) { bestScore = score; best = i }
            }
            if (best < 0) break
            val box = boxes[best]
            val channel = range(keys, box).second
            val sub = keys.copyOfRange(box[0], box[1]).sortedBy { channelOf(it, channel) }
            for (k in sub.indices) keys[box[0] + k] = sub[k]
            val total = pixels(keys, box, count)
            var acc = 0L; var cut = box[0] + 1
            for (k in box[0] until box[1] - 1) {
                acc += count[keys[k]]
                cut = k + 1
                if (acc * 2 >= total) break
            }
            boxes[best] = intArrayOf(box[0], cut)
            boxes.add(intArrayOf(cut, box[1]))
        }
        val palette = IntArray(boxes.size)
        val lut = IntArray(32768)
        for ((i, box) in boxes.withIndex()) {
            var n = 0L; var r = 0L; var g = 0L; var b = 0L
            for (k in box[0] until box[1]) {
                val key = keys[k]; n += count[key]; r += sumR[key]; g += sumG[key]; b += sumB[key]
                lut[key] = i
            }
            palette[i] = if (n == 0L) 0 else
                (((r + n / 2) / n).toInt() shl 16) or (((g + n / 2) / n).toInt() shl 8) or ((b + n / 2) / n).toInt()
        }
        val indices = ByteArray(argb.size)
        for (i in argb.indices) {
            val p = argb[i]
            val key = ((((p shr 16) and 0xFF) shr 3) shl 10) or ((((p shr 8) and 0xFF) shr 3) shl 5) or ((p and 0xFF) shr 3)
            indices[i] = lut[key].toByte()
        }
        return palette to indices
    }

    private fun channelOf(key: Int, channel: Int) = (key shr (10 - 5 * channel)) and 31

    /** (widest channel span, channel index 0=R 1=G 2=B). */
    private fun range(keys: IntArray, box: IntArray): Pair<Int, Int> {
        var best = 0; var bestChannel = 0
        for (ch in 0..2) {
            var lo = 31; var hi = 0
            for (k in box[0] until box[1]) { val v = channelOf(keys[k], ch); if (v < lo) lo = v; if (v > hi) hi = v }
            if (hi - lo > best) { best = hi - lo; bestChannel = ch }
        }
        return best to bestChannel
    }

    private fun pixels(keys: IntArray, box: IntArray, count: IntArray): Long {
        var n = 0L
        for (k in box[0] until box[1]) n += count[keys[k]]
        return n
    }
}

/** Classic GIF LZW (12-bit codes, open-addressed hash), minimum code size 8. */
internal class LzwEncoder(private val pixels: ByteArray) {
    private val hsize = 5003
    private val htab = IntArray(hsize)
    private val codetab = IntArray(hsize)
    private val maxBits = 12
    private val maxMaxCode = 1 shl maxBits
    private var nBits = 0
    private var maxCode = 0
    private var initBits = 0
    private var clearCode = 0
    private var eofCode = 0
    private var freeEnt = 0
    private var clearFlag = false
    private var curAccum = 0
    private var curBits = 0
    private val accum = ByteArray(256)
    private var aCount = 0
    private var pos = 0

    fun encode(out: OutputStream) {
        out.write(8)
        compress(9, out)
        out.write(0)
    }

    private fun maxCodeOf(bits: Int) = (1 shl bits) - 1

    private fun nextPixel(): Int = if (pos >= pixels.size) -1 else pixels[pos++].toInt() and 0xFF

    private fun compress(bits: Int, out: OutputStream) {
        initBits = bits
        clearFlag = false
        nBits = initBits
        maxCode = maxCodeOf(nBits)
        clearCode = 1 shl (initBits - 1)
        eofCode = clearCode + 1
        freeEnt = clearCode + 2
        aCount = 0
        var ent = nextPixel()
        var hshift = 0
        var fcode = hsize
        while (fcode < 65536) { hshift++; fcode *= 2 }
        hshift = 8 - hshift
        htab.fill(-1)
        output(clearCode, out)
        outer@ while (true) {
            val c = nextPixel()
            if (c < 0) break
            fcode = (c shl maxBits) + ent
            var i = (c shl hshift) xor ent
            if (htab[i] == fcode) { ent = codetab[i]; continue }
            if (htab[i] >= 0) {
                var disp = hsize - i
                if (i == 0) disp = 1
                do {
                    i -= disp
                    if (i < 0) i += hsize
                    if (htab[i] == fcode) { ent = codetab[i]; continue@outer }
                } while (htab[i] >= 0)
            }
            output(ent, out)
            ent = c
            if (freeEnt < maxMaxCode) {
                codetab[i] = freeEnt++
                htab[i] = fcode
            } else {
                htab.fill(-1)
                freeEnt = clearCode + 2
                clearFlag = true
                output(clearCode, out)
            }
        }
        if (ent >= 0) output(ent, out)
        output(eofCode, out)
    }

    private fun output(code: Int, out: OutputStream) {
        curAccum = curAccum and ((1 shl curBits) - 1)
        curAccum = if (curBits > 0) curAccum or (code shl curBits) else code
        curBits += nBits
        while (curBits >= 8) {
            charOut(curAccum and 0xFF, out)
            curAccum = curAccum ushr 8
            curBits -= 8
        }
        if (freeEnt > maxCode || clearFlag) {
            if (clearFlag) {
                nBits = initBits
                maxCode = maxCodeOf(nBits)
                clearFlag = false
            } else {
                nBits++
                maxCode = if (nBits == maxBits) maxMaxCode else maxCodeOf(nBits)
            }
        }
        if (code == eofCode) {
            while (curBits > 0) {
                charOut(curAccum and 0xFF, out)
                curAccum = curAccum ushr 8
                curBits -= 8
            }
            flushChars(out)
        }
    }

    private fun charOut(c: Int, out: OutputStream) {
        accum[aCount++] = c.toByte()
        if (aCount >= 254) flushChars(out)
    }

    private fun flushChars(out: OutputStream) {
        if (aCount > 0) {
            out.write(aCount)
            out.write(accum, 0, aCount)
            aCount = 0
        }
    }
}
