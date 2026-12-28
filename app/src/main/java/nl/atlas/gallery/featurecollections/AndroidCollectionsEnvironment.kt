package nl.atlas.gallery.featurecollections

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuremedia.microWarmCharging

/** ORG-1 (#1567): the Android edges of [CollectionsRuntime]. No permission is asked for. */
class AndroidCollectionsEnvironment(
    context: Context,
    private val ledgerName: String = CollectionLedger.DATABASE_NAME
) : CollectionsEnvironment {
    private val app = context.applicationContext

    override fun ledgerExists(): Boolean = app.getDatabasePath(ledgerName).exists()
    override fun openLedger(): CollectionLedger = CollectionLedger(app, ledgerName)
    override fun currentView(): MediaByteView = AndroidMediaFingerprints.currentView(app)
    override fun fingerprint(record: MediaRecord, view: MediaByteView, checkActive: () -> Unit): MediaFingerprint? =
        AndroidMediaFingerprints.of(app, record, view, checkActive)

    override fun fingerprint(uri: String, view: MediaByteView): MediaFingerprint? =
        AndroidMediaFingerprints.ofUri(app, uri, view)

    override fun mayReadInBackground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        val foreground = state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        return foreground || microWarmCharging(app)
    }

    override fun elapsedMillis(): Long = SystemClock.elapsedRealtime()
}
