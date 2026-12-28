# Atlas motion language (FEEL-1, #1803)

Owner words (Lukas, 2026-12-10): "the general flow, frame rate, feeling of flow, a feeling of snappiness, and the polish and the quality of the animations [...] Think of stuff, being a little elastic or plastic when it's needed. Other stuff being rigid. And obviously we can use the Samsung Gallery information for this."

Every movement in Atlas is one of three kinds. The values live in [`AtlasMotion.kt`](../../app/src/main/java/nl/atlas/gallery/featuredesign/AtlasMotion.kt). No other file calls `spring(` or `tween(`; [`feel-1-motion-tokens-1803.mjs`](../../test/additive-regressions/feel-1-motion-tokens-1803.mjs) fails if one does. Change a value here and in `AtlasMotion.kt` in the same PR.

## The three kinds

| Kind | What it is for | How it moves | Never |
| --- | --- | --- | --- |
| **Rigid** | Structure: tabs, selection checks, menus, sort and row folds, text, list re-placement, layout changes (pinch settle), zooms, the grid↔viewer shared element | Fixed length, One UI sine in-out curve, lands exactly on its end | Overshoot, bounce, follow the finger |
| **Elastic** | Things under the finger: viewer drag-to-close, pinch-to-close, the details sheet, filmstrip fling and snap, grid pinch, pinch past the last level, grid ends | Tracks the finger 1:1 while held. Past an end it gives with resistance (`rubberBand`) instead of stopping dead. On release a critically damped spring takes over; where the gesture hands over its speed (details sheet, filmstrip, grid pinch) the spring starts from it, so a throw carries and lands softly. A cancelled viewer drag and the pinch-to-close return start from rest | Lag behind the finger, restart a fixed tween on release, overshoot into a neighbour or a gap |
| **Quick** | Appearance only: messages, icons, floating chrome (viewer bars, fast-scroll handle and its date bubble), the header count line | Fades, 150 ms in, 120 ms out; things leave a little faster than they arrive | Move, scale, last longer than 150 ms |

Waiting loops (loading arc, shimmer, pulse) are not a movement kind: they say "busy". They use `AtlasMotion.loop` and stop under "Remove animations".

System "Remove animations" (animator duration scale 0) cuts every kind to its end state: Compose ends animations at once at scale 0, and the places that run their own frames check `AtlasMotion.animationsDisabled` / `orCut`. A drag still follows the finger, because that is not an animation.

## Values

Source: Samsung Gallery 15.9 static analysis (atlas-native `docs/research/samsung-rea/report/deep/{viewer,grid-albums}.md`, raw set `tenants/atlas-native/samsung-rea-raw/extracted/sg/deep/`). "Atlas choice" means Samsung's code does not give the value (it uses RecyclerView, `OverScroller` or platform defaults there).

