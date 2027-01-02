# Atlas motion tour (FLOW-EV, #1593)

The Android UI-evidence artifact is intended to contain eleven `motion-tour-*.png` contact sheets, each with six panels read left-to-right, top-to-bottom at **0, 40, 80, 120, 160 and 240 ms** after the action. The emulator's job-level animations remain disabled; the test temporarily sets animator duration scale to 1 and restores its previous value. Only synthetic MediaStore fixtures are allowed.

## Baseline observation ledger

Observed at head `0cfe0cc` (FEEL-1 PR #1817, motion tokens in place), run [48468514618](https://github.com/LPStruiksma/atlas-gallery/actions/runs/48468514618), shard 1 UI-evidence artifact. Six samples per sheet (0, 40, 80, 120, 160, 240 ms) on the hosted emulator: a move that ends between samples reads as a cut or jump here. An unchanged panel is not proof of reduced motion unless it is known that the transition was actually initiated.

| Journey | Sheet | Baseline motion | Observation |
| --- | --- | --- | --- |
| grid viewer | `motion-tour-grid-viewer.png` | jump | Tile shows its pressed state at 40 ms; at 80 ms the viewer is already open with the photo at full size, no growth from the tile seen. Filmstrip fills in by 120 ms. |
| viewer swipe | `motion-tour-viewer-swipe.png` | jump | By 40 ms the next photo is in place; 40-120 ms it settles in size (zoom-in feel), no side-by-side pages caught. |
| viewer details | `motion-tour-viewer-details.png` | smooth | Photo slides up at 40 ms, details sheet in by 80 ms, top bar fades out 160-240 ms. |
| album back | `motion-tour-album-back.png` | cut | Album page at 0-40 ms (Back ripple), Albums page complete at 80 ms with no movement between. |
| pictures collections | `motion-tour-pictures-collections.png` | cut | Pictures at 0-40 ms, Collections complete at 80 ms. |
| open search | `motion-tour-open-search.png` | cut | Pictures at 0-40 ms, search page complete at 80 ms. |
| selection | `motion-tour-selection.png` | pop | At 40 ms the check marks, selection header and action bar are all there; the chosen tile darkens at 80 ms. |
| open sort | `motion-tour-open-sort.png` | smooth | Button ripple 40-120 ms, nothing else until 160 ms, then the sheet slides up with a scrim (160-240 ms). Late start. |
| settings back | `motion-tour-settings-back.png` | cut | Settings at 0-40 ms; at 80 ms Pictures shows its header with an empty grid, tiles in by 160 ms. |
| video seek | `motion-tour-video-seek.png` | jump | Frame changes at 40 ms, time label 0:00 to 0:02 at 80 ms. |
| story start | `motion-tour-story-start.png` | pop | Card cover fills in at 40 ms, player full at 80 ms. The Pictures/Collections bar stays on top of the player. |

### Evidence contract

- Inspect the six frames in each actual PNG; a file declaration or green compile is not a visual verdict. Put the reviewed head, run URL, and observed movement in the table.
- Static contact sheets are a partial motion witness, not a video and not a frame-pacing measurement. A screen transition can complete between sampled instants, especially on the emulator.
- These files are **observations only**. Motion appearance must never make this test fail; a missing/blank screenshot, fixture failure, inaccessible capture device or PNG write failure should retain the raw failure.
- Compare relevant findings with FLOW-3, FLOW-6, FLOW-7A and FLOW-7B before editing animation behavior elsewhere. This unit changes no production motion.

A pinch has its own held frames instead of a sheet: `pinchladder1912-*` (rows to squares and back at 25, 50 and 75 %, light and dark, from the right-hand column) and `pinchflow1912-*` (between the real-shape rows), declared in [`scripts/ui-evidence.d/pinch-flow-1912.txt`](../../../scripts/ui-evidence.d/pinch-flow-1912.txt). How smooth it is on the phone is the speed test's "pinch the Pictures grid" row, which also names what the pinch layers cost.

The sheet names are declared in [`scripts/ui-evidence.d/motion-tour.txt`](../../../scripts/ui-evidence.d/motion-tour.txt) and are pulled by the existing `scripts/ci_ui_evidence.sh` discovery and aggregation path.
