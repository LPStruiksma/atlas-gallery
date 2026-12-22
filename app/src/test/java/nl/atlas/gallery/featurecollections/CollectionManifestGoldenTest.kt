package nl.atlas.gallery.featurecollections

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Golden files are JSON a non-Atlas reader can consume without the private database.
 * Test fixtures contain generated media names and no personal media.
 */
// Android's mockable JVM org.json stubs return null; use Robolectric's real JSON parser.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CollectionManifestGoldenTest {
    private fun golden(name: String): String =
        File("../test-fixtures/collections-v1/$name").readText()

    @Test fun minimalV1RoundTripsWithAllPortableFields() {
        val source = golden("minimal-v1.json")
        val external = JSONObject(source)
        assertEquals("atlas-collections", external.getString("format"))
        assertEquals(1, external.getInt("version"))
        assertEquals("list", external.getJSONArray("collections").getJSONObject(0).getString("kind"))
        val item = external.getJSONArray("collections").getJSONObject(0)
            .getJSONArray("items").getJSONObject(0)
        assertEquals("photo-0001", item.getString("ref"))
        val ref = external.getJSONArray("refs").getJSONObject(0)
        assertTrue(ref.getBoolean("takenIsCapture"))
        assertFalse(ref.has("providerVersion"))
        assertEquals("atlas-fp-v1", ref.getJSONObject("fingerprint").getString("algorithm"))
        assertEquals("REDACTED", ref.getJSONObject("fingerprint").getString("view"))
        assertEquals(1234L, ref.getJSONObject("fingerprint").getLong("sizeBytes"))
        assertEquals(64, ref.getJSONObject("fingerprint").getString("sha256").length)
        val decoded = CollectionManifestCodec.decode(source)
        assertEquals(decoded, CollectionManifestCodec.decode(CollectionManifestCodec.encode(decoded)))
    }

    @Test fun futureKindsAreSkippedAndReportedAndUnknownFieldsIgnored() {
        val result = CollectionManifestCodec.decodeWithReport(golden("unknown-kind-v1.json"))
        assertEquals(listOf(SkippedManifestKind(2, "smart-query")), result.skippedKinds)
        assertEquals(1, result.manifest.collections.size)
        assertEquals(CollectionManifestCodec.decode(golden("minimal-v1.json")),
            CollectionManifestCodec.decode(golden("unknown-field-v1.json")))
    }

    @Test fun nullProviderVersionAndAbsentProviderVersionAreEquivalent() {
        assertEquals(CollectionManifestCodec.decode(golden("minimal-v1.json")),
            CollectionManifestCodec.decode(golden("null-provider-version-v1.json")))
    }

    @Test fun futureVersionAndDuplicateUidRefuseWholeFile() {
        for (name in listOf("future-version.json", "duplicate-ref-uid.json")) {
            assertThrows("Expected refusal for $name", CollectionManifestException::class.java) {
                CollectionManifestCodec.decode(golden(name))
            }
        }
    }

    @Test fun malformedKnownEntryAndDuplicateMembershipAreRejected() {
        val source = JSONObject(golden("minimal-v1.json"))
        val entry = source.getJSONArray("collections").getJSONObject(0)
        entry.remove("title")
        assertThrows(CollectionManifestException::class.java) {
            CollectionManifestCodec.decode(source.toString())
        }
        val duplicate = JSONObject(golden("minimal-v1.json"))
        val items = duplicate.getJSONArray("collections").getJSONObject(0).getJSONArray("items")
        items.put(JSONObject(items.getJSONObject(0).toString()))
        assertThrows(CollectionManifestException::class.java) {
            CollectionManifestCodec.decode(duplicate.toString())
        }
    }

    @Test fun unsupportedFingerprintViewHasSpecificWrappedReason() {
        val source = JSONObject(golden("minimal-v1.json"))
        source.getJSONArray("refs").getJSONObject(0)
            .getJSONObject("fingerprint").put("view", "NOT_A_BYTE_VIEW")
        val problem = assertThrows(CollectionManifestException::class.java) {
            CollectionManifestCodec.decode(source.toString())
        }
        assertTrue(problem.message!!.contains("Reference 1"))
        assertTrue(problem.message!!.contains("NOT_A_BYTE_VIEW"))
    }
}
