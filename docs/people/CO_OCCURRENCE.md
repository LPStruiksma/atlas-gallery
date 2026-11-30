# People co-occurrence core (PEOPLE-CO-1)

[#1269](https://github.com/LPStruiksma/atlas-gallery/issues/1269) is a pure Kotlin graph and exact-moment query core. It does not expose a screen, read the People store, change grouping, infer identity or relationships, or ship live search. [#1299](https://github.com/LPStruiksma/atlas-gallery/issues/1299) owns the live projection, authorization, revalidation and consumer integration.

## Projection

An immutable authorized published snapshot is supplied by the future adapter. Each row has a stable person/media key, photo or exact nonnegative video frame offset, media revision, nullable capture time, matched/confirmed provenance and the token (authorization epoch, model version, review/publication generation). Names and embeddings are unnecessary. Build rejects mixed tokens, conflicting revision/media metadata or malformed moment identities; duplicate person/moment rows collapse, with confirmed winning. Every query takes the current token and returns Unavailable for a mismatch, even with empty selection. A graph is not an authorization boundary: #1299 must independently establish current source revisions, exclude hidden/unpublished/out-of-grant data, produce an atomic projection and invalidate it on rename, split, correction, deletion or revocation.

## Evidence

Direct evidence counts unordered distinct-person pairs in one photo or exactly the same video frame, with separate photo/frame totals and first/last known dates. Dates use positive capture milliseconds plus frame offset, with checked overflow; unknown/nonpositive/overflow dates still count directly but are undated. Context is separate: globally sort dated moments, then consume successive half-open ten-minute sessions anchored at the earliest remaining moment. No transitive extension. Each unordered pair appearing anywhere in a session contributes once, including pairs also counted directly. Context dates are session anchors, not proof of simultaneous presence. Never sum direct and session counts or use these observations alone to suggest a merge.

Neighbors rank by direct count descending, session count descending, stable person key ascending. ALL-person intersections require the same photo/frame; empty or unknown selection yields no results. Evidence is ordered by media key and frame offset, and carries the source revision, effective date and selected membership provenance.

## Proof and limitations

JVM tests exercise hand-calculated boundaries, shuffled independent oracle, stale and malformed projections, duplicates, provenance, same-frame and triple negatives, and a deterministic 250,000-photo / 1,000-video (10 frames each) fixture with crowded and dense sessions. Build sorts rows, stores compact per-moment membership arrays and inverted posting lists, and accumulates only observed pairs; it does not compare every library item with every other item. Pair enumeration depends on membership cardinality. The scale test compares all pair counts/date ranges and representative exact intersections against a separate set-based oracle.

After one warmup, the scale test reports three timed builds (deduplication, pair/session counts and exact query indexes included), median under 2 s, and median retained incremental used-heap delta under 40 MiB after GC with the input retained. Reference computation and fixture generation are outside timing. JVM environment and individual samples are printed; GC deltas are noisy estimates, not peak allocation or phone performance. Exact-head CI is the proof, not this document.
