package nl.atlas.gallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import nl.atlas.gallery.featurepersistence.PeopleBackupRow
import nl.atlas.gallery.testkit.keepPeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** #2559: the link to another app's People list is forgotten once; the people it brought in stay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RetiredPeopleLinkTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private val link = "atlas_v4_live_sync"
    private val file get() = File(app.dataDir, "shared_prefs/$link.xml")

    private fun linkTo(document: String) = app.getSharedPreferences(link, Context.MODE_PRIVATE).edit()
        .putString("uri", document).putString("sha256", "invented").commit()

    @Test fun theLinkAndItsAccessGoAndThePeopleStay() {
        val document = Uri.parse("content://invented.documents/document/people.csv")
        app.contentResolver.takePersistableUriPermission(document, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        linkTo(document.toString())
        PeopleRepository(app).use { people ->
            people.keepPeople(listOf(PeopleBackupRow(1, 7, "Vera", "/storage/emulated/0/Pictures/a.jpg")))

            forgetRetiredPeopleLink(app)

            assertFalse(file.exists())
            assertFalse(app.getSharedPreferences(link, Context.MODE_PRIVATE).contains("uri"))
            assertEquals(emptyList<Uri>(), app.contentResolver.persistedUriPermissions.map { it.uri })
            assertEquals(listOf("Vera"), people.people().map { it.name })
        }
    }

    @Test fun aPhoneThatNeverHadOneIsLeftAlone() {
        forgetRetiredPeopleLink(app)
        assertFalse(file.exists())
    }
}
