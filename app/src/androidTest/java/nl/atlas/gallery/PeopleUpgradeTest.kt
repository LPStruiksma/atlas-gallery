package nl.atlas.gallery

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurepersistence.PeopleBackupRow
import nl.atlas.gallery.testkit.keepPeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Manual two-phase CI instrumentation, intentionally NOT run together by
 * connectedDebugAndroidTest: a real adb install -r occurs between phases.
 * All content is invented test data in the emulator's app-private SQLite.
 */
@RunWith(AndroidJUnit4::class)
class PeopleUpgradeTest {
    private val sentinelId = 7041L
    private val sentinelName = "ATLAS upgrade preservation sentinel"
    private val sentinelPath = "/storage/emulated/0/DCIM/atlas-upgrade-fixture.png"
    private val settingsName = "atlas-ci-upgrade-settings"
    private val settingsKey = "synthetic-selected-collection"
    private val settingsValue = "people"
    // A choice the app itself keeps: "remove the place when sharing" (ViewerShareLocationSheet).
    private val realSettingsName = "atlas_share_location"
    private val realSettingsKey = "remove_location"
    private val mismatchRestoreKey = "synthetic-signer-mismatch-restored"

    @Test fun seedBeforeUpgrade() {
        assumeTrue("Only dedicated upgrade phase runs this",
            InstrumentationRegistry.getArguments().getString("atlasUpgradePhase") == "seed")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PeopleRepository(context).use { repository ->
            assertEquals(1, repository.keepPeople(listOf(
                PeopleBackupRow(9071, sentinelId, sentinelName, sentinelPath))))
            val person = repository.people().single { it.id == sentinelId }
            assertEquals(sentinelName, person.name)
            assertTrue(person.imagePaths.contains(sentinelPath))
        }
        // Dedicated fictional app-private preference, independent of People SQLite.
        // .commit() must finish before the test process exits and adb install -r runs.
        assertTrue("Failed to persist synthetic settings before the APK upgrade",
            context.getSharedPreferences(settingsName, android.content.Context.MODE_PRIVATE)
                .edit()
                .putString(settingsKey, settingsValue)
                .putBoolean(mismatchRestoreKey, false)
                .commit())
        assertTrue("Failed to persist a real ATLAS setting",
            context.getSharedPreferences(realSettingsName, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(realSettingsKey, true).commit())
    }

    /**
     * Generate a consistent standalone SQLite snapshot while the test app is
     * still installed. VACUUM INTO includes committed WAL records and needs no
     * real device files, credentials or row-by-row adb access.
     *
     * Caller MUST be isolated emulator CI; never invoke on the user's phone.
     */
    @Test fun snapshotBeforeSyntheticSignerMismatch() {
        assumeTrue("Emulator-only synthetic migration phase",
            InstrumentationRegistry.getArguments().getString("atlasUpgradePhase") == "snapshot")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val snapshot = java.io.File(context.filesDir, "atlas-ci-people-snapshot.sqlite3")
        check(!snapshot.exists()) { "Refusing to overwrite an existing synthetic snapshot" }
        PeopleRepository(context).use { repository ->
            val person = repository.people().single { it.id == sentinelId }
            assertEquals(sentinelName, person.name)
            val sqlPath = snapshot.absolutePath.replace("'", "''")
            repository.writableDatabase.execSQL("VACUUM INTO '$sqlPath'")
        }
        assertTrue("Standalone synthetic snapshot was not created", snapshot.length() > 100)
    }

    /**
     * Only after CI has confirmed Android REJECTS an incompatible signer,
     * explicitly erased its isolated emulator fixture and independently
     * validated + exported the backed-up synthetic database.
     */
    @Test fun restoreAfterSyntheticSignerMismatch() {
        assumeTrue("Emulator-only synthetic restore phase",
            InstrumentationRegistry.getArguments().getString("atlasUpgradePhase") == "restore")
        val encoded = requireNotNull(
            InstrumentationRegistry.getArguments().getString("atlasRecoveryCsvB64")
        ) { "No synthetic offline recovery CSV supplied" }
        val csv = String(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT),
            Charsets.UTF_8)
        PeopleRepository(InstrumentationRegistry.getInstrumentation().targetContext).use { repository ->
            assertTrue("New signer must start with an empty synthetic People DB",
                repository.people().isEmpty())
            // The recovery file: a header, then person_id,person_name,image_path,face_id,confidence.
            val rows = csv.lines().drop(1).filter { it.isNotBlank() }.map { line ->
                val (person, name, path, face) = line.split(',')
                PeopleBackupRow(face.toLong(), person.toLong(), name, path)
            }
            assertEquals(1, repository.keepPeople(rows))
            val person = repository.people().single { it.id == sentinelId }
            assertEquals(sentinelName, person.name)
            assertEquals(setOf(sentinelPath), person.imagePaths)
        }
        // An incompatible signer forces an emulator-only uninstall; that cannot
        // preserve SharedPreferences. Explicitly flag this DIFFERENT recovery path
        // rather than falsely claiming ordinary install -r settings persistence.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("Failed to mark synthetic signer-mismatch recovery",
            context.getSharedPreferences(settingsName, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(mismatchRestoreKey, true).commit())
    }

