package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurecollections.AlbumNameCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1855 ALBUM-M1c: the empty-folder registry, its store format and the Folders/picker lists. */
class EmptyFolderRegistryTest {
    private class MemoryStore(var value: String? = null) : EmptyFolderStore {
        var writes = 0
        override fun read() = value
        override fun write(value: String) { this.value = value; writes++ }
    }

    private var now = 1_000L
    private val store = MemoryStore()
    private val registry = EmptyFolderRegistry(store) { now++ }
    private val trips = AlbumBucketKey("external_primary", "Pictures/Trips/")
    private val camera = AlbumBucketKey("external_primary", "DCIM/Camera/")

    @Test fun createKeepsVolumeAndNormalizedPathUnderPictures() {
        val change = registry.create("  Trips ", listOf(camera))
        assertEquals(EmptyFolderChange.Created(EmptyFolder("external_primary", "Pictures/Trips/", 1_000L)), change)
        assertEquals(listOf("Pictures/Trips/"), registry.entries().map { it.relativePath })
        assertEquals("Trips", registry.entries().single().name)
    }

    @Test fun survivesRelaunchThroughTheStore() {
        registry.create("Trips", emptyList())
        registry.create("Beach", emptyList())
        val relaunched = EmptyFolderRegistry(MemoryStore(store.value))
        assertEquals(listOf("Pictures/Beach/", "Pictures/Trips/"), relaunched.entries().map { it.relativePath })
    }

