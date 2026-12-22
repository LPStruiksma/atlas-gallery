# ATLAS motion in Compose

Source of truth: `docs/design/MOTION.md` and `app/src/main/java/nl/atlas/gallery/featuredesign/AtlasMotion.kt`. Change a value in both in the same PR. Where an outside principle disagrees with them, they win.

Principles credited to Emil Kowalski's `apple-design` skill ([emilkowalski/skills](https://github.com/emilkowalski/skills) at `82d613b20ae1ef6e8c1951232d8f8edabf784f95`, MIT, Copyright (c) 2026 Emil Kowalski): physical springs for gestures, velocity carried across the hand-off, transitions that can be interrupted. Its web code is not used; the Compose mapping below is Atlas's own.

## Pick one kind

| Kind | Use for | Compose |
|---|---|---|
| Rigid | structure: menus, row folds, selection checks, zoom, shared element, page push and pop | `AtlasMotion.rigid()`, `layout()`; fixed length, sine in-out, lands exactly |
| Elastic | things under the finger: drag-to-close, details sheet, filmstrip, grid pinch | follows the finger 1:1, then `elastic()` or `elasticSnap()` |
| Quick | appearance only: chrome, messages, icons | `quickIn()` 150 ms, `quickOut()` 120 ms; fade only, no move or scale |

Never write `spring(` or `tween(` outside `AtlasMotion.kt` (`test/additive-regressions/feel-1-motion-tokens-1803.mjs` fails). Need a new value: add a token and a row to MOTION.md.

## Gestures: springs, not fixed durations

- Release is a spring, not a tween. `ELASTIC_DAMPING` 1.0 (critically damped, no overshoot into a neighbour or gap), `ELASTIC_STIFFNESS` 500, `ELASTIC_SNAP_STIFFNESS` 700.
- Past an end the content gives with `AtlasMotion.rubberBand(overshoot, limit)` (resistance 0.55); do not clamp dead. A pinch past the last level may move 12 % (`PINCH_PAST_END_LIMIT`).
- Deliberate difference from the outside principle: Atlas does not bounce. Underdamped springs are not allowed unless MOTION.md adds one.
- Fixed durations are right only for Rigid and Quick. A cancelled viewer drag and pinch-to-close start from rest; the details sheet, filmstrip and grid pinch start from the release velocity.

## Velocity hand-off

1. Track the drag with `VelocityTracker` (`addPosition`) or the `velocity` of `detectDragGestures`/`draggable`'s `onDragStopped`.
2. At release call `Animatable.animateTo(target, elastic(), initialVelocity = v)`. Do not restart from zero or from a tween.
3. For a fling that decays first, keep `rememberSplineBasedDecay` and land with `elasticSnap()`.
4. Convert units once: px per second in, same units as the animated value.

## Interruptible

- Hold one `Animatable` per moving value. A new touch calls `snapTo(current)` or `stop()` and the finger takes over from where the value is; never wait for an animation to finish before accepting a gesture.
- Launch from a single coroutine scope per gesture, so a new `animateTo` cancels the last. Avoid `AnimatedVisibility` for anything that a finger can grab.
- State changes in mid-flight retarget the value (`animateTo` a new target keeps velocity); they do not restart a keyframe track.
- Pages: 300 ms push, 250 ms pop, `PageEase`; predictive Back follows the finger, then finishes with the pop length.

## Reduced motion

- System "Remove animations" (animator scale 0) cuts every kind to its end state. Read it with `AtlasMotion.animationsDisabled(context)` and wrap specs with `orCut(spec, disabled)` (or `orCutAny`) wherever the code runs its own frames.
- A drag still follows the finger; that is not an animation.
- Waiting loops use `AtlasMotion.loop` and stop under the same setting.

## Review checks

- **M1** Every spec comes from `AtlasMotion`; each animation is one of the three kinds.
- **M2** Gesture release uses `elastic()` or `elasticSnap()` with `initialVelocity` where the gesture has speed.
- **M3** No overshoot, bounce or lag behind the finger.
- **M4** A touch during an animation takes over at once.
- **M5** `orCut` or `animationsDisabled` covers every own-frame animation.
- **M6** Quick motions only fade, at most 150 ms.
- **M7** Frame budget: at most 5 % janky frames per journey (`Feel1FrameBudgetTest`); the hosted emulator numbers compare runs, not phones.
