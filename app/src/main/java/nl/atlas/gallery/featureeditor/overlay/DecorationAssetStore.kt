package nl.atlas.gallery.featureeditor.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Log
import nl.atlas.gallery.featureeditor.engine.isContentHash
import nl.atlas.gallery.featureeditor.render.EditorAssets
import java.io.File
import java.io.IOException
import kotlin.math.cos
import kotlin.math.sin

private const val STORE_LOG_TAG = "AtlasStickers"

/** One sticker the Decorate panel offers: pixels in the store under [sha256]. */
data class StoredSticker(val sha256: String, val label: String, val aspect: Double, val atlas: Boolean)

/**
 * EDIT-16 (#917): the content-addressed store sticker layers point into (EDIT-9 keeps only the
 * SHA-256 in the recipe). App-private files, `<sha256>.png`, written once and verified on every
 * read, so a saved recipe reopens with the same pixels and an export never draws a substitute.
 * `catalogue.tsv` lists what the Sticker tool offers: the Atlas set and the user's own images.
 */
class DecorationAssetStore(private val dir: File) {
    private val cache = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 12
    }
    private val catalogueFile get() = File(dir, "catalogue.tsv")

    @Synchronized
    fun put(sticker: EncodedSticker): String {
        require(isContentHash(sticker.sha256)) { "Sticker hash is not a SHA-256: ${sticker.sha256}" }
        val target = File(dir, "${sticker.sha256}.png")
        if (target.isFile && StickerAssets.sha256(target.readBytes()) == sticker.sha256) return sticker.sha256
        dir.mkdirs()
        val tmp = File(dir, "${sticker.sha256}.png.tmp")
        tmp.writeBytes(sticker.pngBytes)
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("Could not store sticker ${sticker.sha256} in $dir")
        }
        return sticker.sha256
    }

    /** Verified pixels for [sha256]; null when absent or when the file no longer matches its hash. */
    @Synchronized
    fun bitmap(sha256: String): Bitmap? {
        if (!isContentHash(sha256)) return null
        cache[sha256]?.takeIf { !it.isRecycled }?.let { return it }
        val file = File(dir, "$sha256.png")
        if (!file.isFile) return null
        return try {
            StickerAssets.decodeVerified(file.readBytes(), sha256).also { cache[sha256] = it }
        } catch (e: IOException) {
            Log.w(STORE_LOG_TAG, "sticker $sha256 unreadable at $file", e); null
        } catch (e: IllegalArgumentException) {
            Log.w(STORE_LOG_TAG, "sticker $sha256 failed verification at $file", e); null
        }
    }

    @Synchronized
    fun catalogue(): List<StoredSticker> {
        val file = catalogueFile
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 4 || !isContentHash(parts[0])) {
                if (line.isNotBlank()) Log.w(STORE_LOG_TAG, "catalogue line skipped: \"$line\"")
                return@mapNotNull null
            }
            StoredSticker(parts[0], parts[1], parts[2].toDoubleOrNull() ?: 1.0, parts[3] == "atlas")
        }.filter { File(dir, "${it.sha256}.png").isFile }.distinctBy { it.sha256 }
    }

    /** Stores [bitmap] and lists it first among the user's stickers; returns the entry. */
    @Synchronized
    fun addUserSticker(bitmap: Bitmap, label: String): StoredSticker {
        val sha = put(StickerAssets.fromBitmap(bitmap))
        val entry = StoredSticker(sha, label.replace('\t', ' ').replace('\n', ' '),
            bitmap.width.toDouble() / bitmap.height, atlas = false)
        writeCatalogue(listOf(entry) + catalogue().filter { it.sha256 != sha })
        return entry
    }

    /** Draws and stores the Atlas sticker set once; later calls only fill in what is missing. */
    @Synchronized
    fun ensureAtlasSet(): List<StoredSticker> {
        val current = catalogue()
        val have = current.filter { it.atlas }.map { it.label }.toSet()
        val missing = AtlasStickers.all.filter { it.label !in have }
        if (missing.isEmpty()) return current
        val added = missing.map { art ->
            val bitmap = art.draw()
            try {
                StoredSticker(put(StickerAssets.fromBitmap(bitmap)), art.label, 1.0, atlas = true)
            } finally {
                bitmap.recycle()
            }
        }
        val all = current.filter { !it.atlas } + current.filter { it.atlas } + added
        writeCatalogue(all)
        return all
    }

    private fun writeCatalogue(entries: List<StoredSticker>) {
        dir.mkdirs()
        val tmp = File(dir, "catalogue.tsv.tmp")
        tmp.writeText(entries.joinToString("\n") {
            "${it.sha256}\t${it.label}\t${it.aspect}\t${if (it.atlas) "atlas" else "user"}"
        })
        if (!tmp.renameTo(catalogueFile)) throw IOException("Could not write sticker catalogue in $dir")
    }

    /**
     * [looks] (LUTs and anything else it resolves) with this store's sticker pixels added, for
     * [nl.atlas.gallery.featureeditor.render.PlanRenderer]: a hash the store holds wins, any other
     * hash still goes to [looks].
     */
    fun withLooks(looks: EditorAssets): EditorAssets = object : EditorAssets by looks {
        override fun bitmap(contentHash: String): Bitmap? =
            this@DecorationAssetStore.bitmap(contentHash) ?: looks.bitmap(contentHash)
    }
}

