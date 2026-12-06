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

    @Test fun unreadableNestedDirectoryRetainsWholeTreeAndRecordsOriginalPathAndError() {
        val ai = dir("atlas-ai-edit", "unreadable-ai", old, "candidate.png")
        val nested = File(ai, "nested/locked").apply { mkdirs() }
        val inner = File(nested, "recent.png").apply { writeText("keep"); setLastModified(fresh) }
        nested.setLastModified(old)
        ai.setLastModified(old)
        assertTrue(nested.setReadable(false, false))
        try {
            assumeTrue("filesystem honours chmod -r for this user", nested.listFiles() == null)
            val report = run(keep())
            assertTrue("unreadable nested subtree must retain whole AI session", ai.exists())
            assertTrue("retained list records the folder", report.retained.any { it.contains("unreadable-ai") })
            assertTrue(
                "failures must keep exact path and listFiles-null reason: ${report.failures}",
                report.failures.any { it.contains(nested.canonicalPath) && it.contains("listFiles() returned null") }
            )
        } finally {
            nested.setReadable(true, false)
            assertTrue("inner file survived intact", inner.isFile)
        }
    }

    @Test fun unreadableOwnerMarkerRetainsSwapFolderAndRecordsExactFailure() {
        val flow = dir("atlas-identity-kept", "unreadable-owner", old, "version-0.png")
        val marker = File(flow, PrivateWorkFileSweep.OWNER_MARKER).apply {
            writeText("gone-caller")
            setLastModified(old)
        }
        flow.setLastModified(old)
        assertTrue(marker.setReadable(false, false))
        try {
            assumeTrue("filesystem honours chmod -r on files", !marker.canRead())
            val report = run(keep())
            assertTrue("swap folder with unreadable marker must survive", flow.isDirectory)
            assertTrue(report.retained.any { it.contains("unreadable-owner") })
            assertTrue(
                "failures must preserve exact marker path and exception: ${report.failures}",
                report.failures.any {
                    it.contains("atlas-identity-kept/unreadable-owner/${PrivateWorkFileSweep.OWNER_MARKER}") &&
                        it.contains("unreadable")
                }
            )
        } finally {
            marker.setReadable(true, false)
        }
    }

    @Test fun sweepAvatarsFalsePreservesAvatarsWhileStillSweepingAiEditAndSwap() {
        val staleAi = dir("atlas-ai-edit", "stale-ai", old, "candidate.png")
        val a = File(cache, "atlas-identity-avatars").apply { mkdirs() }
        val avatar = File(a, PrivateWorkFileSweep.avatarName("e1", "face1")).apply { writeText("jpg") }
        val report = run(PrivateWorkFileSweep.Keep(emptySet(), emptySet(), peopleEpoch = null, sweepAvatars = false))
        assertFalse("stale AI session still swept", staleAi.exists())
        assertTrue("avatar untouched while People is restoring", avatar.isFile)
        assertEquals(emptyList<String>(), report.failures)
    }

    @Test fun purgeAvatarsRemovesOnlyAvatarsAndLeavesOtherRootsUntouched() {
        val a = File(cache, "atlas-identity-avatars").apply { mkdirs() }
        val av1 = File(a, PrivateWorkFileSweep.avatarName("e1", "face1")).apply { writeText("jpg") }
        val av2 = File(a, "legacy-avatar.jpg").apply { writeText("jpg") }
        val ai = dir("atlas-ai-edit", "keep-ai", old, "candidate.png")
        val sibling = dir("other-cache", "keep", old, "file.bin")
        val report = PrivateWorkFileSweep.purgeAvatars(cache)
        assertFalse(av1.exists())
        assertFalse(av2.exists())
        assertTrue("AI Edit untouched by purgeAvatars", ai.isDirectory)
        assertTrue("sibling untouched by purgeAvatars", sibling.isDirectory)
        assertEquals(emptyList<String>(), report.failures)
    }

    @Test fun noisyInputsDoNotCrashOrDeleteWrongFiles() {
        val aiRoot = File(cache, "atlas-ai-edit").apply { mkdirs() }
        val looseFile = File(aiRoot, "stray file (1) — .tmp").apply { writeText("x"); setLastModified(old) }
        val weirdSession = dir("atlas-ai-edit", "weird session [v2] café", old, "sub dir/a b.bin")
        val emptyDir = File(aiRoot, "empty-old").apply { mkdirs(); setLastModified(old) }
        val keptRoot = File(cache, "atlas-identity-kept").apply { mkdirs() }
        val looseKept = File(keptRoot, "not-a-dir.txt").apply { writeText("x"); setLastModified(old) }
        val avatars = File(cache, "atlas-identity-avatars").apply { mkdirs() }
        // Prefix without trailing dash must NOT match the current epoch prefix.
        val partialPrefix = File(avatars, PrivateWorkFileSweep.avatarPrefix("e1") + "notdash.jpg").apply { writeText("x") }
        val current = File(avatars, PrivateWorkFileSweep.avatarName("e1", "face-with spaces")).apply { writeText("x") }

        val report = run(keep(epoch = "e1"))
        assertTrue("non-folder under AI Edit root retained", looseFile.isFile)
        assertTrue("non-folder under Swap kept root retained", looseKept.isFile)
        assertFalse("aged weird-name AI Edit session removed", weirdSession.exists())
        assertFalse("aged empty AI Edit dir removed", emptyDir.exists())
        assertFalse("partial avatar prefix without dash removed", partialPrefix.exists())
        assertTrue("current epoch avatar with spaces in faceUid retained", current.isFile)
        assertEquals(emptyList<String>(), report.failures)
    }

    @Test fun unreadableSweepRootIsReportedInFailuresAndContentsRetained() {
        val ai = dir("atlas-ai-edit", "stale-inside", old, "candidate.png")
        val aiRoot = File(cache, PrivateWorkFileSweep.AI_EDIT)
        val avatarsRoot = File(cache, PrivateWorkFileSweep.AVATARS).apply { mkdirs() }
        val avatar = File(avatarsRoot, PrivateWorkFileSweep.avatarName("e0", "face1")).apply { writeText("jpg") }
        assertTrue(aiRoot.setReadable(false, false))
        assertTrue(avatarsRoot.setReadable(false, false))
        try {
            assumeTrue("filesystem honours chmod -r on roots", aiRoot.listFiles() == null && avatarsRoot.listFiles() == null)
            val runReport = run(keep(epoch = null))
            assertTrue(
                "run() must report unreadable AI Edit root: ${runReport.failures}",
                runReport.failures.any { it.contains(aiRoot.canonicalPath) && it.contains("listFiles() returned null") }
            )
            assertTrue(
                "run() must report unreadable avatars root: ${runReport.failures}",
                runReport.failures.any { it.contains(avatarsRoot.canonicalPath) && it.contains("listFiles() returned null") }
            )
            val purgeReport = PrivateWorkFileSweep.purgeAvatars(cache)
            assertTrue(
                "purgeAvatars() must report unreadable avatars root: ${purgeReport.failures}",
                purgeReport.failures.any { it.contains(avatarsRoot.canonicalPath) && it.contains("listFiles() returned null") }
            )
        } finally {
            aiRoot.setReadable(true, false)
            avatarsRoot.setReadable(true, false)
            assertTrue("contents inside unreadable roots stayed intact", ai.isDirectory && avatar.isFile)
        }
    }

    @Test fun recursiveDeletionPreservesDescendantPathAndUnderlyingError() {
        val avatarsRoot = File(cache, PrivateWorkFileSweep.AVATARS).apply { mkdirs() }
        val nestedDir = File(avatarsRoot, "nested-locked").apply { mkdirs() }
        val child = File(nestedDir, "stuck.jpg").apply { writeText("x") }
        // Make nestedDir non-writable so Files.delete(child) throws AccessDeniedException with exact path.
        assertTrue(nestedDir.setWritable(false, false))
        try {
            assumeTrue("filesystem honours chmod -w for this user", !nestedDir.canWrite())
            val report = PrivateWorkFileSweep.purgeAvatars(cache)
            assertTrue(
                "failures must preserve exact descendant path and underlying exception: ${report.failures}",
                report.failures.any {
                    it.contains(child.canonicalPath) &&
                        !it.contains("not fully deleted") &&
                        (it.contains("AccessDeniedException") || it.contains("IOException"))
                }
            )
            assertFalse("failed entry must not be reported as deleted", report.deleted.any { it.contains("nested-locked") })
        } finally {
            nestedDir.setWritable(true, false)
        }
    }
}
