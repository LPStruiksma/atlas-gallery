package nl.atlas.gallery.featurepeople.groups

import nl.atlas.gallery.featurepersistence.NativePeopleNamesBackupCodec
import nl.atlas.gallery.featurepersistence.NativePeopleNamesImportResult
import nl.atlas.gallery.featurepersistence.NativePeopleNamesSnapshot
import java.util.Base64

/** Like photo memories, use unknown review pairs that earlier versions skip.
 * Append to the raw sections after memories so both parts stay in the document.
 */
internal object PersonGroupBackup {
    private const val FACE = "00000000000000000000000000000000"
    private const val PREFIX = "_atlas_groups_1_"
    private const val CHUNK = 106 // 128 characters minus prefix and six index digits

    private fun key(index: Int) = PREFIX + index.toString().padStart(6, '0')

    fun include(document: ByteArray, groups: PersonGroupState): ByteArray {
        if (groups.members.isEmpty()) return document
        val raw = NativePeopleNamesBackupCodec.decodePeopleSections(document)
        groups.members.keys.forEach(NativePeopleNamesBackupCodec::personKey)
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(PersonGroupCodec.encode(groups).toByteArray())
        val pairs = raw.rejected.toMutableSet()
        payload.chunkedSequence(CHUNK).forEachIndexed { index, chunk ->
            require(pairs.add(FACE to (key(index) + chunk))) { "Duplicate person-group chunk $index" }
        }
        return NativePeopleNamesBackupCodec.encode(raw.copy(rejected = pairs))
    }

    fun extract(snapshot: NativePeopleNamesSnapshot): Pair<NativePeopleNamesSnapshot, PersonGroupState> {
        val chunks = snapshot.rejected.filter { it.first == FACE && it.second.startsWith(PREFIX) }
        if (chunks.isEmpty()) return snapshot to PersonGroupState()
        val payload = buildString {
            chunks.sortedBy { it.second }.forEachIndexed { index, (_, value) ->
                val key = key(index)
                require(value.startsWith(key) && value.length > key.length) {
                    "Missing, duplicate or empty person-group chunk at index $index"
                }
                append(value, key.length, value.length)
            }
        }
        val groups = PersonGroupCodec.decode(Base64.getUrlDecoder().decode(payload)
            .decodeToString(throwOnInvalidSequence = true))
        return snapshot.copy(rejected = snapshot.rejected - chunks.toSet()) to groups
    }

    fun restore(
        store: PersonGroupFileStore, incoming: PersonGroupState, namedKeys: Set<String>
    ): NativePeopleNamesImportResult {
        val members = store.read().members.toMutableMap()
        var applied = 0
        var skipped = 0
        for ((key, saved) in incoming.members) {
            if (key !in namedKeys) {
                skipped++
                continue
            }
            val local = members[key] ?: PersonGroups()
            val merged = PersonGroups(local.relationship ?: saved.relationship, unionLabels(local.groups, saved.groups))
            if (merged != local) {
                members[key] = merged
                applied++
            }
        }
        if (applied > 0) store.write(PersonGroupState(members))
        return NativePeopleNamesImportResult(applied, skipped)
    }
}
