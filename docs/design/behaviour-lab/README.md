# Atlas interaction lab

[Open the source](index.html) locally. This is a working design reference for seven journeys through a **synthetic** gallery. The right side of the desktop view holds the instructions and live state. On a phone use **Test notes** and **Back to gallery**. The lab works offline.

The target is [owner intent](../../OWNER_INTENT.md). The [Samsung parity spec](../../product/SAMSUNG_PARITY_SPEC.md) supplies behaviour. [Quiet Frame](../QUIET_FRAME.md) defines navigation, [One Atlas](../ONE_ATLAS.md) defines order and words, and [Editorial C](../EDITORIAL.md) sets the paper, type and page composition. The newer ring-only rule supersedes the older filmstrip dot. The interactive examples resolve Details by swiping up on an unzoomed image, then returning to full screen by closing the sheet. No Samsung assets or implementation are included.

## Reproduce

From the repository root, open `docs/design/behaviour-lab/index.html` in Chromium. To make a self-contained copy from the checkout, run

```sh
python3 docs/design/behaviour-lab/pack.py /tmp/ATLAS-Interaction-Lab.html
```

With Python Playwright and its Chromium available, run

```sh
python3 docs/design/behaviour-lab/check.py
```

`CHROMIUM` may point to a compatible system binary. No project dependency, Android build, server, account, token or network is needed for the replay. The packer reads the repository’s [stock photos](../trash-1-preflight/README.md) and Funnel typefaces, including their licence texts. Keep the generated HTML outside Git. The 30 records use Lorem Picsum stock under the Unsplash licence, synthetic album names, dates, sizes and groups. No personal library is indexed.

## Comparing an Android build

1. Choose a journey. **Replay setup** resets sample data and keeps review notes. For a 1080 × 2340 synthetic screenshot, choose **Compare a capture → 360 × 780 frame** on a screen at least 360 CSS px wide. Keep insets and font scaling consistent. Match the app’s current state first.
2. Choose a local PNG, JPEG or WebP. Change the blend to inspect margins, centres, hierarchy and occlusion. Off-ratio captures are fit-centred and flagged. Comparing different photographs can establish geometry, not a pixel match. **Remove** forgets the image. No image bytes or filenames enter the report.
3. Record the build and device in the observation, then mark the comparison. **Save review JSON** downloads one explicit human judgement per journey plus a snapshot of selection mode and selected IDs, viewport and visual controls at rating time. Unrated rows remain untested. Notes persist only until reload. Use synthetic captures and keep private notes outside the repository.

## Integration checklist for the coordinator

This independent reference is additive under `docs/design/behaviour-lab/`. Parent [fef9e53](https://github.com/LPStruiksma/atlas-gallery/commit/fef9e53d0ef5d134ae6405888029e1cc8c40c614) of [atlas-gallery](https://github.com/LPStruiksma/atlas-gallery) provided the fixture assets and design rules. No application source, Android resources, workflows or queue state are changed. Treat it as a design artifact, never as a release candidate or native parity receipt.

- Start an ordinary integration unit from current main. Compare the six new paths and the referenced font and image directories. If the names still resolve, cherry-pick all branch-only commits in order from [the isolated branch](https://github.com/LPStruiksma/atlas-gallery/tree/chatgpt/atlas-interaction-lab-20261228) and rerun the replay. Reconcile any newer design direction before adopting. Reverting those commits in reverse order removes the lab.
- Keep existing Android owners in control of their surfaces. For a real comparison, bind the native build revision and fixture manifest to the review. Save pre/post synthetic emulator renders and motion evidence in the normal project evidence process. Follow the live review, CI and merge checks for the eventual integration. No worker should treat the lab as a separate gallery runtime.
- Start with shuffled scrubbing. A reversed fling that lands on another picture can hide behind a perfect static screenshot. At every sampled frame compare the strip centre ID with the displayed preview, then assert the same settled ID on Back. Repeat with motion off. For another independent check, run the exact same fixture at every density, using two real Android touch points.

| Browser journey | What to compare in native ATLAS | Remaining native evidence |
| --- | --- | --- |
| Day to year | GRID:G1–G7, T1–T2. Six stops through real-shape rows and 7/12/28 columns, shared View action, same ID and selection | Continuous interpolation and threshold reversals, cached neighbour levels, 350 ms settle and no mid-pinch decode |
| Order and size | PERF:S4–S6. Size order and reversal, name, shuffle, active sort in thumb | Exact index jumps on a large uneven library, leading-date sparse merges and restoration |
| Shuffle and scrub | VIEW:V11, V14–V15. Drag centre, tap and immediate reversal, 30 × 40 reference tiles, 2 px gaps and white ring | Android spline, haptic ticks, preview refresh after 60 ms, interruption and frame budget |
| Viewer gestures | VIEW:V20–V23, V26–V27, V31. 2.31× zoom, bounded pan, swipe up, drag down, final grid focus | System bars, Android Back, cross-screen continuity and gesture competition at high velocity |
| Album and search | GRID:A1–A6, NAV-1. Camera first, count ordering, covers, same result on return | Pinned system folders, custom order, IME placement, rotation and process recreation |
| Selection and undo | GRID:S1–S4, T6. Hold and range, button path, favourites, neighbour after trash, undo | Android MediaStore consent, edge auto-scroll and denied or stale access |
| Accessible controls | Quiet Frame, ONE-2. Keyboard, active item, large type, dark mode and cuts | TalkBack traversal, text at Android 200%, 48 dp targets, wide displays and cutouts |

The browser uses discrete pinch thresholds, a short exponential glide and CSS px as a dp proxy. It models large type with a nonlinear scale. Dense tiles and the strip use a shared gesture area and keyboard fallback. It does not reproduce the Android spline, TalkBack, actual timed decoding, a full atlas map, video, complete Collections or the full editor. Selection, deletion, monochrome editing and favourites are local examples. Share ends in a preview. Overlay alignment and browser tests cannot establish phone performance, pixel parity or a successful Android build.

### Replay evidence

Chromium 143.0.7499.0, Python Playwright. The source at 1280 × 960 and the one-file build at 360 × 780 (reduced motion) and 390 × 844 exercised every journey. The replay checks local asset decoding, actual two-point Chromium touch input, level widths and aspect ratios, order changes, drag and interrupted fling, fast thumb taps, return identity, chrome, zoom, Details, albums, search, selection, undo, dark and large text, keyboard, capture handling and JSON content. It fails on page errors or HTTP requests. It does not turn a scripted pass into a manual rating.

Rules used for this branch-only design handoff were [AutoDev 1cacc93](https://github.com/LPStruiksma/autodev/commit/1cacc93465a5c482851272bdb48c0da476f1bb7b).
