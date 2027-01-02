import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync(new URL(`../../${path}`, import.meta.url), 'utf8');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const quick = read('app/src/main/java/nl/atlas/gallery/ViewerQuickScale.kt');
const jvm = read('app/src/test/java/nl/atlas/gallery/ViewerQuickScaleTest.kt');
const journey = read('app/src/androidTest/java/nl/atlas/gallery/ViewerQuickScaleJourneyTest.kt');
const manifest = read('scripts/ui-evidence.d/zoom-1-588.txt');

test('quick zoom runs in the Initial pass with platform double-tap timing (#588)', () => {
  assert.match(viewer, /ViewerQuickScaleTracker\(viewConfiguration\.doubleTapTimeoutMillis,\s*viewConfiguration\.doubleTapMinTimeMillis, viewConfiguration\.touchSlop\)/);
  assert.match(viewer, /awaitFirstDown\(requireUnconsumed = false,\s*pass = PointerEventPass\.Initial\)\s*(?:try\s*\{\s*)?quickScale\.pending = quick\.down\(/);
  assert.match(viewer, /awaitPointerEvent\(PointerEventPass\.Initial\)/);
  assert.match(quick, /const val DP_PER_DOUBLING = 240f/);
  assert.match(quick, /const val VERTICAL_DOMINANCE = 1\.4f/);
});

test('the outer close/Details drag stands down on every move and on release (#588)', () => {
  assert.match(viewer, /val quickClaimsAtDown = quickScaleOwner\.claims/);
  assert.match(viewer, /\?: break\s*\/\/ Checked on every move and on the release event\.\s*if \(quickScaleOwner\.claims != quickClaimsAtDown\) \{\s*cancelViewerDrag\(\)\s*break/);
  // #142: it also works above the open sheet, which then makes room for the zoomed photo.
  assert.match(viewer, /if \(level > 1\.01f && detailsOpen\) settleDetails\(false, chosen = false\)/);
});

test('pan loop, edge paging and the tap toggle yield to a claimed quick zoom (#588)', () => {
  assert.match(viewer, /if \(quickScale\.pending\) \{\s*deferredPan \+= event\.calculatePan\(\)\s*continue/);
  assert.match(viewer, /if \(quickScale\.active\) \{\s*deferredPan = Offset\.Zero\s*continue/);
  assert.match(viewer, /val pan = event\.calculatePan\(\) \+ deferredPan/);
  assert.match(viewer, /quickScale\.pending = quick\.pending/);
  assert.match(viewer, /if \(!multiTouch && quickScale\.claims == quickClaimsAtDown(?: && !pinchOwned)?\)/);
  assert.match(viewer, /onTap = \{ if \(!quickScale\.active && !quickScale\.pending\) latestToggleChrome\(\) \}/);
  // The released double-tap path is unchanged: same handler, same 2.5x target.
  assert.match(viewer, /onDoubleTap = \{ tap ->\s*doubleTapZoom\[0\]\?\.cancel\(\)/);
});

test('photos only, reuses pinch bounds and tiles, adds accessible zoom actions (#588)', () => {
  assert.match(viewer, /viewerZoomGesture\(previous,\s*target \/ previous\.scale, 0f, 0f,\s*quick\.pivotX, quick\.pivotY,/);
  assert.match(viewer, /quick\.targetScale\(change\.position\.y, pxPerDp,\s*1f, maxZoom\(\)\)/);
  assert.match(viewer, /CustomAccessibilityAction\("Zoom in"\) \{ zoomAroundCentre\(2f\) \}/);
  assert.match(viewer, /CustomAccessibilityAction\("Zoom out"\) \{ zoomAroundCentre\(\.5f\) \}/);
  const video = viewer.slice(viewer.indexOf('internal fun VideoPage('));
  assert.doesNotMatch(video, /quickScale|ViewerQuickScale/);
});

test('proof: JVM arbitration and allocation tests, emulator journey, light/dark evidence (#588)', () => {
  for (const name of ['releasedInsideSlopIsTodaysDoubleTapUntouched', 'horizontalOrDiagonalDragNeverClaimsAndCannotLaterAcquire',
    'secondPointerHandsOverToPinchAndEndsOnce', 'pointerPathAllocatesNothingOver10kEvents']) {
    assert.match(jvm, new RegExp(`fun ${name}\\(`));
  }
  for (const name of ['holdAndDragUpZoomsInAroundTheSecondTouchAndKeepsTheLevel', 'holdAndDragDownAtFitNeverClosesPagesOrOpensDetails',
    'plainDownSwipeStillClosesTheViewer', 'zoomInAndZoomOutAccessibilityActions',
    'gradualSecondContactAtMagnificationKeepsPivotAndChrome', 'gradualHorizontalRejectionReturnsFullTravelToPan',
    'gradualReleasedSecondTapStillDoubleTapsAtMagnification']) {
    assert.match(journey, new RegExp(`fun ${name}\\(`));
  }
  for (const shot of ['588-viewer-fit-light', '588-viewer-fit-dark', '588-viewer-quick-zoom-in-light', '588-viewer-quick-zoom-in-dark']) {
    assert.match(manifest, new RegExp(`^${shot}$`, 'm'));
    assert.match(journey, new RegExp(shot.replace(/-(light|dark)$/, '-')));
  }
});
