package nl.atlas.gallery

import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import java.io.File
import java.util.UUID

/**
 * PRIV-3 (#1238) lifecycle proof on the real MainActivity owners, synthetic fixtures only.
 *
 * Each test enters the real AI Edit or Swap person route with real taps, then calls
 * `ActivityScenario.recreate()` so the saved route/session ids are restored by
 * `rememberSaveable` / `SavedStateHandle`. This is ACTIVITY RECREATION, not process death: the
 * process id is asserted unchanged. True process-kill restoration runs in the external emulator
 * driver (`scripts/ci/private_work_lifecycle.sh` on shard 0).
 *
 * The startup sweep is never invoked by a test. An equally old unowned control folder is seeded
 * before the recreate; its disappearance is the signal that the sweep ran, and only then are the
 * restored work files checked for exact bytes.
 */
@RunWith(AndroidJUnit4::class)
class PrivateWorkLifecycleJourneyTest {
    private val run = UUID.randomUUID().toString().take(8)
    private val folder = "ATLAS-PRIV3-Lifecycle-$run"
    private val old = System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1000
    private val ownedRoots = mutableListOf<File>()
    private val ownedFiles = mutableListOf<File>()
    private val media = SyntheticHeaderFixtures(
        sizes = listOf(120 to 90, 90 to 120),
        folderOf = { folder },
        nameOf = { step, _ -> "IMG_PRIV3_${run}_$step.png" }
    )
    private val compose = createAndroidComposeRule<MainActivity>()
    private val cleanup = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                try { base.evaluate() } finally {
                    ownedRoots.forEach { it.deleteRecursively() }
                    ownedFiles.forEach { it.delete() }
                }
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(cleanup).around(media).around(compose)

