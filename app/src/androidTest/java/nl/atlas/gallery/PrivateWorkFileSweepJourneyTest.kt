package nl.atlas.gallery

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.io.File
import java.util.UUID

/**
 * PRIV-3 baseline: seed disposable stand-ins for abandoned work before the real
 * MainActivity launches. Observe after the Photos catalogue is published.
 * These assertions describe the OLD behavior; invert them with the fix.
 * This is an Activity-launch probe, not a process cold-start timing benchmark.
 */
@RunWith(AndroidJUnit4::class)
class PrivateWorkFileSweepJourneyTest {
    private val id = UUID.randomUUID().toString()
    private val files = mutableListOf<File>()
    private val ownedDirectories = mutableListOf<File>()
    private val compose = createAndroidComposeRule<MainActivity>()

    private val cleanup = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                assumeTrue("Disposable API35 emulator only",
                    Build.VERSION.SDK_INT == 35 &&
                        (Build.HARDWARE.contains("ranchu", true) ||
                            Build.HARDWARE.contains("goldfish", true)))
                try {
                    base.evaluate()
                } finally {
                    files.forEach { it.delete() }
                    ownedDirectories.asReversed().forEach { it.delete() }
                }
            }
        }
    }

    private fun seed(context: Context) {
        val cache = context.cacheDir.canonicalFile
        val old = System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1000
        fun root(name: String): File = File(cache, name).also {
            check(it.canonicalFile == it)
            check(it.isDirectory || it.mkdir())
        }
        fun session(name: String): File = File(root(name), id).also {
            check(it.mkdir())
            ownedDirectories += it
        }
        fun fixture(parent: File, name: String) {
            val file = File(parent, name)
            check(file.createNewFile())
            files += file
            file.writeText("synthetic PRIV-3 fixture")
            check(file.setLastModified(old))
            check(file.lastModified() <= old + 1000L)
        }
        val ai = session("atlas-ai-edit")
        fixture(ai, "candidate-$id.png")
        fixture(ai, "request.json")
        check(ai.setLastModified(old))
        val kept = session("atlas-identity-kept")
        fixture(kept, "version.png")
        check(kept.setLastModified(old))
        val hex = id.replace("-", "")
        fixture(root("atlas-identity-avatars"), "$hex$hex.jpg")
    }

    private val media = SyntheticHeaderFixtures(
        sizes = listOf(120 to 90, 90 to 120),
        folderOf = { "ATLAS-PRIV3-Fixture" },
        beforeLaunch = ::seed
    )

    @get:Rule val chain: RuleChain = RuleChain.outerRule(cleanup).around(media).around(compose)

    @Test fun abandonedPrivateFilesSurviveGalleryLaunchOnBaseline() {
        compose.awaitThat("Photos grid published with synthetic media") {
            compose.exists(hasTestTag("atlas-timeline-grid")) &&
                compose.exists(hasText("photos & videos", substring = true))
        }
        compose.waitForIdle()
        assertTrue("Expected all four seeded synthetic files", files.size == 4)
        val retained = files.count { it.isFile }
        Log.i("ATLAS_PRIV3", "baseline fixture files retained=$retained of ${files.size}")
        assertTrue("Baseline retained $retained of ${files.size} abandoned files",
            files.all { it.isFile })
    }
}