| Token | Kind | Value | Source |
| --- | --- | --- | --- |
| `SineInOut70` | Rigid | cubic (0.33, 0) (0.30, 1) | `PathInterpolator.Type.TYPE_SINE_IN_OUT_70` (`ScaleAnimation`, double-tap zoom) |
| `SineInOut80` | Rigid | cubic (0.33, 0) (0.20, 1) | `TYPE_SINE_IN_OUT_80` (`AnimationManager.playLayoutAnimation`, pinch) |
| `FilmstripTapEase` | Rigid | cubic (0.22, 0.25) (0, 1) | `FilmStripView.smoothScrollToPosition` PathInterpolator (VIEW:V14) |
| `RIGID_MS` | Rigid | 200 ms | `SharedTransition.setViewerInterpolatorAndDuration` `TransitionSet.setDuration(200L)` |
| `SHARED_ELEMENT_MS` | Rigid | 200 ms | same (VIEW:V23) |
| `DOUBLE_TAP_ZOOM_MS` | Rigid | 160 ms | `PhotoViewMotionControl.zoomByDoubleTap` (VIEW:V20) |
| `PINCH_SETTLE_MS` | Rigid | 350 ms | `AbsPinchAnimationHandler.finishAnimation` (GRID:G3) |
| `PINCH_SETTLE_MIN_MS` | Rigid | 120 ms | Atlas choice: a nearly finished pinch still eases |
| `RIGID_SMALL_MS` | Rigid | 150 ms | Atlas choice: a selection check or one tile's state |
| `RIGID_LARGE_MS` | Rigid | 250 ms | Atlas choice: a sheet, rows re-placing (album reorder) |
| `FILMSTRIP_TAP_MS` | Rigid | 260 ms | Atlas choice length with Samsung's curve (FLOW-5 #714) |
| `IMAGE_ARRIVAL_MS` | Rigid | 120 ms, `SineInOut70` | FLOW-6 #715 (VIEW:V10): the 2400 px base fades in once over the opaque preview; the brief caps it at 120 ms |
| `VIDEO_FIRST_FRAME_MS` | Rigid | 200 ms, `SineInOut70` | FLOW-6 #715 (VIEW:V17): the poster dissolves over the first live video frame; Samsung's 200 ms viewer length, brief cap 350 ms |
| `PageEase` | Rigid | cubic (0.2, 0) (0, 1) | Atlas choice: Material 3 emphasized curve for page push and pop (FLOW-7A #1592) |
| `PAGE_PUSH_MS` | Rigid | 300 ms, `PageEase` | FLOW-7A #1592 (VIEW:V25): a page opened on the back stack slides in over the one below |
| `PAGE_POP_MS` | Rigid | 250 ms, `PageEase` | FLOW-7A #1592: Back is a little quicker than open; predictive Back follows the finger, then finishes with this length |
| `PAGE_OVER_SHIFT` | Rigid | 10 % of width | FLOW-7A #1592: how far the arriving page starts to the side |
| `PAGE_UNDER_SHIFT` | Rigid | 3 % of width | FLOW-7A #1592: the page underneath moves a little the other way |
| `PAGE_UNDER_ALPHA` | Rigid | 0.6 | FLOW-7A #1592: the page underneath dims to this while covered |
| `ELASTIC_DAMPING` | Elastic | 1.0 (critically damped) | Atlas choice: a settle never shows a neighbour or gap |
| `ELASTIC_STIFFNESS` | Elastic | 500 (≈300 ms from rest) | Atlas choice, the details sheet's tuned value (#details-motion) |
| `ELASTIC_SNAP_STIFFNESS` | Elastic | 700 | Atlas choice: strip and zoom-entry snap, a little firmer. Samsung flings its strip at velocity ×1.0 with `LinearSnapHelper` |
| `RUBBER_BAND_RESISTANCE` | Elastic | 0.55 | Atlas choice: `limit · (1 − 1 / (x · 0.55 / limit + 1))` |
| `PINCH_PAST_END_LIMIT` | Elastic | 12 % | Atlas choice: how far a pinch past the last level still grows or shrinks the rows |
| `QUICK_IN_MS` | Quick | 150 ms, decelerate (0, 0, 0.2, 1) | Atlas choice (brief: ≤150 ms) |
| `QUICK_OUT_MS` | Quick | 120 ms, accelerate t² | Curve: Samsung hides progress views with `AccelerateInterpolator(2.0)` (200 ms there; Atlas is quicker) |

Flings keep the platform spline decay (`rememberSplineBasedDecay`), as Samsung's RecyclerView does; only the landing is an Atlas spring. Grid ends use the platform stretch overscroll (Android 12+), which is already Elastic.

## Where each kind is used (this PR)

| Place | File | Kind | Before → after |
| --- | --- | --- | --- |
| Grid pinch settle (timeline, square grid) | `AtlasTimelineGallery.kt`, `AtlasFeatureGrid.kt` | Rigid `layout` | same values, now a token |
| Original-ratio rows: pinch spring-back | `AtlasRatioGallery.kt` | Elastic | MediumLow no-bounce spring → `elastic()` |
| Original-ratio rows: spreading past the largest level | `AtlasRatioGallery.kt` | Elastic | grew freely to 2.5× then snapped back → gives with resistance up to 12 %, then springs back |
| Square grid's entry from a pinch | `ZoomEntryHandoff.kt` | Elastic | MediumLow spring → `elastic()` |
| Details sheet settle | `ViewerDetailsMotion.kt` | Elastic | same values, now a token. #142: the photo's upward drag drives it in both states (up hides the open sheet, up shows the hidden one), 1:1 with the finger; so does the sheet's handle. The rows only scroll |
| Viewer drag-to-close cancelled | `GalleryViewer.kt` | Elastic | 200 ms tween → `elastic(0.5f)` spring from where the finger let go (from rest; ends at 0.5 px) |
| Pinch-to-close cancelled | `GalleryViewer.kt` | Elastic | 200 ms tween → `elastic()` |
| Filmstrip fling landing | `GalleryViewer.kt` | Elastic | MediumLow spring → `elasticSnap()` |
| Filmstrip thumbnail tap | `GalleryViewer.kt` | Rigid | same values, now a token |
| Video seeker open and fold (#961, #1809) | `ViewerVideoScrubber.kt` | Rigid | same 260 ms strip ease, now the filmstrip token |
| Double-tap zoom | `GalleryViewer.kt` | Rigid | same values, now a token |
| Viewer photo sharpening (FLOW-6 #715) | `GalleryViewer.kt`, `ViewerImageArrival.kt` | Rigid | Coil's 200 ms two-sided crossfade (black showed through by up to 25 % mid-fade) → one-sided 120 ms fade of the 2400 px base over the opaque preview; a cut when nothing was painted underneath or under Remove animations |
| Video first frame (FLOW-6 #715) | `GalleryViewer.kt` | Rigid | poster removed in one frame → poster dissolves over the live frame in 200 ms |
| Grid ↔ viewer shared element | `SharedPhotoTransition.kt` | Rigid | same values, now a token |
| Viewer chrome show/hide | `GalleryViewer.kt` | Quick | 200 ms both ways → 150 in / 120 out |
| Fast-scroll handle and date bubble | `TimelineScrubHandle.kt` | Quick | 200 in / 300 out → 150 in / 120 out |
| Header count line fold | `AtlasGalleryDesign.kt` | Quick fade + Rigid fold | 200 ms → 150/120 fade, 200 ms fold |
| Search bar above the slab (BRAND-L7 #660) | `AtlasBottomSearch.kt` | Rigid | new: grows from the sphere and folds back into it in 200 ms (`RIGID_MS`); a cut with "remove animations" |
| Album reorder neighbours | `AtlasAlbumsScreen.kt` | Rigid | 250 ms FastOutSlowIn → 250 ms sine in-out |
| Swap person sheet, tile select, crossfade | `featureidentity/ui/*` | Rigid | same lengths, tokens, `orCut` for reduced motion |
| Loading arc, shimmers, pulse | `AtlasHeldSphere.kt`, `featureidentity/ui/*` | loop | same lengths |

Not in this PR (their own units keep their scopes): page transitions and predictive Back (FLOW-7A #1592), the video frame-strip scrubber's exponential decay (#961), the filmstrip's single current-item marker (#961 rev 5).

## Frame-time budget

Every journey keeps **≤5 % janky frames** (a frame whose total time passes its own deadline). [`Feel1FrameBudgetTest`](../../app/src/androidTest/java/nl/atlas/gallery/Feel1FrameBudgetTest.kt) measures the five journeys (grid fling, grid pinch, viewer swipe, details open/close, filmstrip scrub) and a photo opened and swiped with its details (#142), with animations on, writes `feel1-frame-budget.json` and a screen recording per journey to the UI-evidence artifact. It never fails on a number: a journey over budget gets its own perf unit under #119. The hosted emulator renders in software (about 30 fps), so its numbers compare runs with each other, not with a phone.
