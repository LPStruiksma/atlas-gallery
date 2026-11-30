# ALBUM-M1 Design Evidence (`#1261` / Parent `#1190` Spec rev 2)

> **Provenance & Scope Notice**
> All 16 PNG frames in [`png/`](png/) are **synthetic HTML/CSS renders** produced by [`generate_frames.py`](generate_frames.py) using local Chrome and Playwright with synthetic geometric artwork only.
> - **No production app code, Gradle build, Android emulator run, or real media** is included or claimed here.
> - **Conceptual Android OS dialogs** (`createWriteRequest` in `F09`, `createTrashRequest` in `F11`) are explicitly badged `PROPOSED OS DIALOG — RUNTIME UNTESTED`; actual system dialog chrome is rendered by Android MediaStore on API 30+.
> - **Runtime acceptance** (API 29 unavailable paths, API 30+ consent/deny, partial `RELATIVE_PATH` verification, Trash restore `#1188`, emulator UI journeys) remains on parent issue [`#1190`](https://github.com/LPStruiksma/atlas-gallery/issues/1190) after independent issue Design preflight.

## Governing References

- **Parent specification:** [`#1190`](https://github.com/LPStruiksma/atlas-gallery/issues/1190) (ALBUM-M1, Spec rev 2)
- **Design evidence child:** [`#1261`](https://github.com/LPStruiksma/atlas-gallery/issues/1261)
- **House rules & vocabulary:** [`docs/design/ONE_ATLAS.md`](../ONE_ATLAS.md) and [`docs/design/QUIET_FRAME.md`](../QUIET_FRAME.md) (Quiet Frame v3, Lapis Atlas tokens, bundled `Funnel Display` + `Funnel Sans`, British spelling, no middle dots in UI copy)
- **Owner intent:** [`docs/OWNER_INTENT.md`](../../OWNER_INTENT.md) — feature parity without copying Samsung's internal structure or visual shapes
- **Coordinated units:**
  - [`#1224`](https://github.com/LPStruiksma/atlas-gallery/issues/1224) (ONE-8: Viewer named slab & `More` menu order)
  - [`#1227`](https://github.com/LPStruiksma/atlas-gallery/issues/1227) (ONE-10: Albums `More`, per-album `More`, long-press hold sheet twin)
  - [`#584`](https://github.com/LPStruiksma/atlas-gallery/issues/584) (Share) & [`#142`](https://github.com/LPStruiksma/atlas-gallery/issues/142) (Viewer) — overlapping `More`/Details surfaces
  - [`#1188`](https://github.com/LPStruiksma/atlas-gallery/issues/1188) (Trash recovery dependency for populated album Delete)
- **Behavior reference (non-measured):** [Samsung Gallery — How to create albums](https://www.samsung.com/in/support/mobile-devices/how-to-create-albums-in-gallery-app-on-galaxy-device/) (feature behavior reference only; not a measured OEM layout; One Atlas `#1224`/`#1227` governs placement).

## State Matrix

Every frame renders an exact Samsung Galaxy S24+ viewport (`1080 × 2340 px` = `360 × 780 dp` at `3×` density in portrait; `2340 × 1080 px` = `780 × 360 dp` in landscape) alongside an annotation rail showing provenance, insets, 48 dp semantic hit targets, TalkBack focus order, and Quiet Frame v3 WCAG 2.1 contrast tokens.

| ID | Frame PNG | Theme | Font | Viewport (S24+ 3×) | Provenance | Covered States (Spec rev 2) |
|---|---|---|---|---|---|---|
| **F01** | [`F01-albums-more-light-100.png`](png/F01-albums-more-light-100.png) | Light | 100% | `1080 × 2340` | Synthetic · Runtime untested | Albums `More` (`Select`, `New album`, `Reorder albums`); large library (248 albums); same-name volume disambiguation (`Internal` vs `SD card`); durable empty album; fast-scroll sphere; one-hand reach arc; 36 dp status + 20 dp gesture insets |
| **F02** | [`F02-albums-empty-loading-dark-100.png`](png/F02-albums-empty-loading-dark-100.png) | Dark | 100% | `1080 × 2340` | Synthetic · Runtime untested | Empty library (`AtlasEmptyState`: one sentence + `New album` CTA); Loading state (Quiet Frame held-sphere arc beside plain count) |
| **F03** | [`F03-album-more-physical-light-100.png`](png/F03-album-more-physical-light-100.png) | Light | 100% | `1080 × 2340` | Synthetic · Runtime untested | Physical album `More` (`Select`, `Rename`, `Change cover photo`, `Hide album`, `Delete album`); volume + normalized path identity |
| **F04** | [`F04-album-hold-sheet-dark-100.png`](png/F04-album-hold-sheet-dark-100.png) | Dark | 100% | `1080 × 2340` | Synthetic · Runtime untested | Long-press hold sheet on album card — exact visible twin of per-album `More` (shortcut only, never sole entry) |
| **F05** | [`F05-album-scopes-protected-light-100.png`](png/F05-album-scopes-protected-light-100.png) | Light | 100% | `1080 × 2340` | Synthetic · Runtime untested | Protected/system (`Camera`, `Screenshots`, `Downloads`), virtual (`Favourites`, `Recent`, `Videos`), hidden/excluded, limited photo access & API 29 scopes: `Rename` and `Delete album` absent + clear scope notice |
| **F06** | [`F06-new-album-dialog-ime-light-100.png`](png/F06-new-album-dialog-ime-light-100.png) | Light | 100% | `1080 × 2340` | Synthetic · Runtime untested | One name dialog pattern (`New album`, `Cancel` / `Save`) with 310 dp keyboard (IME) open and positive clearance; durable empty-album persistence |
| **F07** | [`F07-rename-validation-dark-100.png`](png/F07-rename-validation-dark-100.png) | Dark | 100% | `1080 × 2340` | Synthetic · Runtime untested | Duplicate album name collision rejected (no merge/overwrite); invalid path separator (`/`) rejected inline; `Save` disabled; empty-album registry-only rename/delete & first-media reconciliation |
| **F08** | [`F08-rename-ime-font200-light.png`](png/F08-rename-ime-font200-light.png) | Light | **200%** | `1080 × 2340` | Synthetic · Runtime untested | Populated album `Rename` dialog at 200% font scale with 310 dp keyboard (IME) open; zero overlap/clipping; proceeds directly to Android consent without extra Atlas confirm |
| **F09** | [`F09-android-write-consent-dark-100.png`](png/F09-android-write-consent-dark-100.png) | Dark | 100% | `1080 × 2340` | **Proposed OS dialog** · Runtime untested | Conceptual API 30+ `createWriteRequest` showing exact deduplicated count (42 photos), immutable volume+path plan, ≤ 2,000 cap, no duplicate Atlas confirmation |
| **F10** | [`F10-consent-denied-partial-light-100.png`](png/F10-consent-denied-partial-light-100.png) | Light | 100% | `1080 × 2340` | Synthetic · Runtime untested | Partial `RELATIVE_PATH` failure snackbar above slab (`Moved 39 of 42…` + `Retry 3`), denied consent outcome, and over-cap (`> 2,000` URIs) refusal without silent truncation |
| **F11** | [`F11-delete-trash-consent-undo-dark-100.png`](png/F11-delete-trash-consent-undo-dark-100.png) | Dark | 100% | `1080 × 2340` | **Proposed OS dialog** · Runtime untested | Conceptual API 30+ `createTrashRequest` (no extra Atlas confirm, no permanent fallback) + post-delete snackbar above slab (`Moved 42 photos to Trash.` + `Undo`, links `#1188`) |
| **F12** | [`F12-viewer-more-add-to-album-dark-100.png`](png/F12-viewer-more-add-to-album-dark-100.png) | Dark | 100% | `1080 × 2340` | Synthetic · Runtime untested | Viewer `#000000` ground, `#3448E0` named slab (`Favourite`, `Edit`, `Share`, `Delete`), filmstrip sphere+ring, `More` in ONE-8 `#1224` order → `Add to album` → `Copy` / `Move` choice sheet |
| **F13** | [`F13-viewer-picker-outcomes-light-100.png`](png/F13-viewer-picker-outcomes-light-100.png) | Light | 100% | `1080 × 2340` | Synthetic · Runtime untested | Album picker (physical + durable empty album + `New album` entry) & documented edge outcomes: Cancel, Same album no-op, non-destructive Collision, Failure source preservation, Last-item moved navigation |
| **F14** | [`F14-details-file-rename-dark-100.png`](png/F14-details-file-rename-dark-100.png) | Dark | 100% | `1080 × 2340` | Synthetic · Runtime untested | Details single-file rename (`DISPLAY_NAME`): editable base name + locked preserved `.jpg` extension, Success snackbar (stable viewer identity), Collision/error preserving original |
| **F15** | [`F15-viewer-slab-font200-dark.png`](png/F15-viewer-slab-font200-dark.png) | Dark | **200%** | `1080 × 2340` | Synthetic · Runtime untested | Viewer at 200% font scale: all four named slab actions (`Favourite`, `Edit`, `Share`, `Delete`) remain legible without dropping or truncating labels; top bar clears media |
| **F16** | [`F16-viewer-rotated-landscape-dark-100.png`](png/F16-viewer-rotated-landscape-dark-100.png) | Dark | 100% | **`2340 × 1080`** | Synthetic · Runtime untested | Rotated landscape viewer (`780 × 360 dp`): cutout/status & gesture insets, named `#3448E0` slab, `More` → `Add to album`, snackbar clear of slab and menu |

## Quiet Frame v3 Token Mapping & WCAG 2.1 Contrast

All values match `AtlasTokens.Colors` in `app/src/main/java/nl/atlas/gallery/featuredesign/AtlasTokens.kt` and [`QUIET_FRAME.md`](../QUIET_FRAME.md). Contrast ratios are computed programmatically in [`generate_frames.py`](generate_frames.py) and enforced `>= 4.5:1` by [`check_geometry.py`](check_geometry.py).

| Role | Light Hex | Light Contrast | Dark Hex | Dark Contrast |
|---|---|---:|---|---:|
| `ground` / `ink` | `#FFFFFF` / `#0E1030` | `18.49:1` | `#000000` / `#F2F3F8` | `18.95:1` |
| `ground` / `ink-secondary` | `#FFFFFF` / `#5A5F7A` | `6.26:1` | `#000000` / `#9AA0B8` | `8.09:1` |
| `surface` / `ink` | `#F2F3F8` / `#0E1030` | `16.69:1` | `#14152A` / `#F2F3F8` | `16.19:1` |
| `brand-fill` / `on-brand` | `#2639C9` / `#FFFFFF` | `8.36:1` | `#3448E0` / `#FFFFFF` | `6.67:1` |
| `ground` / `brand-text` | `#FFFFFF` / `#2639C9` | `8.36:1` | `#000000` / `#8C9BFF` | `8.25:1` |
| `error-bg` / `error` | `#FDECEB` / `#B3261E` | `5.57:1` | `#3B1214` / `#FFB4AB` | `9.29:1` |

## Geometry & Accessibility Invariants Verified

Recorded in [`geometry.json`](geometry.json) and checked by [`check_geometry.py`](check_geometry.py):
- **Viewport:** Exact `1080 × 2340 px` (`360 × 780 dp @ 3×`) for `F01`–`F15`; `2340 × 1080 px` (`780 × 360 dp @ 3×`) for `F16`.
- **Insets:** Status bar `36 dp` (`108 px`) portrait / `24 dp` (`72 px`) landscape; gesture bar `20 dp` (`60 px`); IME keyboard `310 dp` (`930 px`) in `F06` and `F08`. Actual device insets are read at runtime on S24+.
- **Semantic Touch Targets:** Every interactive control (`115` measured targets across all 16 frames) is `>= 48 dp` (`>= 144 px`) in both width and height and stays strictly inside the phone viewport.
- **Keyboard Clearance:** Both `F06` (100% font) and `F08` (200% font) maintain positive clearance (`40 px` / `13.3 dp`) between the dialog bottom and the 310 dp IME top.
- **TalkBack Focus Order:** Numbered focus badges (`1..N`) on every frame document logical top-to-bottom reading order and explicit labels.

## Reproducing & Verifying

Requires Python 3, Playwright (`playwright`), and local Chrome/Chromium:

```bash
python3 docs/design/album-1190-target/generate_frames.py
python3 docs/design/album-1190-target/check_geometry.py
```
