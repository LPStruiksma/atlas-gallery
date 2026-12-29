package nl.atlas.gallery.featureintents

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The rows around a photo that another app opened, from a made-up folder of three. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExternalNeighboursTest {
    /** Without it, nothing that is remembered about a neighbour would notice an edit. */
    @Test fun neighboursBringTheirDateOfChange() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        Robolectric.buildContentProvider(Folder::class.java).create(MediaStore.AUTHORITY)
        val opened = externalRecord(ExternalItemProbeResult.Readable("content://media/external/images/media/2",
            ExternalMediaKind.IMAGE, "IMG_2.jpg", 5L))
        val items = ExternalNeighbours.load(app,
            ExternalEntry.Viewer(opened.uri, ExternalViewKind.VIEW, "image/jpeg"), opened)!!
        assertEquals(listOf("IMG_3.jpg" to 1_700_000_003L, "IMG_2.jpg" to 0L, "IMG_1.jpg" to 1_700_000_001L),
            items.map { it.name to it.modifiedAtSeconds })
    }

    class Folder : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor =
            MatrixCursor(columns!!).apply {
                for (id in 1L..3L) addRow(columns.map { column ->
                    when (column) {
                        MediaStore.MediaColumns._ID -> id
                        MediaStore.MediaColumns.BUCKET_ID -> 7L
                        MediaStore.MediaColumns.DISPLAY_NAME -> "IMG_$id.jpg"
                        MediaStore.MediaColumns.RELATIVE_PATH -> "Pictures/ATLAS-SYNTHETIC/"
                        MediaStore.MediaColumns.SIZE -> 5L
                        MediaStore.MediaColumns.DATE_MODIFIED -> 1_700_000_000L + id
                        "datetaken" -> 1_600_000_000_000L + id
                        else -> null
                    }
                })
            }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    }
}