    @Test fun duplicateOfARealOrEmptyFolderIsRefusedAndChangesNothing() {
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.EXISTS), registry.create("trips", listOf(trips)))
        assertEquals(0, store.writes)
        registry.create("Beach", emptyList())
        val before = store.value
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.EXISTS), registry.create("BEACH", emptyList()))
        // "external" and "external_primary" are the same storage.
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.EXISTS),
            registry.create("Trips", listOf(AlbumBucketKey("external", "Pictures/Trips/"))))
        assertEquals(before, store.value)
    }

    @Test fun invalidNamesAreRefused() {
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.BLANK), registry.create("   ", emptyList()))
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.DOT_NAME), registry.create(".hidden", emptyList()))
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.BAD_CHARACTER), registry.create("a/b", emptyList()))
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.TOO_LONG),
            registry.create("x".repeat(MAX_ALBUM_NAME_CHARS + 1), emptyList()))
        assertTrue(registry.entries().isEmpty())
        assertEquals(0, store.writes)
    }

    @Test fun renameChangesOnlyTheRegistryAndKeepsTheParent() {
        registry.create("Trips", emptyList())
        val change = registry.rename(AlbumBucketKey("external", "pictures/trips/"), "Holidays", listOf(camera))
        assertTrue(change is EmptyFolderChange.Renamed)
        assertEquals(listOf("Pictures/Holidays/"), registry.entries().map { it.relativePath })
        assertEquals(1_000L, registry.entries().single().createdAtMillis)
    }

    @Test fun renameToACaseChangeOfItselfIsAllowedSameNameIsUnchanged() {
        registry.create("Trips", emptyList())
        val writes = store.writes
        assertEquals(EmptyFolderChange.Unchanged, registry.rename(trips, "Trips", emptyList()))
        assertEquals(writes, store.writes)
        assertTrue(registry.rename(trips, "TRIPS", emptyList()) is EmptyFolderChange.Renamed)
        assertEquals("Pictures/TRIPS/", registry.entries().single().relativePath)
    }

    @Test fun renameCollisionInvalidAndMissingLeaveTheRegistryUnchanged() {
        registry.create("Trips", emptyList())
        registry.create("Beach", emptyList())
        val before = store.value
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.EXISTS), registry.rename(trips, "beach", emptyList()))
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.EXISTS),
            registry.rename(trips, "Camera2", listOf(AlbumBucketKey("external_primary", "Pictures/Camera2/"))))
        assertEquals(EmptyFolderChange.Refused(AlbumNameProblem.BAD_CHARACTER), registry.rename(trips, "a:b", emptyList()))
        assertEquals(EmptyFolderChange.Missing,
            registry.rename(AlbumBucketKey("external_primary", "Pictures/Gone/"), "X", emptyList()))
        assertEquals(before, store.value)
    }

    @Test fun deleteRemovesOnlyThatEntryAndNothingBringsItBack() {
        registry.create("Trips", emptyList())
        registry.create("Beach", emptyList())
        assertTrue(registry.delete(trips) is EmptyFolderChange.Deleted)
        assertEquals(EmptyFolderChange.Missing, registry.delete(trips))
        // Refresh, reconcile and relaunch never resurrect a deleted empty folder.
        registry.reconcile(listOf(camera))
        registry.reconcile(emptyList())
        assertEquals(listOf("Pictures/Beach/"), EmptyFolderRegistry(MemoryStore(store.value)).entries().map { it.relativePath })
    }

    @Test fun firstRealItemReconcilesThePlaceholderAway() {
        registry.create("Trips", emptyList())
        registry.create("Beach", emptyList())
        // MediaStore now lists the folder (case may differ): the empty entry goes, the other stays.
        val dropped = registry.reconcile(listOf(camera, AlbumBucketKey("external", "Pictures/trips/")))
        assertEquals(listOf("Pictures/Trips/"), dropped.map { it.relativePath })
        assertEquals(listOf("Pictures/Beach/"), registry.entries().map { it.relativePath })
        // Moving everything out later does not bring the empty folder back.
        registry.reconcile(listOf(camera))
        assertEquals(listOf("Pictures/Beach/"), registry.entries().map { it.relativePath })
    }

    @Test fun reconcileNeedsPositiveEvidence() {
        registry.create("Trips", emptyList())
        val writes = store.writes
        assertTrue(registry.reconcile(emptyList()).isEmpty())
        // Same path on another volume is another folder.
        assertTrue(registry.reconcile(listOf(AlbumBucketKey("1234-abcd", "Pictures/Trips/"))).isEmpty())
        assertEquals(writes, store.writes)
        assertEquals(1, registry.entries().size)
    }

    @Test fun staleOrMalformedStoredLinesAreDroppedNeverGuessed() {
        val f = '\u0001'
        val stored = listOf(
            "external_primary${f}Pictures/Trips/${f}5",
            "external_primary${f}Pictures/trips/${f}9", // second line for the same folder
            "external_primary${f}/sdcard/Abs/${f}6",     // absolute path
            "external_primary${f}Pictures/.hidden/${f}7",
            "external_primary${f}Pictures/NoSlash${f}7",
            "${f}Pictures/NoVolume/${f}7",
            "external_primary${f}Pictures/BadTime/${f}soon",
            "garbage"
        ).joinToString("\n")
        assertEquals(listOf(EmptyFolder("external_primary", "Pictures/Trips/", 5L)), decodeEmptyFolders(stored))
        assertEquals(stored.lines().first(), encodeEmptyFolders(decodeEmptyFolders(stored)))
        // Every unused line keeps its full record and exact reason.
        assertEquals(listOf(
            "same-folder-as volume=external_primary path=Pictures/Trips/",
            "absolute-path",
            "dot-component index=1",
            "path-without-trailing-slash",
            "blank-volume",
            "created-at-not-a-number value=\"soon\"",
            "field-count=1 expected=3"
        ), decodeEmptyFolderStore(stored).rejected.map { it.reason })
        assertEquals(stored.lines().drop(1), decodeEmptyFolderStore(stored).rejected.map { it.line })
    }

    @Test fun laterChangesNeverEraseRejectedLines() {
        val f = '\u0001'
        val bad = "external_primary${f}/sdcard/Abs/${f}6"
        val memory = MemoryStore(bad)
        val withBad = EmptyFolderRegistry(memory) { 50L }
        withBad.create("Trips", emptyList())
        withBad.delete(trips)
        withBad.reconcile(listOf(camera))
        assertEquals(bad, memory.value)
        assertEquals(listOf("absolute-path"), withBad.rejected().map { it.reason })
    }

    @Test fun foldersListShowsEmptyFoldersFirstAndNeverTwice() {
        registry.create("Trips", emptyList())
        registry.create("Beach", emptyList())
        val real = listOf(summary("DCIM/Camera/"), summary("Pictures/Trips/"))
        val shown = withEmptyFolders(real, registry.entries())
        assertEquals(listOf("Pictures/Beach/", "DCIM/Camera/", "Pictures/Trips/"), shown.map { it.relativePath })
        val beach = shown.first()
        assertEquals(0, beach.mediaCount)
        assertEquals(null, beach.coverMedia)
        assertEquals("Beach", beach.title)
        assertTrue(withEmptyFolders(real, emptyList()) === real)
    }

    @Test fun physicalFolderKeysComeFromTheInventory() {
        val media = listOf(record(1, "DCIM/Camera/"), record(2, "DCIM/Camera/"), record(3, "Pictures/Trips/", "1234-abcd"))
        assertEquals(setOf(camera.copy(volumeName = "external_primary"),
            AlbumBucketKey("1234-abcd", "Pictures/Trips/")), physicalFolderKeys(media))
    }

    @Test fun liveNameCheckUsesFolderWording() {
        assertEquals(AlbumNameCheck.Blank, emptyFolderNameCheck(" ", emptyList()))
        assertEquals(AlbumNameCheck.Ok, emptyFolderNameCheck("Trips", listOf(camera)))
        assertEquals(AlbumNameCheck.Problem("A folder with this name already exists"),
            emptyFolderNameCheck("trips", listOf(trips)))
        assertEquals(AlbumNameCheck.Blank, emptyFolderNameCheck("Trips", emptyList(), current = "Trips"))
    }

    private fun summary(path: String) = AlbumSummary(path, path.trimEnd('/').substringAfterLast('/'),
        3, 3, 0, null, false, 10L, "external_primary")

    private fun record(id: Long, path: String, volume: String = "external_primary") = MediaRecord(
        id, "content://media/$volume/images/media/$id", "IMG_$id.jpg", path, 10L, 10L, false, volumeName = volume)
}
