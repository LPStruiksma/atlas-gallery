package nl.atlas.gallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.io.File

private const val RETIRED_LINK = "atlas_v4_live_sync"

/**
 * Atlas could once follow a People list that another app kept in a document.
 * That is gone (#2559). A phone that still has such a link gives the document's
 * read access back and drops the link, once; the people it brought in stay.
 * Reads the disk: never on the main thread.
 */
internal fun forgetRetiredPeopleLink(context: Context) {
    if (!File(context.dataDir, "shared_prefs/$RETIRED_LINK.xml").exists()) return
    val document = context.getSharedPreferences(RETIRED_LINK, Context.MODE_PRIVATE).getString("uri", null)
    if (document != null) try {
        context.contentResolver.releasePersistableUriPermission(
            Uri.parse(document), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (gone: SecurityException) {
        Log.i("AtlasPeople", "The retired People link had no access left to give back", gone)
    }
    context.deleteSharedPreferences(RETIRED_LINK)
}
