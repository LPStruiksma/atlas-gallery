import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// TIPS-1 (#1650): once-only contextual gesture tips and the permanent Gestures page.
// Static guards: a tip is only ever consumed by a completed gesture or a painted cue,
// and a gesture is only ever advertised with a path that really exists.
const read = (path) => readFileSync(new URL(`../../${path}`, import.meta.url), 'utf8');
const dir = 'app/src/main/java/nl/atlas/gallery/';
const main = read(`${dir}MainActivity.kt`);
const tips = read(`${dir}GestureTips.kt`);
const catalog = read(`${dir}GestureHelpCatalog.kt`);
const viewer = read(`${dir}GalleryViewer.kt`);
const timeline = read(`${dir}featuregrid/AtlasTimelineGallery.kt`);
const declutter = read(`${dir}DeclutterScreen.kt`);
const scrubber = read(`${dir}ViewerVideoScrubber.kt`);
const slot = read(`${dir}featureorganization/SelectionResultSnackbar.kt`);
const settings = read(`${dir}AtlasSettingsScreen.kt`);

const kinds = tips.match(/enum class Kind\s*\{([^}]+)\}/s)?.[1]
  .split(',').map((kind) => kind.trim()).filter(Boolean);
assert.ok(kinds?.length === 10, 'GestureTips.Kind must enumerate the ten gestures');

