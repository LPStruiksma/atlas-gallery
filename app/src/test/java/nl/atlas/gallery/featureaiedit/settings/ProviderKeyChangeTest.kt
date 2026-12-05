package nl.atlas.gallery.featureaiedit.settings

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #1472 Change key: [ProviderSettingsStore.replaceKey] ordering, identity and failure paths. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProviderKeyChangeTest {
    private val store = ProviderSettingsStore(RuntimeEnvironment.getApplication())
    private val gemini = ProviderProfile("g-1", "Google Gemini",
        ProviderRegistry.GEMINI_PRESET.baseUrl!!, ProviderAuthType.CUSTOM_HEADER,
        "x-goog-api-key", ProviderKind.GEMINI, "gemini-3-pro-image", KeyStatus.WORKS)
    private val fal = ProviderProfile("f-1", "fal.ai", ProviderRegistry.FAL_PRESET.baseUrl!!,
        ProviderAuthType.KEY_SCHEME, "Authorization", ProviderKind.FAL, null, KeyStatus.NO_CHECK)
    private val open = ProviderProfile("n-1", "Open server", "https://open.example/v1/",
        ProviderAuthType.NONE, keyStatus = KeyStatus.WORKS)

    private fun seed() {
        store.save(gemini); store.save(fal); store.save(open)
        store.setDefault(fal.id)
    }

    @Test fun replacesOnlyTheStatusAndKeepsIdentityOrderAndDefault() {
        seed()
        val seen = mutableListOf<KeyStatus>()
        val updated = store.replaceKey(gemini.id, KeyStatus.UNCHECKED) {
            seen += store.profiles().first { it.id == gemini.id }.keyStatus
        }
        // While the key is written the old "works" is already gone.
        assertEquals(listOf(KeyStatus.UNCHECKED), seen)
        assertEquals(gemini.copy(keyStatus = KeyStatus.UNCHECKED), updated)
        assertEquals(listOf(gemini.copy(keyStatus = KeyStatus.UNCHECKED), fal, open), store.profiles())
        assertEquals(fal.id, store.defaultProviderId())
    }

    @Test fun falReplacementStaysNoCheck() {
        seed()
        store.replaceKey(fal.id, KeyStatus.NO_CHECK) {}
        assertEquals(KeyStatus.NO_CHECK, store.profiles().first { it.id == fal.id }.keyStatus)
        assertEquals(fal.id, store.defaultProviderId())
    }

    @Test fun failedKeyWriteRestoresTheOldStatusAndRethrowsTheOriginalReason() {
        seed()
        val reason = IOException("synthetic vault failure")
        try {
            store.replaceKey(gemini.id, KeyStatus.WORKS) { throw reason }
            fail("expected the vault failure")
        } catch (thrown: IOException) {
            assertSame(reason, thrown)
        }
        assertEquals(listOf(gemini, fal, open), store.profiles())
    }

    @Test fun refusesUnknownAndKeylessServicesWithoutWriting() {
        seed()
        var writes = 0
        for (id in listOf("missing", open.id)) {
            try {
                store.replaceKey(id, KeyStatus.WORKS) { writes++ }
                fail("expected refusal for $id")
            } catch (refused: IllegalStateException) {
                assertTrue(refused.message!!.contains(id))
            }
        }
        assertEquals(0, writes)
        assertEquals(listOf(gemini, fal, open), store.profiles())
    }
}
