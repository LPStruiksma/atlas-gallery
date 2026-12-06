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

    @Test fun everyMetadataStepIsADurableCommitAndAReopenSeesTheReset() {
        seed()
        var commits = 0
        store.commitEditor = { commits++; it.commit() }
        store.replaceKey(gemini.id, KeyStatus.WORKS) {
            val reopened = ProviderSettingsStore(RuntimeEnvironment.getApplication())
            assertEquals(KeyStatus.UNCHECKED, reopened.profiles().first { it.id == gemini.id }.keyStatus)
        }
        assertEquals(2, commits)
    }

    @Test fun failedResetWritesNoKeyAndChangesNothing() {
        seed()
        store.commitEditor = { false }
        var writes = 0
        try {
            store.replaceKey(gemini.id, KeyStatus.WORKS) { writes++ }
            fail("expected the reset write to fail")
        } catch (failed: KeyStatusWriteFailed) {
            assertEquals("reset", failed.step)
        }
        assertEquals(0, writes)
        assertEquals(listOf(gemini, fal, open), store.profiles())
    }

    @Test fun failedFinalWriteKeepsTheNewKeyUnverified() {
        seed()
        var commits = 0
        store.commitEditor = { commits++ == 0 && it.commit() }
        var writes = 0
        try {
            store.replaceKey(gemini.id, KeyStatus.WORKS) { writes++ }
            fail("expected the final write to fail")
        } catch (failed: KeyStatusWriteFailed) {
            assertEquals("final", failed.step)
        }
        assertEquals(1, writes)
        assertEquals(gemini.copy(keyStatus = KeyStatus.UNCHECKED), store.profiles().first { it.id == gemini.id })
    }

    /** Like the platform: the editor's change reaches the shared in-memory map, then false. */
    private fun failingCommits(vararg failAt: Int): () -> Int {
        var n = 0
        store.commitEditor = { editor -> if (n++ in failAt) { editor.apply(); false } else editor.commit() }
        return { n }
    }

    private fun statusSeenAfterReopen(id: String): KeyStatus =
        ProviderSettingsStore(RuntimeEnvironment.getApplication()).profiles().first { it.id == id }.keyStatus

    @Test fun failedResetThatReachedMemoryPutsTheOldStatusBack() {
        seed()
        failingCommits(0)
        var writes = 0
        try {
            store.replaceKey(gemini.id, KeyStatus.WORKS) { writes++ }
            fail("expected the reset write to fail")
        } catch (failed: KeyStatusWriteFailed) {
            assertEquals("reset", failed.step)
            assertEquals(0, failed.suppressed.size)
        }
        assertEquals(0, writes)
        assertEquals(listOf(gemini, fal, open), store.profiles())
        assertEquals(KeyStatus.WORKS, statusSeenAfterReopen(gemini.id))
    }

    @Test fun failedFinalThatReachedMemoryNeverShowsTheUnsavedResult() {
        seed()
        failingCommits(1)
        try {
            store.replaceKey(gemini.id, KeyStatus.WORKS) {}
            fail("expected the final write to fail")
        } catch (failed: KeyStatusWriteFailed) {
            assertEquals("final", failed.step)
        }
        assertEquals(gemini.copy(keyStatus = KeyStatus.UNCHECKED), store.profiles().first { it.id == gemini.id })
        assertEquals(KeyStatus.UNCHECKED, statusSeenAfterReopen(gemini.id))
        // A later ordinary edit persists the conservative state, never the unsaved WORKS.
        store.setDefault(gemini.id)
        assertEquals(KeyStatus.UNCHECKED, statusSeenAfterReopen(gemini.id))
    }

    @Test fun failedRecoveryIsKeptWithTheOriginalFailure() {
        seed()
        failingCommits(0, 1)
        try {
            store.replaceKey(gemini.id, KeyStatus.WORKS) {}
            fail("expected the reset write to fail")
        } catch (failed: KeyStatusWriteFailed) {
            assertEquals("reset", failed.step)
            assertEquals("reset-recovery", (failed.suppressed.single() as KeyStatusWriteFailed).step)
        }
    }

    @Test fun changesMadeDuringTheKeyWriteAreKeptAndARemovalIsNeverUndone() {
        seed()
        store.replaceKey(gemini.id, KeyStatus.WORKS) {
            store.save(store.profiles().first { it.id == gemini.id }.copy(modelId = "gemini-3.1-flash-image"))
        }
        assertEquals(gemini.copy(modelId = "gemini-3.1-flash-image"), store.profiles().first { it.id == gemini.id })
        try {
            store.replaceKey(gemini.id, KeyStatus.WORKS) { store.delete(gemini.id) }
            fail("expected removal to be reported")
        } catch (removed: IllegalStateException) {
            assertTrue(removed.message!!.contains("removed"))
        }
        assertEquals(listOf(fal, open), store.profiles())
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
