package nl.atlas.gallery.featuresharedalbums.adapter

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SelectedContentTest {
    private class FixtureProvider(private val file: File) : ContentProvider() {
        var denied = mutableSetOf<String>()
        var opens = 0
        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/png"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            opens++
            if (uri.lastPathSegment in denied) throw SecurityException("Fixture access revoked")
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private fun fixture(block: (FixtureProvider, SelectedContent) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val file = File.createTempFile("shared-selection", ".bin", app.cacheDir)
        file.writeBytes(byteArrayOf(1, 2, 3))
        val provider = FixtureProvider(file)
        val authority = "synthetic.shared.selection"
        val info = ProviderInfo()
        info.authority = authority
        info.packageName = app.packageName
        info.grantUriPermissions = true
        provider.attachInfo(app, info)
        ShadowContentResolver.registerProviderInternal(authority, provider)
        val refs = mapOf("one" to Uri.parse("content://$authority/one"),
            "two" to Uri.parse("content://$authority/two"))
        try { block(provider, SelectedContent(ResolverSelectedReader(app.contentResolver, refs))) }
        finally { file.delete() }
    }

    private fun fails(action: () -> Unit): SelectionFailure {
        try { action(); fail("Expected whole-selection refusal") }
        catch (error: SelectionFailure) { return error }
        throw AssertionError("Expected refusal")
    }

    @Test fun readableAppContentDoesNotNeedTemporaryGrantFlag() = fixture { provider, content ->
        val submission = content.submit(listOf("one", "two"))
        assertEquals(2, provider.opens)
        content.verify(submission)
        assertEquals(listOf("one", "two"), submission.entries.map { it.reference })
        assertEquals(4, provider.opens)
        val sent = mutableListOf<Byte>()
        content.transfer(submission.entries.first(), 2, emptyList()) { _, bytes -> sent.addAll(bytes.toList()) }
        assertArrayEquals(byteArrayOf(1, 2, 3), sent.toByteArray())
    }

    @Test fun oneRevokedItemRefusesWholeSelectionAtSubmitAndTransfer() = fixture { provider, content ->
        provider.denied.add("two")
        val first = fails { content.submit(listOf("one", "two")) }
        assertTrue(first.diagnostic.toString().contains("Fixture access revoked"))
        provider.denied.clear()
        val submission = content.submit(listOf("one", "two"))
        provider.denied.add("two")
        val next = fails { content.verify(submission) }
        assertTrue(next.diagnostic.toString().contains("Fixture access revoked"))
        assertFalse(next.toString().contains("content://"))
    }

    @Test fun unknownSelectionDoesNotOpenSubstitute() = fixture { provider, content ->
        fails { content.submit(listOf("missing")) }
        assertEquals(0, provider.opens)
    }

    @Test fun transferRejectsSubstitutionMimeLengthAndChangedPiecesOnAnotherGrid() {
        val bytes = ByteArray(160000) { it.toByte() }
        var ref = "one"
        var mime = "image/png"
        var current = bytes
        val content = SelectedContent { SelectedStream(ref, mime, current.inputStream()) }
        val binding = content.submit(listOf(ref))
        ref = "other"
        fails { content.verify(binding) }
        ref = "one"
        mime = "image/jpeg"
        fails { content.verify(binding) }
        mime = "image/png"
        current = bytes.copyOf(70000)
        fails { content.verify(binding) }
        current = bytes.copyOf()
        val sent = mutableListOf<Long>()
        fails {
            content.transfer(binding.entries.single(), 30000, listOf(0L..29999L)) { offset, chunk ->
                assertArrayEquals(bytes.copyOfRange(offset.toInt(), offset.toInt() + chunk.size), chunk)
                sent.add(offset)
                current[70000]++
            }
        }
        assertEquals(listOf(30000L), sent)
    }
}
