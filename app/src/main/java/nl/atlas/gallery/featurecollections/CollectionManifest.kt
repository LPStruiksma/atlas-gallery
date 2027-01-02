package nl.atlas.gallery.featurecollections

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class ManifestItem(val refUid: String, val addedAtMillis: Long)

data class ManifestCollection(
    val uid: String,
    val kind: CollectionKind,
    val title: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    /** Hand-added photos (pins, for a living album). */
    val items: List<ManifestItem>,
    /** ORG-LIVE (#1788): only for kind `living`. */
    val living: ManifestLiving? = null
)

/**
 * A living album's rule (the [LivingRuleCodec] object, kept as text so a
 * rule from a newer Atlas round-trips unchanged) and its removed photos.
 */
data class ManifestLiving(val ruleText: String, val ruleChangedAtMillis: Long, val excluded: List<ManifestItem>)

data class CollectionManifest(
    val exportedAtMillis: Long,
    val collections: List<ManifestCollection>,
    val refs: List<MediaRef>
)

data class ManifestTitleConflict(val collectionUid: String, val localTitle: String, val importedTitle: String)

data class ManifestImportResult(
    val newCollections: Int,
    val newRefs: Int,
    val newMemberships: Int,
    val titleConflicts: List<ManifestTitleConflict> = emptyList()
)

/** A future collection kind that was deliberately ignored, with its source index. */
data class SkippedManifestKind(val index: Int, val kind: String)

/** Parsed content and information about optional kinds absent from this reader. */
data class ManifestDecodeResult(val manifest: CollectionManifest, val skippedKinds: List<SkippedManifestKind>)

