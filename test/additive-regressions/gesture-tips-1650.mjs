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
const host = read(`${dir}GestureTipHost.kt`);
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
  const candidates = main.slice(main.indexOf('fun scaffoldTipCandidates()'), main.indexOf('Box(Modifier.fillMaxSize()) {\n    if (currentUri == null) pageUnder.stays = true')) +
    main.slice(main.indexOf('fun viewerTipCandidates()'), main.indexOf('val renderViewer')) +
    catalog.slice(catalog.indexOf('fun viewerTipKinds'));
  assert.doesNotMatch(candidates, /GestureTips\.Kind\.ALBUM_REORDER\)/);
  assert.doesNotMatch(candidates, /ALBUM_REORDER,/);
  for (const kind of kinds.filter((k) => !['ALBUM_REORDER', 'CLEAN_UP'].includes(k))) {
    assert.match(candidates, new RegExp(`GestureTips\\.Kind\\.${kind}\\b`), `${kind} never eligible`);
  }
  // Clean up returns before the scaffold, so it must mount its own host.
  assert.match(main, /GestureTipHost\(\s*tipSession,\s*candidates = \{ if \(declutterItems != null\) listOf\(GestureTips\.Kind\.CLEAN_UP\)/);
});

test('a video-only tip is offered only while the focused item is a video, and zoom only on photos', () => {
  const candidates = main.slice(main.indexOf('fun viewerTipCandidates()'), main.indexOf('val renderViewer'));
  assert.match(candidates, /viewerTipKinds\(\(viewerFocusedUri \?: viewerUri\)\?\.let \{ viewerItems\?\.firstWithUri\(it\) \}\?\.isVideo\)/);
  const kindsFn = catalog.slice(catalog.indexOf('fun viewerTipKinds'));
  const videoBranch = kindsFn.match(/true -> listOf\(([^)]*)\)/)[1];
  const photoBranch = kindsFn.match(/false -> listOf\(([^)]*)\)/)[1];
  assert.match(videoBranch, /^\s*GestureTips\.Kind\.VIDEO_SCRUB/);
  assert.doesNotMatch(videoBranch, /VIEWER_ZOOM/);
  assert.match(photoBranch, /VIEWER_ZOOM/);
  assert.doesNotMatch(photoBranch, /VIDEO_SCRUB/);
});

