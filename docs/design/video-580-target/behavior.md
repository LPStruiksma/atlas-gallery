# How the video gestures behave

The one rule set for #580. All of it is proposed; the drawings are in [README.md](README.md) and the sizes in [tables.md](tables.md).

## The rule above all others

A gesture remembers which item it started on. It acts only while that same item is on screen and has been settled for 180 ms. Otherwise it is dropped, never passed to the next item. Before those 180 ms only a single tap works; the player does not run yet either.

## Who gets the touch

From first to last. The first that applies takes the finger, the rest let go.

1. The system's edges, and TalkBack when it is on.
2. An open sheet. Everything behind it is out of reach.
3. A button, the seek bar, the filmstrip or the frame strip.
4. A second finger: pinch to zoom.
5. A finger that moves before the hold starts: swipe to another item, up for Details, down to close, or pan when zoomed.
6. A finger that stays still on the playing video: **2× while held**.
7. Two quick taps: **10 seconds back or forward, or zoom**, by where they land.
8. One tap: show or hide the controls. It waits for the double-tap time to pass, as it does on photos today.

## The gestures

| Touch | On | Result | Ends or is refused |
|---|---|---|---|
| Hold | the playing video, zoomed or not | Plays at 2×, always exactly 2×. "2×" shows at the top and the controls fade out in 200 ms. The phone's own touch-and-hold time decides when it starts. | Paused video: nothing happens. |
| Double-tap left or right | the outer 35% on each side | 10 seconds back or forward, stopping at the start and the end. "−10 s" or "+10 s" shows on that side for 600 ms; doing it again restarts the mark. Play or pause and the controls stay as they were. | At the start or end the mark still shows, and the video stays there. |
| Double-tap the middle | the middle 30% | Zooms to 2.31 times around the tap in 160 ms, or back out. | No seek and no mark. |
| Hold the centred video tile | the filmstrip | After 180 ms the tile opens into the frame strip. The video pauses; dragging moves through it. | Letting go plays on if it was playing. A tap beside the strip or Back folds it. |
| Hold the seek bar | landscape, where the filmstrip is hidden | The same frame strip, in the seek bar's place. | The same. A drag that starts at once is an ordinary seek. |

A single tap while a 10-second mark is showing does nothing, so a third quick tap does not flash the controls. The second tap of a double-tap never becomes a 2× hold.

**Selecting has its own path.** You select in the grid: hold a tile there, or use Select under More. No hold in the viewer selects anything.

## When 2× stops

Letting go returns to the chosen speed and brings the controls back if they were showing. These end it too, and the finger does nothing more until it is lifted:

| What happens | Then |
|---|---|
| The system cancels the touch, or a second finger lands | Chosen speed. A pinch takes over. |
| The item changes, by whatever cause | 2× ends first. The next video starts at 1×. |
| A sheet opens | Chosen speed, still playing. |
| The video ends | It stays at the end. |
| The app goes to the background, the screen goes off, headphones come out or another app takes the sound | Paused, at the chosen speed. |

Moving the finger during the hold does not end it and does not swipe. A cancelled touch never counts as a tap, a double-tap or a seek.

## Playback speed

- More, then the first row, **Playback speed**, with the speed in use at its end. A tap opens the choices in place; a second tap closes them.
- The choices, in reading order: 0.25×, 0.5×, 0.75×, 1×, 1.25×, 1.5×, 2×, 3×, 4×. The set, the order and the place are unknown at Samsung, chosen for Atlas.
- A choice applies at once and closes the sheet. A playing video goes on playing and a paused one stays paused. Back, a swipe down or a tap beside the sheet closes it without a change.
- Pitch stays the same at every speed.
- The speed belongs to this video. It survives rotation and goes back to 1× on another item or after leaving the viewer.
- Numbers follow the phone's language: 0,25× on a Dutch phone.
- If the player is not ready yet, the row is dimmed and says "Available when the video has loaded".
- On photos the row is not there.

## TalkBack

With TalkBack on, holds and double-taps belong to TalkBack. The video offers the same results as actions, and none of them depends on where you touch.

| Touch | With TalkBack | Said once |
|---|---|---|
| Hold for 2× | Action "Play at 2×" on the video; it becomes "Play at 1×", or the chosen speed | "2 times" · "1 times" |
| Double-tap left, right | Actions "Back 10 seconds" and "Forward 10 seconds" | "Back 10 seconds" · "Forward 10 seconds" |
| Double-tap middle | Action "Zoom in" or "Zoom out" | "Zoomed in" · "Zoomed out" |
| Hold the tile or seek bar | Action "Show frames"; the strip is then a slider, "Video position" | the time |
| Playback speed | Button "Playback speed", state "1 times, normal speed". The choices are a radio group in reading order. | the new speed |

The actions follow the same item rule. "Play at 2×" ends for the same reasons as the hold. The marks cannot be focused. After the sheet closes, focus is back on More.

## Text size and motion

The date line shows the whole words that fit #142's box; in the narrow view at 200% that is the date alone, and Details has the rest. At 200% text the speed cells grow from 48 to 56 dp and all nine stay in view. Where the row is too narrow, the icon gives way before the name, and the speed moves to a second line. Rows that do not fit scroll, and a thin bar beside them shows that there are more: the cue today's More already has, slimmer and in the colour of the sheet's handle.

With reduced motion nothing fades, slides or scales: controls and marks appear and go at once, and zoom jumps. Times and touch sizes stay the same.

## To prove on Android in #580

1. On a phone or emulator with gesture navigation, both zones, the hold and every button work without starting a Back swipe.
2. Hold, then change the item, open a sheet, add a finger, lock the phone and let the video end. 2× never remains, and never reaches the next video.
3. Start a double-tap and swipe between the taps. Neither item jumps.
4. Double-tap within 10 seconds of the start and the end.
5. A single tap still feels prompt although it now waits for the double-tap time.
6. 3× and 4× on a long and a high-resolution video: sound, dropped frames, heat.
7. Walk through every action in the table above with TalkBack.
8. Screenshots of every state at 100% and 200% text beside these boards.
