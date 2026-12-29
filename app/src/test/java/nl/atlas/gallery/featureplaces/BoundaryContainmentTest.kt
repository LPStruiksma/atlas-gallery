package nl.atlas.gallery.featureplaces

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import org.junit.Assert.assertEquals
import org.junit.Test

/** Reads the offline PLACES-1 big-endian index produced by places_boundaries.py. */
class BoundaryContainmentTest {
    private val pad = 100.0

    private fun cell(x: Double, y: Double): Int {
        val col = ((x / 1e6 + 180) * 256 / 360).toInt().coerceIn(0, 255)
        val row = ((y / 1e6 + 90) * 128 / 180).toInt().coerceIn(0, 127)
        var key = 0
        for (i in 0..7) {
            key = key or (((col shr i) and 1) shl (2 * i))
            key = key or (((row shr i) and 1) shl (2 * i + 1))
        }
        return key
    }

    // Null means the tolerance disk touches an edge, including a hole.
    private fun contains(data: ByteBuffer, start: Int, x: Double, y: Double): Boolean? {
        var inside = false
        var pos = start
        while (true) {
            val low = data.getInt(pos)
            val high = data.getInt(pos + 4)
            val east = data.getInt(pos + 8)
            val n = data.getInt(pos + 12)
            if (n == 0) return inside
            pos += 16
            if (y >= low - pad && y <= high + pad && x <= east + pad) {
                var a = data.getInt(pos).toDouble()
                var b = data.getInt(pos + 4).toDouble()
                for (i in 1 until n) {
                    val c = data.getInt(pos + 8 * i).toDouble()
                    val d = data.getInt(pos + 8 * i + 4).toDouble()
                    val dx = c - a
                    val dy = d - b
                    val length2 = dx * dx + dy * dy
                    val t = (((x - a) * dx + (y - b) * dy) / length2.coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
                    val rx = x - a - t * dx
                    val ry = y - b - t * dy
                    if (rx * rx + ry * ry <= pad * pad) return null
                    if ((b > y) != (d > y) && x < a + dx * (y - b) / dy) inside = !inside
                    a = c
                    b = d
                }
            }
            pos += 8 * n
        }
    }

    private fun lookup(data: ByteBuffer, lat: Double?, lon: Double?): String {
        if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) return "unknown"
        val x = lon * 1e6
        val y = lat * 1e6
        val pos = data.getInt(4 + 4 * cell(x, y))
        if (pos == 0) return "unknown"
        val municipal = data.getInt(0) == 0x504c5332
        var area: String? = null
        val names = arrayOfNulls<String>(3)
        var country: String? = null
        repeat(data.getInt(pos)) { i ->
            val start = data.getInt(pos + 4 + 4 * i)
            val size = data.getInt(start)
            val inside = contains(data, start + 4 + size, x, y) ?: return "ambiguous"
            if (inside) {
                val bytes = ByteArray(size)
                data.position(start + 4)
                data.get(bytes)
                val label = bytes.decodeToString()
                if (municipal) {
                    if (area != null && area != label) return "ambiguous"
                    area = label
                    return@repeat
                }
                val (level, code, name) = label.split('/', limit = 3)
                val j = level.toInt()
                if (country != null && country != code) return "ambiguous"
                if (names[j] != null && names[j] != name) return "ambiguous"
                country = code
                names[j] = name
            }
        }
        if (municipal) return area ?: "unknown"
        if (names[0] == null) return "unknown"
        names[0] = country
        return names.takeWhile { it != null }.joinToString("/")
    }

    private fun python(vararg args: String): List<String> {
        val script = File("tools/places_boundaries/test_places_boundaries.py")
        val path = if (script.exists()) script else File("..", script.path)
        val process = ProcessBuilder("python3", path.path, *args).redirectErrorStream(true).start()
        val lines = process.inputStream.bufferedReader().readLines()
        assertEquals(lines.joinToString("\n"), 0, process.waitFor())
        return lines
    }

