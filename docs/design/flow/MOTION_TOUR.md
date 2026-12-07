# Atlas motion tour (FLOW-EV, #1593)

The Android UI-evidence artifact is intended to contain eleven `motion-tour-*.png` contact sheets, each with six panels read left-to-right, top-to-bottom at **0, 40, 80, 120, 160 and 240 ms** after the action. The emulator's job-level animations remain disabled; the test temporarily sets animator duration scale to 1 and restores its previous value. Only synthetic MediaStore fixtures are allowed.

## Baseline observation ledger

**Not yet observed on an exact-head run.** The classifications below are placeholders, not assertions about today's UI. Inspect the actual artifact and replace each `NOT_CAPTURED` with `cut`, `pop`, `jump`, or `smooth` plus the head SHA, test run, and screenshot observation. An unchanged panel is not proof of reduced motion unless it is known that the transition was actually initiated.

| Journey | Sheet | Baseline motion | Observation |
| --- | --- | --- | --- |
| grid viewer | `motion-tour-grid-viewer.png` | NOT_CAPTURED | Await exact-head frames |
| viewer swipe | `motion-tour-viewer-swipe.png` | NOT_CAPTURED | Await exact-head frames |
| viewer details | `motion-tour-viewer-details.png` | NOT_CAPTURED | Await exact-head frames |
| album back | `motion-tour-album-back.png` | NOT_CAPTURED | Await exact-head frames |
| pictures collections | `motion-tour-pictures-collections.png` | NOT_CAPTURED | Await exact-head frames |
| open search | `motion-tour-open-search.png` | NOT_CAPTURED | Await exact-head frames |
| selection | `motion-tour-selection.png` | NOT_CAPTURED | Await exact-head frames |
| open sort | `motion-tour-open-sort.png` | NOT_CAPTURED | Await exact-head frames |
| settings back | `motion-tour-settings-back.png` | NOT_CAPTURED | Await exact-head frames |
| video seek | `motion-tour-video-seek.png` | NOT_CAPTURED | Await exact-head frames |
| story start | `motion-tour-story-start.png` | NOT_CAPTURED | Await exact-head frames |

### Evidence contract

- Inspect the six frames in each actual PNG; a file declaration or green compile is not a visual verdict. Put the reviewed head, run URL, and observed movement in the table.
- Static contact sheets are a partial motion witness, not a video and not a frame-pacing measurement. A screen transition can complete between sampled instants, especially on the emulator.
- These files are **observations only**. Motion appearance must never make this test fail; a missing/blank screenshot, fixture failure, inaccessible capture device or PNG write failure should retain the raw failure.
- Compare relevant findings with FLOW-3, FLOW-6, FLOW-7A and FLOW-7B before editing animation behavior elsewhere. This unit changes no production motion.

The sheet names are declared in [`scripts/ui-evidence.d/motion-tour.txt`](../../../scripts/ui-evidence.d/motion-tour.txt) and are pulled by the existing `scripts/ci_ui_evidence.sh` discovery and aggregation path.
