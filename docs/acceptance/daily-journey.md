# Atlas daily-use acceptance journey

Goal [#97](https://github.com/LPStruiksma/atlas-gallery/issues/97), unit J1 ([#2133](https://github.com/LPStruiksma/atlas-gallery/issues/2133)).

This is what a person does with Atlas on the S24+ on an ordinary day, written as ten steps with one observable success each. `AcceptanceDailyJourneyTest` runs them in this order on the real `MainActivity` (the whole app scaffold, not one screen in a harness) over a synthetic MediaStore library of 160 invented photos. No real photos or owner data are involved.

The journey **measures; it does not block.** The test never fails the emulator job because a step fails. It writes the result of every step and the CI log prints `journey: atlas-daily passed N/M`. A step the app cannot do yet fails with the exact error it hit; it is never skipped. Each failing step is a product gap, filed on goal #97.

A green shard can still have failed steps. Read the `journey:` line for each journey in the job log.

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
| 8 | Open a photo partway down the grid, add a photo to the library, then press Back | The photo that was first on screen is still on screen at the same height. (It may sit one column further, because the new photo moves every later one a place along.) |
| 9 | Favourite a photo on a person page | The person's photo count stays the same. |

The emulator writes `acceptance-m1-journey.jsonl` in the same format as the daily report. Look for the nine lines and `journey: atlas-m1 passed N/9` in the shard's `ATLAS_DIAG` log. The screenshot pull script collects only the daily JSONL by name. M1 adds no required renders or pass threshold.

## M2: Search and sort on every screen

`AcceptanceM2JourneyTest` ([#2283](https://github.com/LPStruiksma/atlas-gallery/issues/2283)) runs these ten steps on the real app, over the same synthetic library and with the same runner and report. It records every result and continues after failures. Every step starts from Pictures and sets up its own photos, search and person, so a step fails only for its own reason. A step whose unit is not merged yet fails with the raw error.

| # | What the person does | Observable success |
|---|---|---|
| 1 | Open Search and type a folder name | With the keyboard up, the field is in the lower third of the part of the window the keyboard leaves free, and only photos from that folder are shown. |
| 2 | Add a filter, open a result and press Back | The field, the words, the filter and the same photos are still on screen. |
| 3 | Sort the results oldest first | The oldest photo of the folder is first. |
| 4 | Select two results and favourite them | Both photos are favourites, for Android and in Atlas. |
| 5 | Add a photo to the library while the results are open | The words, the filter, the order and the photos on screen stay. |
| 6 | Search with a date chip on an album page | Only the album's own photo of that day is shown, although another album has one too. |
| 7 | Describe a scene on a person's page | Only that person's photos that fit are shown, best first, although other photos in the library fit better. |
| 8 | Open the Favourites album, then the Favourites filter in Search | Both show exactly the photos with a heart. |
| 9 | Choose a sort order in Trash | Trash opens with Days left; by size the largest photo is first, and the other direction turns the order around. |
| 10 | Search with a face from a photo on an album page | The results are that album's photos of the person and name the album; Back leads to the album. |

Step 7 answers from a made-up visual index and text model, because the real ones need a downloaded language file and an index of the library. The search itself, the access to the photos and the person's page are the app's own.

The emulator writes `acceptance-m2-journey.jsonl` in the same format. Look for the ten lines and `journey: atlas-m2 passed N/10` in the shard's `ATLAS_DIAG` log. M2 adds no required renders or pass threshold.

## M3: Video and motion photos

`AcceptanceM3JourneyTest` ([#2284](https://github.com/LPStruiksma/atlas-gallery/issues/2284)) runs these eight steps in the same way. The videos and the motion photo are made by the test: clips that are plain red and then plain blue, and plain green photos, so the colour on screen tells which one is shown. Position and speed are read from the viewer's own player.

| # | What the person does | Observable success |
|---|---|---|
| 1 | Open a video | It plays and its position moves on. |
| 2 | Hold the picture, then let go | It plays at twice the speed, and afterwards at the speed it had. |
| 3 | Double-tap the right side, then the left side | The video stays paused, and its position moves ten seconds on, then ten seconds back. |
| 4 | Choose 2x under More, pause and play | The video still plays at twice the speed. |
| 5 | Save the current frame | A new photo is in Pictures and the video file is unchanged. |
| 6 | Open a motion photo | Its round button is in the viewer. |
| 7 | Hold the motion photo (details closed first, as `showViewerFullScreen` does), then let go | Its clip plays from red to blue under the finger, and the photo is back afterwards. |
| 8 | Open a photo, drag it up and press Back; open a video, pull its details up and press Back | The details stand under the picture, which stays visible above them. Dragging the photo up shows it full screen. One Back leaves the viewer, with the grid where it was. |

The emulator writes `acceptance-m3-journey.jsonl` in the same format. Look for the eight lines and `journey: atlas-m3 passed N/8` in the shard's `ATLAS_DIAG` log. In M2, M3 and M4 the `reason` of a failed step is its whole stack trace, so the log shows a long line in pieces. M3 adds no required renders or pass threshold.

## M4: Memories and finding back

`AcceptanceM4JourneyTest` ([#2446](https://github.com/LPStruiksma/atlas-gallery/issues/2446)) runs these seven steps on the real app, over the same synthetic library and with the same runner and report. It records every result and continues after failures. Every step starts from Pictures with photos of its own; steps 1 and 2 share one gathering. Three invented people have dinner on 25 December of 2016, 2017 and 2018, and are named in People before the gathering is opened.

| # | What the person does | Observable success |
|---|---|---|
| 1 | Open Stories and the gathering that came back in three years | There is a row for each year, and everyone stands in the same column in all three. |
| 2 | Tap a photo in it and press Back | The photo opens. One Back shows the same year at the same height. |
| 3 | Open Details of a photo, write a memory, close Atlas and open it again | The memory is with that photo. |
| 4 | Search for a word of a memory | Search shows that one photo, and it opens with its memory. |
| 5 | Move a photo with a memory to another folder | The photo is in the other folder, in Android and in Atlas, and its memory is still with it. |
| 6 | Search for a file name, then type three letters in the Search tab | The earlier search, a month and a file name are offered together, and a tap on each shows its photos and no others. |
| 7 | Scroll halfway down an album that has earlier searches, open its search and press Back | The same photos are on screen in the same places. |

The emulator writes `acceptance-m4-journey.jsonl` in the same format. Look for the seven lines and `journey: atlas-m4 passed N/7` in the shard's `ATLAS_DIAG` log. In step 3 "close" removes Atlas's window and everything it had open and then starts it again; its process stays, because the test runs in it. M4 adds no required renders or pass threshold. The backup of memories ([#2445](https://github.com/LPStruiksma/atlas-gallery/issues/2445)) has its own JVM tests.
