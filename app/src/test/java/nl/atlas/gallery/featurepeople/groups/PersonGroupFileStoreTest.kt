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

    @Test fun missingOrWrongEndCountAndEmptyFileAreRefusedInPlace() {
        val directory = Files.createTempDirectory("atlas-groups").toFile()
        try {
            val file = directory.resolve("groups.txt")
            val store = PersonGroupFileStore(file)
            assertEquals(PersonGroupState(), store.read())
            store.write(PersonGroupState(mapOf("a" to PersonGroups("Friend"), "b" to PersonGroups("Partner"))))
            val saved = file.readText()
            assertTrue(saved.endsWith("end\t2\n"))
            for ((damaged, reason) in listOf(
                saved.lines().take(2).joinToString("\n", postfix = "\n") to "missing",
                saved.removeSuffix("end\t2\n") to "missing",
                saved.replace("end\t2", "end\t1") to "count",
                "" to "header"
            )) {
                file.writeText(damaged)
                val failure = assertThrows(IllegalArgumentException::class.java) { store.read() }
                assertTrue(failure.message!!.contains(reason, ignoreCase = true))
                assertEquals(damaged, file.readText())
            }
            store.write(PersonGroupState())
            assertTrue(file.readText().endsWith("end\t0\n"))
            assertEquals(PersonGroupState(), store.read())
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


    @Test fun failedEncodingPreservesPreviouslyCommittedSnapshot() {
        val directory = Files.createTempDirectory("atlas-groups").toFile()
        try {
            val file = directory.resolve("groups.txt")
            val store = PersonGroupFileStore(file)
            val committed = PersonGroupState(mapOf("valid-key" to PersonGroups(groups = setOf("Family"))))
            store.write(committed)
            val bytesBefore = Files.readAllBytes(file.toPath())

            // PersonGroupState is a public value type; persistence must reject an invalid
            // identity rather than replace the committed snapshot with a partial encode.
            val invalid = PersonGroupState(mapOf(
                "valid-key" to PersonGroups(groups = setOf("Family")),
                "bad\nkey" to PersonGroups(relationship = "Friend")
            ))
            try {
                store.write(invalid)
                fail("Encoding an invalid stable person key must fail")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message!!.isNotBlank())
            }
            assertArrayEquals(bytesBefore, Files.readAllBytes(file.toPath()))
            assertEquals(committed, store.read())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun duplicateFoldedGroupLabelsAreRejectedRatherThanSilentlyCollapsed() {
        val valid = PersonGroupCodec.encode(PersonGroupState(mapOf(
            "key" to PersonGroups(groups = setOf("University"))
        )))
        val fields = valid.lines()[1].split('\t').toMutableList()
        val secondLabel = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("university".toByteArray(Charsets.UTF_8))
        fields[2] = "2"
        fields.add(secondLabel)
        val invalid = "atlas-person-groups-v1\n" + fields.joinToString("\t") + "\n"

        try {
            PersonGroupCodec.decode(invalid)
            fail("Equivalent labels in a persisted record must not be accepted twice")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("line 2"))
        }
    }

    @Test fun invalidPersistedRelationshipAndGroupLabelsFailWithoutPartialRestore() {
        val valid = PersonGroupCodec.encode(PersonGroupState(mapOf(
            "key" to PersonGroups("Friend", setOf("Family")))))
        val fields = valid.lines()[1].split('\t')
        fun token(value: String): String = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.toByteArray(Charsets.UTF_8))
        val invalidLines = listOf(
            fields.toMutableList().apply { set(1, token("")) }.joinToString("\t"),
            fields.toMutableList().apply { set(3, token("bad\nlabel")) }.joinToString("\t"),
            fields.toMutableList().apply { set(3, token("x".repeat(161))) }.joinToString("\t")
        )
        for (line in invalidLines) {
            try {
                PersonGroupCodec.decode("atlas-person-groups-v1\n$line\n")
                fail("Invalid persisted membership label was accepted")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message!!.isNotBlank())
            }
        }
    }

    @Test fun duplicateNormalizedGroupsFromIndependentMembersRoundTripAfterMerge() {
        val first = PersonGroupState(mapOf(
            "source" to PersonGroups(groups = setOf("Université de Paris")),
            "destination" to PersonGroups(groups = setOf("universite de paris", "Alumni"))
        ))
        val merged = first.merge("source", "destination")
        val expected = PersonGroups(groups = setOf("universite de paris", "Alumni"))
        assertEquals(expected, merged.members["destination"])
        assertFalse("source" in merged.members)
        assertEquals(merged, PersonGroupCodec.decode(PersonGroupCodec.encode(merged)))
    }

    @Test fun equivalentGroupSpellingsCannotBePersistedAsUnreadableSnapshot() {
        val directory = Files.createTempDirectory("atlas-groups").toFile()
        try {
            val file = directory.resolve("groups.txt")
            val store = PersonGroupFileStore(file)
            val committed = PersonGroupState(mapOf(
                "person" to PersonGroups(groups = setOf("University"))))
            store.write(committed)
            val bytesBefore = Files.readAllBytes(file.toPath())

            val conflicting = PersonGroupState(mapOf(
                "person" to PersonGroups(groups = setOf("University", "university"))))
            try {
                store.write(conflicting)
                fail("A snapshot whose normalized labels collide cannot be persisted")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message!!.contains("Duplicate normalized group label"))
            }
            assertArrayEquals(bytesBefore, Files.readAllBytes(file.toPath()))
            assertEquals(committed, store.read())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun damagedEmptyOrCorruptPayloadDoesNotReturnEmptyAndRecoversOnFreshWrite() {
        val directory = Files.createTempDirectory("atlas-groups").toFile()
        try {
            val file = directory.resolve("groups.txt")
            val store = PersonGroupFileStore(file)
            for (damaged in listOf(
                "",
                "atlas-person-groups-v1\n!!!not-base64!!!\t-\t0\n",
                "atlas-person-groups-v1\ncGVyc29u\t-\t2\tRmFtaWx5\n"
            )) {
                file.writeText(damaged)
                try {
                    store.read()
                    fail("Damaged file must fail explicitly instead of returning empty state")
                } catch (expected: IllegalArgumentException) {
                    assertTrue(expected.message!!.isNotBlank())
                    assertEquals(damaged, file.readText())
                }
            }
            val recovered = PersonGroupState(mapOf(
                "p1" to PersonGroups("Family", setOf("Amsterdam"))
            ))
            store.write(recovered)
            assertEquals(recovered, PersonGroupFileStore(file).read())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun mergedPeopleKeepBothGroupsAndDeletedPersonLeavesNoneAcrossRestart() {
        val directory = Files.createTempDirectory("atlas-groups").toFile()
        try {
            val file = directory.resolve("people/groups.txt")
            val initial = PersonGroupState(mapOf(
                "source" to PersonGroups("Colleague", setOf("University", "Chess")),
                "target" to PersonGroups("Friend", setOf("Hiking", "university")),
                "other" to PersonGroups("Family")
            ))
            PersonGroupFileStore(file).write(initial)

            val merged = PersonGroupFileStore(file).read().merge("source", "target")
            PersonGroupFileStore(file).write(merged)

            val afterRestart = PersonGroupFileStore(file).read()
            assertFalse("source" in afterRestart.members)
            assertEquals("Friend", afterRestart.members["target"]?.relationship)
            assertEquals(setOf("Hiking", "university", "Chess", "Colleague"), afterRestart.members["target"]?.groups)
            assertEquals(PersonGroups("Family"), afterRestart.members["other"])

            val deleted = afterRestart.delete("target")
            PersonGroupFileStore(file).write(deleted)
            val afterDeleteRestart = PersonGroupFileStore(file).read()
            assertFalse("target" in afterDeleteRestart.members)
            assertEquals(setOf("other"), afterDeleteRestart.members.keys)
        } finally {
            directory.deleteRecursively()
        }
    }
}