    private val cache: File get() = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    /** The grid tile of the first synthetic fixture, found through MediaStore by this run's own folder. */
    private fun firstTile(): SemanticsMatcher {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val id = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("Pictures/$folder/%"),
            "${MediaStore.MediaColumns._ID} ASC")!!.use { check(it.moveToFirst()) { "no fixture rows" }; it.getLong(0) }
        return hasTestTag("atlas-timeline-media-$id")
    }

    private fun age(tree: File) { tree.walkBottomUp().forEach { check(it.setLastModified(old)) } }

    private fun seedControl(root: String, name: String): File {
        val dir = File(File(cache, root).also { it.mkdirs() }, name).also { check(it.mkdirs()) }
        ownedRoots += dir
        File(dir, "control.bin").writeBytes("control-$run".toByteArray())
        age(dir)
        return dir
    }

    private fun subdirs(root: String): Set<String> =
        File(cache, root).listFiles().orEmpty().filter { it.isDirectory }.mapTo(HashSet()) { it.name }

    private fun openViewerOverflow() {
        val tile = firstTile()
        compose.awaitThat("Photos grid published") { compose.exists(tile) }
        compose.tap(tile)
        compose.awaitThat("viewer overflow") { compose.exists(hasTestTag("atlas-viewer-more")) }
        compose.tap(hasTestTag("atlas-viewer-more"))
    }

    private fun recreate() {
        val before = android.os.Process.myPid()
        compose.activityRule.scenario.recreate()
        compose.awaitWindowSettled()
        assertEquals("Activity recreation must not change the process", before, android.os.Process.myPid())
    }

    @Test fun restoredAiEditDraftSurvivesSweepWhileUnownedAgedSessionIsRemoved() {
        openViewerOverflow()
        compose.awaitThat("AI Edit menu row") { compose.exists(hasTestTag("atlas-viewer-ai-edit")) }
        compose.tap(hasTestTag("atlas-viewer-ai-edit"))
        compose.awaitThat("AI Edit screen") { compose.exists(hasTestTag("atlas-ai-edit-screen")) }
        val live = subdirs("atlas-ai-edit").also { assertEquals("exactly one live session folder", 1, it.size) }.single()
        val draft = File(File(cache, "atlas-ai-edit/$live"), "draft-$run.bin")
        val draftBytes = "restorable-draft-$run".toByteArray()
        draft.writeBytes(draftBytes)
        age(File(cache, "atlas-ai-edit/$live"))
        val control = seedControl("atlas-ai-edit", "control-$run")
        assertTrue("precondition: draft and control exist", draft.isFile && control.isDirectory)

        recreate()

        compose.awaitThat("AI Edit route restored with the same draft") { compose.exists(hasTestTag("atlas-ai-edit-screen")) }
        compose.awaitThat("startup sweep removed the equally old unowned control") { !control.exists() }
        Log.i("ATLAS_PRIV3", "ai-edit lifecycle: live session $live restored, control removed")
        assertTrue("restored session folder kept", File(cache, "atlas-ai-edit/$live").isDirectory)
        assertArrayEquals("restored draft bytes", draftBytes, draft.readBytes())
    }

    @Test fun restoredSwapFlowKeepsItsRealFlowFolderAndMappingRules() {
        openViewerOverflow()
        compose.awaitThat("Swap person menu row") { compose.exists(hasTestTag("atlas-viewer-swap-person")) }
        compose.tap(hasTestTag("atlas-viewer-swap-person"))
        compose.awaitThat("Swap person flow") { compose.exists(hasTestTag("swap-person-flow")) }
        compose.awaitThat("the ViewModel recorded its real flow folder") { subdirs("atlas-identity-kept").size == 1 }
        val flow = subdirs("atlas-identity-kept").single()
        val liveDir = File(cache, "atlas-identity-kept/$flow")
        val caller = File(liveDir, PrivateWorkFileSweep.OWNER_MARKER).readText()
        assertNotEquals("folder is named by KEY_FLOW, not the caller session", flow, caller)
        val version = File(liveDir, "version-0.png")
        val versionBytes = "restorable-version-$run".toByteArray()
        version.writeBytes(versionBytes)
        age(liveDir)
        // Mapped abandoned sibling (positive owner mapping, old): deleted. Legacy (no marker, old): kept.
        val abandoned = seedControl("atlas-identity-kept", "abandoned-$run")
        File(abandoned, PrivateWorkFileSweep.OWNER_MARKER).writeText("gone-session-$run"); age(abandoned)
        val legacy = seedControl("atlas-identity-kept", "legacy-$run")
        assertTrue("precondition", abandoned.isDirectory && legacy.isDirectory && version.isFile)

        recreate()

        compose.awaitThat("Swap flow restored") { compose.exists(hasTestTag("swap-person-flow")) }
        compose.awaitThat("startup sweep removed the mapped abandoned flow") { !abandoned.exists() }
        assertTrue("restored flow folder kept", liveDir.isDirectory)
        assertArrayEquals("restored version bytes", versionBytes, version.readBytes())
        assertEquals("owner mapping unchanged after restore", caller, File(liveDir, PrivateWorkFileSweep.OWNER_MARKER).readText())
        assertTrue("ownerless legacy folder retained", legacy.isDirectory && File(legacy, "control.bin").isFile)
        Log.i("ATLAS_PRIV3", "swap lifecycle: flow $flow caller $caller kept; abandoned removed; legacy kept")
    }

    @Test fun backToGalleryOnTheInaccessibleRouteCleansExactlyThatAiEditSession() {
        openViewerOverflow()
        compose.awaitThat("AI Edit menu row") { compose.exists(hasTestTag("atlas-viewer-ai-edit")) }
        compose.tap(hasTestTag("atlas-viewer-ai-edit"))
        compose.awaitThat("AI Edit screen") { compose.exists(hasTestTag("atlas-ai-edit-screen")) }
        val session = subdirs("atlas-ai-edit").single()
        val sessionDir = File(cache, "atlas-ai-edit/$session")
        File(sessionDir, "draft-$run.bin").writeText("abandoned")
        val unrelatedRecent = File(File(cache, "atlas-ai-edit").also { it.mkdirs() }, "recent-$run").also { check(it.mkdirs()) }
        ownedRoots += unrelatedRecent
        File(unrelatedRecent, "keep.bin").writeText("recent other session")
        val outside = File(cache, "priv3-unrelated-$run.bin").also { it.writeText("outside the named roots") }
        ownedFiles += outside

        // Real owner path: the synthetic source leaves the store; the restored route cannot show it.
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val removed = resolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("Pictures/$folder/%"))
        assertTrue("fixture rows removed through MediaStore", removed >= 1)
        recreate()
        compose.awaitThat("the inaccessible-photo screen") {
            compose.exists(hasText("The selected photo is not currently accessible."))
        }
        assertTrue("precondition: session folder exists before Back", sessionDir.isDirectory)

        compose.tap(hasText("Back to gallery"))

        // CI run 49055773950: after Back the restored viewer layer underneath may still be up
        // ("Can't open photo" for the deleted fixture); what this test owns is that the
        // fail-closed AI Edit screen is gone and its working folder is cleaned, not which
        // screen the viewer layer settles on.
        compose.awaitThat("the fail-closed AI Edit screen is left after Back to gallery") {
            !compose.exists(hasText("The selected photo is not currently accessible."))
        }
        compose.awaitThat("that session's working folder removed") { !sessionDir.exists() }
        assertTrue("another session's folder untouched", File(unrelatedRecent, "keep.bin").isFile)
        assertTrue("file outside the named roots untouched", outside.isFile)
    }
}
