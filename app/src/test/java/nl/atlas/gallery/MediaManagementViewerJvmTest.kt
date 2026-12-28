package nl.atlas.gallery

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import java.time.Duration
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * #1648: Delete under an open photo when Android doesn't ask. The next photo is there at once, under
 * the same finger. The clock stands still between the test's own steps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class MediaManagementViewerJvmTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var android = MediaManagementState.ON
    private var items by mutableStateOf(List(4) { i ->
        MediaRecord(i + 1L, "content://media/external/images/media/${i + 1}", "IMG_1648_$i.jpg", "DCIM/ATLAS-SYNTHETIC/",
            4_200_000L, 1_790_000_000_000L - i, isVideo = false, widthPixels = 40, heightPixels = 60)
    })
    private var open by mutableStateOf(items.first().uri)
    private val asked get() = Media.asked.toList()

    /** Answers MediaStore's trash request, as Android does before anything is on screen. */
    private class Media : ContentProvider() {
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            if (method != "create_trash_request") return null
            val photos = checkNotNull(extras?.getParcelable("clip_data", ClipData::class.java))
            asked += ContentUris.parseId(photos.getItemAt(0).uri)
            return Bundle().apply { putParcelable("result", PendingIntent.getActivity(context, asked.size,
                Intent("nl.atlas.test.DIALOG"), PendingIntent.FLAG_IMMUTABLE)) }
        }
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
        override fun getType(uri: Uri) = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
        companion object { val asked = mutableListOf<Long>() }
    }

    @Before fun viewer() {
        Media.asked.clear()
        Robolectric.buildContentProvider(Media::class.java).create(ProviderInfo().apply {
            authority = MediaStore.AUTHORITY
            grantUriPermissions = true
        })
        val media = MediaManagement({ android }, {}, MediaManagementOffer(object : MediaManagementOfferStore {
            override var yeses = 0
            override var used = false
        }))
        rule.setContent {
            AtlasGalleryTheme(dark = true) {
                CompositionLocalProvider(LocalMediaManagement provides media,
                    LocalViewerDimensionsReader provides ViewerDimensionsReader { _, _ -> null },
                    LocalViewerMetadataReader provides ViewerMetadataReader { _, _ -> null },
                    LocalAiEditDetailsReader provides AiEditDetailsReader { _, _ -> null }) {
                    GalleryViewer(items, open, onTrashed = { gone ->
                        val at = items.indexOf(gone)
                        items = items - gone
                        open = items[at.coerceAtMost(items.lastIndex)].uri
                    }, onBack = {})
                }
            }
        }
        rule.waitForIdle()
    }

    private fun delete() {
        rule.onNodeWithTag("atlas-viewer-trash").performClick()
        rule.waitForIdle()
    }

    private fun androidAnswers(result: Int = Activity.RESULT_OK) {
        rule.runOnUiThread {
            val request = shadowOf(rule.activity).lastIntentSenderRequest
            shadowOf(rule.activity).callOnActivityResult(request.requestCode, result, null)
        }
        rule.waitForIdle()
    }

    @Test fun aSecondTapDoesNotTakeThePhotoThatCameInItsPlace() {
        delete()
        androidAnswers()
        assertEquals("the next photo is open", listOf(2L, 3L, 4L), items.map { it.id })
        delete()
        assertEquals("one tap too many", listOf(1L), asked)
        ShadowSystemClock.advanceBy(Duration.ofMillis(ViewConfiguration.getDoubleTapTimeout().toLong()))
        delete()
        assertEquals("a tap for the photo that is there", listOf(1L, 2L), asked)
    }

    @Test fun aPhotoThatStayedCanBeDeletedAgainAtOnce() {
        delete()
        androidAnswers(Activity.RESULT_CANCELED)
        delete()
        assertEquals(listOf(1L, 1L), asked)
    }

    @Test fun whileAndroidAsksEveryTapIsAQuestion() {
        android = MediaManagementState.OFF
        delete()
        androidAnswers()
        delete()
        assertEquals(listOf(1L, 2L), asked)
    }
}