    private fun mapped(file: File, municipal: Boolean = false): ByteBuffer {
        val start = System.nanoTime()
        val data = file.inputStream().channel.use {
            it.map(FileChannel.MapMode.READ_ONLY, 0, it.size())
        }
        println("host JVM map ns=${System.nanoTime() - start}")
        assertEquals(if (municipal) 0x504c5332 else 0x504c5331, data.getInt(0))
        return data
    }

    @Test
    fun municipalContainment() {
        val file = File.createTempFile("municipal", ".bin")
        try {
            val cases = python("--municipal", file.path).filter { it.contains('\t') }
            assertEquals(13, cases.size)
            val data = mapped(file, municipal = true)
            val probes = cases.map { row ->
                val (lat, lon, expected) = row.split('\t')
                Triple(lat.toDoubleOrNull(), lon.toDoubleOrNull(), expected)
            }
            benchmark(data, "synthetic municipal", probes)
        } finally {
            file.delete()
        }
    }

    @Test
    fun pythonRegressions() {
        python()
    }

    @Test
    fun offlineContainment() {
        val fixture = File.createTempFile("places", ".bin")
        try {
            python("--fixture", fixture.path)
            val data = mapped(fixture)
            assertEquals("BBB/Province/County", lookup(data, 1.5, 1.5))
            assertEquals("AAA", lookup(data, -3.5, -3.5))
            assertEquals("ambiguous", lookup(data, 1.5, 0.99995))
            assertEquals("ambiguous", lookup(data, 3.5, 3.5))
            assertEquals("unknown", lookup(data, 6.0, 6.0))
            benchmark(data, "synthetic", listOf(
                Triple(1.5, 1.5, "BBB/Province/County"),
                Triple(-3.5, -3.5, "AAA"),
                Triple(1.5, 0.99995, "ambiguous"),
                Triple(6.0, 6.0, "unknown"),
            ))
        } finally {
            fixture.delete()
        }
        val path = System.getenv("PLACES_INDEX") ?: return
        val scope = System.getenv("PLACES_SCOPE") ?: "NL,BE"
        println("PLACES_INDEX=$path PLACES_SCOPE=$scope")
        val municipal = scope == "municipal"
        val data = mapped(File(path), municipal)
        val failures = mutableListOf<String>()
        val cases = python("--parity", path, scope).map {
            val (lat, lon, pythonHit, id, expected) = it.split('\t')
            val actual = lookup(data, lat.toDouble(), lon.toDouble())
            val parts = actual.split('/', limit = 4)
            val answer = if (municipal && parts.size == 4) {
                "${parts[0]}/${parts[1]}/${parts[3]}"
            } else actual
            val row = "$id expected=$expected Python=$pythonHit Kotlin=$actual " +
                "parity=${actual == pythonHit} match=${answer == expected}"
            println(row)
            if (actual != pythonHit || (municipal && answer != expected)) failures.add(row)
            Triple(lat.toDouble(), lon.toDouble(), actual)
        }
        benchmark(data, scope, cases)
        assertEquals(failures.joinToString("\n"), 0, failures.size)
    }

    private fun benchmark(data: ByteBuffer, scope: String, cases: List<Triple<Double?, Double?, String>>) {
        for ((lat, lon, expected) in cases) assertEquals(expected, lookup(data, lat, lon))
        val times = LongArray(20_000) { i ->
            val (lat, lon, expected) = cases[i % cases.size]
            val start = System.nanoTime()
            val actual = lookup(data, lat, lon)
            val elapsed = System.nanoTime() - start
            assertEquals(expected, actual)
            elapsed
        }
        times.sort()
        val status = File("/proc/self/status")
        val peak = if (status.isFile) {
            status.useLines { lines -> lines.first { it.startsWith("VmHWM:") } }
        } else {
            "peak RSS unavailable without /proc/self/status"
        }
        println("$scope bytes=${data.capacity()} samples=${times.size} p50/p95/p99 ns " +
            "${times[10000]} ${times[19000]} ${times[19800]} $peak")
    }
}
