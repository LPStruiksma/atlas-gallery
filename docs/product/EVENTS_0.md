# EVENTS-0 offline segmentation

EVENTS-0 is an Android-free, in-memory first pass for grouping caller-provided media metadata. It is not wired to UI or persistence. The caller supplies opaque IDs, capture times, optional GPS, confirmed People IDs, visual labels, source path, and hidden/trash state. The segmenter performs no I/O and returns IDs plus an explicitly inferential explanation and uncertainty.

## Rules

1. Screenshots, downloads, hidden items, and trashed items are excluded before grouping.
2. Items are ordered by capture time and opaque ID. A gap over 72 hours starts a group; a gap over six hours plus a known 120 km location discontinuity also starts one. This allows sparse multi-day trips to remain candidates without joining distant places.
3. **Trip** requires at least 36 hours, at least 75% of known locations 80 km from the caller-provided home anchor, and either three locations or a travel label.
4. **Commute** requires locations near both caller-provided home and work anchors in a group no longer than six hours. No anchors are learned or guessed.
5. Everything else remains an **event**, with lower confidence when supporting metadata is absent. Labels are hypotheses, never memories or facts.

The implementation is deterministic and side-effect free. It deliberately does not infer semantic titles, export coordinates, inspect pixels, access Android APIs, use the network, or retain inputs/results.

## Evidence and limits

Synthetic JVM tests cover deterministic ordering, negatives, event/trip classification, conservative commute classification, uncertainty text, and a seeded 150,000-item workload. The benchmark command and actual result are recorded in the implementing commit/PR evidence; elapsed time is environment-specific, not a device-performance claim.

The aggregate-only owner check, when integration exists, is: counts of candidate items, excluded negatives, events/trips/commutes, confidence buckets, elapsed time, and peak memory. It must not report IDs, timestamps, People IDs, paths, labels, coordinates, titles, or media. This check is not part of EVENTS-0 and requires no personal library for this change.

## Follow-ups

- Calibrate rules against licensed/synthetic positive and hard-negative timelines, reporting over-splits and false joins.
- Add review/correction evidence before any product presentation or persistence.
- Measure incremental scanning, memory, and current-device cost before integration.
- Decide how hidden/private boundaries and deletion updates propagate through the future shared scanner.
