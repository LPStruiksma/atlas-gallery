import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// TIPS-1: every gesture in the permanent reference must have eligible contextual
// copy. This guards presentation coverage, not performed-gesture recognition.
const read = (path) => readFileSync(new URL(`../../${path}`, import.meta.url), 'utf8');
const main = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const tips = read('app/src/main/java/nl/atlas/gallery/GestureTips.kt');
const catalog = read('app/src/main/java/nl/atlas/gallery/GestureHelpCatalog.kt');

const kinds = tips.match(/enum class Kind\s*\{([^}]+)\}/s)?.[1]
  .split(',').map(kind => kind.trim()).filter(Boolean);
assert.ok(kinds?.length, 'GestureTips.Kind must enumerate the gestures');

test('each reference gesture has eligible contextual copy', () => {
  const hints = main.slice(main.indexOf('val tipCopy = when ('), main.indexOf('CompositionLocalProvider(LocalSearchHistory'));
  const candidates = main.slice(main.indexOf('val tipCandidates:'), main.indexOf('val tipBlocked ='));
  for (const kind of kinds) {
    assert.match(hints, new RegExp(`GestureTips\\.Kind\\.${kind}\\s*->\\s*"`), `missing hint for ${kind}`);
    assert.match(candidates, new RegExp(`GestureTips\\.Kind\\.${kind}\\b`), `missing screen eligibility for ${kind}`);
  }
  assert.equal((catalog.match(/GestureHelpEntry\("/g) || []).length, kinds.length);
});

// A video-only hint must not be offered while browsing a still photo. The
// viewer uses the currently selected URI, not a stale media item in the list.
test('video scrub candidate is only eligible for the current video', () => {
  const candidates = main.slice(main.indexOf('val tipCandidates:'), main.indexOf('val tipBlocked ='));
  assert.match(candidates, /viewerUri != null && viewerItems != null/);
  assert.match(candidates, /GestureTips\.Kind\.VIDEO_SCRUB/);
  assert.match(candidates, /viewerItems\?\.firstOrNull\s*\{\s*it\.uri == viewerUri\s*\}\?\.isVideo\s*==\s*true/);
});

// A day-check action is distinct from the generic URI selection callback.
test('timeline day-select completion is wired only to the day-header action', () => {
  const timeline = read('app/src/main/java/nl/atlas/gallery/featuregrid/AtlasTimelineGallery.kt');
  assert.match(timeline, /onDayGroupSelection:\s*\(\(\) -> Unit\)\? = null/);
  assert.match(timeline, /selectionChangeCurrent\?\.invoke\(toggleGroup\([\s\S]*?dayGroupSelectionCurrent\?\.invoke\(\)/);
  const mainTimeline = main.slice(main.indexOf('AtlasTimelineGallery('), main.indexOf('AtlasFeatureGrid(', main.indexOf('AtlasTimelineGallery(')));
  assert.match(mainTimeline, /onDayGroupSelection\s*=\s*\{[\s\S]*?accepted\s*=\s*batchSelection[\s\S]*?accepted\.isCurrentFor\(visible, publishedGallery\.epoch, true\)[\s\S]*?completeGesture\(GestureTips\.Kind\.DAY_SELECT\)/);
});

// Range selection is a completed multi-cell pointer drag, not the initial
// long press, an ordinary tap or a rejected host selection.
test('range-select completion requires an extended drag accepted by the host', () => {
  const timeline = read('app/src/main/java/nl/atlas/gallery/featuregrid/AtlasTimelineGallery.kt');
  assert.match(timeline, /onRangeDragSelection:\s*\(\(Set<String>\) -> Unit\)\? = null/);
  assert.match(timeline, /slot\.mediaIndex != range\.anchor\) rangeDragExtended\[0\] = true/);
  assert.match(timeline, /onEnd\s*=\s*\{[\s\S]*?if \(rangeDragExtended\[0\]\)[\s\S]*?rangeDragSelectionCurrent\?\.invoke\(it\)/);
  const host = main.slice(main.indexOf('AtlasTimelineGallery('), main.indexOf('AtlasFeatureGrid(', main.indexOf('AtlasTimelineGallery(')));
  assert.match(host, /onRangeDragSelection\s*=\s*\{ dragUris ->[\s\S]*?accepted\.isCurrentFor\(visible, publishedGallery\.epoch, true\)[\s\S]*?accepted\.uris == dragUris[\s\S]*?completeGesture\(GestureTips\.Kind\.RANGE_SELECT\)/);
});

// A restored STARTED lifecycle may not dispatch ON_START again. The same
// monotonic timestamp must feed both the state store and the deferred cue.
test('already-started foreground restores the tip delay anchor', () => {
  const lifecycle = main.slice(main.indexOf('val tipLifecycle ='), main.indexOf('LaunchedEffect(settingsOpen)'));
  assert.match(lifecycle, /if \(tipLifecycle\.lifecycle\.currentState\.isAtLeast\(Lifecycle\.State\.STARTED\)\)\s*\{\s*foregroundTipStartMs\s*=\s*SystemClock\.elapsedRealtime\(\)\s*gestureTips\.foreground\(foregroundTipStartMs\)/);
});

// Viewer gestures must be recorded only from the accepted vertical-release
// path, not from toolbar Back/Details, composition, or a cancelled drag.
test('viewer performed state follows accepted vertical swipe actions', () => {
  const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
  assert.match(viewer, /onGesturePerformed:\s*\(\(GestureTips\.Kind\) -> Unit\)\? = null/);
  assert.match(viewer, /ViewerVerticalSwipe\.CLOSE\s*->\s*\{\s*onGesturePerformed\?\.invoke\(GestureTips\.Kind\.VIEWER_CLOSE\)\s*returnToGallery\(\)/);
  assert.match(viewer, /ViewerVerticalSwipe\.DETAILS\s*->\s*\{[\s\S]*?if \(access\.details\)\s*\{\s*openDetails\(\)\s*onGesturePerformed\?\.invoke\(GestureTips\.Kind\.VIEWER_DETAILS\)/);
  assert.match(main, /onGesturePerformed\s*=\s*::completeGesture/);
});

// A double-tap counts only if it resolves to an actual zoom pose change.
// Toolbar/accessibility zoom and inert double taps must not mark performed.
test('viewer zoom completion follows a successful double-tap pose transition', () => {
  const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
  assert.match(viewer, /onZoomGesturePerformed:\s*\(\(\) -> Unit\)\? = null/);
  assert.match(viewer, /val latestZoomGesturePerformed by rememberUpdatedState\(onZoomGesturePerformed\)/);
  const doubleTap = viewer.slice(viewer.indexOf('onDoubleTap = { tap ->'), viewer.indexOf('.pointerInput(media.uri, imageRevision, focused)', viewer.indexOf('onDoubleTap = { tap ->'));
  assert.match(doubleTap, /if \(to != from\) latestZoomGesturePerformed\?\.invoke\(\)/);
  assert.match(viewer, /onZoomGesturePerformed\s*=\s*\{\s*if \(focused\) onGesturePerformed\?\.invoke\(GestureTips\.Kind\.VIEWER_ZOOM\)/);
});

// Clean up completion belongs to a settled card swipe, never a button click,
// partial drag or a cancelled drag.
test('clean-up completion follows a threshold-crossing card swipe', () => {
  const declutter = read('app/src/main/java/nl/atlas/gallery/DeclutterScreen.kt');
  assert.match(declutter, /onSwipePerformed:\s*\(\(\) -> Unit\)\? = null/);
  assert.match(declutter, /onDragCancel\s*=\s*\{\s*dragX = 0f; dragging = false\s*\}/);
  assert.match(declutter, /if \(delta < -threshold \|\| delta > threshold\)\s*\{[\s\S]*?decide\(delta < 0f\)[\s\S]*?onSwipePerformed\?\.invoke\(\)/);
  const cleanUpHost = main.slice(main.indexOf('DeclutterScreen('), main.indexOf('// End Declutter route.'));
  assert.match(cleanUpHost, /onSwipePerformed\s*=\s*\{\s*completeGesture\(GestureTips\.Kind\.CLEAN_UP\)\s*\}/);
});
