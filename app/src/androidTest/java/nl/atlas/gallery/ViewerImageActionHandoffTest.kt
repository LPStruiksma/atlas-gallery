package nl.atlas.gallery

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.ViewerImageActionHandoff.Action
import nl.atlas.gallery.ViewerImageActionHandoff.Eligibility
import nl.atlas.gallery.ViewerImageActionHandoff.Outcome
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * SHARE-1BC-H (#1153): real ContentResolver on one synthetic PNG this test
 * inserts and deletes. The launcher and clipboard writer are injected, so no
 * activity starts and the device clipboard is never touched or read.
 */
@RunWith(AndroidJUnit4::class)
class ViewerImageActionHandoffTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val provider = ViewerImageActionHandoff.ResolverProvider(resolver)
    private lateinit var uri: Uri
    private lateinit var item: MediaRecord
    private var deleted = false

    @Before fun insertSyntheticStill() {
        uri = requireNotNull(resolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "ATLAS_1153_SYNTHETIC.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ATLAS-1153-Test/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        ))
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(40, 90, 160))
            resolver.openOutputStream(uri)!!.use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
        resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null)
        item = MediaRecord(
            ContentUris.parseId(uri), uri.toString(), "ATLAS_1153_SYNTHETIC.png",
            "Pictures/ATLAS-1153-Test/", 1L, 0L, false
        )
    }

    // API 35 throws SecurityException ("no access") on deleting a row that is
    // already gone, so delete only what this test still owns.
    @After fun deleteSyntheticStill() {
        if (!deleted) resolver.delete(uri, null, null)
    }

    private fun select(action: Action): ViewerImageActionHandoff.Selection {
        val result = ViewerImageActionHandoff.eligibility(action, ViewerAccess.LIBRARY, item, provider)
        assertTrue("$action: $result", result is Eligibility.Eligible)
        return (result as Eligibility.Eligible).selection
    }

    @Test fun providerTypeOfTheExactUriMakesBothActionsEligibleIndependently() {
        assertEquals("image/png", resolver.getType(uri))
        for (action in Action.values()) {
            val selection = select(action)
            assertEquals("image/png", selection.mimeType)
            assertEquals(uri.toString(), selection.uri)
        }
        for (access in listOf(ViewerAccess.EXTERNAL, ViewerAccess.SECURE)) {
            for (action in Action.values()) {
                assertFalse(ViewerImageActionHandoff.eligibility(action, access, item, provider)
                    is Eligibility.Eligible)
            }
        }
    }

    @Test fun wallpaperLaunchesOneDirectAttachDataWithExactUriTypeAndReadGrantOnly() {
        val selection = select(Action.WALLPAPER)
        val started = mutableListOf<Intent>()
        val outcome = ViewerImageActionHandoff.launchWallpaper(
            selection, ViewerAccess.LIBRARY, item, provider
        ) { started += it }
        assertEquals(Outcome.STARTED_UNCONFIRMED, outcome)
        assertEquals(1, started.size)
        val intent = started.single()
        assertEquals(Intent.ACTION_ATTACH_DATA, intent.action)
        assertNotEquals(Intent.ACTION_CHOOSER, intent.action)
        assertFalse(intent.hasExtra(Intent.EXTRA_INTENT))
        assertEquals(uri, intent.data)
        assertEquals("image/png", intent.type)
        assertNull(intent.component)
        assertNull(intent.`package`)
        assertNull(intent.selector)
        val clip = intent.clipData!!
        assertEquals(1, clip.itemCount)
        assertEquals(uri, clip.getItemAt(0).uri)
        assertEquals(1, clip.description.mimeTypeCount)
        assertEquals("image/png", clip.description.getMimeType(0))
        assertNotEquals(0, intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        assertEquals(0, intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test fun directLaunchExceptionsMapToMissingHandlerAndUnreadable() {
        val selection = select(Action.WALLPAPER)
        var calls = 0
        assertEquals(Outcome.MISSING_HANDLER, ViewerImageActionHandoff.launchWallpaper(
            selection, ViewerAccess.LIBRARY, item, provider
        ) { calls++; throw ActivityNotFoundException("injected") })
        assertEquals(Outcome.UNREADABLE, ViewerImageActionHandoff.launchWallpaper(
            selection, ViewerAccess.LIBRARY, item, provider
        ) { calls++; throw SecurityException("injected") })
        assertEquals(2, calls)
    }

    @Test fun clipboardWritesOneUriWithTheConcreteTypeAndNoGrantFlag() {
        val selection = select(Action.CLIPBOARD)
        val written = mutableListOf<ClipData>()
        val sensitive = Build.VERSION.SDK_INT >= 33
        assertEquals(Outcome.COPIED, ViewerImageActionHandoff.copyToClipboard(
            selection, ViewerAccess.LIBRARY, item, provider, { written += it }, sensitive
        ))
        assertEquals(1, written.size)
        val clip = written.single()
        assertEquals(1, clip.itemCount)
        assertEquals(uri, clip.getItemAt(0).uri)
        assertNull(clip.getItemAt(0).intent)
        assertEquals(1, clip.description.mimeTypeCount)
        assertEquals("image/png", clip.description.getMimeType(0))
        if (sensitive) {
            assertEquals(ClipDescription.EXTRA_IS_SENSITIVE, ViewerImageActionHandoff.SENSITIVE_EXTRA)
            assertTrue(clip.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        } else {
            assertNull(clip.description.extras)
        }
    }

    @Test fun clipboardServiceFailureIsUnconfirmedAndNeverRetried() {
        val selection = select(Action.CLIPBOARD)
        var writes = 0
        assertEquals(Outcome.CLIPBOARD_UNCONFIRMED, ViewerImageActionHandoff.copyToClipboard(
            selection, ViewerAccess.LIBRARY, item, provider,
            { writes++; throw IllegalStateException("injected service failure") }, false
        ))
        assertEquals(1, writes)
        assertEquals(Outcome.CLIPBOARD_UNAVAILABLE, ViewerImageActionHandoff.copyToClipboard(
            selection, ViewerAccess.LIBRARY, item, provider, null, false
        ))
    }

    @Test fun deletedRowAfterEligibilityIsUnreadableAndNothingRuns() {
        val wallpaper = select(Action.WALLPAPER)
        val clipboard = select(Action.CLIPBOARD)
        assertEquals(1, resolver.delete(uri, null, null))
        deleted = true
        var calls = 0
        assertEquals(Outcome.UNREADABLE, ViewerImageActionHandoff.launchWallpaper(
            wallpaper, ViewerAccess.LIBRARY, item, provider
        ) { calls++ })
        assertEquals(Outcome.UNREADABLE, ViewerImageActionHandoff.copyToClipboard(
            clipboard, ViewerAccess.LIBRARY, item, provider, { calls++ }, false
        ))
        assertEquals(0, calls)
    }

    @Test fun unknownRowIsUnreadableAndSwitchedItemIsStale() {
        val missingId = Long.MAX_VALUE / 2
        val missing = MediaRecord(
            missingId, "content://media/external/images/media/$missingId", "missing",
            "Pictures/ATLAS-1153-Test/", 1L, 0L, false
        )
        for (action in Action.values()) {
            assertEquals(Eligibility.Unreadable, ViewerImageActionHandoff.eligibility(
                action, ViewerAccess.LIBRARY, missing, provider))
        }
        val selection = select(Action.WALLPAPER)
        var calls = 0
        assertEquals(Outcome.STALE, ViewerImageActionHandoff.launchWallpaper(
            selection, ViewerAccess.LIBRARY, missing, provider
        ) { calls++ })
        assertEquals(0, calls)
    }
}
