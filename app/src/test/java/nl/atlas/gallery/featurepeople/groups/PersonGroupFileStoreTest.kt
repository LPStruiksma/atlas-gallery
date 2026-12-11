package nl.atlas.gallery.featurepeople.groups

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PersonGroupFileStoreTest {
    @Test fun restartRetainsUnicodeLabelsAndStablePersonKeys() {
        val directory = Files.createTempDirectory("atlas-groups").toFile()
        try {
            val store = PersonGroupFileStore(directory.resolve("people/groups.txt"))
            val expected = PersonGroupState(mapOf(
                "native-opaque-id" to PersonGroups("Partner", setOf("Universiteit van Amsterdam", "友達")),
                "v4:42" to PersonGroups(groups = setOf("Family"))))
            store.write(expected)
            assertEquals(expected, PersonGroupFileStore(directory.resolve("people/groups.txt")).read())
            assertEquals(expected, PersonGroupCodec.decode(PersonGroupCodec.encode(expected)))
            val merged = expected.merge("native-opaque-id", "v4:42")
            store.write(merged)
            assertEquals(merged, store.read())
            store.write(merged.delete("v4:42"))
            assertTrue(store.read().members.isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun corruptionIsReportedAndNeverReplacedByEmptyState() {
        val directory = Files.createTempDirectory("atlas-groups").toFile()
        try {
            val file = directory.resolve("groups.txt")
            val store = PersonGroupFileStore(file)
            val state = PersonGroupState(mapOf("key" to PersonGroups("Family")))
            store.write(state)
            val saved = file.readText()
            val damaged = saved.replace("atlas-person-groups-v1", "unknown-version")
            file.writeText(damaged)
            try {
                store.read()
                fail("Corrupt file must not masquerade as empty memberships")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("header"))
                assertEquals(damaged, file.readText())
            }
            file.writeText(saved)
            assertEquals(state, store.read())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun malformedDuplicateAndMissingFieldsFailWithoutPartialRestore() {
        val entry = PersonGroupCodec.encode(PersonGroupState(mapOf("a" to PersonGroups("Friend"))))
        val dataLine = entry.lines()[1]
        for (invalid in listOf(
            "atlas-person-groups-v1\n" + dataLine + "\n" + dataLine + "\n",
            "atlas-person-groups-v1\nnot-enough-fields\n",
            "atlas-person-groups-v1\n\n"
        )) {
            try {
                PersonGroupCodec.decode(invalid)
                fail("Invalid persisted data was accepted")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message!!.isNotBlank())
            }
        }
    }
}
