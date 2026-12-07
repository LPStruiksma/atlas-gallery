package nl.atlas.gallery.featureshare

import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.StrictMode
import android.os.strictmode.Violation
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.util.Collections

/**
 * #1124 in-process contract of the registered production provider on the
 * emulator (API 35 emulator-ui job). Runs as ATLAS's own UID, so it covers the
 * URI shape, projection, read-only and startup rules; the distinct-UID grant,
 * MIME mediation, expiry wiring and reboot controls are in
 * scripts/ci_share_provider_proof.sh (docs/testing/SHARE_PROVIDER_PROOF.md).
 * Synthetic bytes only.
 */
@RunWith(AndroidJUnit4::class)
class ShareDerivativeProviderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver

    private fun publish(): Uri {
        val result = ShareDerivativeProvider.publish(context, "image/png", PNG.size.toLong(), ByteArrayInputStream(PNG))
        return (result as ShareDerivativeProvider.Companion.PublishResult.Published).uri
    }

    private fun expectSecurity(what: String, block: () -> Unit) {
        try {
            block()
        } catch (expected: SecurityException) {
            return
        }
        fail("$what was permitted")
    }

    @Test fun onCreateDoesNoMainThreadDiskIo() {
        val violations = Collections.synchronizedList(mutableListOf<Violation>())
        instrumentation.runOnMainSync {
            val previous = StrictMode.getThreadPolicy()
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites()
                    .penaltyListener(Runnable::run) { violations += it }.build(),
            )
            try {
                ShareDerivativeProvider().attachInfo(
                    context,
                    ProviderInfo().apply {
                        authority = context.packageName + ".share"
                        exported = false
                        grantUriPermissions = false
                    },
                )
            } finally {
                StrictMode.setThreadPolicy(previous)
            }
        }
        assertEquals(emptyList<Violation>(), violations.toList())
    }

    @Test fun canonicalUriAndAllowlistedProjection() {
        val uri = publish()
        val raw = uri.toString()
        assertTrue(raw.matches(Regex("content://" + Regex.escape(context.packageName) + "\\.share/v1/[A-Za-z0-9_-]{22}")))
        resolver.query(uri, null, null, null, null)!!.use { c ->
            assertEquals(listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), c.columnNames.toList())
            assertTrue(c.moveToFirst())
            assertEquals(1, c.count)
            assertEquals("share.png", c.getString(0))
            assertEquals(PNG.size.toLong(), c.getLong(1))
        }
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)!!.use { c ->
            assertEquals(listOf(OpenableColumns.SIZE), c.columnNames.toList())
        }
        for (projection in listOf(arrayOf("_data"), arrayOf(OpenableColumns.DISPLAY_NAME, "_id"), emptyArray())) {
            try {
                resolver.query(uri, projection, null, null, null)?.close()
                fail("projection ${projection.toList()} accepted")
            } catch (expected: IllegalArgumentException) {
            }
        }
        try {
            resolver.query(uri, null, "1=1", null, null)?.close()
            fail("selection accepted")
        } catch (expected: IllegalArgumentException) {
        }
        assertEquals("image/png", resolver.getType(uri))
        assertArrayEquals(PNG, resolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun readOnlyAndNoCalls() {
        val uri = publish()
        for (mode in listOf("w", "rw", "rwt", "wa")) expectSecurity("mode $mode") { resolver.openFileDescriptor(uri, mode)?.close() }
        expectSecurity("insert") { resolver.insert(uri, ContentValues()) }
        expectSecurity("update") { resolver.update(uri, ContentValues(), null, null) }
        expectSecurity("delete") { resolver.delete(uri, null, null) }
        expectSecurity("call") { resolver.call(uri, "any", null, null) }
        // Still intact afterwards.
        assertArrayEquals(PNG, resolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun aliasesAndUnknownTokensDeny() {
        val uri = publish()
        val auth = context.packageName + ".share"
        val token = uri.lastPathSegment!!
        val other = if (token == "AAAAAAAAAAAAAAAAAAAAAA") "BAAAAAAAAAAAAAAAAAAAAA" else "AAAAAAAAAAAAAAAAAAAAAA"
        val variants = listOf(
            "content://$auth/v1/$other", "content://$auth/v1/$token/", "content://$auth/v1/$token?x=1",
            "content://$auth/v1/$token#f", "content://$auth/v1/../v1/$token", "content://$auth/v1/%41${token.drop(1)}",
            "content://$auth/v2/$token", "content://$auth/v1", "content://$auth/", "content://$auth/v1/AAAAAAAAAAAAAAAAAAAAAB",
        )
        for (raw in variants) {
            val alias = Uri.parse(raw)
            expectSecurity("query $raw") { resolver.query(alias, null, null, null, null)?.close() }
            expectSecurity("read $raw") { resolver.openInputStream(alias)?.close() }
            assertNull(raw, resolver.getType(alias))
        }
    }

    @Test fun unsupportedAndOversizeAreTypedWithoutPublishing() {
        val before = ShareDerivativeProvider.store(context).entryCount()
        assertEquals(
            ShareDerivativeProvider.Companion.PublishResult.Unsupported,
            ShareDerivativeProvider.publish(context, "video/mp4", 4, ByteArrayInputStream(ByteArray(4))),
        )
        assertEquals(
            ShareDerivativeProvider.Companion.PublishResult.Oversize,
            ShareDerivativeProvider.publish(context, "image/png", ShareDerivativeStore.MAX_ITEM_BYTES + 1, ByteArrayInputStream(PNG)),
        )
        assertTrue(
            ShareDerivativeProvider.publish(context, "image/png", PNG.size + 5L, ByteArrayInputStream(PNG))
                is ShareDerivativeProvider.Companion.PublishResult.StorageFailure,
        )
        assertEquals(before, ShareDerivativeProvider.store(context).entryCount())
    }

    private companion object {
        val PNG: ByteArray = java.util.Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGMQMgkDAAD4AJ3MaiF4AAAAAElFTkSuQmCC")
    }
}
