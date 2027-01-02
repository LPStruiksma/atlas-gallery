package nl.atlas.gallery.testkit

import nl.atlas.gallery.PeopleRepository
import nl.atlas.gallery.featurepersistence.PeopleBackupCodec
import nl.atlas.gallery.featurepersistence.PeopleBackupRow

/** Puts invented people in the list that Atlas keeps from earlier; returns how many rows were new. */
internal fun PeopleRepository.keepPeople(rows: List<PeopleBackupRow>): Int {
    val document = PeopleBackupCodec.encode(rows)
    return mergeNativeBackup(document, PeopleBackupCodec.digestHex(document))
}
