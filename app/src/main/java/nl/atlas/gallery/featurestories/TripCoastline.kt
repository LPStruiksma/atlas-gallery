package nl.atlas.gallery.featurestories

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/*
 * TRIP-ROUTE (#1786): the offline coastline behind a route.
 *
 * Natural Earth 1:50m land (public domain, naturalearthdata.com), converted by
 * tools/maps/make_land_bin.py into assets/maps/ne_50m_land.bin (264 KB). It is
 * read once, lazily and off the main thread, the first time a route page
 * opens. Nothing is downloaded: there are no tiles, streets or place names.
 */

/** One land ring in 1e-4 degrees, with its bounding box for cheap culling. */
class CoastRing(
    val minLon: Double, val minLat: Double, val maxLon: Double, val maxLat: Double,
    /** Interleaved lon, lat pairs in degrees. */
    val points: FloatArray
) {
    val size: Int get() = points.size / 2
}

object TripCoastline {
    const val ASSET = "maps/ne_50m_land.bin"
    private const val MAGIC = 0x41544C31

    private val lock = Mutex()
    @Volatile private var cached: List<CoastRing>? = null

    /** The rings when already decoded in this process, else null; never blocks. */
    fun cachedOrNull(): List<CoastRing>? = cached

    /** The rings, decoded once per process. Throws the decoder's own error on a bad asset. */
    suspend fun load(context: Context): List<CoastRing> {
        cached?.let { return it }
        return lock.withLock {
            cached ?: withContext(Dispatchers.IO) {
                context.applicationContext.assets.open(ASSET).use { decode(it) }
            }.also { cached = it }
        }
    }

    /** Decode the ne_50m_land.bin format (see tools/maps/make_land_bin.py). */
    fun decode(input: InputStream): List<CoastRing> {
        val data = DataInputStream(input.buffered())
        val magic = data.readInt()
        if (magic != MAGIC) throw IOException("coastline asset: bad magic 0x" + Integer.toHexString(magic))
        val count = data.readInt()
        if (count !in 0..1_000_000) throw IOException("coastline asset: ring count $count")
        val rings = ArrayList<CoastRing>(count)
        repeat(count) { index ->
            val minLon = data.readInt() / 1e4; val minLat = data.readInt() / 1e4
            val maxLon = data.readInt() / 1e4; val maxLat = data.readInt() / 1e4
            val n = readVarint(data).toInt()
            if (n !in 1..10_000_000) throw IOException("coastline asset: ring $index has $n points")
            val pts = FloatArray(n * 2)
            var x = 0L; var y = 0L
            for (i in 0 until n) {
                x += unzigzag(readVarint(data)); y += unzigzag(readVarint(data))
                pts[2 * i] = (x / 1e4).toFloat(); pts[2 * i + 1] = (y / 1e4).toFloat()
            }
            rings += CoastRing(minLon, minLat, maxLon, maxLat, pts)
        }
        return rings
    }

    private fun readVarint(data: DataInputStream): Long {
        var shift = 0
        var result = 0L
        while (true) {
            val b = data.read()
            if (b < 0) throw EOFException("coastline asset: truncated varint")
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw IOException("coastline asset: varint too long")
        }
    }

    private fun unzigzag(n: Long): Long = (n ushr 1) xor -(n and 1)
}
