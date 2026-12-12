package nl.atlas.gallery.featureshare

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * #1124 SHARE-1A-P: isolated, expiring, read-only share provider.
 *
 * Serves only derivatives committed to [ShareDerivativeStore] at the single URI
 * shape `content://<applicationId>.share/v1/<token>`. Registered with
 * exported=false, grantUriPermissions=false and one length-shaped
 * `grant-uri-permission`, so another app reaches an entry only through an exact,
 * temporary read grant that ATLAS issued. Every data path also checks the actual
 * calling UID's exact read permission itself (no shell/system shortcut) and the
 * store's eligibility predicate. No original fallback, no writes, no `call`.
 *
 * MIME: API 34+ anonymous callers always get null; a direct `getType` returns the
 * committed type only to ATLAS itself or an exact read-granted caller. On API
 * 29–33 the framework mediates `getType` for cold callers as SYSTEM_UID with the
 * caller identity cleared, so for that MIME-only call a live, eligible token
 * returns its allowlisted type and anything else null (an accepted existence
 * oracle for an already-known 128-bit token; no name, size or bytes).
 *
 * onCreate does no disk or settings I/O: it only queues bounded cleanup on the
 * provider's own background thread.
 */
class ShareDerivativeProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        val context = context ?: return false
        cleanupSoon(context.applicationContext, 0)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        if (selection != null || selectionArgs != null || sortOrder != null) {
            throw IllegalArgumentException("share: selection and sort are not supported")
        }
        val columns = projection?.toList() ?: COLUMNS
        if (columns.isEmpty() || columns.any { it !in COLUMNS }) {
            throw IllegalArgumentException("share: projection is limited to display name and size")
        }
        val entry = readableEntry(uri)
        val row = columns.map { if (it == OpenableColumns.DISPLAY_NAME) entry.displayName else entry.size }
        return MatrixCursor(columns.toTypedArray(), 1).apply { addRow(row) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("share: read-only")
        val entry = readableEntry(uri)
        val path = entry.file.path
        // O_NOFOLLOW: a link substituted at the payload name is refused, and the
        // opened descriptor must be the same regular file of the committed size
        // that the eligibility check saw (dev/inode equal to the name's lstat).
        val fd = try {
            Os.open(path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0)
        } catch (e: ErrnoException) {
            store(context!!).reportFailure("open", "open-refused", e)
            throw FileNotFoundException("share: entry unavailable: " + e.message)
        }
        try {
            val opened = Os.fstat(fd)
            val named = Os.lstat(path)
            if (!OsConstants.S_ISREG(opened.st_mode) || opened.st_size != entry.size ||
                opened.st_dev != named.st_dev || opened.st_ino != named.st_ino
            ) {
                store(context!!).reportFailure(
                    "open",
                    "open-mismatch: regular=${OsConstants.S_ISREG(opened.st_mode)} sizeMatch=${opened.st_size == entry.size} " +
                        "sameFile=${opened.st_dev == named.st_dev && opened.st_ino == named.st_ino}",
                    null,
                )
                throw FileNotFoundException("share: entry unavailable: not the committed file")
            }
            return ParcelFileDescriptor.dup(fd)
        } catch (e: ErrnoException) {
            store(context!!).reportFailure("open", "open-stat-failed", e)
            throw FileNotFoundException("share: entry unavailable: " + e.message)
        } finally {
            try {
                Os.close(fd)
            } catch (e: ErrnoException) {
                store(context!!).reportFailure("open", "close-failed", e)
            }
        }
    }

    override fun getType(uri: Uri): String? {
        val context = context ?: return null
        val token = token(context, uri) ?: return null
        val uid = Binder.getCallingUid()
        val allowed = uid == Process.myUid() ||
            hasExactRead(context, uri) ||
            (Build.VERSION.SDK_INT in 29..33 && uid == Process.SYSTEM_UID)
        if (!allowed) return null
        return store(context).resolve(token)?.mime
    }

    /** API 34+: uniformly null for anonymous (ungranted or mediated) callers. */
    override fun getTypeAnonymous(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri = throw SecurityException("share: read-only")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw SecurityException("share: read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw SecurityException("share: read-only")

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? =
        throw SecurityException("share: no calls")

    private fun readableEntry(uri: Uri): ShareDerivativeStore.Entry {
        val context = context ?: throw SecurityException("share: unavailable")
        val token = token(context, uri) ?: throw SecurityException("share: not a share URI")
        if (Binder.getCallingUid() != Process.myUid() && !hasExactRead(context, uri)) {
            throw SecurityException("share: caller has no read grant for this URI")
        }
        val entry = store(context).resolve(token) ?: throw SecurityException("share: entry expired or unknown")
        scheduleNext(context.applicationContext)
        return entry
    }

    companion object {
        const val AUTHORITY_SUFFIX = ".share"
        private const val LOG_TAG = "AtlasShare"
        private const val MIN_CLEANUP_DELAY_MS = 1_000L
        private val COLUMNS = listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)

        @Volatile private var instance: ShareDerivativeStore? = null
        private val executor by lazy {
            ScheduledThreadPoolExecutor(1) { r ->
                Thread(r, "atlas-share-cleanup").apply {
                    isDaemon = true
                    priority = Thread.MIN_PRIORITY
                }
            }.apply { removeOnCancelPolicy = true }
        }
        private var next: ScheduledFuture<*>? = null

        fun authority(context: Context): String = context.packageName + AUTHORITY_SUFFIX

        /** The canonical content URI of a committed token. */
        fun uriFor(context: Context, token: String): Uri =
            Uri.parse("content://" + authority(context) + "/v1/" + token)

        /** The process-wide store; only ATLAS code in this process can publish. */
        fun store(context: Context): ShareDerivativeStore {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val app = context.applicationContext
                val created = ShareDerivativeStore(
                    root = File(app.cacheDir, "atlas-share-v1"),
                    clock = { SystemClock.elapsedRealtime() },
                    boot = { bootCount(app) },
                    revoker = { token ->
                        // Resource-wide two-argument revocation of the exact owned URI,
                        // which includes Activity-result owners; never package-specific.
                        app.revokeUriPermission(uriFor(app, token), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    // Full record (operation, reason, exception, stack; never the
                    // token) in the app's own log, plus store.failures().
                    failureListener = { failure -> Log.w(LOG_TAG, failure.toString()) },
                )
                instance = created
                return created
            }
        }

        sealed interface PublishResult {
            class Published(val uri: Uri, val mime: String, val size: Long) : PublishResult
            data class BudgetExhausted(val limit: ShareDerivativeStore.BudgetLimit) : PublishResult
            data object Oversize : PublishResult
            data object Unsupported : PublishResult
            data class StorageFailure(val reason: String) : PublishResult
        }

        /**
         * App-internal publication of already sanitized and verified derivative
         * bytes. Never pass original bytes. Call off the main thread. The caller
         * issues the exact temporary read grant (explicit ACTION_SEND type and
         * ClipData, FLAG_GRANT_READ_URI_PERMISSION only).
         */
        fun publish(context: Context, mime: String, size: Long, source: InputStream): PublishResult {
            val store = store(context)
            val stage = when (val staged = store.stage(mime, size)) {
                is ShareDerivativeStore.StageResult.Staged -> staged.stage
                is ShareDerivativeStore.StageResult.BudgetExhausted -> return PublishResult.BudgetExhausted(staged.limit)
                ShareDerivativeStore.StageResult.Oversize -> return PublishResult.Oversize
                ShareDerivativeStore.StageResult.Unsupported -> return PublishResult.Unsupported
                is ShareDerivativeStore.StageResult.StorageFailure -> return PublishResult.StorageFailure(staged.reason)
            }
            store.write(stage, source)?.let { return PublishResult.StorageFailure(it) }
            return when (val committed = store.commit(stage)) {
                is ShareDerivativeStore.CommitResult.Published -> {
                    scheduleNext(context.applicationContext)
                    PublishResult.Published(uriFor(context, committed.token), committed.mime, committed.size)
                }
                is ShareDerivativeStore.CommitResult.StorageFailure -> PublishResult.StorageFailure(committed.reason)
            }
        }

        private fun bootCount(context: Context): Int? = try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT)
        } catch (e: Settings.SettingNotFoundException) {
            null
        } catch (e: SecurityException) {
            null
        }

        private fun token(context: Context, uri: Uri): String? =
            ShareDerivativeStore.tokenFromUri(authority(context), uri.toString())

        private fun hasExactRead(context: Context, uri: Uri): Boolean =
            context.checkUriPermission(
                uri, Binder.getCallingPid(), Binder.getCallingUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION,
            ) == PackageManager.PERMISSION_GRANTED

        /** Bounded cleanup on the provider's own background thread, never on main. */
        private fun cleanupSoon(context: Context, delayMs: Long) {
            synchronized(this) {
                next?.cancel(false)
                next = executor.schedule({ cleanupTask(context) }, delayMs, TimeUnit.MILLISECONDS)
            }
        }

        private fun cleanupTask(context: Context) {
            try {
                store(context).cleanup()
            } catch (e: Exception) {
                report(context, "cleanup-task", e)
            }
            scheduleNext(context)
        }

        /** Re-arms cleanup at the earliest committed deadline while the process lives. */
        fun scheduleNext(context: Context) {
            executor.execute {
                val delay = try {
                    store(context).nextDeadlineDelayMs()
                } catch (e: Exception) {
                    report(context, "deadline-task", e)
                    null
                }?.coerceAtLeast(MIN_CLEANUP_DELAY_MS) ?: return@execute
                synchronized(this) {
                    next?.cancel(false)
                    next = executor.schedule({ cleanupTask(context) }, delay, TimeUnit.MILLISECONDS)
                }
            }
        }

        private fun report(context: Context, operation: String, error: Exception) {
            try {
                store(context).reportFailure(operation, "background-task-failed", error)
            } catch (inner: Exception) {
                // The store itself failed: keep both records in the app log.
                Log.w(LOG_TAG, "share-store $operation: background-task-failed", error)
                Log.w(LOG_TAG, "share-store $operation: failure record unavailable", inner)
            }
        }
    }
}
