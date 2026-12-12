// ROT-1c #1945: the Activity-retained viewer is the only owner of Details state.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = file => readFileSync(file, 'utf8');
const routes = read('app/src/main/java/nl/atlas/gallery/RotationRoutes.kt');
const main = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const journey = read('app/src/androidTest/java/nl/atlas/gallery/MainActivityRotationJourneyTest.kt');

test('Details layers use the same in-memory mirror, fenced to parent viewer', () => {
    assert.match(routes, /fun restorableDetailsLayers\(/);
    assert.match(routes, /parent\.items === route\.items/);
    assert.match(routes, /parent\.focusedUri == route\.focusedUri/);
    assert.match(main, /rotation\.restorableDetailsLayers\(/);
    assert.match(main, /rotation\.captureDetailsLayers\(/);
    assert.match(main, /rotation\.clearDetailsLayers\(\)/);
    assert.doesNotMatch(routes, /rememberSaveable|SavedStateHandle|android\.os\.Bundle/);
});

test('The original viewer Details sheet remains open when its stack returns', () => {
    assert.match(viewer, /restoredDetailsOpen: Boolean = false/);
    assert.match(viewer, /onDetailsOpenChanged: \(\(Boolean\) -> Unit\)\? = null/);
    assert.match(main, /restoredDetailsOpen = viewerDetailsOpen/);
    assert.match(main, /onDetailsOpenChanged = \{/);
});

test('The real MainActivity rotates with nested Details and unrolls Back', () => {
    assert.match(journey, /fun detailsFolderPhotoKeepsItsStackThroughBothRotations/);
    assert.match(journey, /rotateTo\(landscape = true\)/);
    assert.match(journey, /rotateTo\(landscape = false\)/);
    assert.match(journey, /awaitWindowSettled\(/);
    assert.match(journey, /atlas-details-layer-photo/);
    assert.match(journey, /atlas-details-folder-album/);
});
