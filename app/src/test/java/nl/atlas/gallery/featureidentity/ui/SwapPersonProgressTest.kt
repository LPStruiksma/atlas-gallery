package nl.atlas.gallery.featureidentity.ui

import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featureidentity.engine.FaceBox
import nl.atlas.gallery.featureidentity.engine.FacePoint
import nl.atlas.gallery.featureidentity.engine.FakeIdentityEditEngine
import nl.atlas.gallery.featureidentity.engine.FakeIdentityEngineConfig
import nl.atlas.gallery.featureidentity.engine.IdentityReferenceSet
import nl.atlas.gallery.featureidentity.engine.TargetFace
import nl.atlas.gallery.featureidentity.target.TargetFaceSelection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * SWAP-L1 (#1531): after a person is tapped the sheet shows progress at once, a newer tap or ✕
 * drops older results, "People is still sorting" is not "Add a few more photos", and each step
 * is timed. The worker is a queue the test drains step by step; synthetic data only.
 */
class SwapPersonProgressTest {
    private lateinit var root: File
    private val queue = ArrayDeque<Runnable>()
    private var now = 0L
    private val timings = ArrayList<Pair<String, Double>>()

    private val source = EditImage("synthetic://source", 96, 64, ImageFormat.PNG,
        List(96 * 64) { (0xff shl 24) or ((it * 7) and 0xffffff) })
    private val faceA = TargetFace(FaceBox(8, 8, 40, 40),
        listOf(FacePoint(18f, 20f), FacePoint(30f, 20f), FacePoint(24f, 26f), FacePoint(19f, 33f), FacePoint(29f, 33f)))

    private fun person(id: String, name: String) =
        SwapPersonChoice(id.padEnd(32, '0'), name, 20, null, listOf(SwapLook("cur", "Current")), null)

    private val ada = person("a", "Ada")
    private val bo = person("b", "Bo")

    private inner class Host : SwapPersonHost {
        var notReady = emptySet<String>()
        var tooFew = emptySet<String>()
        val referencesAsked = ArrayList<String>()
        val used = ArrayList<String>()
        override fun people(): List<SwapPersonChoice> { now += 40; return listOf(ada, bo) }
        override fun references(profileId: String, lookId: String?): SwapReferences {
            referencesAsked += profileId
            now += 900
            return when (profileId) {
                in notReady -> SwapReferences.PeopleNotReady
                in tooFew -> SwapReferences.TooFew(1)
                else -> SwapReferences.Ready(IdentityReferenceSet(profileId, lookId,
                    List(3) { EditImage("synthetic://ref/$profileId/$it", 8, 8, ImageFormat.PNG) }))
            }
        }
        override fun findFaces(): TargetFaceSelection { now += 300; return TargetFaceSelection.Auto(faceA) }
        override fun usableFaces() = listOf(faceA)
        override fun setupStatus() = SwapSetupStatus.Ready
        override fun download(onProgress: (Float) -> Unit) = true
        override fun photosToPick() = emptyList<SwapPickPhoto>()
        override fun matchFace(photo: SwapPickPhoto, chosen: List<Pair<SwapPickPhoto, FaceBox>>): Int? = null
        override fun createProfile(faces: List<Pair<SwapPickPhoto, FaceBox>>, name: String?) = ada
        override fun addReferences(profileId: String, faces: List<Pair<SwapPickPhoto, FaceBox>>) {}
        override fun referencePhotos(profileId: String) = emptyList<SwapReferencePhoto>()
        override fun removeReference(profileId: String, referenceId: String) {}
        override fun forget(profileId: String) {}
        override fun markUsed(profileId: String) { used += profileId }
    }

    private lateinit var host: Host

    private fun machine() = SwapPersonMachine(
        host = host, engine = FakeIdentityEditEngine(FakeIdentityEngineConfig()), source = source,
        workspaceRoot = File(root, "work"), keeper = FolderVersionKeeper(File(root, "kept")),
        saver = { _, _, _, _, _, done -> done(SwapSaveOutcome.Failed) },
        worker = { queue.addLast(it) }, main = { it.run() }, sessionSeed = { 42L },
        clock = { now }, timing = { metric, ms -> timings += metric to ms }
    )

    /** Runs one queued worker task (and the main-thread work it posts). */
    private fun step() { queue.removeFirst().run() }
    private fun drain() { var n = 0; while (queue.isNotEmpty()) { step(); check(++n < 1_000) } }

    @Before fun setUp() {
        root = Files.createTempDirectory("swap-progress").toFile()
        host = Host(); queue.clear(); timings.clear(); now = 0L
    }

    @After fun tearDown() { root.deleteRecursively() }

    @Test fun aTapShowsProgressAtOnceThenFindingTheFaceThenTheStudio() {
        val m = machine(); m.start(); drain()
        m.pickPerson(ada)
        // Same frame as the tap: nothing has run on the worker yet.
        assertEquals(SwapBusy(ada.profileId, SwapBusyStep.REFERENCES), m.state.busy)
        assertEquals(SwapStage.PERSON, m.state.stage)
        step() // setup check
        assertEquals(SwapBusyStep.REFERENCES, m.state.busy?.step)
        step() // references
        assertEquals(SwapBusy(ada.profileId, SwapBusyStep.TARGET), m.state.busy)
        step() // face found → studio
        assertNull(m.state.busy)
        assertEquals(SwapStage.STUDIO, m.state.stage)
        drain()
        assertEquals(4, m.state.ready.size)
    }

    @Test fun tappingAnotherPersonDropsTheEarlierTapsResults() {
        val m = machine(); m.start(); drain()
        m.pickPerson(ada)
        step() // Ada's setup check posts her reference read
        m.pickPerson(bo)
        assertEquals(SwapBusy(bo.profileId, SwapBusyStep.REFERENCES), m.state.busy)
        drain()
        assertEquals(bo, m.state.person)
        assertEquals(listOf(bo.profileId), host.used)
        assertTrue(m.state.versions.isNotEmpty())
        assertTrue(m.state.versions.all { it.request.profileId == bo.profileId })
    }

    @Test fun closeWhileBusyCancelsAndALateResultNeverNavigates() {
        val m = machine(); m.start(); drain()
        m.pickPerson(ada); drain()
        val adaVersions = m.state.versions.map { it.key }
        m.changePerson()
        m.pickPerson(bo)
        step() // Bo's setup check: his reference read is now queued
        m.close()
        assertNull(m.state.busy)
        assertEquals(SwapStage.STUDIO, m.state.stage)
        drain()
        assertEquals(SwapStage.STUDIO, m.state.stage)
        assertEquals(adaVersions, m.state.versions.map { it.key })
        assertEquals(listOf(ada.profileId), host.used)
    }

    @Test fun peopleNotReadyIsSaidPlainlyAndTryAgainContinues() {
        host.notReady = setOf(ada.profileId)
        val m = machine(); m.start(); drain()
        m.pickPerson(ada); drain()
        assertEquals(SwapNotice.PeopleNotReady("Ada"), m.state.notice)
        assertNull(m.state.busy)
        assertEquals(SwapStage.PERSON, m.state.stage)
        host.notReady = emptySet()
        m.retryPerson()
        assertNull(m.state.notice)
        assertEquals(SwapBusyStep.REFERENCES, m.state.busy?.step)
        drain()
        assertEquals(SwapStage.STUDIO, m.state.stage)
    }

    @Test fun aRealShortageStillAsksForMorePhotos() {
        host.tooFew = setOf(ada.profileId)
        val m = machine(); m.start(); drain()
        m.pickPerson(ada); drain()
        assertEquals(SwapNotice.TooFewPhotos("Ada"), m.state.notice)
        assertNull(m.state.busy)
        // Try again belongs to "People is still sorting" only.
        m.retryPerson()
        assertTrue(queue.isEmpty())
    }

    @Test fun everyStepIsTimedInFlowOrder() {
        val m = machine(); m.start(); drain()
        m.pickPerson(ada); drain()
        val keys = timings.map { it.first }
        assertEquals(listOf("swap_people_ms", "swap_refs_ms", "swap_target_ms", "swap_first_version_ms"), keys.take(4))
        assertTrue(keys.drop(4).isNotEmpty() && keys.drop(4).all { it == "swap_version_ms" })
        assertEquals(40.0, timings[0].second, 0.0)
        assertEquals(900.0, timings[1].second, 0.0)
        assertEquals(300.0, timings[2].second, 0.0)
        assertTrue(timings.all { it.first in nl.atlas.gallery.PerformanceAggregates.SWAP_KEYS && it.second >= 0.0 })
    }
}
