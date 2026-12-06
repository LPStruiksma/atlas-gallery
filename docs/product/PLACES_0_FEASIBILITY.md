# PLACES-0: GPS visibility and offline place-name feasibility

Status: **Part 1 accepted on API 35; Part 2 measured on public NL data (desktop), with two failed accuracy cases. Conditional GO for further offline feasibility; NO-GO for production city-level grouping as measured.** Unit: [#579](https://github.com/LPStruiksma/atlas-gallery/issues/579). Vision C [#100](https://github.com/LPStruiksma/atlas-gallery/issues/100), Vision F [#103](https://github.com/LPStruiksma/atlas-gallery/issues/103).

## Scope and evidence rules

Prove or disprove the GPS path through `ViewerExtendedMetadataReader` with **generated** geotagged media inserted into MediaStore by **another package**. The manifest currently does not request `ACCESS_MEDIA_LOCATION`; do not change it in this unit. Record API level, emulator build, app/package identity, insertion method, original fixture coordinate, resulting coordinates (or redaction) observed by ATLAS, and test commands/logs. If emulator execution is unavailable, explicitly state **not verified** and the precise obstacle; source inspection alone is not proof.

Benchmark a **public, attributable** GeoNames-derived offline dataset, using documented dataset/version/download URL and license/attribution (GeoNames CC BY 4.0 requires attribution). No network geocoding; no real user coordinates, photographs, secrets, or personal location history. Generate a fixed synthetic coordinate set with Dutch town-scale targets, international borders, coasts and near-ties. Measure exact filtered bytes on disk, lookup latency distribution, memory peak and correctness, including English and Dutch labels where available. A script that can reproduce the measurements should live under `tools/`. Do not fabricate timings or dataset sizes if download or execution fails.

## 1. Android location-read result

**Accepted result: VERIFIED (synthetic foreign-owned JPEG, one emulator/API level).** [#1421](https://github.com/LPStruiksma/atlas-gallery/pull/1421) merged on 2026-12-03 at merge commit `b10d89eeee78bd407366f41c1d271377efa70560`. Its corrected head `4270b31ef014e20add273978c0993293e809f933` has [green static CI](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47061843979) and [green Android build, both connected API 35 shards and emulator-ui aggregate](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47061962468), accepted by the [independent review receipt](https://github.com/LPStruiksma/atlas-gallery/pull/1421#issuecomment-7372928922). The revised test retains shell output and requires a permission-specific original-open refusal, not arbitrary I/O failure. The receipt did not separately inspect class XML/logcat, so the numerical observation below remains the historical result, not a newly measured coordinate. Historical test pass: [run 44897640430](https://github.com/LPStruiksma/atlas-gallery/actions/runs/44897640430), head `3ac61a4f`, ViewerGpsRedactionTest 3.99 s; that run had an unrelated OriginalProportionsAlbumJourneyTest failure. 

| Evidence | Recorded value |
| --- | --- |
| Emulator/API and Android build | API 35, `Android/sdk_phone64_x86_64/emu64x:15/AE3A.240806.019/12368160:userdebug/test-keys` |
| Synthetic JPEG generator and foreign-package insertion | The test generates a 64x48 JPEG, writes EXIF GPS 52.0907 N, 5.1214 E (fictional) and inserts and writes it as the **shell uid** with `content insert` / `content write`. `OWNER_PACKAGE_NAME` is not readable by ATLAS (null), so foreign ownership rests on the shell doing the insert and write |
| Known fixture latitude/longitude | 52.0907, 5.1214 (control read of the same bytes through `readViewerExif` returns them) <!-- guard: allow-public --> |
| ATLAS reader invocation and observed value | `PlatformViewerMetadataReader.read` on the MediaStore content URI, ATLAS holding `READ_MEDIA_IMAGES` but not `ACCESS_MEDIA_LOCATION`: **latitude 0.0, longitude 0.0** (run 44895524788, head `dbdcf9e7`, assertion message) |
| Android 10+ redaction conclusion | The platform redacts the coordinate for a foreign-owned file. Other EXIF still reads, so it is selective, not a failed read. `setRequireOriginal` without `ACCESS_MEDIA_LOCATION` is refused |
| Required future permission path | `ACCESS_MEDIA_LOCATION` (manifest plus runtime grant) is required to see real coordinates of other apps' photos, such as the camera's. This unit does not change the manifest. That is a separate protected-path unit for Lukas |

**Finding for a follow-up fix:** the redacted read comes back as `0.0 / 0.0`, not null, and `readViewerExif` treats `getLatLong` returning true as a real position. Today's Details sheet can therefore show a fake "0.0, 0.0" for photos ATLAS does not own. The follow-up must distinguish redacted or unavailable location from an actual original coordinate using read/permission provenance. An exact (0.0, 0.0) alone does not establish redaction: an authorized original or otherwise trusted source can legitimately contain that coordinate. Never feed an observed redacted value to Places; preserve legitimate original coordinates. Test the distinction rather than suppressing all zero pairs.

**Not covered:** one emulator and API level only, a shell-owned fixture (camera-owned files should behave the same, but that is not shown), and no physical-phone run. Videos and HEIC were not tested.

## 2. Fully offline reverse-geocoding benchmark

**Result: MEASURED on public NL data, not accepted for city-level grouping.** Earlier cloud access failed (HTTP 403 and later sandbox DNS failures; [record](https://github.com/LPStruiksma/atlas-gallery/issues/579#issuecomment-7373944583)). One disposable hosted attempt, [#1432](https://github.com/LPStruiksma/atlas-gallery/pull/1432), succeeded at downloading both official archives on 2026-12-03 and ran the existing offline Python benchmark. It was closed unmerged after the accuracy failure, with no retry. [Full raw manifest, report, nine cases, process outcomes and assertion trace](PLACES_0_PUBLIC_NL_EVIDENCE.md) and [source static log](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47079261692/job/144158547028) (head `e55e781e37ef1fb423acd3d52a116053fc98ff6e`). Tooling remains in `tools/places_geonames/`; no probe, archives or application networking shipped.

| Metric | Public NL result |
| --- | --- |
| Input archives | Places 728,187 bytes; alternate names 445,861 bytes; both HTTP 200, exact URLs, Last-Modified and SHA-256 in raw record |
| Dataset | 7,799 class-P rows, 117,555 compressed bytes / 320,841 uncompressed bytes |
| Alternate-name coverage | EN 1,096 rows (14.1%); NL 1,379 rows (17.7%); not a measure of primary-name availability |
| Host | Linux x64 hosted runner, Python 3.14.4, Node 22.23.5 probe harness; desktop-class, not Android |
| Load | 0.06 s; Python heap peak during load 3,053,792 bytes; process max RSS 32,472 KB (reported field, not isolated index memory) |
| Lookup | 20,000 samples; p50 0.6547 ms, p95 1.1985 ms, p99 1.5653 ms |
| Accuracy | 7/9 cases: towns 3/4, coast 2/2, border 2/2, distinct EN/NL label 0/1 |
| Process outcomes | Both downloads and prepare exit 0; public bench exit 1; synthetic regression exit 0 (9 tests); disposable test ERR_ASSERTION as intended for failed experiment |

Maastricht resolved to Binnenstad (0.08 km), and the Den Haag label case to Centrum (0.03 km), with both alternate-language fields empty on those hits. The small-town Oost-Vlieland case passed, but also has empty EN/NL alternate fields; absence is not a translation success. Utrecht, Groningen, Den Helder and the three expected no-hit offshore/foreign inland cases passed. The two failures are evidence against treating nearest class-P hits as city labels: investigate place hierarchy/feature codes or parent mapping while retaining small towns. This is a nine-case diagnostic, not representative accuracy or administrative containment. The 15 km cutoff does not establish jurisdiction, especially near borders or coasts. Source data: GeoNames, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), attribution to GeoNames required for shipped derivatives. The separate three-row synthetic manifest in the raw log must not be used as the real dataset size.

Run on any machine with internet access (public data only, CC BY 4.0, attribution to GeoNames required for any shipped use):

```
python3 tools/places_geonames/places_geonames.py prepare --source /tmp/geonames --output /tmp/nl-places.tsv.gz --download
python3 tools/places_geonames/places_geonames.py bench --index /tmp/nl-places.tsv.gz
python3 tools/places_geonames/test_places_geonames.py
```

`prepare` keeps populated places (feature class P) with no population cutoff, records source URLs, byte sizes and SHA-256 of the inputs, row count, EN and NL alternate-name coverage and the filtered on-disk bytes in a manifest. `bench` reports accuracy per case kind (NL towns, coast, border, EN/NL labels), lookup latency p50/p95/p99 and peak memory. The query set `places_queries.json` is synthetic points beside public landmarks; the border and offshore cases must return no Dutch place. The lookup searches every occupied longitude bucket within a conservative great-circle latitude band, then applies the exact haversine distance and lower-ID tie break within the 15 km cutoff. It does not stop at an approximate grid ring; synthetic tests compare against brute force at high latitudes, poles and the antimeridian. EN/NL label cases require independent matches in the corresponding alternate-name fields (the primary name cannot substitute). The lookup has no administrative-border knowledge, so a point just across the border can still snap to a Dutch town. Border-aware classification would need boundary polygons and is out of scope here. Desktop Python numbers say nothing about phone latency, so a Kotlin check on the emulator or a phone is a follow-up.

## 3. Index integration sketch

At scan time, derive an optional place result by stable media key from the available location metadata, cache its dataset version and confidence, and update incrementally on new/changed files and dataset revisions. A place name is a derived, possibly ambiguous annotation; preserve the source coordinate's visibility/permission state and avoid inventing a locality when GPS is absent or redacted. One underlying record should serve Search place facets, viewer details, and later event/trip candidate grouping; do not fork the gallery's existing media index. Specify schema, invalidation, migrations, memory budget, and permission-denied behavior after feasibility measurements.

## 4. Decision and follow-up units

**Decision: conditional GO for further offline feasibility; NO-GO for production city-level grouping as measured.** NL desktop size and speed are encouraging, but the two failed cases and incomplete alternate-name coverage remain unresolved. Non-NL/global size and scaling, state/country membership, near-border and coastal ambiguity, representative accuracy, and Android latency/memory are unmeasured. GPS for foreign-owned camera-roll media requires the original-read permission path shown above; no permission has been added. ATLAS-owned originals may be readable when they actually contain GPS, but this experiment does not establish that for every saved photo. Any `AndroidManifest.xml` or permission-flow change remains a separate protected-path PR for Lukas. Maps, map tiles, location network calls and reading real user photographs are outside this unit.

Follow-up units, in order:
1. Separate provenance fix: distinguish redacted/unavailable reads from genuine original (0.0, 0.0), with failing tests first. No implementation here.
2. Proposed new correction experiment (Strategy to package): compare locality hierarchy, feature-code filtering and/or parent mapping without dropping small towns; retain both failed cases as regressions, test independent EN/NL fields, measure a representative adjacent-country input and scale. Explicitly distinguish nearest locality from actual administrative containment. Do not rerun the unchanged disposable probe.
3. Separate permission decision: `ACCESS_MEDIA_LOCATION` (manifest plus runtime prompt, protected path), original reads, and declined-permission behavior; no new owner request in this evidence turn.
4. If corrected accuracy and permission decisions are favourable, design and build the per-media-key place index from section 3, with Kotlin/Android latency and memory checks and explicit unknown/ambiguous results.

## Reproduction checklist

- [x] Reader test uses foreign-package (shell uid) insertion and synthetic EXIF GPS.
- [x] Emulator result recorded (API 35, hosted run link above).
- [x] GeoNames provenance and reproducible Python scripts in `tools/places_geonames/` (expanded regression suite passed on #1421 and the disposable probe).
- [x] Actual public NL archive hashes, size, desktop latency, memory and nine synthetic-query outcomes recorded (two accuracy failures).
- [ ] Corrected locality/label acceptance, adjacent-country/global scale, administrative containment and phone performance: outstanding.
- [x] `docs/product/ATLAS_VISION.md` Places row updated with only verified findings.
- [x] Follow-up list, conditional go/no-go and unknowns written.