    @Test fun verifyAfterUpgrade() {
        assumeTrue("Only dedicated upgrade phase runs this",
            InstrumentationRegistry.getArguments().getString("atlasUpgradePhase") == "verify")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PeopleRepository(context).use { repository ->
            // The second phase MUST NOT write/seed the database. A missing row
            // means that the upgrade lost the user's synthetic private People data.
            val person = repository.people().single { it.id == sentinelId }
            assertEquals(sentinelName, person.name)
            assertEquals(setOf(sentinelPath), person.imagePaths)
        }
        val settings = context.getSharedPreferences(settingsName, android.content.Context.MODE_PRIVATE)
        if (!settings.getBoolean(mismatchRestoreKey, false)) {
            // Read-only after genuine same-signer adb install -r: no re-seeding.
            assertEquals("App-private synthetic setting lost across APK upgrade",
                settingsValue, settings.getString(settingsKey, null))
            // Verify the existing application setting, not just the test-only
            // sentinel. No production values or documents are involved.
            assertTrue("Existing ATLAS setting lost across APK upgrade",
                context.getSharedPreferences(realSettingsName, android.content.Context.MODE_PRIVATE)
                    .getBoolean(realSettingsKey, false))
        }
        // The opt-in forced-uninstall/mismatched-signer path is NOT accepted as
        // settings-retaining; it is a separate synthetic People-only restoration.
    }

    /**
     * Last phase of the isolated emulator proof. The seed must survive both
     * install -r and (when enabled) the signer-mismatch snapshot/restore, but
     * must not be visible to the subsequent People screenshot tests.
     *
     * Delete the exact fictional assignment, never the whole app database.
     */
    @Test fun cleanupAfterUpgradeForPeopleEvidence() {
        assumeTrue("Only final isolated-emulator cleanup runs this",
            InstrumentationRegistry.getArguments().getString("atlasUpgradePhase") == "cleanup")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PeopleRepository(context).use { repository ->
            val removed = repository.writableDatabase.delete(
                "assignments",
                "face_id=? AND person_id=? AND person_name=? AND image_path=?",
                arrayOf("9071", sentinelId.toString(), sentinelName, sentinelPath))
            assertEquals("Exactly the invented upgrade row must be removed", 1, removed)
            assertTrue("People evidence would inherit another test's confirmed people",
                repository.people().isEmpty())
        }
        // Remove only what this test wrote.
        assertTrue("Synthetic upgrade settings cleanup failed",
            context.getSharedPreferences(settingsName, android.content.Context.MODE_PRIVATE)
                .edit().clear().commit())
        assertTrue("Real setting cleanup failed",
            context.getSharedPreferences(realSettingsName, android.content.Context.MODE_PRIVATE)
                .edit().remove(realSettingsKey).commit())
    }
}
