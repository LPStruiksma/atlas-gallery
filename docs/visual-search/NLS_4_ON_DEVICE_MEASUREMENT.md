# NLS-4: how fast is scene search on a large library?

[Unit](https://github.com/LPStruiksma/atlas-gallery/issues/249) · [Search integration](https://github.com/LPStruiksma/atlas-gallery/pull/2083) · [Goal](https://github.com/LPStruiksma/atlas-gallery/issues/94)

## What is measured and what is not

| Run | Result |
| --- | --- |
| Emulator, made-up library of 250,000 items (260,000 index rows) | **9.2 to 9.6 s per search**, the same for English and Dutch, first and repeated, with and without the rerank. All checks on order, counts and video moment passed |
| Emulator, the size every CI run uses: 20,000 items (20,800 rows) | About 12 s for all 16 searches together, worked out from the run above |
| A phone, with a real index | Not measured here. The app measures it itself, see [Speed on the phone](#speed-on-the-phone) |
| Search quality on real photos | Not measured. Only the [private run](#search-quality-private-owner-only) can answer it |

The emulator number comes from a debug build on a CI computer. It shows how the work grows (about 36 µs per index row); it does not predict a phone. No test passes or fails on it.

### The 250,000 item run

`SceneSearchScaleJourneyTest#pairedSearchAtScale`, [run 50514901681, shard 3](https://github.com/LPStruiksma/atlas-gallery/actions/runs/50514901681/job/155867238671), API 35, 2026-12-19, commit `f0d37af6f`. The method took 149 s. That commit is from before [#2161](https://github.com/LPStruiksma/atlas-gallery/pull/2161), which made scene search cheaper in the app, mostly in parts this test replaces by made-up ones. The run has not been repeated since.

```text
NLS4: synthetic lang=en hybrid=false phase=cold n=2 p50Ms=9310.40994 p95Ms=9583.875583 pairedMaxHeapBytes=78420944 pairedMaxPssKiB=1449405
NLS4: synthetic lang=en hybrid=false phase=warm n=2 p50Ms=9309.038568 p95Ms=9347.918381 pairedMaxHeapBytes=78420944 pairedMaxPssKiB=1449405
NLS4: synthetic lang=en hybrid=true phase=cold n=2 p50Ms=9286.399389 p95Ms=9307.104008 pairedMaxHeapBytes=86264784 pairedMaxPssKiB=1454697
NLS4: synthetic lang=en hybrid=true phase=warm n=2 p50Ms=9229.398529 p95Ms=9271.108926 pairedMaxHeapBytes=86264784 pairedMaxPssKiB=1454697
NLS4: synthetic lang=nl hybrid=false phase=cold n=2 p50Ms=9243.964635 p95Ms=9271.525982 pairedMaxHeapBytes=78310352 pairedMaxPssKiB=1434437
NLS4: synthetic lang=nl hybrid=false phase=warm n=2 p50Ms=9251.941104 p95Ms=9264.513991 pairedMaxHeapBytes=78310352 pairedMaxPssKiB=1434437
NLS4: synthetic lang=nl hybrid=true phase=cold n=2 p50Ms=9279.018031 p95Ms=9296.363516 pairedMaxHeapBytes=86006736 pairedMaxPssKiB=1448233
NLS4: synthetic lang=nl hybrid=true phase=warm n=2 p50Ms=9231.377327 p95Ms=9285.590539 pairedMaxHeapBytes=86006736 pairedMaxPssKiB=1448233
```

The heap peak stayed under 87 MB with the whole catalogue in memory. The PSS is that of the CI shard's one app process, which had run other tests before this one, so it says nothing about search.

## The emulator test

The suite runs 20,000 items with two rounds. For the full size, start an emulator with matching debug and test APKs installed and pass the size:

```sh
adb shell am instrument -w -e class nl.atlas.gallery.nls.SceneSearchScaleJourneyTest -e nlsItems 250000 -e nlsRepeats 20 nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s NLS4:I
```

By the numbers above, 20 rounds at 250,000 items take about 25 minutes on a CI emulator. Two rounds take two and a half.

- **Library.** One item in 25 is a video with two indexed moments, the others are photos. The index is a read-only stand-in that hands out four shared vectors page by page. There is no database, picture, model or network in it, so the cost of those is not in the numbers.
- **Search.** The real session cleans up the text, builds the set of allowed items, ranks, reranks and turns hits into tiles. A fixed encoder stands in for the text model. Each query has a count, an action, a relation and a negation.
- **With and without rerank.** Both arms look up the best 100 vectors for the negated words. In the baseline the lookup returns nothing, so the order stays that of the plain match. Counts are unknown in both arms, as in the app today.
- **Checked per search.** Every row read once, 100 different lookups, the right photo and video in first and second place, one tile for the video, and playback set to its best moment. Playing the video is not part of it.
- **Photo access and charging.** Losing photo access on the first page stops the search before the rerank; losing it later clears the results. Rounds switch between charging and not charging: a search only reads the existing index, also while indexing waits for the charger. The indexing job itself and battery use are not measured.
- **Reading the times.** "Cold" is the first search of a new session, "warm" the next one in it. The app process stays the same. With two rounds the P95 is simply the slower one. The heap is sampled at every page, not continuously, and both phases of an arm show the same maximum.

## Speed on the phone

Settings → **Run speed test** already does this on the owner's own library, with the real index and text model and a fixed built-in sentence. The report has "Scene search: first query", "Scene search: next queries" and the "Scene search: …" rows per step ([#2156](https://github.com/LPStruiksma/atlas-gallery/issues/2156), [#2155](https://github.com/LPStruiksma/atlas-gallery/issues/2155)). It never uses the owner's own search text. No stopwatch or cable is needed.

## Search quality (private, owner only)

Optional. It answers one question: does pressing Search put the right photo higher than the words alone do? It uses the installed app as it is: index finished, language file present, nothing changed in permissions or charging.

1. Before searching, pick about 20 photos or video moments you know, and write down a description of each. Mix people, actions, who does what to whom, counts and "without …", in English and Dutch.
2. For each one, clear Search and type the description. When the grid is still, note where the right item is in the first ten (0 when it is not there). That is the baseline.
3. Press Search and wait until the results are in. Note the place again. For a video, also note whether it opens at the right moment.
4. Skip a description that failed or was interrupted, and count it separately.

Then per arm: **hit@10** is the share of descriptions with a place from 1 to 10. **MRR@10** is the average of 1 ÷ place, with 0 for a miss.

Only the owner decides whether to share the totals, and only totals: never a description, picture, file name, date, place, screenshot or per-item row, to GitHub, CI or a seat. Throw the notes away afterwards.

| Descriptions scored | Failed | hit@10 words alone / with Search | MRR@10 words alone / with Search | Videos at the right moment / videos |
| --- | --- | --- | --- | --- |
| | | | | |