test('viewer tips are mounted above the viewer and only while its slab shows; the scaffold never offers them', () => {
  const scaffold = main.slice(main.indexOf('fun scaffoldTipCandidates()'), main.indexOf('Box(Modifier.fillMaxSize()) {\n    if (currentUri == null) pageUnder.stays = true'));
  assert.match(scaffold, /tipCurrentUri != null \|\| viewerUri != null \|\| declutterFolder != null -> emptyList\(\)/);
  assert.doesNotMatch(scaffold, /VIEWER_/);
  assert.match(main, /tipOverlay = \{ slotModifier ->\s*GestureTipHost\(/);
  assert.match(viewer, /if \(tipOverlay != null && chromeVisible && !detailsShown && scrubOverlayState\.value == null &&\s*!landscapeChrome\)/);
});

test('the tip lives in the one shared result slot, never a second overlay', () => {
  assert.equal(host.match(/GestureTipInSelectionSlot\(/g).length, 1);
  assert.equal(main.match(/GestureTipInSelectionSlot\(/g), null);
  assert.match(main, /snackbarHost = \{\s*Column\(Modifier\.reportsResultCards\(resultClearance\)\) \{\s*GestureTipHost\(/);
  assert.match(slot, /if \(messages\.current != null\) \{\s*SelectionResultSnackbarHost\(/);
  // Same Quiet Frame v3 surface as every other result in that slot.
  const tip = slot.slice(slot.indexOf('fun GestureTipInSelectionSlot'));
  assert.match(tip, /surfaceContainerHigh/);
  assert.doesNotMatch(tip, /inverseSurface/);
});

test('shown state is written only when the cue was painted, never when it was enqueued', () => {
  assert.match(slot, /drawContent\(\)\s*if \(paintedGeneration == 0L\) paintedGeneration = 1L/);
  assert.match(host, /onActuallyShown = \{[\s\S]*?tips\.rendered\(/);
  assert.equal((host.match(/tips\.rendered\(/g) || []).length, 1);
});

test('tips yield to dialogs and IME, wait for TalkBack to settle, and wait for a 60 s foreground session', () => {
  const obstructed = host.slice(host.indexOf('fun obstructed()'), host.indexOf('LaunchedEffect(session.tick)'));
  assert.match(obstructed, /ime\(\)/);
  assert.match(obstructed, /latestBlocked\(\)/);
  // #1650 item 1: a screen reader is not an obstruction; its users get the hint after a settle.
  assert.doesNotMatch(obstructed, /isTouchExplorationEnabled/);
  assert.match(host, /if \(screenReader\(\)\) delay\(SCREEN_READER_SETTLE_MS\)/);
  assert.match(host, /tipCopyFor\(it, screenReader\(\)\)/);
  assert.match(main.slice(main.indexOf('fun scaffoldTipBlocked()')), /addToAlbumOpen/);
  assert.match(tips, /nowElapsedMs - session\.startedAt >= 60_000L/);
  assert.match(tips, /!session\.shown/);
});

test('reset waits for the next foreground session, clears shown flags only; real completions stay', () => {
  const reset = tips.slice(tips.indexOf('fun resetShown'), tips.indexOf('val resetPending'));
  assert.match(reset, /putBoolean\(RESET_PENDING, true\)/);
  assert.doesNotMatch(reset, /remove\("shown_/);
  const foreground = tips.slice(tips.indexOf('fun foreground('), tips.indexOf('fun background()'));
  assert.match(foreground, /if \(session\.active\) return/);
  assert.match(foreground, /remove\("shown_/);
  assert.doesNotMatch(foreground, /done_/);
});

test('the cue has a static glyph and a deferred cue consumes nothing', () => {
  const tip = slot.slice(slot.indexOf('fun GestureTipInSelectionSlot'));
  assert.match(tip, /Icon\(glyph, contentDescription = null/);
  assert.doesNotMatch(tip, /animate|infiniteTransition|AnimatedVisibility/);
  assert.match(tip, /if \(!ok\) \{\s*if \(fits\) fits = false\s*layout\(0, 0\) \{\}/);
  assert.match(host, /onDoesNotFit = \{[^}]*unfit\.add/);
  assert.doesNotMatch(host.slice(host.indexOf('onDoesNotFit')), /^[^\n]*rendered/);
});

test('a square-grid pinch records GRID_SIZE from the committed resize, not the layout switch only', () => {
  assert.match(timeline, /if \(cross != null\) settleCross\(target\.ordinal\) else if \(target != density\) \{\s*precision\.visit = null\s*density = target\s*explicitDensityCurrent\?\.invoke\(target\)\s*\}\s*squareResizeCurrent\?\.invoke\(\)/);
  assert.match(main, /onSquareResizePerformed = \{ completeGesture\(GestureTips\.Kind\.GRID_SIZE\) \}/);
});

test('day-select completion comes only from the day-header action', () => {
  assert.match(timeline, /selectionChangeCurrent\?\.invoke\(toggleGroup\([\s\S]*?dayGroupSelectionCurrent\?\.invoke\(\)/);
  assert.match(main, /onDayGroupSelection = \{[\s\S]*?completeGesture\(GestureTips\.Kind\.DAY_SELECT\)/);
});

test('range-select completion needs an extended drag the host accepted', () => {
  // #2431: every grid shares one drag; it reports a range only once it went past the photo it began on.
  const drag = read(`${dir}featuregrid/GridDragSelect.kt`);
  assert.match(drag, /if \(media != range\.anchor\) extended = true\s*selection = range\.extendTo\(media\)/);
  assert.equal(drag.match(/\bextended = true/g).length, 1);
  assert.match(drag, /if \(extended\) \(hold\.grid \?: started\)\.onRangeEnd\?\.invoke\(selection\)/);
  assert.equal(drag.match(/onRangeEnd\?*\.invoke/g).length, 1);
  assert.match(timeline, /onRangeEnd = \{ rangeDragSelectionCurrent\?\.invoke\(it\) \}/);
  assert.match(main, /onRangeDragSelection = \{ dragUris ->[\s\S]*?shownSelection\(\)\?\.uris == dragUris[\s\S]*?completeGesture\(GestureTips\.Kind\.RANGE_SELECT\)/);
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

test('the Gestures page is reachable from Settings and never advertises a missing control', () => {
  assert.match(settings, /SettingsPageRow\("Gestures", "atlas-settings-gestures",\s*\{ state\.open\(SettingsPlace\.GESTURES\) \}\)/);
  assert.match(settings, /SettingsPlace\.GESTURES -> AtlasGesturesScreen\(/);
  // Every named control exists in code.
  assert.match(catalog, /Larger tiles/); assert.match(read(`${dir}featuregrid/AtlasTimelineGallery.kt`), /LARGER_TILES_ACTION = "Larger tiles"/);
  assert.match(catalog, /Zoom in/); assert.match(viewer, /CustomAccessibilityAction\("Zoom in"\)/);
  assert.match(catalog, /Set aside/); assert.match(declutter, /Text\("Set aside"\)/);
  assert.match(catalog, /info button/); assert.match(viewer, /"Photo or video details"/);
  assert.match(catalog, /Video position/); assert.match(scrubber, /contentDescription = "Video position"/);
  assert.match(catalog, /frame strip/); assert.match(scrubber, /testTag\("atlas-video-frame-strip"\)/);
});

test('a first touch dismisses a visible tip without consuming it; the Pictures entry count ignores viewer returns', () => {
  assert.match(host, /observeTouchDown\(window\) \{ displayed = null \}/);
  assert.match(host, /override fun dispatchTouchEvent[\s\S]*?return original\.dispatchTouchEvent\(event\)/);
  const entries = main.slice(main.indexOf('Not keyed on viewerUri'), main.indexOf('Not keyed on viewerUri') + 400);
  assert.match(entries, /LaunchedEffect\(tab, settingsOpen, albumRoute\)/);
  assert.doesNotMatch(entries.split('\n').slice(0, 3).join('\n'), /LaunchedEffect\([^)]*viewerUri/);
});

test('tip candidates read live state, never a plain value frozen at the first composition', () => {
  const scaffold = main.slice(main.indexOf('fun scaffoldTipCandidates()'), main.indexOf('Box(Modifier.fillMaxSize()) {\n    if (currentUri == null) pageUnder.stays = true'));
  const viewerFn = main.slice(main.indexOf('fun viewerTipCandidates()'), main.indexOf('val renderViewer'));
  for (const body of [scaffold, viewerFn]) {
    assert.doesNotMatch(body, /\bvisible\.isNotEmpty\(\)|!access\b|\bcurrentUri != null/);
  }
  assert.match(main, /val tipHasPictures by rememberUpdatedState\(visible\.isNotEmpty\(\)\)/);
});
