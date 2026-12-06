package nl.atlas.gallery.featurevisual.nls

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SceneTextEncoderTest {
    @Test fun pinnedAssetRunsOnAndroidAndReopensAfterRelease() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val encoder = OfflineSceneTextEncoder(context)
        // Exact token IDs from tools/visual_search_bench/data/nls1_tokenizer_goldens.json.
        // No network or redistributed tokenizer: production cache setup is separately tested.
        val en = intArrayOf(235250, 3118, 34334, 23357, 573, 20644, 1).copyOf(64)
        val nl = intArrayOf(39409, 29774, 107903, 140605, 581, 1488, 3241, 1).copyOf(64)
        val start = SystemClock.elapsedRealtime()
        val first = encoder.encodeGoldenTokens(en)
        val firstMs = SystemClock.elapsedRealtime() - start
        val next = SystemClock.elapsedRealtime()
        val second = encoder.encodeGoldenTokens(nl)
        val secondMs = SystemClock.elapsedRealtime() - next
        for (vector in listOf(first, second)) {
            assertEquals(768, vector.size)
            assertTrue(vector.all { it.isFinite() })
            assertEquals(1.0, vector.sumOf { it.toDouble() * it }, 1e-3)
        }
        assertFalse(first.contentEquals(second))
        Log.i("SceneTextEncoderTest", "Synthetic asset verification+session+inference elapsedMs: first=$firstMs reopen=$secondMs (emulator, not device baseline)")
        try {
            encoder.encodeGoldenTokens(en) { true }
            fail("cancelled query must not load a session")
        } catch (_: CancellationException) {
            // Expected; no embedding may escape.
        }
    }
}
