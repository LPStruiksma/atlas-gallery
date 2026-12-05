package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PrivateWorkFileSweepTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var cache: File
    private val now = 100L * 24 * 60 * 60 * 1000
    private val old = now - 8L * 24 * 60 * 60 * 1000
    private val fresh = now - 60_000L

    @Before fun setUp() { cache = tmp.newFolder("cache") }

    private fun dir(root: String, name: String, at: Long, vararg files: String): File {
        val d = File(File(cache, root).apply { mkdirs() }, name).apply { mkdirs() }
        files.forEach { f -> File(d, f).apply { parentFile.mkdirs(); writeText("x"); setLastModified(at) } }
        d.walkTopDown().forEach { it.setLastModified(at) }
        return d
    }
    private fun keep(ai: Set<String> = emptySet(), swap: Set<String> = emptySet(), epoch: String? = "e1") =
        PrivateWorkFileSweep.Keep(ai, swap, epoch)
    private fun run(k: PrivateWorkFileSweep.Keep) = PrivateWorkFileSweep.run(cache, k, now)

    @Test fun staleUnreferencedAiEditSessionIsDeletedLiveRecentAndRestoredAreKept() {
        val stale = dir("atlas-ai-edit", "stale", old, "candidate.png", "results/r.png")
        val restored = dir("atlas-ai-edit", "restored", old, "candidate.png")
        val recent = dir("atlas-ai-edit", "recent", fresh, "candidate.png")
        val report = run(keep(ai = setOf("restored")))
        assertFalse(stale.exists()); assertTrue(restored.exists()); assertTrue(recent.exists())
        assertEquals(emptyList<String>(), report.failures)
    }

    @Test fun oldFolderWithRecentFileInsideIsKept() {
        val d = dir("atlas-ai-edit", "busy", old, "candidate.png")
        File(d, "results").mkdirs(); File(d, "results/new.png").apply { writeText("x"); setLastModified(fresh) }
        run(keep()); assertTrue(d.exists())
    }

    @Test fun swapKeptFolderIsKeyedByFlowIdNotCallerSession() {
        // Caller session and flow id deliberately differ; the restored caller session keeps the flow's folder.
        val flow = "flow-uuid-1"
        dir("atlas-identity-kept", flow, old, "version-0.png")
        PrivateWorkFileSweep.recordSwapOwner(cache, flow, "caller-A")
        File(cache, "atlas-identity-kept/$flow/owner-session").setLastModified(old)
        File(cache, "atlas-identity-kept/$flow").setLastModified(old)
        run(keep(swap = setOf("caller-A")))
        assertTrue(File(cache, "atlas-identity-kept/$flow/version-0.png").exists())
        // Keeping by the flow id string alone proves nothing: the caller session is the restored key.
        run(keep(swap = setOf(flow)))
        assertFalse(File(cache, "atlas-identity-kept/$flow").exists())
    }

    @Test fun mappedAbandonedKeptFolderIsDeletedAfterAgeRecentOneStays() {
        dir("atlas-identity-kept", "f-old", old, "version-0.png"); PrivateWorkFileSweep.recordSwapOwner(cache, "f-old", "gone")
        dir("atlas-identity-kept", "f-new", fresh, "version-0.png"); PrivateWorkFileSweep.recordSwapOwner(cache, "f-new", "gone")
        // recordSwapOwner touched the files just now; age the first folder fully.
        File(cache, "atlas-identity-kept/f-old").walkTopDown().forEach { it.setLastModified(old) }
        File(cache, "atlas-identity-kept/f-new").walkTopDown().forEach { it.setLastModified(fresh) }
        run(keep())
        assertFalse(File(cache, "atlas-identity-kept/f-old").exists())
        assertTrue(File(cache, "atlas-identity-kept/f-new").exists())
    }

    @Test fun legacyKeptFolderWithoutOwnerIsRetainedEvenWhenOld() {
        val legacy = dir("atlas-identity-kept", "legacy", old, "version-0.png")
        val report = run(keep())
        assertTrue(legacy.exists())
        assertTrue(report.retained.any { it.contains("legacy") })
    }

    @Test fun avatarsOutsideCurrentEpochOrWithNoEpochArePurged() {
        val a = File(cache, "atlas-identity-avatars").apply { mkdirs() }
        val cur = File(a, PrivateWorkFileSweep.avatarName("e1", "face1")).apply { writeText("x") }
        val prev = File(a, PrivateWorkFileSweep.avatarName("e0", "face1")).apply { writeText("x") }
        val legacyName = File(a, "0123456789abcdef0123456789abcdef.jpg").apply { writeText("x") }
        run(keep(epoch = "e1"))
        assertTrue(cur.exists()); assertFalse(prev.exists()); assertFalse(legacyName.exists())
        run(keep(epoch = null))
        assertFalse(cur.exists())
    }

    @Test fun symlinksAreNeverFollowedAndSiblingFoldersAreUntouched() {
        val outside = tmp.newFolder("outside"); val secret = File(outside, "keep.txt").apply { writeText("x") }
        val sibling = dir("atlas-identity", "workspace", old, "f.png")
        val stale = dir("atlas-ai-edit", "stale", old, "candidate.png")
        try { Files.createSymbolicLink(File(stale, "link").toPath(), outside.toPath()) }
        catch (e: Exception) { assumeTrue("symlinks unavailable: $e", false) }
        stale.walkTopDown().forEach { it.setLastModified(old) }
        // a linked AI Edit session folder must not be entered at all
        Files.createSymbolicLink(File(cache, "atlas-ai-edit/linked").toPath(), outside.toPath())
        run(keep())
        assertTrue(secret.exists()); assertTrue(outside.exists()); assertTrue(sibling.exists())
        assertFalse(stale.exists())
    }

    @Test fun symlinkedRootIsIgnored() {
        val outside = tmp.newFolder("outside2"); val victim = dir("x", "victim", old, "f.png")
        File(outside, "stale").mkdirs(); File(outside, "stale").setLastModified(old)
        try { Files.createSymbolicLink(File(cache, "atlas-ai-edit").toPath(), outside.toPath()) }
        catch (e: Exception) { assumeTrue("symlinks unavailable: $e", false) }
        run(keep())
        assertTrue(File(outside, "stale").exists()); assertTrue(victim.exists())
    }
}
