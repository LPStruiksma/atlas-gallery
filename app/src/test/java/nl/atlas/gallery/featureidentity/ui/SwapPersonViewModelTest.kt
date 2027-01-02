package nl.atlas.gallery.featureidentity.ui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featureaiedit.provider.EditImage
import nl.atlas.gallery.featureaiedit.provider.ImageFormat
import nl.atlas.gallery.featureidentity.engine.FaceBox
import nl.atlas.gallery.featureidentity.engine.FacePoint
import nl.atlas.gallery.featureidentity.engine.FakeIdentityEditEngine
import nl.atlas.gallery.featureidentity.engine.FakeIdentityEngineConfig
import nl.atlas.gallery.featureidentity.engine.IdentityCandidate
import nl.atlas.gallery.featureidentity.engine.IdentityEditMode
import nl.atlas.gallery.featureidentity.engine.IdentityFailureKind
import nl.atlas.gallery.featureidentity.engine.IdentityReferenceSet
import nl.atlas.gallery.featureidentity.engine.TargetFace
import nl.atlas.gallery.featureidentity.target.TargetFaceSelection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** IDS-8 (#477): the Swap person flow end to end on FakeIdentityEditEngine, synthetic data only. */
class SwapPersonViewModelTest {
    private lateinit var root: File

    private fun face(left: Int, top: Int, size: Int = 32) = TargetFace(
        FaceBox(left, top, left + size, top + size),
        listOf(FacePoint(left + 10f, top + 12f), FacePoint(left + 22f, top + 12f), FacePoint(left + 16f, top + 18f),
            FacePoint(left + 11f, top + 25f), FacePoint(left + 21f, top + 25f))
    )

    private val source = EditImage("synthetic://source", 96, 64, ImageFormat.PNG,
        List(96 * 64) { (0xff shl 24) or ((it * 7) and 0xffffff) })
    private val faceA = face(8, 8)
    private val faceB = face(56, 16)

    private fun person(id: String, name: String?, photos: Int, recent: Int? = null, looks: List<SwapLook> = listOf(SwapLook("cur", "Current"))) =
        SwapPersonChoice(id.padEnd(32, '0'), name, photos, recent, looks, null)

    private inner class Host : SwapPersonHost {
        var people = listOf(
            person("a", "Ada", 40), person("b", "Bo", 90), person("c", "Cy", 10, recent = 0),
            person("d", null, 300),
            person("e", "Eli", 20, looks = listOf(SwapLook("cur", "Current"), SwapLook("gl", "Glasses")))
        )
        var selection: TargetFaceSelection = TargetFaceSelection.Auto(faceA)
        var setup: SwapSetupStatus = SwapSetupStatus.Ready
        var downloadOk = true
        var tooFew = emptySet<String>()
        val used = ArrayList<String>()
        val forgotten = ArrayList<String>()
        var matchResult: Int? = null
        var pickFailure: RuntimeException? = null
        var addFailure: RuntimeException? = null
        var createFailure: RuntimeException? = null
        var pickSessionsCleared = 0
        var personPhotos: Set<String>? = null
        private fun photo(n: Int, vararg faces: FaceBox) = SwapPickPhoto("p$n", source, faces.toList(),
            MediaRecord(n.toLong(), "p$n", "p$n.jpg", "DCIM/Camera/", 1L, 1_000L - n, isVideo = false))
        /** The library; a test may take photos away. */
        var pickPhotos = listOf(photo(1, faceA.box), photo(2, faceA.box, faceB.box), photo(3, faceB.box), photo(4, faceA.box),
            photo(5), photo(6, faceA.box, faceB.box))
        val prepared = ArrayList<String>()
        val discarded = ArrayList<String>()
        var prepareFailure: Exception? = null
        override fun people() = people
        override fun references(profileId: String, lookId: String?) =
            if (profileId in tooFew) SwapReferences.TooFew(1)
            else SwapReferences.Ready(IdentityReferenceSet(profileId, lookId,
                List(3) { EditImage("synthetic://ref/$profileId/$lookId/$it", 8, 8, ImageFormat.PNG) }))
        override fun findFaces() = selection
        override fun usableFaces() = listOf(faceA, faceB)
        override fun setupStatus() = setup
        override fun download(onProgress: (Float) -> Unit): Boolean { onProgress(.5f); onProgress(1f); return downloadOk }
        override fun photosToPick(): SwapPhotoCatalogue {
            pickFailure?.let { throw it }
            val photos = pickPhotos
            return SwapPhotoCatalogue(photos.map { it.media }) { record -> photos.first { it.media === record } }
        }
        override fun preparePick(photo: SwapPickPhoto): SwapPickPhoto? {
            prepared += photo.id
            prepareFailure?.let { throw it }
            return photo
        }
        override fun discardPick(photoId: String) { discarded += photoId }
        override fun personPhotoUris(profileId: String): Set<String>? = personPhotos
        override fun matchFace(photo: SwapPickPhoto, chosen: List<Pair<SwapPickPhoto, FaceBox>>) = matchResult
        override fun createProfile(faces: List<Pair<SwapPickPhoto, FaceBox>>, name: String?): SwapPersonChoice {
            createFailure?.let { throw it }
            return person("new", name ?: "", faces.size).also { people = people + it }
        }
        val added = ArrayList<String>()
        override fun addReferences(profileId: String, faces: List<Pair<SwapPickPhoto, FaceBox>>) {
            addFailure?.let { throw it }
            added += faces.map { it.first.id }
        }
        override fun referencePhotos(profileId: String) =
            List(4) { SwapReferencePhoto("r$it", SwapFace(source, faceA.box)) }
        override fun removeReference(profileId: String, referenceId: String) {}
        override fun clearPickSession() { pickSessionsCleared++ }
        override fun forget(profileId: String) { forgotten += profileId }
        override fun markUsed(profileId: String) { used += profileId }
    }

    private class Saver : SwapPersonSaver {
        val saved = ArrayList<Triple<IdentityCandidate, String?, String?>>()
        var ok = true
        var uncertainty: nl.atlas.gallery.featureaiedit.save.AiEditSaveChallenge? = null
        val acknowledgements = ArrayList<nl.atlas.gallery.featureaiedit.save.AiEditSaveChallenge?>()
        override fun save(candidate: IdentityCandidate, profileId: String, variantId: String?,
                          refinementParent: String?,
                          acknowledgement: nl.atlas.gallery.featureaiedit.save.AiEditSaveChallenge?,
                          done: (SwapSaveOutcome) -> Unit) {
            saved += Triple(candidate, variantId, refinementParent)
            acknowledgements += acknowledgement
            val challenge = uncertainty
            done(if (challenge != null && acknowledgement !== challenge) SwapSaveOutcome.Uncertain(challenge)
                else if (ok) SwapSaveOutcome.Saved("content://synthetic/${saved.size}") else SwapSaveOutcome.Failed)
        }
    }

    private lateinit var host: Host
    private lateinit var saver: Saver

    private fun machine(
        config: FakeIdentityEngineConfig = FakeIdentityEngineConfig(),
        keepDir: File = File(root, "kept")
    ) = SwapPersonMachine(
        host = host, engine = FakeIdentityEditEngine(config), source = source,
        workspaceRoot = File(root, "work"), saver = saver, keeper = FolderVersionKeeper(keepDir),
        worker = { it.run() }, main = { it.run() }, sessionSeed = { 42L }
    )

    @Before fun setUp() {
        root = Files.createTempDirectory("swap-person").toFile()
        host = Host(); saver = Saver()
    }

    @After fun tearDown() { root.deleteRecursively() }

    @Test fun personSheetListsRecentsThenPhotoCountAndHidesUnnamed() {
        val m = machine(); m.start()
        assertEquals(listOf("Cy", "Bo", "Ada", "Eli"), m.state.listedPeople.map { it.name })
        assertFalse(m.state.showSearch)
        m.search("e")
        assertEquals(listOf("Eli"), m.state.listedPeople.map { it.name })
        host.people = List(13) { person("p$it", "Person $it", it) }
        m.start()
        assertTrue(m.state.showSearch)
    }

    @Test fun autoTargetMakesFourMixedVersionsAndPreselectsTheFirst() {
        val m = machine(); m.start()
        m.pickPerson(m.state.listedPeople.first { it.name == "Ada" })
        val s = m.state
        assertEquals(SwapStage.STUDIO, s.stage)
        assertEquals(4, s.ready.size)
        // Head-capable engine: face, hair, face, hair.
        assertEquals(listOf(false, true, false, true), s.versions.map { it.hair })
        assertEquals(s.versions.first().key, s.selected)
        assertEquals(listOf(null) + s.versions.map { it.key }, s.pages)
        assertEquals("Version 4 ready", s.announcement)
        assertEquals(listOf(host.people[0].profileId), host.used)
    }

    @Test fun faceOnlyEngineNeverMakesHairVersions() {
        val m = machine(FakeIdentityEngineConfig(supportedModes = setOf(IdentityEditMode.FACE))); m.start()
        m.pickPerson(host.people[0])
        assertFalse(m.state.headCapable)
        assertTrue(m.state.versions.none { it.hair })
        m.refine(SwapRefine.HAIR)
        assertEquals(4, m.state.versions.size)
    }

    @Test fun askTargetWaitsForTapAndSmallFaceAsksFirst() {
        host.selection = TargetFaceSelection.Ask(listOf(faceA, faceB))
        val m = machine(); m.start()
        m.pickPerson(host.people[0])
        assertEquals(SwapStage.TARGET, m.state.stage)
        assertEquals(2, m.state.faces.size)
        m.tapFace(faceB)
        assertEquals(faceB, m.state.target)
        assertEquals(4, m.state.ready.size)

        host.selection = TargetFaceSelection.TooSmall(faceA)
        val small = machine(keepDir = File(root, "kept2")); small.start()
        small.pickPerson(host.people[0])
        assertTrue(small.state.notice is SwapNotice.FaceSmall)
        small.tapFace(faceA)
        assertTrue("a tap on the face is no answer", small.state.notice is SwapNotice.FaceSmall)
        assertTrue(small.state.versions.isEmpty())
        small.tryAnyway()
        assertEquals(4, small.state.ready.size)

        host.selection = TargetFaceSelection.NoFace
        val none = machine(keepDir = File(root, "kept3")); none.start()
        none.pickPerson(host.people[0])
        assertEquals(SwapNotice.NoFace, none.state.notice)
    }

    @Test fun tooFewPhotosOffersPhotosUsed() {
        host.tooFew = setOf(host.people[0].profileId)
        val m = machine(); m.start()
        m.pickPerson(host.people[0])
        assertEquals(SwapNotice.TooFewPhotos("Ada"), m.state.notice)
        m.openPhotosUsed()
        assertEquals(SwapSheet.PHOTOS_USED, m.state.sheet)
        assertEquals(4, m.state.photosUsed?.size)
    }

    @Test fun setupOfferDownloadsThenContinues() {
        host.setup = SwapSetupStatus.Needed(120)
        val m = machine(); m.start()
        m.pickPerson(host.people[0])
        assertEquals(SwapStage.SETUP, m.state.stage)
        assertEquals(SwapSetupUi.Offer(120), m.state.setup)
        host.downloadOk = false
        m.download()
        assertEquals(SwapSetupUi.Failed(120), m.state.setup)
        host.downloadOk = true
        m.download()
        assertNull(m.state.setup)
        assertEquals(4, m.state.ready.size)
    }

    @Test fun swipeOrderSelectionCompareAndSplitRules() {
        val m = machine(); m.start(); m.pickPerson(host.people[0])
        val keys = m.state.versions.map { it.key }
        m.select(null)
        assertNull(m.state.selected)
        m.select(keys[2])
        assertEquals(keys[2], m.state.selected)
        m.openCompareAll()
        assertEquals(SwapOverlay.CompareAll, m.state.overlay)
        m.select(keys[1])
        assertEquals(SwapOverlay.None, m.state.overlay)
        m.split(keys[3])
        assertEquals(SwapOverlay.Split(keys[1], keys[3]), m.state.overlay)
        // A third pick replaces the side shown longest.
        m.split(keys[0])
        assertEquals(SwapOverlay.Split(keys[3], keys[0]), m.state.overlay)
        m.close()
        assertEquals(SwapOverlay.None, m.state.overlay)
        assertEquals(SwapStage.STUDIO, m.state.stage)
    }

    @Test fun moreRefineHairAndLookChipsAddVersions() {
        val m = machine(); m.start()
        m.pickPerson(host.people.first { it.name == "Eli" })
        val first = m.state.versions.first()
        m.more()
        assertEquals(6, m.state.ready.size)
        m.refine(SwapRefine.MORE_NATURAL)
        val natural = m.state.versions.takeLast(2)
        assertTrue(natural.all { it.request.preferences.moreNatural && it.request.refinedFrom == first.key })
        m.refine(SwapRefine.HAIR)
        assertTrue(m.state.versions.takeLast(2).all { it.hair })
        assertEquals(listOf("Glasses"), m.state.otherLooks.map { it.label })
        m.useLook(SwapLook("gl", "Glasses"))
        assertTrue(m.state.versions.takeLast(2).all { it.request.lookId == "gl" })
        assertEquals(12, m.state.ready.size)
        // All appended to batch 1: no gap.
        assertTrue(m.state.versions.all { it.batch == 1 })
    }

    @Test fun lookChipAfterChangePersonUsesTheNewPersonEvenWithAnOldVersionSelected() {
        val m = machine(); m.start(); m.pickPerson(host.people.first { it.name == "Ada" })
        val adaVersion = m.state.versions.first().key
        m.changePerson()
        val eli = host.people.first { it.name == "Eli" }
        m.pickPerson(eli)
        // Pick one of Ada's versions, still in the strip, then Eli's "Glasses" chip.
        m.select(adaVersion)
        assertEquals(listOf("Glasses"), m.state.otherLooks.map { it.label })
        m.useLook(SwapLook("gl", "Glasses"))
        val made = m.state.versions.takeLast(2)
        assertTrue(made.all { it.request.profileId == eli.profileId && it.request.lookId == "gl" })
        assertTrue(made.all { it.status == VersionStatus.READY })
    }

    @Test fun finishedVersionsAreCopiedOnTheWorkerNotTheMainThread() {
        val onWorker = ThreadLocal.withInitial { false }
        val keptOn = ArrayList<Boolean>()
        val keeper = object : SwapVersionKeeper {
            val folder = FolderVersionKeeper(File(root, "kept"))
            override fun keep(key: Int, file: File): File? { keptOn += onWorker.get(); return folder.keep(key, file) }
            override fun clear() = folder.clear()
        }
        val m = SwapPersonMachine(
            host = host, engine = FakeIdentityEditEngine(FakeIdentityEngineConfig()), source = source,
            workspaceRoot = File(root, "work"), saver = saver, keeper = keeper,
            worker = { r -> val was = onWorker.get(); onWorker.set(true); try { r.run() } finally { onWorker.set(was) } },
            main = { r -> val was = onWorker.get(); onWorker.set(false); try { r.run() } finally { onWorker.set(was) } },
            sessionSeed = { 42L }
        )
        m.start(); m.pickPerson(host.people[0])
        assertEquals(4, m.state.ready.size)
        assertEquals(List(4) { true }, keptOn)
        assertTrue(m.state.ready.all { it.image?.handle?.contains("kept") == true })
    }

    @Test fun changePersonAndFaceKeepVersionsAndAppendABatch() {
        val m = machine(); m.start(); m.pickPerson(host.people[0])
        val firstBatch = m.state.versions.map { it.key }
        m.changePerson()
        assertEquals(SwapStage.PERSON, m.state.stage)
        m.pickPerson(host.people[1])
        assertEquals(8, m.state.ready.size)
        assertEquals(firstBatch, m.state.versions.take(4).map { it.key })
        assertEquals(2, m.state.versions.last().batch)
        assertEquals(m.state.versions[4].key, m.state.selected)
        m.changeFace()
        assertEquals(SwapStage.TARGET, m.state.stage)
        m.tapFace(faceB)
        assertEquals(12, m.state.ready.size)
        assertEquals(3, m.state.versions.last().batch)
        assertEquals(m.state.versions[8].key, m.state.selected)
    }

    @Test fun closeRuleLeavesAtOnceWithoutVersionsAndAsksWithThem() {
        val empty = machine(); empty.start()
        empty.close()
        assertEquals(SwapStage.FINISHED, empty.state.stage)

        val m = machine(keepDir = File(root, "k2")); m.start(); m.pickPerson(host.people[0])
        m.close()
        assertTrue(m.state.discardDialog)
        m.keepEditing()
        assertFalse(m.state.discardDialog)
        assertEquals(SwapStage.STUDIO, m.state.stage)
        m.close(); m.discard()
        assertEquals(SwapStage.FINISHED, m.state.stage)
        assertFalse(File(root, "k2").exists())
    }

    @Test fun oneFailedTileRetriesAndAllFailedOffersTryAgain() {
        val m = machine(FakeIdentityEngineConfig(failOnCall = mapOf(1 to IdentityFailureKind.UNKNOWN))); m.start()
        m.pickPerson(host.people[0])
        assertEquals(3, m.state.ready.size)
        val failed = m.state.versions.single { it.status == VersionStatus.FAILED }
        assertNull(m.state.notice)
        m.retry(failed.key)
        assertEquals(4, m.state.ready.size)

        val all = machine(FakeIdentityEngineConfig(failOnCall = (0..3).associateWith { IdentityFailureKind.UNKNOWN }),
            File(root, "k2")); all.start()
        all.pickPerson(host.people[0])
        assertEquals(SwapNotice.AllFailed, all.state.notice)
        all.tryAgain()
        assertEquals(4, all.state.ready.size)
        assertNull(all.state.notice)
    }

    @Test fun outOfMemoryStopsTheBatchWithPlainNotice() {
        val m = machine(FakeIdentityEngineConfig(outOfMemoryOnCall = 1)); m.start()
        m.pickPerson(host.people[0])
        assertEquals(SwapNotice.OutOfMemory, m.state.notice)
        assertEquals(1, m.state.ready.size)
        assertEquals(0, m.state.pending)
    }

    @Test fun saveUsesSelectedVersionWithLookAndRefineParent() {
        val m = machine(); m.start(); m.pickPerson(host.people.first { it.name == "Eli" })
        m.refine(SwapRefine.STRONGER_LIKENESS)
        val refined = m.state.versions.last()
        m.select(refined.key)
        m.save()
        assertEquals(SwapSave.Saved("content://synthetic/1"), m.state.save)
        val (candidate, variant, parent) = saver.saved.single()
        assertEquals(refined.candidate!!.id, candidate.id)
        assertEquals("cur", variant)
        assertEquals(m.state.versions.first().candidate!!.id, parent)
        // Saved: ✕ leaves without asking.
        m.close()
        assertEquals(SwapStage.FINISHED, m.state.stage)

        saver.ok = false
        val f = machine(keepDir = File(root, "k2")); f.start(); f.pickPerson(host.people[0])
        f.save()
        assertEquals(SwapSave.Failed, f.state.save)
    }

    @Test fun uncertainCopyNeedsExplicitConfirmationAndCancelDoesNotSave() {
        val challenge = nl.atlas.gallery.featureaiedit.save.AiEditSaveChallenge("v1:synthetic", setOf("journal"), emptySet())
        saver.uncertainty = challenge
        val m = machine(); m.start(); m.pickPerson(host.people[0])
        val selected = m.state.selected
        m.save()
        assertEquals(SwapSave.Uncertain(selected!!, challenge), m.state.save)
        m.save()
        assertEquals(1, saver.saved.size)
        m.cancelNewCopy()
        assertEquals(SwapSave.Idle, m.state.save)
        assertEquals(selected, m.state.selected)
        m.confirmNewCopy()
        assertEquals(1, saver.saved.size)
        m.save()
        assertEquals(SwapSave.Uncertain(selected, challenge), m.state.save)
        m.confirmNewCopy()
        assertEquals(SwapSave.Saved("content://synthetic/3"), m.state.save)
        assertEquals(listOf(null, null, challenge), saver.acknowledgements)
        m.confirmNewCopy()
        assertEquals(3, saver.saved.size)
    }

    @Test fun PeoplePhotoUrisAreLoadedAlongsideTheWholeLibrary() {
        host.personPhotos = setOf("p1", "p3")
        val m = machine(); m.start()

        m.choosePhotos("people:synthetic")

        assertEquals(setOf("p1", "p3"), m.state.pick!!.personPhotoUris)
        assertEquals(6, m.state.pick!!.photos.size)
        assertFalse(m.state.pick!!.loading)
    }

    @Test fun failedPhotoCatalogueReadRetainsTheOriginalFailure() {
        host.pickFailure = IllegalStateException("Synthetic picker read failed")
        val m = machine(); m.start()

        m.choosePhotos()

        val pick = m.state.pick!!
        assertFalse(pick.loading)
        assertTrue(pick.photos.isEmpty())
        assertTrue(pick.message!!.contains("IllegalStateException"))
        assertTrue(pick.message!!.contains("Synthetic picker read failed"))
        assertTrue(pick.failed)

        // "Try again" reads the library once more.
        host.pickFailure = null
        m.retryPhotos()
        assertFalse(m.state.pick!!.failed)
        assertEquals(6, m.state.pick!!.photos.size)
        assertEquals(null, m.state.pick!!.message)
    }

    @Test fun failedReferenceWritesKeepThePickWithTheOriginalFailure() {
        val m = machine(); m.start()
        fun chooseFour() {
            val photos = m.state.pick!!.photos
            m.togglePick(photos[1]); m.answerWhichFace(faceB.box)
            m.togglePick(photos[0])
            host.matchResult = 0
            m.togglePick(photos[3])
            assertTrue(m.state.pick!!.canContinue)
        }

        // New person: naming confirm with a failing createProfile.
        host.createFailure = IllegalStateException("Synthetic profile write failed")
        m.choosePhotos(); chooseFour()
        m.pickNext(); m.nameChanged("Synthetic Sam")
        val cleared = host.pickSessionsCleared
        m.pickDone()
        assertEquals(SwapSheet.CHOOSE_PHOTOS, m.state.sheet)
        assertTrue(m.state.pick!!.message!!.contains("IllegalStateException"))
        assertTrue(m.state.pick!!.message!!.contains("Synthetic profile write failed"))
        // #1202: the chosen photos and their files are kept, so trying again saves them.
        assertEquals(cleared, host.pickSessionsCleared)
        assertEquals(3, m.state.pick!!.chosen.size)
        assertTrue(m.state.pick!!.naming)

        // Existing person: "+ Add photos" with a failing addReferences.
        host.addFailure = IllegalStateException("Synthetic reference write failed")
        m.closeSheet(); m.closeSheet()
        assertTrue("what was chosen does not go without a question", m.state.pick!!.leaving)
        m.discardChoice()
        assertEquals(cleared + 1, host.pickSessionsCleared)
        m.choosePhotos(forProfile = "p1"); chooseFour()
        val begun = host.pickSessionsCleared
        m.pickNext()
        assertEquals(SwapSheet.CHOOSE_PHOTOS, m.state.sheet)
        assertTrue(m.state.pick!!.message!!.contains("Synthetic reference write failed"))
        assertEquals(begun, host.pickSessionsCleared)
        host.addFailure = null
        m.pickNext()
        assertEquals(listOf("p2", "p1", "p4"), host.added)
        assertEquals(SwapSheet.PHOTOS_USED, m.state.sheet)
        assertEquals("and only then the files go", begun + 1, host.pickSessionsCleared)
    }

    /** A flow whose worker runs when the test says so. */
    private fun waitingMachine(queue: ArrayDeque<Runnable>) = SwapPersonMachine(
        host = host, engine = FakeIdentityEditEngine(FakeIdentityEngineConfig()), source = source,
        workspaceRoot = File(root, "work"), saver = saver, keeper = FolderVersionKeeper(File(root, "kept")),
        worker = { queue.addLast(it) }, main = { it.run() }, sessionSeed = { 42L })
    private fun ArrayDeque<Runnable>.drain() { while (isNotEmpty()) removeFirst().run() }

    /** #1202: one photo tapped again and again while its face is looked for is prepared and chosen once. */
    @Test fun repeatedTapsPrepareAPhotoOnce() {
        val queue = ArrayDeque<Runnable>()
        val m = waitingMachine(queue); m.start(); m.choosePhotos(); queue.drain()
        val photos = m.state.pick!!.photos
        repeat(3) { m.togglePick(photos[0]) }
        m.togglePick(photos[2]); m.togglePick(photos[3])
        assertEquals(setOf("p1", "p3", "p4"), m.state.pick!!.preparing)
        queue.drain()
        assertEquals(listOf("p1", "p3", "p4"), host.prepared)
        assertEquals(listOf("p1", "p3", "p4"), m.state.pick!!.chosen.map { it.first.id })
        assertTrue(m.state.pick!!.canContinue)
        m.togglePick(photos[1])
        assertFalse("not while a tapped photo is on its way", m.state.pick!!.canContinue)
    }

    /** #1202: an answer that comes after its choice was left changes nothing in the next one. */
    @Test fun aLateAnswerOfAnEarlierChoiceIsDropped() {
        val queue = ArrayDeque<Runnable>()
        val m = waitingMachine(queue); m.start(); m.choosePhotos(); queue.drain()
        m.togglePick(m.state.pick!!.photos[0])
        m.closeSheet()
        m.choosePhotos()
        queue.drain()
        assertEquals(listOf("p1"), host.prepared)
        assertTrue(m.state.pick!!.chosen.isEmpty())
        assertTrue(m.state.pick!!.preparing.isEmpty())
        assertEquals("a later file of the same photo is not touched", emptyList<String>(), host.discarded)
    }

    /** #1202: photos tapped one after the other each get their answer, also behind a question about the first. */
    @Test fun aSecondPhotoWaitsForTheQuestionAboutTheFirst() {
        val queue = ArrayDeque<Runnable>()
        val m = waitingMachine(queue); m.start(); m.choosePhotos(); queue.drain()
        val photos = m.state.pick!!.photos
        listOf(1, 5, 0).forEach { m.togglePick(photos[it]) }
        queue.drain()
        assertEquals("p2", m.state.pick!!.asking!!.id)
        m.answerWhichFace(faceB.box)
        assertEquals("p6", m.state.pick!!.asking!!.id)
        assertEquals(SwapSheet.WHICH_FACE, m.state.sheet)
        m.answerWhichFace(null)
        queue.drain()
        assertEquals(SwapSheet.CHOOSE_PHOTOS, m.state.sheet)
        assertEquals(listOf("p2", "p1"), m.state.pick!!.chosen.map { it.first.id })
        assertEquals("a skipped photo gives its file back", listOf("p6"), host.discarded)
    }

    @Test fun aPhotoThatCannotBeUsedSaysWhyAndIsNotChosen() {
        val m = machine(); m.start(); m.choosePhotos()
        m.togglePick(m.state.pick!!.photos[4])
        assertEquals("No clear face in this photo. Try another one.", m.state.pick!!.message)
        host.prepareFailure = SwapPickRefused("This photo is no longer in your library.")
        m.togglePick(m.state.pick!!.photos[0])
        assertEquals("This photo is no longer in your library.", m.state.pick!!.message)
        host.prepareFailure = java.io.IOException("Synthetic decode failed")
        m.togglePick(m.state.pick!!.photos[0])
        assertTrue(m.state.pick!!.message!!.contains("java.io.IOException: Synthetic decode failed"))
        assertTrue(m.state.pick!!.message!!.contains("at nl.atlas.gallery"))
        assertTrue(m.state.pick!!.chosen.isEmpty())
        assertTrue(m.state.pick!!.preparing.isEmpty())
    }

    /** #1202: an open chooser follows the library and the access to it, and keeps the rest of the choice. */
    @Test fun anOpenChooserFollowsTheLibrary() {
        val queue = ArrayDeque<Runnable>()
        val m = waitingMachine(queue); m.start()
        host.personPhotos = setOf("p1")
        m.libraryIs("library 1", "grant 1", "people 1")
        m.choosePhotos("people:synthetic"); queue.drain()
        val session = m.state.pick!!.session
        listOf(0, 2, 3).forEach { m.togglePick(m.state.pick!!.photos[it]) }
        queue.drain()

        // Nothing new: nothing is read.
        m.libraryIs("library 1", "grant 1", "people 1")
        assertTrue(queue.isEmpty())

        // People found more photos of this person.
        host.personPhotos = setOf("p1", "p4")
        m.libraryIs("library 1", "grant 1", "people 2"); queue.drain()
        assertEquals(setOf("p1", "p4"), m.state.pick!!.personPhotoUris)

        // A photo was deleted: it is not chosen any more. The photos on screen stay until the new ones are read.
        host.pickPhotos = host.pickPhotos.filter { it.id != "p3" }
        m.libraryIs("library 2", "grant 1", "people 2")
        assertEquals(6, m.state.pick!!.photos.size)
        queue.drain()
        assertEquals(5, m.state.pick!!.photos.size)
        assertEquals(listOf("p1", "p4"), m.state.pick!!.chosen.map { it.first.id })
        assertEquals(listOf("p3"), host.discarded)

        // Less access: nothing of before stays on screen, not even until the next reading.
        host.pickPhotos = host.pickPhotos.take(1)
        host.personPhotos = null
        m.libraryIs("library 3", "grant 2", "people 2")
        assertTrue(m.state.pick!!.photos.isEmpty())
        assertTrue(m.state.pick!!.loading)
        assertEquals(null, m.state.pick!!.personPhotoUris)
        queue.drain()
        assertEquals(1, m.state.pick!!.photos.size)
        assertEquals(listOf("p1"), m.state.pick!!.chosen.map { it.first.id })
        assertEquals("the same choice", session, m.state.pick!!.session)
    }

    /** #1202: with other access, Next waits until it is known which of the chosen photos may still be used. */
    @Test fun nextWaitsForTheLibraryOfAnotherAccess() {
        val queue = ArrayDeque<Runnable>()
        val m = waitingMachine(queue); m.start()
        m.libraryIs("library 1", "grant 1", "people 1")
        m.choosePhotos(); queue.drain()
        listOf(0, 2, 3).forEach { m.togglePick(m.state.pick!!.photos[it]) }
        queue.drain()
        assertTrue(m.state.pick!!.canContinue)
        m.libraryIs("library 1", "grant 2", "people 1")
        assertEquals(3, m.state.pick!!.chosen.size)
        assertFalse(m.state.pick!!.canContinue)
        queue.drain()
        assertTrue(m.state.pick!!.canContinue)
    }

    /** #1202: of two readings that overlap, the older one is not shown. */
    @Test fun onlyTheLastReadingOfTheLibraryIsShown() {
        val queue = ArrayDeque<Runnable>()
        val results = ArrayDeque<Runnable>()
        val m = SwapPersonMachine(host = host, engine = FakeIdentityEditEngine(FakeIdentityEngineConfig()), source = source,
            workspaceRoot = File(root, "work"), saver = saver, keeper = FolderVersionKeeper(File(root, "kept")),
            worker = { queue.addLast(it) }, main = { results.addLast(it) }, sessionSeed = { 42L })
        m.libraryIs("library 1", "grant 1", null)
        m.choosePhotos(); queue.drain()
        m.libraryIs("library 2", "grant 2", null)
        results.drain()
        assertTrue("read under the earlier access", m.state.pick!!.photos.isEmpty())
        assertTrue(m.state.pick!!.loading)
        host.pickPhotos = host.pickPhotos.take(2)
        queue.drain(); results.drain()
        assertEquals(2, m.state.pick!!.photos.size)
    }

    @Test fun leavingAChoiceAsksOnce() {
        val m = machine(); m.start(); m.choosePhotos()
        m.togglePick(m.state.pick!!.photos[0])
        m.close()
        assertTrue(m.state.pick!!.leaving)
        m.keepChoosing()
        assertFalse(m.state.pick!!.leaving)
        assertEquals(1, m.state.pick!!.chosen.size)
        m.close(); m.discardChoice()
        assertEquals(SwapSheet.NONE, m.state.sheet)
        assertEquals(null, m.state.pick)
        m.choosePhotos(); m.close()
        assertEquals("nothing chosen, nothing to ask", SwapSheet.NONE, m.state.sheet)
    }

    @Test fun choosePhotosAsksWhichFaceThenNamesAndContinues() {
        val m = machine(); m.start()
        m.choosePhotos()
        val photos = m.state.pick!!.photos
        // The first photo has nothing to match against: a multi-face photo always asks.
        m.togglePick(photos[1])
        assertEquals(SwapSheet.WHICH_FACE, m.state.sheet)
        m.answerWhichFace(faceB.box)
        assertEquals(SwapSheet.CHOOSE_PHOTOS, m.state.sheet)
        m.togglePick(photos[0])
        assertFalse(m.state.pick!!.canContinue)
        host.matchResult = 0
        m.togglePick(photos[3])
        assertTrue(m.state.pick!!.canContinue)
        m.pickNext()
        assertTrue(m.state.pick!!.naming)
        m.nameChanged("Synthetic Sam")
        m.pickDone()
        assertEquals(SwapSheet.NONE, m.state.sheet)
        assertEquals("Synthetic Sam", m.state.person?.name)
        assertEquals(4, m.state.ready.size)
    }

    @Test fun photosUsedRemoveAndForget() {
        val m = machine(); m.start()
        m.openPhotosUsed(host.people[0])
        m.removeReference("r1")
        assertEquals(listOf("r0", "r2", "r3"), m.state.photosUsed!!.map { it.id })
        m.askForget()
        assertTrue(m.state.forgetDialog)
        m.forget()
        assertEquals(listOf(host.people[0].profileId), host.forgotten)
        assertTrue(m.state.listedPeople.none { it.name == "Ada" })
    }

    @Test fun snapshotRestoresVersionsAndChosenVersionAfterProcessDeath() {
        val keep = File(root, "kept")
        val m = machine(keepDir = keep); m.start(); m.pickPerson(host.people[0])
        val chosen = m.state.versions[2]
        m.select(chosen.key)
        val snap = m.snapshot()
        // Process death: sessions are gone, the kept files stay.
        val restored = machine(keepDir = keep)
        restored.restore(snap)
        val s = restored.state
        assertEquals(SwapStage.STUDIO, s.stage)
        assertEquals(chosen.key, s.selected)
        assertEquals(4, s.ready.size)
        assertEquals(chosen.candidate!!.id, s.selectedVersion!!.candidate!!.id)
        assertEquals(chosen.candidate!!.variation, s.selectedVersion!!.candidate!!.variation)
        assertNotNull(s.person)
        // Still savable, and More works again after the restart.
        restored.save()
        assertEquals(chosen.candidate!!.id, saver.saved.single().first.id)
        restored.more()
        assertEquals(6, restored.state.ready.size)
    }
}
