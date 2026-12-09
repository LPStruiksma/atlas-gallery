package nl.atlas.gallery.featurepeople.social

import android.util.Log
import nl.atlas.gallery.featureface.FaceAuthorizedMediaDirectory
import nl.atlas.gallery.featureface.FaceMediaKey
import nl.atlas.gallery.featureface.FaceVisibleMedia
import nl.atlas.gallery.featurepersistence.CoOccurrenceStoreFailure
import nl.atlas.gallery.featurepersistence.CoOccurrenceStoreProjection
import nl.atlas.gallery.featurepersistence.FaceIndexStore

/**
 * Joins one epoch-authorized store projection to the host's immutable live media
 * directory. This is a read-only bridge: it does not scan, infer identities,
 * persist graph data, or retain results across calls.
 *
 * Call [build] on an IO worker. A missing/stale media row is omitted only while
 * the enclosing permission/provider scope remains current; a changed scope or
 * store token refuses the entire graph.
 */
internal class CoOccurrenceStoreAdapter(
    private val store: FaceIndexStore,
    private val permissionEpoch: String,
    private val directory: FaceAuthorizedMediaDirectory<FaceVisibleMedia>,
    private val scopeCurrent: () -> Boolean
) {
    fun build(): CoOccurrenceResult<CoOccurrenceGraph> {
        fun unavailable(
            code: String, stage: String, detail: String,
            rows: Int? = null, moments: Int? = null
        ) = CoOccurrenceResult.Unavailable(
            CoOccurrenceFailure(code, stage, detail, rows, moments)
        )

        fun scopeValid(): Boolean = try {
            scopeCurrent() && directory.isCurrent()
        } catch (_: SecurityException) {
            false
        }

        if (!scopeValid()) return unavailable(
            "SCOPE_PROVIDER_CHANGED", "host-scope",
            "The live People permission or media-provider snapshot is no longer current."
        )

        val projection = store.coOccurrenceProjection(permissionEpoch)
        if (projection is CoOccurrenceStoreProjection.Unavailable) {
            return projection.failure.asUnavailable()
        }
        projection as CoOccurrenceStoreProjection.Available
        val token = CoOccurrenceToken(
            projection.token.permissionEpoch,
            projection.token.modelVersion,
            projection.token.reviewGeneration
        )
        val rows = ArrayList<CoOccurrenceRow>(projection.members.size)
        var previousMedia: String? = null
        var previousRevision: String? = null
        var previousSource: FaceVisibleMedia? = null
        var previousResolved = false
        var unresolvedMediaRows = 0

        for (member in projection.members) {
            if (!scopeValid()) return unavailable(
                "SCOPE_PROVIDER_CHANGED", "directory-projection",
                "The live People permission or media-provider snapshot changed during projection.",
                rows.size, unresolvedMediaRows
            )

            if (member.mediaKey != previousMedia || member.revision != previousRevision) {
                previousMedia = member.mediaKey
                previousRevision = member.revision
                previousSource = null
                previousResolved = false
                try {
                    previousSource = directory.authorizedSource(
                        FaceMediaKey(member.mediaKey, member.revision))
                    previousResolved = true
                } catch (cancelled: java.util.concurrent.CancellationException) {
                    throw cancelled
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw interrupted
                } catch (_: SecurityException) {
                    if (!scopeValid()) return unavailable(
                        "SCOPE_PROVIDER_CHANGED", "directory-row-resolution",
                        "The live People permission or media-provider snapshot changed while resolving a published media row.",
                        rows.size, unresolvedMediaRows
                    )
                    // A stale/deleted/edited row is not evidence in the current
                    // grant. Omit its moments; never widen authority or fail the
                    // remaining current rows.
                    unresolvedMediaRows++
                } catch (error: Exception) {
                    val trace = java.io.StringWriter().also {
                        error.printStackTrace(java.io.PrintWriter(it))
                    }.toString()
                    return unavailable(
                        "PROJECTION_FAILURE", "directory-row-resolution",
                        "Authorized media-key resolution failed: ${error.javaClass.name}: " +
                            "${error.message ?: "no message"}\n$trace",
                        rows.size, unresolvedMediaRows
                    )
                }
            }

            val source = previousSource
            if (!previousResolved || source == null) continue
            val media = if (source.isVideo) CoOccurrenceMedia.VIDEO else CoOccurrenceMedia.PHOTO
            if ((media == CoOccurrenceMedia.PHOTO && member.frameMs != null) ||
                (media == CoOccurrenceMedia.VIDEO && member.frameMs == null)) {
                return unavailable(
                    "PROJECTION_FAILURE", "directory-media-kind",
                    "Published frame identity did not agree with the exact current media source.",
                    rows.size, unresolvedMediaRows
                )
            }
            val provenance = when (member.provenance) {
                "CONFIRMED" -> CoOccurrenceProvenance.CONFIRMED
                "MATCHED" -> CoOccurrenceProvenance.MATCHED
                else -> return unavailable(
                    "PROJECTION_FAILURE", "store-provenance",
                    "The published membership cursor returned an unknown provenance value.",
                    rows.size, unresolvedMediaRows
                )
            }
            rows += CoOccurrenceRow(
                token = token,
                personKey = member.personKey,
                mediaKey = member.mediaKey,
                revision = member.revision,
                media = media,
                captureMs = source.takenAtMillis.takeIf { it > 0L },
                frameMs = member.frameMs,
                provenance = provenance
            )
        }

        if (unresolvedMediaRows > 0) {
            Log.w("ATLAS_CO_OCCURRENCE",
                "projection_omitted code=GRANT_ROW_UNRESOLVED stage=directory-row-resolution " +
                    "unresolved_media_rows=$unresolvedMediaRows; stale source rows omitted")
        }
        if (!scopeValid()) return unavailable(
            "SCOPE_PROVIDER_CHANGED", "pre-query-return",
            "The live People permission or media-provider snapshot changed before graph publication.",
            rows.size, unresolvedMediaRows
        )

        // Cheap independent read after every media key has been grant-resolved.
        // This catches review edits, rename/split/correction, deletion, model
        // change, permission-epoch replacement and new publication.
        val current = store.coOccurrenceProjection(permissionEpoch, includeRows = false)
        if (current is CoOccurrenceStoreProjection.Unavailable) {
            return current.failure.asUnavailable()
        }
        current as CoOccurrenceStoreProjection.Available
        val currentToken = CoOccurrenceToken(
            current.token.permissionEpoch, current.token.modelVersion,
            current.token.reviewGeneration
        )
        if (currentToken != token) {
            val (code, detail) = when {
                currentToken.authorizationEpoch != token.authorizationEpoch ->
                    "AUTHORIZATION_EPOCH" to "The active permission epoch changed during the co-occurrence query."
                currentToken.modelVersion != token.modelVersion ->
                    "MODEL_VERSION" to "The active embedding model changed during the co-occurrence query."
                else -> "REVIEW_GENERATION" to
                    "The People review/publication generation changed during the co-occurrence query."
            }
            return unavailable(code, "post-query-token", detail, rows.size, unresolvedMediaRows)
        }
        if (!current.token.publicationServable) return unavailable(
            "PUBLICATION_NOT_SERVABLE", "post-query-publication",
            "The People publication became unservable while the co-occurrence query was in progress.",
            rows.size, unresolvedMediaRows
        )
        if (!scopeValid()) return unavailable(
            "SCOPE_PROVIDER_CHANGED", "post-query-scope",
            "The live People permission or media-provider snapshot changed before graph publication.",
            rows.size, unresolvedMediaRows
        )

        val graph = try {
            CoOccurrenceGraph.build(CoOccurrenceSnapshot(token, rows))
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        } catch (error: Exception) {
            val trace = java.io.StringWriter().also {
                error.printStackTrace(java.io.PrintWriter(it))
            }.toString()
            return unavailable(
                "PROJECTION_FAILURE", "graph-build",
                "Authorized co-occurrence graph construction failed: " +
                    "${error.javaClass.name}: ${error.message ?: "no message"}\n$trace",
                rows.size, unresolvedMediaRows
            )
        }

        // Graph construction sorts and indexes the bounded snapshot and may take
        // meaningful time. Revalidate AGAIN after that work, immediately before
        // returning; the earlier check only avoids spending CPU on an already-stale
        // snapshot and is not the final authorization gate.
        if (!scopeValid()) return unavailable(
            "SCOPE_PROVIDER_CHANGED", "post-graph-scope",
            "The live People permission or media-provider snapshot changed during graph construction.",
            rows.size, unresolvedMediaRows
        )
        val afterGraph = store.coOccurrenceProjection(permissionEpoch, includeRows = false)
        if (afterGraph is CoOccurrenceStoreProjection.Unavailable) {
            return afterGraph.failure.asUnavailable()
        }
        afterGraph as CoOccurrenceStoreProjection.Available
        val afterGraphToken = CoOccurrenceToken(
            afterGraph.token.permissionEpoch, afterGraph.token.modelVersion,
            afterGraph.token.reviewGeneration
        )
        if (afterGraphToken != token) {
            val (code, detail) = when {
                afterGraphToken.authorizationEpoch != token.authorizationEpoch ->
                    "AUTHORIZATION_EPOCH" to "The active permission epoch changed during graph construction."
                afterGraphToken.modelVersion != token.modelVersion ->
                    "MODEL_VERSION" to "The active embedding model changed during graph construction."
                else -> "REVIEW_GENERATION" to
                    "The People review/publication generation changed during graph construction."
            }
            return unavailable(code, "post-graph-token", detail, rows.size, unresolvedMediaRows)
        }
        if (!afterGraph.token.publicationServable) return unavailable(
            "PUBLICATION_NOT_SERVABLE", "post-graph-publication",
            "The People publication became unservable during graph construction.",
            rows.size, unresolvedMediaRows
        )
        if (!scopeValid()) return unavailable(
            "SCOPE_PROVIDER_CHANGED", "post-graph-return",
            "The live People permission or media-provider snapshot changed before the graph was returned.",
            rows.size, unresolvedMediaRows
        )
        return CoOccurrenceResult.Available(graph)
    }

    private fun CoOccurrenceStoreFailure.asUnavailable() =
        CoOccurrenceResult.Unavailable(
            CoOccurrenceFailure(code, stage, detail, membershipRows, moments)
        )
}
