package nl.atlas.gallery

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PRIV-3 (#1238): synthetic MediaStore fixtures for the external saved-task process-death driver
 * (scripts/ci/private_work_lifecycle.sh). Phases run only when the driver names one with
 * `-e atlasPrivPhase <seed|cleanup>`; in the normal suite every method is skipped.
 */
@RunWith(AndroidJUnit4::class)
class PrivateWorkProcessPhasesTest {
    private val folder = "Pictures/ATLAS-PRIV3-Driver/"
    private fun phase(name: String) {
        val given = InstrumentationRegistry.getArguments().getString("atlasPrivPhase")
        assumeTrue("external driver phase $name only", given == name)
    }

    @Test fun seed() {
        phase("seed")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        listOf(android.Manifest.permission.READ_MEDIA_IMAGES, android.Manifest.permission.READ_MEDIA_VIDEO).forEach {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
        }
        cleanupRows()
        repeat(2) { i ->
            val uri = requireNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "IMG_PRIV3_DRIVER_$i.png")
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                    put(MediaStore.MediaColumns.DATE_TAKEN, System.currentTimeMillis() - i * 86_400_000L)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                })) { "Could not create synthetic fixture" }
            val bitmap = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40 + i * 60, 120, 200)) }
            try {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { bitmap.recycle() }
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }
    }

    @Test fun cleanup() {
        phase("cleanup")
        cleanupRows()
    }

    private fun cleanupRows() {
        InstrumentationRegistry.getInstrumentation().targetContext.contentResolver.delete(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$folder%"))
    }
}
