# Atlas daily-use acceptance journey

Goal [#97](https://github.com/LPStruiksma/atlas-gallery/issues/97), unit J1 ([#2133](https://github.com/LPStruiksma/atlas-gallery/issues/2133)).

This is what a person does with Atlas on the S24+ on an ordinary day, written as ten steps with one observable success each. `AcceptanceDailyJourneyTest` runs them in this order on the real `MainActivity` (the whole app scaffold, not one screen in a harness) over a synthetic MediaStore library of 160 invented photos. No real photos or owner data are involved.

The journey **measures; it does not block.** The test never fails the emulator job because a step fails. It writes the result of every step and the CI log prints `journey: atlas-daily passed N/M`. A step the app cannot do yet fails with the exact error it hit; it is never skipped. Each failing step is a product gap, filed on goal #97.

## The steps

| # | What the person does | Observable success |
|---|---|---|
| 1 | Open the app to the photo grid | The Photos grid shows photo tiles. Render `acceptance-daily-grid`. |
| 2 | Scroll a large library | After six upward swipes over 160 photos the first visible tile is a different photo and tiles are still on screen. |
| 3 | Open a photo and swipe to the next | The viewer opens with its counter; one swipe left moves the counter from n to n+1. |
| 4 | Pinch to zoom | After a two-finger pinch out, a short swipe no longer pages to the next photo: a zoomed photo pans instead (the app publishes no zoom value outside tests). |
| 5 | Share the photo | Tapping Share puts a share window on screen (the system sheet, or Atlas's own location sheet); closing it returns to the viewer. |
| 6 | Press Back from the viewer | The grid is back with tiles on screen. The first visible tile is remembered. |
| 7 | Open Collections and a story | Collections opens; Stories, then the "On this day" story, opens its player. |
| 8 | Play the story and close it | The story shows a moment, Next reaches "Moment 2", Close removes the player. Render `acceptance-daily-story-close`. |
| 9 | Search by a place | Typing the folder name "Beach" in Search shows results, all of them from that folder. |
| 10 | Return to the grid at the same position | Photos shows the same first tile as in step 6, after the Collections and Search visits. |

Date search is not a step yet: it is added once step 9 passes.

## The report

The test writes `acceptance-daily-journey.jsonl` into the emulator evidence folder. `scripts/ci_ui_evidence.sh` pulls it into the shard's `ui-evidence` artifact and prints it in the job log (group `acceptance-daily-journey.jsonl`). One JSON line per step:

```json
{"step":3,"name":"Open a photo and swipe to the next","pass":false,"reason":"java.lang.AssertionError: ..."}
```

`reason` is empty on a pass and the full raw error on a fail. The last line is `journey: atlas-daily passed N/M`.

## Running it

The journey is part of the normal emulator suite (label `emulator:run`); it needs the KVM emulator job ([EMULATOR_KVM_GATE.md](../EMULATOR_KVM_GATE.md)) and adds about one class to a shard. The two renders are declared in `scripts/ui-evidence.d/acceptance-daily-journey.txt`.

Reading a run: open the shard artifact's `acceptance-daily-journey.jsonl`, or the job log group of the same name. Steps that fail are product gaps, listed on goal #97.

## M1: Trash, safe sharing and keep your place

The second test in `AcceptanceDailyJourneyTest` runs these nine steps on the real app with synthetic media. It records every result, including missing fixtures and unavailable actions, and continues after failures. Steps 2 and 3 set up their own trashed photo when an earlier step left none or left another one, so a step fails only for its own reason.

| # | What the person does | Observable success |
|---|---|---|
| 1 | Move a photo to Trash, then open Trash in Collections | The photo appears in Trash. |
| 2 | Restore that photo and return to Pictures | The restored photo is back in Pictures. |
| 3 | Open another trashed photo and choose Delete forever | The photo is gone from both Trash and MediaStore. |
| 4 | Open a folder and choose Delete folder from More | Both photos from the folder are in Trash. |
| 5 | Share a JPEG with Remove location on | Only the original retains its GPS coordinates. |
| 6 | Share a HEIC with Remove location on | Only the original retains its GPS coordinates. |
| 7 | Scroll down in Pictures and tap Pictures again | The newest photo is on screen. |
| 8 | Open a photo partway down the grid, add a photo to the library, then press Back | The same photo is first in the visible grid. |
| 9 | Favourite a photo on a person page | The person's photo count stays the same. |

The emulator writes `acceptance-m1-journey.jsonl` in the same format as the daily report. Look for the nine lines and `journey: atlas-m1 passed N/9` in the shard's `ATLAS_DIAG` log. The screenshot pull script collects only the daily JSONL by name. M1 adds no required renders or pass threshold.

## M3: Video and motion photos

`atlasM3Journey` runs on the same MainActivity and synthetic library. It adds a video long enough for both seeks and a cyan JPEG with an embedded red-and-blue clip.

| # | What the person does | Observable success |
|---|---|---|
| 1 | Open a video | Playback starts and the position advances. |
| 2 | Hold the picture, then let go | The video plays at 2× while held and returns to its previous speed on release. |
| 3 | Pause and double-tap the right side, then the left | The position jumps forward ten seconds and then back ten seconds. |
| 4 | Choose 1.5× under More → Playback speed, pause and resume | The same video resumes at 1.5×. |
| 5 | Save the current frame | A new photo appears in the library and the original video is byte-for-byte unchanged. |
| 6 | Find the motion photo in Pictures and open it | The motion mark appears on both its tile and the open photo. |
| 7 | Hold the motion photo, then let go | The embedded clip plays while held and the still photo returns on release. |
| 8 | Swipe up on a photo and press Back, then repeat on a video | Each picture stays visible above Details and Back closes only Details, leaving the same item open. |

The emulator writes `acceptance-m3-journey.jsonl` in the daily format. Look in the shard’s `ATLAS_DIAG` log for all eight results and `journey: atlas-m3 passed N/8`. Missing fixtures and unsupported actions record `pass:false` with the raw reason. The journey continues and has no pass threshold.
