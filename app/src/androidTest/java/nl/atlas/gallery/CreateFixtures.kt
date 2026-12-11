package nl.atlas.gallery

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.net.Uri
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/**
 * #1596 CREATE-1 fixtures: [count] invented landscape scenes (sky gradient, sun,
 * two hill lines, a lake band), alternating 900×1200 and 1200×900, drawn here,
 * inserted into [PATH] dated three days ahead (top of Newest first) and deleted
 * afterwards together with every Collage/GIF the test saved. Synthetic only.
 */
internal class CreateFixtures(private val count: Int) : TestRule {
    val uris = mutableListOf<Uri>()
    val ids: List<Long> get() = uris.map { ContentUris.parseId(it) }
    lateinit var context: Context
        private set

    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            context = instrumentation.targetContext
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO).forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
            clearGalleryInventoryCacheForTest(context)
            // First open of the Collage page shows the swap hint again.
            context.getSharedPreferences("atlas_create", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("atlas_create_pending", Context.MODE_PRIVATE).edit().clear().commit()
            deleteFolder()
            try {
                insertAll()
                base.evaluate()
            } finally {
                nl.atlas.gallery.featurecreate.CreateTestHooks.freeBytesOverride = null
                nl.atlas.gallery.featurecreate.CreateTestHooks.holdAfterInsertMillis = 0L
                deleteFolder()
            }
        }
    }

    private fun deleteFolder() {
        runCatching {
            context.contentResolver.delete(
                MediaStore.setIncludePending(MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(PATH))
        }
        runCatching {
            context.contentResolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(PATH))
        }
    }

    /** Every row in [PATH], pending ones included, as name to (id, pending). */
    fun rows(): Map<String, Pair<Long, Boolean>> = buildMap {
        val bundle = android.os.Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(PATH))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.IS_PENDING), bundle, null)?.use {
            while (it.moveToNext()) put(it.getString(1), it.getLong(0) to (it.getInt(2) == 1))
        }
    }

    fun created(prefix: String): Map<String, Pair<Long, Boolean>> = rows().filterKeys { it.startsWith(prefix) }

    /** Size and modified time of each source, to prove Create never changes a source. */
    fun sourceStamps(): List<Pair<Long, Long>> = ids.map { id ->
        context.contentResolver.query(
            ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
            arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)
            ?.use { if (it.moveToFirst()) it.getLong(0) to it.getLong(1) else -1L to -1L } ?: (-1L to -1L)
    }

    fun bytesOf(id: Long): ByteArray = requireNotNull(context.contentResolver.openInputStream(
        ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id))).use { it.readBytes() }

    /** The fixtures as [MediaRecord]s, for the isolated page evidence. */
    fun records(): List<MediaRecord> = uris.mapIndexed { i, uri ->
        val landscape = i % 2 == 1
        MediaRecord(id = ContentUris.parseId(uri), uri = uri.toString(), name = "IMG_create$i.jpg",
            relativePath = PATH, sizeBytes = 0L, takenAtMillis = 0L, isVideo = false,
            widthPixels = if (landscape) 1200 else 900, heightPixels = if (landscape) 900 else 1200)
    }

    private fun insertAll() {
        val noon = java.time.LocalDate.now().plusDays(3).atTime(12, 0)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        repeat(count) { i ->
            val taken = noon - i * 60_000L
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "IMG_create$i.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, PATH)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = requireNotNull(context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) { "Could not create fixture $i" }
            uris += uri
            val bitmap = scene(i)
            try {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use {
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it))
                }
            } finally {
                bitmap.recycle()
            }
            context.contentResolver.update(uri, ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                put(MediaStore.Images.Media.DATE_TAKEN, taken)
            }, null, null)
        }
    }

    companion object {
        const val FOLDER = "ATLAS-Create-Fixture"
        const val PATH = "Pictures/$FOLDER/"

        private val skies = intArrayOf(0xFF7FB2E5.toInt(), 0xFFF2B37A.toInt(), 0xFF9AD0C2.toInt(),
            0xFFE59AA8.toInt(), 0xFFB9A7E8.toInt(), 0xFF8FC8EE.toInt())
        private val hills = intArrayOf(0xFF3E6B48.toInt(), 0xFF7A5A3A.toInt(), 0xFF2F5D62.toInt(),
            0xFF6B4E71.toInt(), 0xFF4F6D3A.toInt(), 0xFF35506B.toInt())

        /** A quiet landscape scene; colours and sun position vary with [i]. */
        fun scene(i: Int): Bitmap {
            val landscape = i % 2 == 1
            val w = if (landscape) 1200 else 900
            val h = if (landscape) 900 else 1200
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val sky = skies[i % skies.size]
            paint.shader = LinearGradient(0f, 0f, 0f, h * 0.6f, sky, 0xFFFDF6EC.toInt(), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            paint.shader = null
            paint.color = 0xFFFFF1C9.toInt()
            canvas.drawCircle(w * (0.2f + 0.12f * (i % 6)), h * (0.22f + 0.03f * (i % 3)), w * 0.07f, paint)
            fun ridge(top: Float, amp: Float, phase: Float, color: Int) {
                val path = Path().apply {
                    moveTo(0f, h.toFloat())
                    var x = 0f
                    while (x <= w) {
                        lineTo(x, h * top + amp * kotlin.math.sin((x / w) * 6.28f * 1.3f + phase))
                        x += 12f
                    }
                    lineTo(w.toFloat(), h.toFloat()); close()
                }
                paint.color = color
                canvas.drawPath(path, paint)
            }
            val hill = hills[i % hills.size]
            ridge(0.55f, h * 0.05f, i * 0.9f, (hill and 0x00FFFFFF) or 0x99000000.toInt())
            ridge(0.66f, h * 0.04f, i * 1.7f + 1f, hill)
            paint.color = (sky and 0x00FFFFFF) or 0xCC000000.toInt()
            canvas.drawRect(0f, h * 0.82f, w.toFloat(), h * 0.88f, paint)
            return bitmap
        }
    }
}
