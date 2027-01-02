package nl.atlas.gallery.featurenotes

import nl.atlas.gallery.featurecollections.CollectionsFixtures.FULL
import nl.atlas.gallery.featurecollections.CollectionsFixtures.fingerprint
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import nl.atlas.gallery.featurecollections.MediaByteView
import nl.atlas.gallery.featurepeople.groups.PersonGroupBackup
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec as Codec
import nl.atlas.gallery.featurepersistence.NativePeopleNamesSnapshot
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhotoNoteBackupTest {
    private val people = NativePeopleNamesSnapshot(
        mapOf("native-one" to "Example"), emptySet(), emptyMap(), emptySet(),
        setOf("a".repeat(32) to "native-one"), emptySet(), emptyMap()
    )

    private fun store() = PhotoNoteStore(RuntimeEnvironment.getApplication(), dbName = null)

    @Test fun oldDocumentsAndOldReadersKeepNames() = store().use { source ->
        val old = Codec.encode(people)
        assertEquals(people, Codec.decode(old))
        assertArrayEquals(old, PhotoNoteBackup.include(old, source.notes()))
        source.write(photo(1), "On the pier", 10)
        val bytes = PhotoNoteBackup.include(old, source.notes())
        PhotoNoteBackup.restore(source, Codec.decodeWithExtras(bytes).notes)
        assertEquals(1, source.counts().live)
        assertEquals(1, source.counts().total)
        val legacy = Codec.decodePeopleSections(bytes)
        assertEquals(people.names, legacy.names)
        assertTrue(legacy.rejected.containsAll(people.rejected))
        assertEquals(people, Codec.decode(bytes))
        assertEquals(1, Codec.preview(bytes).reviewDecisions)
        assertNotEquals(Codec.checksum(old), Codec.preview(bytes).checksum)
    }

    @Test fun memoriesAndGroupsShareOneDocument() = store().use { source ->
        source.write(photo(1), "On the pier", 10)
        val notes = PhotoNoteBackup.include(Codec.encode(people), source.notes())
        assertArrayEquals(notes, PersonGroupBackup.include(notes, PersonGroupState()))
        val groups = PersonGroupState(mapOf("native-one" to PersonGroups("Partner")))
        val bytes = PersonGroupBackup.include(notes, groups)
        val backup = Codec.decodeWithExtras(bytes)
        assertEquals(people, backup.people)
        assertEquals(groups, backup.groups)
        assertEquals("On the pier", backup.notes.single().text)
        assertEquals(1, Codec.preview(bytes).reviewDecisions)
    }

    @Test fun roundTripUnknownThenFindsRenamedPhotoByBytes() = store().use { source ->
        val p = photo(1)
        val fp = fingerprint(42, p.sizeBytes)
        val written = source.write(p, "Draft", 10, fp)
        val text = "Private 🌊\n".repeat(7000)
        source.change(written.id, text, 20)
        val bytes = PhotoNoteBackup.include(Codec.encode(people), source.notes())
        store().use { target ->
            PhotoNoteBackup.restore(target, Codec.decodeWithExtras(bytes).notes)
            PhotoNoteBackup.relink(target, emptyList(), FULL, { _, _ -> null }, fp.view)
            val note = target.unknownNotes().single()
            assertEquals(written.uid, note.uid)
            assertEquals(10L, note.createdAtMillis)
            assertEquals(20L, note.updatedAtMillis)
            assertTrue(text == note.text)
            assertEquals(written.ref.copy(binding = null, ownWrite = null), note.ref)
            assertNull(target.readForPhoto(p, FULL))
            val moved = photo(9, size = p.sizeBytes)
            PhotoNoteBackup.relink(target, listOf(p), FULL, { _, _ -> fingerprint(99, p.sizeBytes) }, fp.view)
            assertEquals(note, target.unknownNotes().single())
            PhotoNoteBackup.relink(target, listOf(moved), FULL, { _, _ -> fp }, fp.view)
            assertEquals(note.uid, target.readForPhoto(moved, FULL)?.note?.uid)
        }
    }

    @Test fun repeatedRestoreKeepsOtherMemoriesAndBothVersionsOfOneMemory() = store().use { source ->
        val p = photo(12)
        val original = source.write(p, "Original", 1)
        source.write(p, "Second", 2)
        val bytes = PhotoNoteBackup.include(Codec.encode(people), source.notes())
        store().use { target ->
            target.write(photo(4), "Unrelated", 3)
            target.write(p, "Local edit", 4, uid = original.uid)
            repeat(2) { PhotoNoteBackup.restore(target, Codec.decodeWithExtras(bytes).notes) }
            PhotoNoteBackup.relink(target, listOf(p, photo(4)), FULL, { _, _ -> null }, MediaByteView.REDACTED)
            assertEquals(4, target.notes().size)
            assertEquals(setOf("Original", "Second", "Local edit"),
                target.readAllForPhoto(p, FULL).map { it.note.text }.toSet())
            assertEquals("Unrelated", target.readForPhoto(photo(4), FULL)?.note?.text)
        }
    }

    @Test fun damagedBackupDoesNotDiscloseText() = store().use { source ->
        val secret = "Synthetic private memory"
        source.write(photo(1), secret, 10)
        val bytes = PhotoNoteBackup.include(Codec.encode(people), source.notes())
        assertFalse(Codec.decodeWithExtras(bytes).toString().contains(secret))
        val raw = Codec.decodePeopleSections(bytes)
        val chunks = raw.rejected - people.rejected
        val incomplete = Codec.encode(raw.copy(rejected = raw.rejected - chunks.first()))
        val malformed = assertThrows(IllegalArgumentException::class.java) { Codec.preview(incomplete) }
        assertFalse(malformed.stackTraceToString().contains(secret))
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        val failure = assertThrows(IllegalArgumentException::class.java) { Codec.preview(bytes) }
        assertFalse(failure.stackTraceToString().contains(secret))
        assertFalse(ShadowLog.getLogs().any {
            secret in it.msg.orEmpty() || secret in it.throwable?.stackTraceToString().orEmpty()
        })
    }
}
