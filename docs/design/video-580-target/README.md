# Video: playback speed, hold for 2× and double-tap seek (VIDEO-1T2)

The design target for the controls that #580 will build, made for issue #1068. It replaces the VIDEO-1T pack that stood here. The boards are drawings, not screenshots: nothing on them has run on Android.

Look first at [portrait, playing](boards/portrait-playing.jpg), [portrait, speed choice open](boards/portrait-speed-sheet.jpg), [portrait, 2× while held](boards/portrait-hold-2x.jpg) and [landscape, back 10 seconds](boards/landscape-seek-back.jpg).

## What it adds

- **Playback speed** is the first row under More. It shows the speed in use and opens in place into nine choices: 0.25×, 0.5×, 0.75×, 1×, 1.25×, 1.5×, 2×, 3×, 4×. The sheet stands below or beside the video, which stays whole and keeps playing.
- **Hold the playing video** and it runs at 2× until you let go.
- **Double-tap** the left or right side to go 10 seconds back or forward. Double-tap the middle to zoom.

There is no new permanent button. The viewer on the boards is [#142's approved one](../viewer-142-target/README.md), taken from its geometry file. The rules for every gesture, with the TalkBack way to do the same, are in [behavior.md](behavior.md).

## Boards

Every board shows 100% and 200% text. The two sheets are also shown in light and dark; the viewer itself is black in both themes. The same names in `svg/` are the vector sources; each also holds the touch areas as an invisible layer, which is what the check reads.

| State | Portrait 384 × 832 dp | Landscape 832 × 384 dp | Narrow 640 × 360 dp |
|---|---|---|---|
| Playing, controls shown | [portrait](boards/portrait-playing.jpg) | [landscape](boards/landscape-playing.jpg) | [narrow](boards/narrow-playing.jpg) |
| Playing, controls hidden | [portrait](boards/portrait-hidden.jpg) | [landscape](boards/landscape-hidden.jpg) | [narrow](boards/narrow-hidden.jpg) |
| More open | [portrait](boards/portrait-more.jpg) | [landscape](boards/landscape-more.jpg) | [narrow](boards/narrow-more.jpg) |
| Speed choice open | [portrait](boards/portrait-speed-sheet.jpg) | [landscape](boards/landscape-speed-sheet.jpg) | [narrow](boards/narrow-speed-sheet.jpg) |
| 2× while held | [portrait](boards/portrait-hold-2x.jpg) | [landscape](boards/landscape-hold-2x.jpg) | [narrow](boards/narrow-hold-2x.jpg) |
| Double-tap back | [portrait](boards/portrait-seek-back.jpg) | [landscape](boards/landscape-seek-back.jpg) | [narrow](boards/narrow-seek-back.jpg) |
| Double-tap forward | [portrait](boards/portrait-seek-forward.jpg) | [landscape](boards/landscape-seek-forward.jpg) | [narrow](boards/narrow-seek-forward.jpg) |
| Frame strip held | [portrait](boards/portrait-frame-strip.jpg) | [landscape](boards/landscape-frame-strip.jpg) | [narrow](boards/narrow-frame-strip.jpg) |

Sizes, zones, contrast and how much of the picture stays free are in [tables.md](tables.md); [geometry.json](geometry.json) holds the same numbers for code.

## Choices and why

| Choice | Why |
|---|---|
| Speed sits first under More, not in the bar or in Details | Most videos play at 1×, so a permanent button would cost picture for little. Opening Details stops the player today; More does not, so you hear the new speed at once. |
| Nine speeds in three rows: slower, around normal, faster | All nine are in view at every size and at 200% text, in the same place each time, without scrolling. |
| The hold is always 2×, also when the chosen speed is 3× or 4× | One gesture with one result. Letting go returns to the chosen speed. |
| Controls fade while held; a small "2×" stands at the top | The finger covers part of the picture already. The mark stays clear of it and of the middle. |
| Zones follow the screen, 35 / 30 / 35% of the width | They stay in the same place for a tall, wide or square video. |
| Double-tap works by place, zoomed or not | The left side is always back and the middle always zooms, so nothing changes meaning. |
| Marks and buttons use the dark surface at 80% | Text on it reaches 8.63:1 even over a white frame. |
| In landscape the frames open in the seek bar's place | #142 hides the filmstrip there with gesture navigation, so there is no centred tile to hold. |
| A speed belongs to one video and goes back to 1× on the next | Nobody meets a video that is slow or fast for no visible reason. |

If ONE-8 (#1224) gives More another container, the row, the nine choices and their order still hold.

**Save frame** stays where #142 puts it, second in the action slab. It shipped with #961 and nothing here changes it. The slab carries the thin ring only; the version with a sphere is gone.

## Samsung

| Value | Source |
|---|---|
| Double-tap left or right moves 10 seconds and stops at the start and end | [Parity spec](../../product/SAMSUNG_PARITY_SPEC.md) §6, `VIEW:V18` |
| Holding the centred video tile for 180 ms opens the frame strip | `VIEW:V16`, `VIEW:V17` |
| Zoom by double-tap takes 160 ms and goes to 2.31 times | `VIEW:V20`, found on photos; its use on video is unknown at Samsung, chosen for Atlas |
| The nine speeds and their order | unknown at Samsung, chosen for Atlas |
| Where the speed choice sits | unknown at Samsung, chosen for Atlas |
| Hold for 2×, and its mark | unknown at Samsung, chosen for Atlas |
| The width of the double-tap zones, and the 600 ms mark | unknown at Samsung, chosen for Atlas |

## Measured, proposed, unknown

- **Measured:** the gesture edges and the camera cutout in portrait and landscape, on an API 35 emulator at 1080 × 2340 px ([#833](../viewer-142-target/gesture-833-input.json)). The 640 × 360 edges are computed from the landscape ones.
- **Proposed:** everything drawn. The app today has no speed control, no double-tap, no hold and no zoom on video.
- **Unknown until it runs on Android:** the edges of a real S24+, where Funnel Sans breaks its lines, how 3× and 4× sound and whether they stay smooth, what TalkBack really says, and how the gestures feel under a finger. The turned-over landscape (270°) is not measured either.

The picture on the boards is synthetic. Colours are the tokens of [Quiet Frame](../QUIET_FRAME.md) and [the editorial pages](../EDITORIAL.md).

## Regenerate and check

```bash
python3 docs/design/video-580-target/generate.py        # svg/, geometry.json, tables.md
node docs/design/video-580-target/render.mjs            # boards/*.jpg, needs Playwright
python3 docs/design/video-580-target/verify.py --check
```

The check fails when a target is under 48 dp, overlaps another, touches a gesture edge or covers the middle of the picture, when a colour is not a token, when a contrast is too low, or when a drawing, table or link is out of date. Each run also plants one such fault per rule and fails if the rule misses it.
