# NLS-4 search measurement

[Unit](https://github.com/LPStruiksma/atlas-gallery/issues/249) · [Search integration](https://github.com/LPStruiksma/atlas-gallery/pull/2083) · [Goal](https://github.com/LPStruiksma/atlas-gallery/issues/94)

## Evidence boundary

| Run | Evidence |
| --- | --- |
| Host synthetic fixture, Node 22.22.1, 20 consecutive passes | P50 843.1 ms, P95 1994.8 ms, largest end-of-pass JS heap 6,099,968 bytes, process high-water RSS 73,548 KiB. Video rank 2 → 1, winning frame 42,000 ms. |
| Android Search session, synthetic EN/NL | Unmeasured here. Gradle and the Android SDK were unavailable. |
| Owner library, installed app | Unmeasured. Only an opt-in owner run can supply these numbers. |

Replay the independent fixture arithmetic from the repository root.

```sh
node tools/nls_contract/scale.mjs
```

This times generation, 768-component cosine, top-100 selection, negation scoring and assertions together in JavaScript. It uses a fixed query axis and includes the first pass. It cannot estimate Kotlin, language processing, storage, model or phone performance.

## Synthetic Android run

On a synthetic emulator with matching debug and test APKs already installed, run the following command. The default suite uses two pairs per cell for coverage. Use 20 for a distribution.

```sh
adb shell am instrument -w -e class nl.atlas.gallery.nls.SceneSearchScaleJourneyTest -e nlsRepeats 20 nl.atlas.gallery.test/androidx.test.runner.AndroidJUnitRunner
```

Read the eight NLS4 rows from that run on the synthetic emulator only.

```sh
adb logcat -d -s NLS4:I
```

- The catalogue contains 240,000 photos and 10,000 videos with two moments each. A read-only fixture streams 260,000 ordered rows using four shared unit vectors. No library, second index, image inference or network is needed.
- Each language uses the same scene with a count, action, relation and negation. The real session normalizes text, builds its allowed set, ranks, reranks and resolves tiles. A deterministic encoder supplies the axes. In both arms counts are unknown as in AppSceneSearchPort. Baseline withholds negative vectors, preserving cosine order. Hybrid supplies them for the same head. Both pay for 100 lookups. The test checks a single traversal per query, unique lookups, the leading photo and video ranks, one video tile and its viewer seek argument. Decoder playback and relevance on real media remain untested.
- Cold means first search in a fresh session. Warm repeats immediately in that session. Catalogue and fixture construction are outside elapsed time. The process, JIT and OS caches persist. Percentiles use sorted elapsed samples at one-based rank ceil(p × n). The P95 of two samples is just the larger sample. Compare like language and phase, subtracting baseline from hybrid. The fixed arm order can confound small latency differences.
- Paired memory columns repeat the same maxima across both phases and all rounds in that arm. Managed used heap is sampled at reset, page boundaries and completion. Process PSS is sampled after each search. Neither is a continuous peak. Shared vectors exclude database materialization costs.
- Rounds alternate unplugged and charging background maintenance conditions. Search reads the existing snapshot even while maintenance is held. A grant loss on the first page must stop before rerank. Revocation after publication must clear results. These checks cover read counts and the scan policy, leaving actual worker scheduling and battery use unmeasured.

## Optional private run · owner only

Use the already installed app with its existing grant, completed visual index and verified language file. Skip if unavailable. Keep the phone offline with an offline keyboard and feedback collection off. Leave permissions, indexing and charging settings unchanged. No instrumentation, remote access, recording, log export, setup download or manual rescan is needed.

1. Choose familiar targets privately across photos and specific video moments. Include people, actions, reversed relations, counts and negation in both languages. Decide what counts as a correct match before searching. Use the corresponding app locale and keep filters fixed within a pair.
2. Start with a clear Search tab. Type the description and let the lexical grid settle before pressing Search. Note the first correct rank in the first ten tiles locally, using zero for a miss. Press Search, wait for scene completion and score the merged grid the same way. This compares lexical baseline with lexical plus scene ranking. It measures the visible benefit, separate from the synthetic cosine comparison. For a video, check whether opening the result lands on the intended moment without scrubbing. Count correct starts and attempts.
3. For optional stopwatch timing, measure Search key to settled scene results. Separate first submit after reopening the app from immediate repeats. Keep a single charging state within a pair. Count unavailable, interrupted or failed attempts separately and exclude incomplete pairs from deltas. Keep any diagnostics on the phone. Leave heap and PSS unmeasured if no local counters are available.
4. Calculate hit@10 as hits divided by complete pairs and MRR@10 as the mean of reciprocal ranks with misses contributing zero. For each metric report hybrid minus baseline, using percentage points for hit rate. Use the same nearest-rank percentiles for timing. Discard local trial notes after aggregation.

Only the owner may choose to share a pooled numeric summary. Omit identifying small groups. Leave unmeasured fields blank. Never send queries, filenames, GPS, media IDs, URIs, timestamps of moments, embeddings, pictures, screenshots, traces, per-trial rows or free text to GitHub, CI or a seat.

| Complete pairs | Failed attempts | Baseline / hybrid hit@10 (%) | Δ pp | Baseline / hybrid MRR@10 | Δ MRR | Correct starts / attempts | Cold n / P50 / P95 ms | Warm n / P50 / P95 ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| | | | | | | | | |
