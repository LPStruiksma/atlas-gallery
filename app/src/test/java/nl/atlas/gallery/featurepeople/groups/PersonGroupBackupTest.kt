package nl.atlas.gallery.featurepeople.groups

import nl.atlas.gallery.featurenotes.PhotoNoteBackup
import nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec as Codec
import nl.atlas.gallery.featurepersistence.NativePeopleNamesImportResult
import nl.atlas.gallery.featurepersistence.NativePeopleNamesSnapshot
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class PersonGroupBackupTest {
    private val people = NativePeopleNamesSnapshot(
        mapOf("a" to "Example", "b" to "Sample"), emptySet(), emptyMap(), emptySet(),
        setOf("a".repeat(32) to "a"), emptySet(), emptyMap()
    )
    private val names = Codec.encode(people)
    private val groups = PersonGroupState(mapOf(
        "a" to PersonGroups("Friend", setOf("Université", "友達")),
        "b" to PersonGroups("Partner", setOf("A".repeat(150)))
    ))

    @Test fun namesAloneAreUnchangedAndOlderReadersCanStillReadCombinedDocument() {
        assertArrayEquals(names, PersonGroupBackup.include(names, PersonGroupState()))
        assertEquals(PersonGroupState(), Codec.decodeWithExtras(names).groups)
        val document = PersonGroupBackup.include(names, groups)
        val legacy = PhotoNoteBackup.extract(Codec.decodePeopleSections(document)).first
        assertEquals(people.names, legacy.names)
        assertTrue(legacy.rejected.containsAll(people.rejected))
        assertEquals(people, Codec.decode(document))
        assertEquals(1, Codec.preview(document).reviewDecisions)
        assertEquals(groups, Codec.decodeWithExtras(document).groups)
    }

    @Test fun groupPayloadIsIndependentOfNamesAndReviewKeysAndRejectsLocations() {
        val changed = people.copy(names = mapOf("a" to "Another", "b" to "Name"), rejected = emptySet())
        fun chunks(snapshot: NativePeopleNamesSnapshot) =
            Codec.decodePeopleSections(PersonGroupBackup.include(Codec.encode(snapshot), groups)).rejected - snapshot.rejected
        assertEquals(chunks(people), chunks(changed))
        val invalid = groups.edit("content://media/1", PersonGroups("Friend")).after
        assertThrows(IllegalArgumentException::class.java) { PersonGroupBackup.include(names, invalid) }
    }

    @Test fun restoreMergesOnceKeepsLocalSpellingAndRelationshipAndCountsUnnamedPeople() {
        val directory = Files.createTempDirectory("atlas-groups").toFile()
        try {
            val store = PersonGroupFileStore.inFilesDir(directory)
            val local = PersonGroups("Sibling", setOf("universite", "Chess"))
            store.write(PersonGroupState(mapOf("a" to local, "other" to PersonGroups("Family"))))
            val incoming = groups.edit("unknown", PersonGroups("Neighbour")).after
            val backup = Codec.decodeWithExtras(PersonGroupBackup.include(names, incoming))
            fun restore() = PersonGroupBackup.restore(store, backup.groups, backup.people.names.keys)
            assertEquals(NativePeopleNamesImportResult(2, 1), restore())
            val expected = PersonGroupState(mapOf(
                "a" to PersonGroups("Sibling", setOf("universite", "Chess", "友達")),
                "b" to groups.members.getValue("b"), "other" to PersonGroups("Family")
            ))
            val reopened = PersonGroupFileStore(directory.resolve("people/person-groups-v1.txt"))
            assertEquals(expected, reopened.read())
            assertEquals(NativePeopleNamesImportResult(0, 1), restore())
            assertEquals(expected, reopened.read())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun missingMiddleOrLastChunkFailsPreviewEvenWithFreshChecksum() {
        val raw = Codec.decodePeopleSections(PersonGroupBackup.include(names, groups))
        val chunks = (raw.rejected - people.rejected).sortedBy { it.second }
        assertTrue(chunks.size >= 3)
        for (missing in listOf(chunks[1], chunks.last())) {
            val damaged = Codec.encode(raw.copy(rejected = raw.rejected - missing))
            assertThrows(IllegalArgumentException::class.java) { Codec.preview(damaged) }
        }
    }
}
