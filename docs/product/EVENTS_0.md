# EVENTS-0 offline segmentation

[EVENTS-0 #670](https://github.com/LPStruiksma/atlas-gallery/issues/670) tests whether time, location, confirmed People and existing visual similarity can support suggestions. The pure Kotlin [Stories segmenter](../../app/src/main/java/nl/atlas/gallery/featurestories/events/EventSegmenter.kt) runs in memory. It reuses Stories coordinate validation and great-circle distance. It does not replace the planner's interim TripFinder, call the earlier featureevents prototype, query MediaStore, write data or drive UI.

## Evidence and rules

The caller supplies an authorized snapshot, opaque stable keys, epoch milliseconds and a fixed UTC offset in minutes. A suggestion carries ordered keys, a proposed kind, evidence categories and uncertainty. Only the observations support the grouping. A shared person does not establish a relationship, a visual cluster does not identify a place and two days of captures do not prove a stay. No title, place name, person ID, home position or confidence percentage is generated.

1. Collapse identical copies. Any conflicting copy vetoes the entire key, including a hidden or trashed copy in either order. Ignore blank keys, hidden items, trash, screenshots and downloads (source or flag), absent or untrusted times, nonpositive times and times past year 9999. Sort by time then key. Only these eligible rows can influence home.
2. Ignore fixes outside geographic bounds, nonfinite values, the redacted zero pair and missing or nonpositive accuracy. Accuracy above 100 m is too coarse for the 1 km event rule. A missing fix can still support a gathering through other signals.
3. Estimate a possible base entirely on device. The first valid fix from 22:00 to before 06:00 gets one vote per night, counting early morning with the prior evening. A 0.05° cell must win a strict majority with at least five nights spanning 14 days. This discounts bursts and short stays. Use the first winning fix only within this call. Never log, persist or return the anchor. Without a winner, skip trips.
4. A trip needs at least three consecutive reliable fixes at least 80 km from that base, all within 50 km of the first stop. A nearer or missing fix, a larger displacement or a gap over 24 hours ends the run. Require at least 18 hours and a capture from 22:00 onwards followed by one from 06:00 to before noon the next day. This rejects ordinary workdays even when return photos are absent. A recorded return breaks home/work repetition.
5. For remaining runs, keep at least three captures on one local day with adjacent gaps at most three hours. Each must link to the first by proximity within 1 km, a shared nonblank confirmed person ID or the same nonblank caller-computed visual cluster. A known separation over 10 km overrides similarity. Anchoring limits drift through chains of weak matches. Evidence lists the links observed across the group. Trips take priority and keys never appear twice.

These are uncalibrated thresholds. Dense routine photos can resemble gatherings. Night shifts, multiple homes and prolonged stays can mislead base inference. Grid edges, a single offset across time zones or daylight changes, missing GPS, sparse weekends and moving tours can split or suppress real trips. The rules favor avoiding false joins. No personal library has been evaluated.

## Synthetic evaluation

[JUnit fixtures](../../app/src/test/java/nl/atlas/gallery/featurestories/events/EventSegmenterTest.kt) cover a weekend, gatherings without GPS, shuffle and timestamp ties, visibility conflicts, source exclusions, unrelated captures, long gaps, commutes, jitter, invalid metadata and ambiguous home votes. The seeded workload (670) shuffles 5,000 days of 30 captures with within-hour jitter. Each week has five local days and two away days. Each day excludes one screenshot and one download. The expected projection is 3,572 local events of 28 keys and 714 trips of 56 keys, or 140,000 distinct keys. These are fixture expectations, not accuracy estimates.

Run from the repository root with the Android build environment configured.

```sh
gradle :app:testDebugUnitTest --tests 'nl.atlas.gallery.featurestories.events.EventSegmenterTest' --rerun-tasks --info --no-daemon
```

The benchmark warms up once, then times one full segmentation including sorting but excluding generation and assertions. The EVENTS_0 output reports elapsed milliseconds, candidate count and retained key count as a projection size proxy. There is no latency gate. Sorting costs O(n log n), followed by linear scans plus person-set comparisons, with O(n) temporary storage.

**JVM measurement pending.** This Linux x86-64 seat had no Gradle, Java or Kotlin executable. Android setup failed with `curl: (6) Could not resolve host: dl.google.com`. An independent Python 3.14.4 fixture check on a Skylake Xeon sorted 150,000 shuffled rows, filtered the two excluded slots and grouped by known day/week labels. It reproduced the counts above in 313 ms after one warm-up with 41,916 KiB process peak RSS. That measures fixture processing only. It cannot establish Kotlin or handset performance.

## Optional owner check and follow-ups

After integration, an optional local check can compare aggregate counts of eligible and excluded items, suggestions by kind, accepted or rejected groups and elapsed time. Share only counts and timing. Never upload media, GPS, home/work positions, timestamps, People IDs, keys, URIs, filenames, labels or embeddings.

- **EVENTS-1** stores suggestions with source traceability, grant and visibility invalidation, deletion and correction handling. Evaluate offline PLACES-0 #579 when available.
- **EVENTS-2** covers review UI and Stories after a Design brief and preflight under BRAND-0 #628 / Lapis #654.
- An optional highlight reel unit can use QUALITY-0 signals.
