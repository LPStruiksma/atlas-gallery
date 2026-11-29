package nl.atlas.gallery

import android.content.ActivityNotFoundException
import nl.atlas.gallery.ViewerImageActionHandoff.Action
import nl.atlas.gallery.ViewerImageActionHandoff.Activation
import nl.atlas.gallery.ViewerImageActionHandoff.Eligibility
import nl.atlas.gallery.ViewerImageActionHandoff.Outcome
import nl.atlas.gallery.ViewerImageActionHandoff.Unsupported
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** SHARE-1BC-H (#1153): pure decisions only, with invented URIs and a fake provider. */
class ViewerImageActionHandoffTest {
    private val itemUri = "content://media/external/images/media/42"

    private fun still(uri: String = itemUri, id: Long = 42L, video: Boolean = false) =
        MediaRecord(id, uri, "Invented still", "DCIM/TEST/", 1L, 0L, video)

    private class FakeProvider(
        var type: String? = "image/jpeg",
        var readable: Boolean = true,
        var typeError: RuntimeException? = null,
        var readError: RuntimeException? = null
    ) : ViewerImageActionHandoff.Provider {
        val typeCalls = mutableListOf<String>()
        val readCalls = mutableListOf<String>()
        override fun typeOf(uri: String): String? {
            typeCalls += uri
            typeError?.let { throw it }
            return type
        }
        override fun canRead(uri: String): Boolean {
            readCalls += uri
            readError?.let { throw it }
            return readable
        }
    }

    private fun eligible(action: Action, provider: FakeProvider, item: MediaRecord = still()) =
        (ViewerImageActionHandoff.eligibility(action, ViewerAccess.LIBRARY, item, provider)
            as Eligibility.Eligible).selection

    @Test fun eachAllowlistIsExactlyTheSixConcreteStillTypes() {
        val expected = setOf(
            "image/jpeg", "image/png", "image/webp", "image/heif", "image/heic", "image/avif"
        )
        assertEquals(expected, ViewerImageActionHandoff.WALLPAPER_MIME_TYPES)
        assertEquals(expected, ViewerImageActionHandoff.CLIPBOARD_MIME_TYPES)
    }

    @Test fun allowedTypeIsEligibleForBothActionsIndependently() {
        for (type in ViewerImageActionHandoff.WALLPAPER_MIME_TYPES) {
            for (action in Action.values()) {
                val provider = FakeProvider(type = type)
                val selection = eligible(action, provider)
                assertEquals(action, selection.action)
                assertEquals(type, selection.mimeType)
                assertEquals(itemUri, selection.uri)
                assertEquals(42L, selection.mediaId)
                assertEquals(listOf(itemUri), provider.typeCalls)
                assertEquals(listOf(itemUri), provider.readCalls)
            }
        }
    }

    @Test fun nullWildcardNonImageOffListAndMalformedTypesAreUnsupported() {
        listOf(
            null, "", "image/*", "*/*", "video/mp4", "image/x-foo", "image/gif",
            "IMAGE/JPEG", "image/jpeg; q=1", " image/jpeg", "image/jpeg ", "image/", "jpeg"
        ).forEach { type ->
            for (action in Action.values()) {
                val result = ViewerImageActionHandoff.eligibility(
                    action, ViewerAccess.LIBRARY, still(), FakeProvider(type = type)
                )
                assertEquals("$action $type", Eligibility.Refused(Unsupported.TYPE), result)
            }
        }
    }

    @Test fun nonLibraryAccessAndMissingItemAreRefusedWithoutAnyProviderCall() {
        listOf(ViewerAccess.EXTERNAL, ViewerAccess.SECURE, null).forEach { access ->
            val provider = FakeProvider()
            val result = ViewerImageActionHandoff.eligibility(
                Action.WALLPAPER, access, still(), provider
            )
            assertEquals(Eligibility.Refused(Unsupported.ACCESS), result)
            assertTrue(provider.typeCalls.isEmpty() && provider.readCalls.isEmpty())
        }
        val provider = FakeProvider()
        assertEquals(
            Eligibility.Refused(Unsupported.ACCESS),
            ViewerImageActionHandoff.eligibility(Action.CLIPBOARD, ViewerAccess.LIBRARY, null, provider)
        )
        assertTrue(provider.typeCalls.isEmpty() && provider.readCalls.isEmpty())
    }

    @Test fun videoIsNeverEligibleWhateverTheProviderSays() {
        val provider = FakeProvider(type = "image/jpeg")
        listOf(
            still(uri = "content://media/external/video/media/42", video = true),
            still(video = true)
        ).forEach { video ->
            for (action in Action.values()) {
                assertEquals(
                    Eligibility.Refused(Unsupported.VIDEO),
                    ViewerImageActionHandoff.eligibility(action, ViewerAccess.LIBRARY, video, provider)
                )
            }
        }
        assertTrue(provider.typeCalls.isEmpty() && provider.readCalls.isEmpty())
    }

    @Test fun onlyASingleMediaStoreImageRowMatchingTheRecordIsAccepted() {
        assertTrue(ViewerImageActionHandoff.isSingleMediaStoreImage(itemUri, 42L))
        assertTrue(ViewerImageActionHandoff.isSingleMediaStoreImage(
            "content://media/external_primary/images/media/42", 42L))
        assertTrue(ViewerImageActionHandoff.isSingleMediaStoreImage(
            "content://media/1a2b-3c4d/images/media/42", 42L))
        listOf(
            "file:///sdcard/DCIM/private.jpg",
            "/storage/emulated/0/Pictures/private.jpg",
            "https://example.org/photo.jpg",
            "content://com.example.documents/image/42",
            "content://com.android.externalstorage.documents/document/primary%3A42",
            "content://media",
            "content://media/external/images/media",
            "content://media/external/images/media/",
            "content://media/external/images/media/not-an-id",
            "content://media/external/images/media/-42",
            "content://media/external/images/media/042",
            "content://media/external/images/media/0",
            "content://media/external/images/media/42/thumbnail",
            "content://media/external/images/media/42?limit=1",
            "content://media/external/images/media/42#x",
            "content://media/external/video/media/42",
            "content://media/external/file/42",
            "content://media/external/images/thumbnails/42",
            "content://0@media/external/images/media/42",
            "content://media:1/external/images/media/42",
            "CONTENT://media/external/images/media/42",
            "content://media/External/images/media/42",
            "content://media/external/images/media/99999999999999999999",
            "content://media/external/images/media/43"
        ).forEach { uri ->
            assertFalse(uri, ViewerImageActionHandoff.isSingleMediaStoreImage(uri, 42L))
            val provider = FakeProvider()
            assertEquals(
                uri, Eligibility.Refused(Unsupported.URI),
                ViewerImageActionHandoff.eligibility(
                    Action.WALLPAPER, ViewerAccess.LIBRARY, still(uri = uri), provider
                )
            )
            assertTrue(provider.typeCalls.isEmpty() && provider.readCalls.isEmpty())
        }
    }

    @Test fun deniedOrFailedReadAndTypeLookupFailureAreUnreadable() {
        listOf(
            FakeProvider(readable = false),
            FakeProvider(readError = SecurityException("denied")),
            FakeProvider(readError = IllegalStateException("provider gone")),
            FakeProvider(typeError = SecurityException("denied")),
            FakeProvider(typeError = IllegalArgumentException("unknown uri"))
        ).forEach { provider ->
            for (action in Action.values()) {
                assertEquals(
                    Eligibility.Unreadable,
                    ViewerImageActionHandoff.eligibility(action, ViewerAccess.LIBRARY, still(), provider)
                )
            }
        }
    }

    @Test fun eachActionIsDecidedOnItsOwn() {
        val provider = FakeProvider()
        val wallpaper = eligible(Action.WALLPAPER, provider)
        val clipboard = eligible(Action.CLIPBOARD, provider)
        // A selection for one action never activates the other.
        assertEquals(
            Activation.Stop(Outcome.UNSUPPORTED),
            ViewerImageActionHandoff.revalidate(
                wallpaper, Action.CLIPBOARD, ViewerAccess.LIBRARY, still(), provider)
        )
        assertEquals(
            Activation.Stop(Outcome.UNSUPPORTED),
            ViewerImageActionHandoff.revalidate(
                clipboard, Action.WALLPAPER, ViewerAccess.LIBRARY, still(), provider)
        )
    }

    @Test fun activationReReadsTheExactUriAndReturnsTheSelectedPair() {
        val provider = FakeProvider(type = "image/heic")
        val selection = eligible(Action.WALLPAPER, provider)
        provider.typeCalls.clear(); provider.readCalls.clear()
        assertEquals(
            Activation.Ready(itemUri, "image/heic"),
            ViewerImageActionHandoff.revalidate(
                selection, Action.WALLPAPER, ViewerAccess.LIBRARY, still(), provider)
        )
        assertEquals(listOf(itemUri), provider.typeCalls)
        assertEquals(listOf(itemUri), provider.readCalls)
    }

    @Test fun differentItemOrAccessIsStaleWithoutAnyProviderCall() {
        val provider = FakeProvider()
        val selection = eligible(Action.CLIPBOARD, provider)
        provider.typeCalls.clear(); provider.readCalls.clear()
        listOf(
            ViewerAccess.LIBRARY to still(uri = "content://media/external/images/media/43", id = 43L),
            ViewerAccess.LIBRARY to still(uri = "content://media/external_primary/images/media/42"),
            ViewerAccess.LIBRARY to null,
            ViewerAccess.EXTERNAL to still(),
            ViewerAccess.SECURE to still(),
            null to still()
        ).forEach { (access, item) ->
            assertEquals(
                Activation.Stop(Outcome.STALE),
                ViewerImageActionHandoff.revalidate(selection, Action.CLIPBOARD, access, item, provider)
            )
        }
        assertTrue(provider.typeCalls.isEmpty() && provider.readCalls.isEmpty())
    }

    @Test fun changedTypeAtActivationIsUnsupportedEvenWhenStillAllowed() {
        val provider = FakeProvider(type = "image/jpeg")
        val selection = eligible(Action.WALLPAPER, provider)
        for (now in listOf("image/png", "image/*", null, "video/mp4", "image/x-foo")) {
            provider.type = now
            assertEquals(
                "$now", Activation.Stop(Outcome.UNSUPPORTED),
                ViewerImageActionHandoff.revalidate(
                    selection, Action.WALLPAPER, ViewerAccess.LIBRARY, still(), provider)
            )
        }
    }

    @Test fun revokedReadAtActivationIsUnreadable() {
        val provider = FakeProvider()
        val selection = eligible(Action.CLIPBOARD, provider)
        provider.readError = SecurityException("revoked")
        assertEquals(
            Activation.Stop(Outcome.UNREADABLE),
            ViewerImageActionHandoff.revalidate(
                selection, Action.CLIPBOARD, ViewerAccess.LIBRARY, still(), provider)
        )
    }

    @Test fun sameRowTurnedVideoAtActivationIsUnsupported() {
        val provider = FakeProvider()
        val selection = eligible(Action.WALLPAPER, provider)
        assertEquals(
            Activation.Stop(Outcome.UNSUPPORTED),
            ViewerImageActionHandoff.revalidate(
                selection, Action.WALLPAPER, ViewerAccess.LIBRARY, still(video = true), provider)
        )
    }

    @Test fun directLaunchFailuresMapToTypedOutcomes() {
        assertEquals(Outcome.MISSING_HANDLER,
            ViewerImageActionHandoff.launchFailure(ActivityNotFoundException()))
        assertEquals(Outcome.UNREADABLE,
            ViewerImageActionHandoff.launchFailure(SecurityException()))
    }

    @Test fun deniedOrStaleActivationNeverReachesThePlatform() {
        val provider = FakeProvider()
        val wallpaper = eligible(Action.WALLPAPER, provider)
        val clipboard = eligible(Action.CLIPBOARD, provider)
        var starts = 0
        var writes = 0
        val other = still(uri = "content://media/external/images/media/43", id = 43L)
        assertEquals(Outcome.STALE, ViewerImageActionHandoff.launchWallpaper(
            wallpaper, ViewerAccess.LIBRARY, other, provider) { starts++ })
        assertEquals(Outcome.STALE, ViewerImageActionHandoff.copyToClipboard(
            clipboard, ViewerAccess.LIBRARY, other, provider, { writes++ }, markSensitive = true))
        provider.type = "image/*"
        assertEquals(Outcome.UNSUPPORTED, ViewerImageActionHandoff.launchWallpaper(
            wallpaper, ViewerAccess.LIBRARY, still(), provider) { starts++ })
        assertEquals(Outcome.UNSUPPORTED, ViewerImageActionHandoff.copyToClipboard(
            clipboard, ViewerAccess.LIBRARY, still(), provider, { writes++ }, markSensitive = true))
        provider.type = "image/jpeg"; provider.readable = false
        assertEquals(Outcome.UNREADABLE, ViewerImageActionHandoff.launchWallpaper(
            wallpaper, ViewerAccess.LIBRARY, still(), provider) { starts++ })
        assertEquals(Outcome.UNREADABLE, ViewerImageActionHandoff.copyToClipboard(
            clipboard, ViewerAccess.LIBRARY, still(), provider, { writes++ }, markSensitive = true))
        assertEquals(0, starts)
        assertEquals(0, writes)
    }

    @Test fun missingClipboardServiceIsAPreWriteRefusal() {
        val provider = FakeProvider()
        val clipboard = eligible(Action.CLIPBOARD, provider)
        assertEquals(Outcome.CLIPBOARD_UNAVAILABLE, ViewerImageActionHandoff.copyToClipboard(
            clipboard, ViewerAccess.LIBRARY, still(), provider, null, markSensitive = false))
    }

    /** Source guard: no handler lookup, chooser, target app, broad grant, log or clipboard read. */
    @Test fun sourceHasNoChooserLookupBroadGrantLogOrClipboardRead() {
        val root = listOf("src/main/java", "app/src/main/java").first { File(it).exists() }
        val source = File(root, "nl/atlas/gallery/ViewerImageActionHandoff.kt").readText()
        listOf(
            "createChooser", "queryIntentActivities", "resolveActivity", "setPackage",
            "setComponent", "component =", "`package`", "FLAG_GRANT_WRITE_URI_PERMISSION",
            "FLAG_GRANT_PERSISTABLE_URI_PERMISSION", "FLAG_GRANT_PREFIX_URI_PERMISSION",
            "takePersistableUriPermission", "grantUriPermission", "FLAG_ACTIVITY_NEW_TASK",
            "Log.", "println", "getPrimaryClip", "primaryClip", "clearPrimaryClip",
            "MediaStore.Images.Media.getBitmap", "decodeStream", "Bitmap", "_data"
        ).forEach { forbidden ->
            assertFalse("must not use $forbidden", source.contains(forbidden))
        }
    }
}