test('every gesture has a Gestures-page row and one tip sentence', () => {
  assert.equal((catalog.match(/GestureHelpEntry\("/g) || []).length, kinds.length);
  const copy = catalog.slice(catalog.indexOf('fun gestureTipCopy'));
  for (const kind of kinds) {
    assert.match(copy, new RegExp(`GestureTips\\.Kind\\.${kind}\\s*->\\s*"`), `no tip copy for ${kind}`);
  }
});

test('a gesture without a button twin is reference-only, never a contextual tip', () => {
  const candidates = main.slice(main.indexOf('fun tipCandidates()'), main.indexOf('fun tipBlocked()'));
  assert.doesNotMatch(candidates, /ALBUM_REORDER\)/);
  for (const kind of kinds.filter((k) => k !== 'ALBUM_REORDER')) {
    assert.match(candidates, new RegExp(`GestureTips\\.Kind\\.${kind}\\b`), `${kind} never eligible`);
  }
});

test('a video-only tip is offered only while the focused item is a video', () => {
  const candidates = main.slice(main.indexOf('fun tipCandidates()'), main.indexOf('fun tipBlocked()'));
  assert.match(candidates, /viewerItems\?\.firstOrNull \{ it\.uri == viewerUri \}\?\.isVideo == true/);
});

test('the tip lives in the one shared result slot, never a second overlay', () => {
  assert.equal(main.match(/GestureTipInSelectionSlot\(/g).length, 1);
  assert.match(main, /snackbarHost = \{\s*Column \{\s*GestureTipInSelectionSlot\(/);
  assert.match(slot, /if \(messages\.current != null\) \{\s*SelectionResultSnackbarHost\(/);
  // Same Quiet Frame v3 surface as every other result in that slot.
  const tip = slot.slice(slot.indexOf('fun GestureTipInSelectionSlot'));
  assert.match(tip, /surfaceContainerHigh/);
  assert.doesNotMatch(tip, /inverseSurface/);
});

test('shown state is written only when the cue was painted, never when it was enqueued', () => {
  assert.match(slot, /drawContent\(\)\s*if \(paintedGeneration == 0L\) paintedGeneration = 1L/);
  assert.match(main, /onActuallyShown = \{[\s\S]*?gestureTips\.rendered\(/);
  assert.equal((main.match(/gestureTips\.rendered\(/g) || []).length, 1);
  assert.doesNotMatch(main, /gestureTips\.choose\([^)]*\)[\s\S]{0,40}rendered/);
});

test('tips yield to dialogs, IME and TalkBack, and wait for a 60 s foreground session', () => {
  const blocked = main.slice(main.indexOf('fun tipBlocked()'), main.indexOf('LaunchedEffect(gestureTipTick)'));
  assert.match(blocked, /ime\(\)/);
  assert.match(blocked, /isTouchExplorationEnabled/);
  assert.match(blocked, /addToAlbumOpen/);
  assert.match(tips, /nowElapsedMs - foregroundStartedAt >= 60_000L/);
  assert.match(tips, /!sessionShown/);
});

test('reset clears shown flags only; real completions stay', () => {
  const reset = tips.slice(tips.indexOf('fun resetShown'));
  assert.match(reset, /remove\("shown_/);
  assert.doesNotMatch(reset.slice(0, reset.indexOf('companion')), /done_/);
});

test('day-select completion comes only from the day-header action', () => {
  assert.match(timeline, /selectionChangeCurrent\?\.invoke\(toggleGroup\([\s\S]*?dayGroupSelectionCurrent\?\.invoke\(\)/);
  assert.match(main, /onDayGroupSelection = \{[\s\S]*?completeGesture\(GestureTips\.Kind\.DAY_SELECT\)/);
});

test('range-select completion needs an extended drag the host accepted', () => {
  assert.match(timeline, /slot\.mediaIndex != range\.anchor\) rangeDragExtended\[0\] = true/);
  assert.match(timeline, /onEnd = \{\s*if \(rangeDragExtended\[0\]\)/);
  assert.match(main, /onRangeDragSelection = \{ dragUris ->[\s\S]*?accepted\.uris == dragUris[\s\S]*?completeGesture\(GestureTips\.Kind\.RANGE_SELECT\)/);
});

test('viewer completions follow real gestures, not buttons', () => {
  // Down-dismiss and drag-up Details; the info button (openDetails) and Back do not count.
  assert.match(viewer, /onGesturePerformed\?\.invoke\(GestureTips\.Kind\.VIEWER_CLOSE\)\s*returnToGallery\(\)/);
  assert.match(viewer, /fun settleDetailsByDrag[\s\S]*?VIEWER_DETAILS/);
  assert.doesNotMatch(viewer.slice(viewer.indexOf('fun openDetails()'), viewer.indexOf('fun resumeDetailsSettle')), /onGesturePerformed/);
  assert.match(viewer, /if \(to != from\) latestZoomGesturePerformed\?\.invoke\(\)/);
  assert.match(main, /onGesturePerformed = ::completeGesture/);
});

test('video scrub completes only after a seek that moved', () => {
  assert.match(scrubber, /if \(scrubbing && ms != positionMs\) scrubMoved = true/);
  assert.match(scrubber, /if \(scrubMoved\) \{ scrubMoved = false; onScrubMoved\?\.invoke\(\) \}/);
  assert.match(viewer, /onScrubMoved = \{[\s\S]*?VIDEO_SCRUB/);
});

test('clean-up completes on a card swipe past the threshold, not on the buttons', () => {
  assert.match(declutter, /onSwipePerformed: \(\(\) -> Unit\)\? = null/);
  assert.match(main, /onSwipePerformed = \{ completeGesture\(GestureTips\.Kind\.CLEAN_UP\) \}/);
});

test('the Gestures page is reachable from Settings About and never advertises a missing control', () => {
  assert.match(settings, /SettingsActionRow\("Gestures", "atlas-settings-gestures", onClick = onShowGestureHelp\)/);
  assert.match(main, /settingsOpen && gesturesOpen -> \{\s*AtlasGesturesScreen\(/);
  // Every named control exists in code.
  assert.match(catalog, /Larger tiles/); assert.match(read(`${dir}featuregrid/AtlasTimelineGallery.kt`), /LARGER_TILES_ACTION = "Larger tiles"/);
  assert.match(catalog, /Zoom in/); assert.match(viewer, /CustomAccessibilityAction\("Zoom in"\)/);
  assert.match(catalog, /Set aside/); assert.match(declutter, /Text\("Set aside"\)/);
  assert.match(catalog, /info button/); assert.match(viewer, /"Photo or video details"/);
});