class CollectionManifestException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * ORG-0 (#1565): the open export format for collections, `atlas-collections`
 * version 1. Plain JSON, so albums are not locked into Atlas: any tool can
 * read which files an album names, by folder, file name, size, capture time
 * and fingerprint.
 *
 * This file, not the private database, is the compatibility promise. A reader
 * must ignore fields it does not know; a writer adds fields instead of
 * changing the meaning of one. A higher [VERSION] is refused, never guessed.
 *
 * The file lists file names and folders and no photo content. It is the
 * owner's private data: it is written only where the owner chooses and never
 * belongs in a repository, a log or a diagnostic report.
 */
object CollectionManifestCodec {
    const val FORMAT = "atlas-collections"
    const val VERSION = 1
    const val MAX_BYTES = 64 * 1024 * 1024
    const val MAX_REFS = 1_000_000
    const val MAX_COLLECTIONS = 100_000

    fun encode(manifest: CollectionManifest): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("exportedAtMillis", manifest.exportedAtMillis)
        root.put("collections", JSONArray().also { array ->
            manifest.collections.forEach { collection ->
                array.put(JSONObject().apply {
                    put("uid", collection.uid)
                    put("kind", kindName(collection.kind))
                    put("title", collection.title)
                    put("createdAtMillis", collection.createdAtMillis)
                    put("updatedAtMillis", collection.updatedAtMillis)
                    put("items", itemsJson(collection.items))
                    collection.living?.let { living ->
                        put("rule", JSONObject(living.ruleText))
                        put("ruleChangedAtMillis", living.ruleChangedAtMillis)
                        put("excluded", itemsJson(living.excluded))
                    }
                })
            }
        })
        root.put("refs", JSONArray().also { array ->
            manifest.refs.forEach { ref ->
                array.put(JSONObject().apply {
                    put("uid", ref.uid)
                    put("video", ref.isVideo)
                    put("volume", ref.row.volumeName)
                    put("mediaId", ref.row.mediaId)
                    ref.row.providerVersion?.let { put("providerVersion", it) }
                    put("relativePath", ref.path.relativePath)
                    put("name", ref.path.displayName)
                    put("sizeBytes", ref.signature.sizeBytes)
                    put("takenAtMillis", ref.signature.takenAtMillis)
                    put("takenIsCapture", ref.signature.takenIsCaptureEvidence)
                    put("width", ref.signature.widthPixels)
                    put("height", ref.signature.heightPixels)
                    put("durationMillis", ref.signature.durationMillis)
                    ref.fingerprint?.let { fingerprint ->
                        put("fingerprint", JSONObject().apply {
                            put("algorithm", fingerprint.algorithm)
                            put("view", fingerprint.view.name)
                            put("sizeBytes", fingerprint.sizeBytes)
                            put("sha256", fingerprint.sha256Hex)
                        })
                    }
                })
            }
        })
        return root.toString()
    }

    /**
     * Whole file or nothing: one malformed entry refuses the import with the
     * reason and the entry's position, so a damaged file is never half applied.
     */
    fun decode(text: String): CollectionManifest = decodeWithReport(text).manifest

    fun decodeWithReport(text: String): ManifestDecodeResult {
        if (text.length > MAX_BYTES) throw CollectionManifestException("Manifest is larger than $MAX_BYTES characters")
        try {
            val root = JSONObject(text)
            val format = root.optString("format")
            if (format != FORMAT) throw CollectionManifestException("Not an Atlas collections file (format=\"$format\")")
            val version = root.optInt("version", -1)
            if (version !in 1..VERSION)
                throw CollectionManifestException("Unsupported collections file version $version; this Atlas reads up to $VERSION")
            val refsJson = root.getJSONArray("refs")
            if (refsJson.length() > MAX_REFS) throw CollectionManifestException("Too many references: ${refsJson.length()}")
            val refs = ArrayList<MediaRef>(refsJson.length())
            val known = HashSet<String>(refsJson.length() * 2)
            for (index in 0 until refsJson.length()) {
                val ref = try { decodeRef(refsJson.getJSONObject(index)) } catch (failure: Exception) {
                    throw CollectionManifestException("Reference ${index + 1} is not valid: ${failure.message}", failure)
                }
                if (!known.add(ref.uid)) throw CollectionManifestException("Reference ${index + 1} repeats uid ${ref.uid}")
                refs.add(ref)
            }
            val collectionsJson = root.getJSONArray("collections")
            if (collectionsJson.length() > MAX_COLLECTIONS)
                throw CollectionManifestException("Too many collections: ${collectionsJson.length()}")
            val collections = ArrayList<ManifestCollection>(collectionsJson.length())
            val skipped = ArrayList<SkippedManifestKind>()
            val collectionUids = HashSet<String>()
            for (index in 0 until collectionsJson.length()) {
                val json = try { collectionsJson.getJSONObject(index) } catch (failure: Exception) {
                    throw CollectionManifestException("Collection ${index + 1} is not valid: ${failure.message}", failure)
                }
                val kindText = try { json.getString("kind") } catch (failure: Exception) {
                    throw CollectionManifestException("Collection ${index + 1} has invalid kind: ${failure.message}", failure)
                }
                // Unknown kinds are ignored as a whole; their original name is reported.
                val kind = kindOf(kindText)
                if (kind == null) {
                    skipped.add(SkippedManifestKind(index + 1, kindText))
                    continue
                }
                val uid = json.getString("uid")
                if (!collectionUids.add(uid)) throw CollectionManifestException("Collection ${index + 1} repeats uid $uid")
                val itemsJson = json.getJSONArray("items")
                val itemUids = HashSet<String>()
                val items = ArrayList<ManifestItem>(itemsJson.length())
                for (position in 0 until itemsJson.length()) {
                    val item = itemsJson.getJSONObject(position)
                    val refUid = item.getString("ref")
                    if (refUid !in known) throw CollectionManifestException(
                        "Collection ${index + 1} item ${position + 1} names unknown reference $refUid")
                    if (!itemUids.add(refUid)) throw CollectionManifestException(
                        "Collection ${index + 1} repeats membership ref $refUid")
                    items.add(ManifestItem(refUid, item.getLong("addedAtMillis")))
                }
                val living = if (kind != CollectionKind.LIVING) null else {
                    val rule = try { json.getJSONObject("rule").also { LivingRuleCodec.decode(it) } } catch (failure: Exception) {
                        throw CollectionManifestException("Collection ${index + 1} has an invalid living rule: ${failure.message}", failure)
                    }
                    val excludedJson = json.optJSONArray("excluded") ?: JSONArray()
                    val excludedUids = HashSet<String>()
                    val excluded = (0 until excludedJson.length()).map { position ->
                        val item = excludedJson.getJSONObject(position)
                        val refUid = item.getString("ref")
                        if (refUid !in known) throw CollectionManifestException(
                            "Collection ${index + 1} removed item ${position + 1} names unknown reference $refUid")
                        if (!excludedUids.add(refUid)) throw CollectionManifestException(
                            "Collection ${index + 1} repeats removed ref $refUid")
                        ManifestItem(refUid, item.getLong("addedAtMillis"))
                    }
                    ManifestLiving(rule.toString(), json.optLong("ruleChangedAtMillis", json.getLong("updatedAtMillis")), excluded)
                }
                collections.add(ManifestCollection(uid, kind, json.getString("title"),
                    json.getLong("createdAtMillis"), json.getLong("updatedAtMillis"), items, living))
            }
            return ManifestDecodeResult(CollectionManifest(root.optLong("exportedAtMillis", 0L), collections, refs), skipped)
        } catch (failure: CollectionManifestException) {
            throw failure
        } catch (failure: Exception) {
            throw CollectionManifestException("Collections file is not valid: ${failure.message}", failure)
        }
    }

    private fun decodeRef(json: JSONObject): MediaRef {
        val fingerprint = if (json.isNull("fingerprint")) null else json.getJSONObject("fingerprint").let {
            MediaFingerprint(it.getString("algorithm"), MediaByteView.valueOf(it.getString("view")),
                it.getLong("sizeBytes"), it.getString("sha256"))
        }
        return MediaRef(
            uid = json.getString("uid"),
            isVideo = json.getBoolean("video"),
            row = MediaRowLocator(json.getString("volume"), json.getLong("mediaId"),
                if (json.isNull("providerVersion")) null else json.getString("providerVersion")),
            path = MediaPathHint(json.getString("relativePath"), json.getString("name")),
            signature = MediaSignature(json.getLong("sizeBytes"), json.getLong("takenAtMillis"),
                json.getBoolean("takenIsCapture"), json.getInt("width"), json.getInt("height"),
                json.getLong("durationMillis")),
            fingerprint = fingerprint
        )
    }

    private fun itemsJson(items: List<ManifestItem>) = JSONArray().also { array ->
        items.forEach { item ->
            array.put(JSONObject().apply {
                put("ref", item.refUid)
                put("addedAtMillis", item.addedAtMillis)
            })
        }
    }

    private fun kindName(kind: CollectionKind): String = when (kind) {
        CollectionKind.LIST -> "list"
        CollectionKind.LIVING -> "living"
    }

    // A version-1 reader without "living" skips such an album and reports it
    // (SkippedManifestKind); it never imports it as a plain list.
    private fun kindOf(name: String): CollectionKind? = when (name) {
        "list" -> CollectionKind.LIST
        "living" -> CollectionKind.LIVING
        else -> null
    }
}
