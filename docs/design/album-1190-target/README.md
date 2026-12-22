# ALBUM-M1 Design Evidence (`#1261` / Parent `#1190` Spec rev 2)

> **Provenance & Scope Notice**
> All 46 PNG frames in [`png/`](png/) are **synthetic HTML/CSS renders** produced by [`generate_frames.py`](generate_frames.py) with headless Chromium and Playwright, using synthetic geometric artwork only.
> - **No production app code, Gradle build, Android emulator run, or real media** is included or claimed here.
> - **Conceptual Android OS dialogs** (`createWriteRequest` in `F09`, `createTrashRequest` in `F11`) are badged `PROPOSED OS DIALOG · SYSTEM-OWNED COPY, APPROXIMATED · RUNTIME UNTESTED`. Their wording is Android's, approximated; the Atlas contract behind them (exact URI plan, cap, requery) is in the annotation rail, not in the dialog.
> - **Assumed values, not measurements:** the keyboard (IME) inset is a fixed synthetic `310 dp`; the 200% frames use the AOSP nonlinear font table (below). Neither was measured on a device.
> - **Runtime acceptance** (API 29 unavailable paths, API 30+ consent/deny, partial `RELATIVE_PATH` verification, Trash restore `#1188`, emulator UI journeys) remains on parent issue [`#1190`](https://github.com/LPStruiksma/atlas-gallery/issues/1190) after independent issue Design preflight.

## Governing References

- **Parent specification:** [`#1190`](https://github.com/LPStruiksma/atlas-gallery/issues/1190) (ALBUM-M1, Spec rev 2)
- **Design evidence child:** [`#1261`](https://github.com/LPStruiksma/atlas-gallery/issues/1261)
- **House rules & vocabulary:** [`docs/design/ONE_ATLAS.md`](../ONE_ATLAS.md) and [`docs/design/QUIET_FRAME.md`](../QUIET_FRAME.md)
- **Owner intent:** [`docs/OWNER_INTENT.md`](../../OWNER_INTENT.md): feature parity without copying Samsung's internal structure or visual shapes
- **Coordinated units:** [`#1224`](https://github.com/LPStruiksma/atlas-gallery/issues/1224) (ONE-8 viewer slab and More order), [`#1227`](https://github.com/LPStruiksma/atlas-gallery/issues/1227) (ONE-10 Albums More, album More, hold twin), [`#584`](https://github.com/LPStruiksma/atlas-gallery/issues/584) / [`#142`](https://github.com/LPStruiksma/atlas-gallery/issues/142), [`#1188`](https://github.com/LPStruiksma/atlas-gallery/issues/1188) (Trash recovery)
- **Existing app copy reused:** album name errors from `albumNameProblemText` and collision naming from `freeDisplayName` (`IMG.jpg` → `IMG(1).jpg`) in `featureorganization/AlbumTransferPlan.kt`.
- **Behaviour reference (non-measured):** [Samsung Gallery: How to create albums](https://www.samsung.com/in/support/mobile-devices/how-to-create-albums-in-gallery-app-on-galaxy-device/)

## One state per phone

Every PNG shows **one** screen state: at most one open menu, sheet or dialog, and at most one snackbar. Outcomes that exclude each other are separate frames on the screen where the feedback really appears (album page, Albums list, viewer, Details), using the one shared snackbar above the slab. Developer contract prose lives in the annotation rail beside the phone, never inside it. `check_geometry.py` fails a frame with more than one modal or snackbar.

## State Matrix

Focus column: targets in the TalkBack order / targets excluded because they sit behind an open menu, sheet or dialog.

| ID | Frame PNG | Sequence | Theme | Font | Viewport | Focus / excluded | Provenance |
|---|---|---|---|---|---|---|---|
| **F01** | [`F01-albums-more-light-100.png`](png/F01-albums-more-light-100.png) | Albums · menu state (closed state is F01B) | Light | 100% | `1080 × 2340` | 3 / 11 | Synthetic · runtime untested |
| **F01B** | [`F01B-albums-list-light-100.png`](png/F01B-albums-list-light-100.png) | Albums · closed state | Light | 100% | `1080 × 2340` | 11 / 0 | Synthetic · runtime untested |
| **F02** | [`F02-albums-empty-dark-100.png`](png/F02-albums-empty-dark-100.png) | Albums · empty (loading is F02B) | Dark | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F02B** | [`F02B-albums-loading-dark-100.png`](png/F02B-albums-loading-dark-100.png) | Albums · loading | Dark | 100% | `1080 × 2340` | 5 / 0 | Synthetic · runtime untested |
| **F03** | [`F03-album-more-physical-light-100.png`](png/F03-album-more-physical-light-100.png) | Album Trips · menu state | Light | 100% | `1080 × 2340` | 5 / 6 | Synthetic · runtime untested |
| **F04** | [`F04-album-hold-sheet-dark-100.png`](png/F04-album-hold-sheet-dark-100.png) | Albums · hold sheet on Trips | Dark | 100% | `1080 × 2340` | 5 / 8 | Synthetic · runtime untested |
| **F05** | [`F05-album-scopes-protected-light-100.png`](png/F05-album-scopes-protected-light-100.png) | Album Camera · menu state | Light | 100% | `1080 × 2340` | 3 / 6 | Synthetic · runtime untested |
| **F05B** | [`F05B-album-scopes-virtual-dark-100.png`](png/F05B-album-scopes-virtual-dark-100.png) | Album Favourites · menu state | Dark | 100% | `1080 × 2340` | 1 / 6 | Synthetic · runtime untested |
| **F05C** | [`F05C-album-scopes-incomplete-light-100.png`](png/F05C-album-scopes-incomplete-light-100.png) | Album Holiday · menu state | Light | 100% | `1080 × 2340` | 3 / 6 | Synthetic · runtime untested |
| **F05D** | [`F05D-album-scopes-api29-light-100.png`](png/F05D-album-scopes-api29-light-100.png) | Album Trips on Android 10 · menu state | Light | 100% | `1080 × 2340` | 3 / 6 | Synthetic · runtime untested |
| **F06** | [`F06-new-album-dialog-ime-light-100.png`](png/F06-new-album-dialog-ime-light-100.png) | New album · typing | Light | 100% | `1080 × 2340` | 3 / 7 | Synthetic · runtime untested |
| **F07** | [`F07-rename-duplicate-dark-100.png`](png/F07-rename-duplicate-dark-100.png) | Rename album Trips · duplicate | Dark | 100% | `1080 × 2340` | 3 / 6 | Synthetic · runtime untested |
| **F07B** | [`F07B-new-album-invalid-dark-100.png`](png/F07B-new-album-invalid-dark-100.png) | New album · invalid name | Dark | 100% | `1080 × 2340` | 3 / 8 | Synthetic · runtime untested |
| **F07C** | [`F07C-empty-album-rename-dark-100.png`](png/F07C-empty-album-rename-dark-100.png) | Empty album Summer 2026 · rename | Dark | 100% | `1080 × 2340` | 3 / 6 | Synthetic · runtime untested |
| **F07D** | [`F07D-empty-album-deleted-dark-100.png`](png/F07D-empty-album-deleted-dark-100.png) | Empty album Summer 2026 · after Delete album | Dark | 100% | `1080 × 2340` | 10 / 0 | Synthetic · runtime untested |
| **F07E** | [`F07E-first-transfer-reconciled-light-100.png`](png/F07E-first-transfer-reconciled-light-100.png) | Empty album Summer 2026 · after first Copy | Light | 100% | `1080 × 2340` | 11 / 0 | Synthetic · runtime untested |
| **F08** | [`F08-rename-ime-font200-light.png`](png/F08-rename-ime-font200-light.png) | Rename album Trips · typing | Light | 200% | `1080 × 2340` | 3 / 6 | Synthetic · runtime untested |
| **F09** | [`F09-android-write-consent-dark-100.png`](png/F09-android-write-consent-dark-100.png) | Rename album Trips · Android consent | Dark | 100% | `1080 × 2340` | 2 / 6 | **Proposed OS dialog** · Synthetic · runtime untested |
| **F10** | [`F10-rename-partial-verified-light-100.png`](png/F10-rename-partial-verified-light-100.png) | Rename album Trips · result: partial | Light | 100% | `1080 × 2340` | 7 / 0 | Synthetic · runtime untested |
| **F10B** | [`F10B-rename-partial-unknown-light-100.png`](png/F10B-rename-partial-unknown-light-100.png) | Rename album Trips · result: unknown | Light | 100% | `1080 × 2340` | 7 / 0 | Synthetic · runtime untested |
| **F10C** | [`F10C-rename-denied-light-100.png`](png/F10C-rename-denied-light-100.png) | Rename album Trips · result: Deny | Light | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F10D** | [`F10D-rename-over-cap-light-100.png`](png/F10D-rename-over-cap-light-100.png) | Rename album Big batch · Save tapped | Light | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F11** | [`F11-delete-trash-consent-dark-100.png`](png/F11-delete-trash-consent-dark-100.png) | Delete album Trips · 1 of 3: before consent | Dark | 100% | `1080 × 2340` | 2 / 6 | **Proposed OS dialog** · Synthetic · runtime untested |
| **F11B** | [`F11B-delete-trash-done-dark-100.png`](png/F11B-delete-trash-done-dark-100.png) | Delete album Trips · 2 of 3: after consent | Dark | 100% | `1080 × 2340` | 11 / 0 | Synthetic · runtime untested |
| **F11C** | [`F11C-delete-trash-undone-dark-100.png`](png/F11C-delete-trash-undone-dark-100.png) | Delete album Trips · 3 of 3: after Undo | Dark | 100% | `1080 × 2340` | 11 / 0 | Synthetic · runtime untested |
| **F11D** | [`F11D-delete-trash-denied-dark-100.png`](png/F11D-delete-trash-denied-dark-100.png) | Delete album Trips · result: Deny | Dark | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F11E** | [`F11E-delete-trash-partial-dark-100.png`](png/F11E-delete-trash-partial-dark-100.png) | Delete album Trips · result: partial | Dark | 100% | `1080 × 2340` | 7 / 0 | Synthetic · runtime untested |
| **F11F** | [`F11F-delete-trash-restore-partial-dark-100.png`](png/F11F-delete-trash-restore-partial-dark-100.png) | Delete album Trips · after Undo: partial | Dark | 100% | `1080 × 2340` | 12 / 0 | Synthetic · runtime untested |
| **F12** | [`F12-viewer-more-open-dark-100.png`](png/F12-viewer-more-open-dark-100.png) | Viewer · More open | Dark | 100% | `1080 × 2340` | 8 / 6 | Synthetic · runtime untested |
| **F12B** | [`F12B-viewer-add-to-album-choice-dark-100.png`](png/F12B-viewer-add-to-album-choice-dark-100.png) | Viewer · after Add to album | Dark | 100% | `1080 × 2340` | 3 / 6 | Synthetic · runtime untested |
| **F13** | [`F13-viewer-picker-light-100.png`](png/F13-viewer-picker-light-100.png) | Viewer · Move · picker | Light | 100% | `1080 × 2340` | 5 / 0 | Synthetic · runtime untested |
| **F13B** | [`F13B-viewer-picker-cancelled-dark-100.png`](png/F13B-viewer-picker-cancelled-dark-100.png) | Viewer · Move · result: Cancel | Dark | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F13C** | [`F13C-viewer-same-album-dark-100.png`](png/F13C-viewer-same-album-dark-100.png) | Viewer · Move · result: same album | Dark | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F13D** | [`F13D-viewer-copy-name-clash-dark-100.png`](png/F13D-viewer-copy-name-clash-dark-100.png) | Viewer · Copy · result: name clash | Dark | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F13E** | [`F13E-viewer-move-failed-dark-100.png`](png/F13E-viewer-move-failed-dark-100.png) | Viewer · Move · result: failure | Dark | 100% | `1080 × 2340` | 7 / 0 | Synthetic · runtime untested |
| **F13F** | [`F13F-viewer-last-item-moved-dark-100.png`](png/F13F-viewer-last-item-moved-dark-100.png) | Viewer · Move · result: last in order | Dark | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F13G** | [`F13G-album-emptied-by-move-light-100.png`](png/F13G-album-emptied-by-move-light-100.png) | Viewer · Move · result: only item | Light | 100% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F14** | [`F14-details-file-rename-dark-100.png`](png/F14-details-file-rename-dark-100.png) | Details rename · typing | Dark | 100% | `1080 × 2340` | 3 / 2 | Synthetic · runtime untested |
| **F14B** | [`F14B-details-file-renamed-dark-100.png`](png/F14B-details-file-renamed-dark-100.png) | Details rename · result: success | Dark | 100% | `1080 × 2340` | 2 / 0 | Synthetic · runtime untested |
| **F14C** | [`F14C-details-file-name-clash-dark-100.png`](png/F14C-details-file-name-clash-dark-100.png) | Details rename · name clash | Dark | 100% | `1080 × 2340` | 3 / 2 | Synthetic · runtime untested |
| **F14D** | [`F14D-details-file-rename-failed-dark-100.png`](png/F14D-details-file-rename-failed-dark-100.png) | Details rename · result: failure | Dark | 100% | `1080 × 2340` | 3 / 0 | Synthetic · runtime untested |
| **F14E** | [`F14E-details-file-rename-unknown-dark-100.png`](png/F14E-details-file-rename-unknown-dark-100.png) | Details rename · result: unknown | Dark | 100% | `1080 × 2340` | 2 / 0 | Synthetic · runtime untested |
| **F15** | [`F15-viewer-slab-font200-dark.png`](png/F15-viewer-slab-font200-dark.png) | Viewer · after Copy | Dark | 200% | `1080 × 2340` | 6 / 0 | Synthetic · runtime untested |
| **F16** | [`F16-viewer-rotated-more-top-dark-100.png`](png/F16-viewer-rotated-more-top-dark-100.png) | Rotated viewer · More open, scrolled to top | Dark | 100% | `2340 × 1080` | 8 / 6 | Synthetic · runtime untested |
| **F16B** | [`F16B-viewer-rotated-more-end-dark-100.png`](png/F16B-viewer-rotated-more-end-dark-100.png) | Rotated viewer · More open, scrolled to end | Dark | 100% | `2340 × 1080` | 8 / 6 | Synthetic · runtime untested |
| **F16C** | [`F16C-viewer-rotated-copied-dark-100.png`](png/F16C-viewer-rotated-copied-dark-100.png) | Rotated viewer · after Copy | Dark | 100% | `2340 × 1080` | 6 / 0 | Synthetic · runtime untested |

### Spec rev 2 coverage

| Spec rev 2 state | Frames |
|---|---|
| Empty / loading / large library | F02, F02B, F01B |
| Albums More, album More, hold twin | F01, F03, F04 |
| System, virtual, incomplete-access and Android 10 scopes, each with its own reason | F05, F05B, F05C, F05D |
| New album, keyboard, empty lifecycle (rename, delete, first transfer) | F06, F07C, F07D, F07E |
| Duplicate / invalid names | F07, F07B |
| Populated rename at 200% with keyboard | F08 |
| Android consent, deny, partial verified, partial unknown, over cap | F09, F10C, F10, F10B, F10D |
| Delete to Trash: before consent, done, Undo restore, denied, partly trashed, partly restored | F11, F11B, F11C, F11D, F11E, F11F |
| Viewer More (full #1224 list), Copy or Move | F12, F12B |
| Picker, cancel, same album, name clash, failure, last item, only item | F13, F13B, F13C, F13D, F13E, F13F, F13G |
| Details rename, success, clash, failure, unknown | F14, F14B, F14C, F14D, F14E |
| 200% viewer, rotated viewer with full More by scrolling | F15, F16, F16B, F16C |

## 200% font mapping (assumed)

Android 14+ scales large text less than small text. The 200% frames (`F08`, `F15`) pass every text size and line height through the AOSP `FontScaleConverterFactory` table for scale 2.0 (`frameworks/base/core/java/android/content/res/FontScaleConverterFactory.java`), interpolating linearly between points as `FontScaleConverterImpl` does:

| sp | 8 | 10 | 12 | 14 | 18 | 20 | 24 | 30 | 100 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| dp at 200% | 16 | 20 | 24 | 26 | 30 | 34 | 36 | 38 | 100 |

This is an assumed mapping for a synthetic render; it is recorded in `geometry.json` (`fontScaleMapping`, `measured: false`). Real layout at 200% is runtime untested. At 200% the bottom slab tabs use tighter side padding (20 px instead of 46 px) so the slab stays inside 360 dp.

## Keyboard inset (assumed)

`F06` and `F08` draw a fixed `310 dp` keyboard labelled `Assumed synthetic IME inset · 310 dp · runtime untested`. Real IME height depends on the keyboard app and font scale and is read from `WindowInsets` on device. `geometry.json` records `imeInsetSource: assumed-synthetic`.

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

Recorded in [`geometry.json`](geometry.json) (schema 2) and checked by [`check_geometry.py`](check_geometry.py):
- **Viewport:** `1080 × 2340 px` (`360 × 780 dp @ 3×`) portrait; `2340 × 1080 px` (`780 × 360 dp @ 3×`) for `F16`, `F16B`, `F16C`.
- **Touch targets:** every interactive control (374 targets across 46 frames) is `>= 48 dp` and inside the phone. Menu rows scrolled partly out of the rotated menu are checked for size only and listed as "scroll to reach".
- **Focus order:** focus badges are taken from the rendered controls, and the rail list is filled from the same DOM, so annotation and render cannot drift. Each frame numbers its active controls `1..N` with no gap or repeat; controls behind an open menu, sheet or dialog carry no number and are counted as excluded.
- **One state per phone:** at most one modal and one snackbar per frame.
- **Keyboard clearance:** `F06` and `F08` keep positive clearance above the assumed IME inset.
- **Contrast:** all Quiet Frame v3 pairs `>= 4.5:1`.

Photo tiles inside album grids and the filmstrip are not numbered; they follow the grid reading order and are out of scope for this unit.

## Reproducing & Verifying

Requires Python 3, Playwright (`pip install playwright`) and a local Chrome or Chromium (`CHROME_PATH` overrides the lookup):

```bash
python3 docs/design/album-1190-target/generate_frames.py
python3 docs/design/album-1190-target/check_geometry.py
```

The generator removes PNGs in `png/` that no longer belong to a frame.