/** Atlas-drawn stickers (original vector art, no third-party assets), 512 px with transparency. */
internal object AtlasStickers {
    class Art(val label: String, val draw: () -> Bitmap)

    private const val SIZE = 512

    private fun canvas(block: (Canvas, Paint) -> Unit): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        block(Canvas(bitmap), paint)
        return bitmap
    }

    private fun outlined(c: Canvas, p: Paint, path: Path, fill: Int) {
        p.style = Paint.Style.FILL; p.color = fill; c.drawPath(path, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 18f; p.strokeJoin = Paint.Join.ROUND; p.color = Color.WHITE
        c.drawPath(path, p)
    }

    private fun star(points: Int, outer: Float, inner: Float, cx: Float = 256f, cy: Float = 256f) = Path().apply {
        for (i in 0 until points * 2) {
            val r = if (i % 2 == 0) outer else inner
            val a = Math.PI * i / points - Math.PI / 2
            val x = cx + (r * cos(a)).toFloat(); val y = cy + (r * sin(a)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    val all = listOf(
        Art("Heart") {
            canvas { c, p ->
                val path = Path().apply {
                    moveTo(256f, 440f)
                    cubicTo(60f, 310f, 40f, 170f, 140f, 110f)
                    cubicTo(200f, 76f, 246f, 110f, 256f, 160f)
                    cubicTo(266f, 110f, 312f, 76f, 372f, 110f)
                    cubicTo(472f, 170f, 452f, 310f, 256f, 440f)
                    close()
                }
                outlined(c, p, path, Color.rgb(0xE0, 0x3A, 0x5C))
            }
        },
        Art("Star") { canvas { c, p -> outlined(c, p, star(5, 220f, 92f), Color.rgb(0xF5, 0xC2, 0x2E)) } },
        Art("Sun") {
            canvas { c, p ->
                outlined(c, p, star(12, 236f, 170f), Color.rgb(0xF7, 0x9A, 0x1E))
                outlined(c, p, Path().apply { addCircle(256f, 256f, 130f, Path.Direction.CW) }, Color.rgb(0xFC, 0xD3, 0x4D))
            }
        },
        Art("Sparkle") {
            canvas { c, p ->
                outlined(c, p, star(4, 200f, 46f, 220f, 280f), Color.rgb(0x7F, 0xC8, 0xF8))
                outlined(c, p, star(4, 90f, 22f, 400f, 120f), Color.rgb(0xB9, 0xE3, 0xFF))
            }
        },
        Art("Speech bubble") {
            canvas { c, p ->
                val path = Path().apply {
                    addRoundRect(RectF(40f, 60f, 472f, 360f), 90f, 90f, Path.Direction.CW)
                    moveTo(150f, 340f); lineTo(110f, 470f); lineTo(250f, 350f); close()
                }
                outlined(c, p, path, Color.rgb(0x31, 0x4C, 0xD6))
            }
        },
        Art("Arrow") {
            canvas { c, p ->
                val path = Path().apply {
                    moveTo(40f, 210f); lineTo(300f, 210f); lineTo(300f, 110f); lineTo(470f, 256f)
                    lineTo(300f, 402f); lineTo(300f, 302f); lineTo(40f, 302f); close()
                }
                outlined(c, p, path, Color.rgb(0x2E, 0xA0, 0x6B))
            }
        },
    )
}
