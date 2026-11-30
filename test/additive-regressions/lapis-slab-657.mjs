// BRAND-L4 (#657, Quiet Frame v3 Structure 1 and 6, Signature): source contract
// for the lapis slab, Collections sections and the held sphere. Fails on main,
// which still draws the four-tab blurred pill.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync(path, 'utf8');
const design = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasGalleryDesign.kt');
const sphere = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasHeldSphere.kt');
const tokens = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasTokens.kt');
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const scrub = read('app/src/main/java/nl/atlas/gallery/featuregrid/TimelineScrubHandle.kt');
const selection = read('app/src/main/java/nl/atlas/gallery/featureorganization/SamsungSelectionChrome.kt');
const people = read('app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt');
const declared = read('scripts/ui-evidence.d/657-lapis-slab.txt');

test('the slab holds two places and the search sphere, no People place', () => {
  assert.match(design, /PHOTOS\("Pictures"/);
  assert.match(design, /ALBUMS\("Collections"/);
  assert.match(design, /AtlasSlabPlaces: List<AtlasDestination> = listOf\(AtlasDestination\.PHOTOS, AtlasDestination\.ALBUMS\)/);
  assert.match(design, /AtlasSearchSphere\(/);
  assert.match(design, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)/);
  assert.match(tokens, /val Slab = 24\.dp/);
  assert.doesNotMatch(design, /AtlasDestination\.entries\.forEach/);
  // Opaque slab: nothing captured or blurred behind it.
  assert.doesNotMatch(design, /BlurEffect\(/);
  assert.doesNotMatch(activity, /atlasCaptureTabBackdrop/);
});

test('People and Stories keep a home as Collections sections', () => {
  assert.match(design, /ALBUMS\("Albums"\), PEOPLE\("People"\), STORIES\("Stories"\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.ALBUMS, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.PEOPLE, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSection\.STORIES -> \{ tab = 1; storiesOpen = true \}/);
  assert.match(design, /if \(destination == AtlasDestination\.PEOPLE\) AtlasDestination\.ALBUMS else destination/);
});

test('the held sphere marks fast scroll, selection, filmstrip and loading', () => {
  assert.match(tokens, /val FastScroll = 46\.dp/);
  assert.match(tokens, /val Halo = 2\.dp/);
  assert.match(scrub, /atlas-fast-scroll-sphere/);
  assert.match(scrub, /sphereLabel/);
  assert.match(selection, /AtlasSelectionSphere\(modifier, size\.dp, order\)/);
  assert.match(sphere, /border\(AtlasTokens\.Sphere\.Halo, Color\.White, CircleShape\)/);
  assert.match(viewer, /atlas-filmstrip-sphere/);
  assert.match(viewer, /atlas-filmstrip-ring/);
  assert.match(viewer, /private val STRIP_ITEM_WIDTH = 48\.dp/);
  assert.match(people, /AtlasLoadingArc\(progress, size = 28\.dp, tag = "atlas-people-progress"\)/);
  // Progress keeps Material's semantics: a range when known, indeterminate otherwise.
  assert.match(sphere, /Modifier\.progressSemantics\(fraction\)/);
  assert.match(sphere, /else Modifier\.progressSemantics\(\)/);
  assert.match(activity, /AtlasFirstScanLoading\(\)/);
  // Nothing moves on its own with "remove animations" on.
  assert.match(sphere, /AtlasMotion\.animationsDisabled\(context\)/);
});

test('viewer actions sit on an opaque #3448E0 slab', () => {
  assert.match(tokens, /val ActionPill = Dark\.BrandFill\n/);
  assert.match(viewer, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)\)\.background\(AtlasTokens\.Colors\.Viewer\.ActionPill\)/);
});

test('every brief state is declared as S24+ evidence in both themes', () => {
  for (const mode of ['light', 'dark']) {
    for (const state of ['pictures', 'fastscroll-1', 'fastscroll-2', 'fastscroll-3',
      'fastscroll-4', 'fastscroll-recording', 'selection-3', 'viewer', 'collections-albums', 'collections-stories',
      'collections-people', 'search', 'search-keyboard', 'spheres']) {
      assert.match(declared, new RegExp(`^l4-657-${state}-${mode}$`, 'm'));
    }
  }
  assert.match(declared, /^l4-657-fastscroll-reduced-motion$/m);
  assert.match(declared, /^l4-657-loading-reduced-motion$/m);
  for (const mode of ['light', 'dark']) {
    assert.match(declared, new RegExp(`^l4-657-fastscroll-recording-${mode}-sheet$`, 'm'));
  }
  assert.match(declared, /^l4-657-pictures-font200-dark$/m);
  for (const mode of ["light", "dark", "font200-dark"]) {
    assert.match(declared, new RegExp(`^l5-658-collections-${mode}// BRAND-L4 (#657, Quiet Frame v3 Structure 1 and 6, Signature): source contract
// for the lapis slab, Collections sections and the held sphere. Fails on main,
// which still draws the four-tab blurred pill.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync(path, 'utf8');
const design = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasGalleryDesign.kt');
const sphere = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasHeldSphere.kt');
const tokens = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasTokens.kt');
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const scrub = read('app/src/main/java/nl/atlas/gallery/featuregrid/TimelineScrubHandle.kt');
const selection = read('app/src/main/java/nl/atlas/gallery/featureorganization/SamsungSelectionChrome.kt');
const people = read('app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt');
const declared = read('scripts/ui-evidence.d/657-lapis-slab.txt');

test('the slab holds two places and the search sphere, no People place', () => {
  assert.match(design, /PHOTOS\("Pictures"/);
  assert.match(design, /ALBUMS\("Collections"/);
  assert.match(design, /AtlasSlabPlaces: List<AtlasDestination> = listOf\(AtlasDestination\.PHOTOS, AtlasDestination\.ALBUMS\)/);
  assert.match(design, /AtlasSearchSphere\(/);
  assert.match(design, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)/);
  assert.match(tokens, /val Slab = 24\.dp/);
  assert.doesNotMatch(design, /AtlasDestination\.entries\.forEach/);
  // Opaque slab: nothing captured or blurred behind it.
  assert.doesNotMatch(design, /BlurEffect\(/);
  assert.doesNotMatch(activity, /atlasCaptureTabBackdrop/);
});

test('People and Stories keep a home as Collections sections', () => {
  assert.match(design, /ALBUMS\("Albums"\), PEOPLE\("People"\), STORIES\("Stories"\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.ALBUMS, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.PEOPLE, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSection\.STORIES -> \{ tab = 1; storiesOpen = true \}/);
  assert.match(design, /if \(destination == AtlasDestination\.PEOPLE\) AtlasDestination\.ALBUMS else destination/);
});

test('the held sphere marks fast scroll, selection, filmstrip and loading', () => {
  assert.match(tokens, /val FastScroll = 46\.dp/);
  assert.match(tokens, /val Halo = 2\.dp/);
  assert.match(scrub, /atlas-fast-scroll-sphere/);
  assert.match(scrub, /sphereLabel/);
  assert.match(selection, /AtlasSelectionSphere\(modifier, size\.dp, order\)/);
  assert.match(sphere, /border\(AtlasTokens\.Sphere\.Halo, Color\.White, CircleShape\)/);
  assert.match(viewer, /atlas-filmstrip-sphere/);
  assert.match(viewer, /atlas-filmstrip-ring/);
  assert.match(viewer, /private val STRIP_ITEM_WIDTH = 48\.dp/);
  assert.match(people, /AtlasLoadingArc\(progress, size = 28\.dp, tag = "atlas-people-progress"\)/);
  // Progress keeps Material's semantics: a range when known, indeterminate otherwise.
  assert.match(sphere, /Modifier\.progressSemantics\(fraction\)/);
  assert.match(sphere, /else Modifier\.progressSemantics\(\)/);
  assert.match(activity, /AtlasFirstScanLoading\(\)/);
  // Nothing moves on its own with "remove animations" on.
  assert.match(sphere, /AtlasMotion\.animationsDisabled\(context\)/);
});

test('viewer actions sit on an opaque #3448E0 slab', () => {
  assert.match(tokens, /val ActionPill = Dark\.BrandFill\n/);
  assert.match(viewer, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)\)\.background\(AtlasTokens\.Colors\.Viewer\.ActionPill\)/);
});

test('every brief state is declared as S24+ evidence in both themes', () => {
  for (const mode of ['light', 'dark']) {
    for (const state of ['pictures', 'fastscroll-1', 'fastscroll-2', 'fastscroll-3',
      'fastscroll-4', 'fastscroll-recording', 'selection-3', 'viewer', 'collections-albums', 'collections-stories',
      'collections-people', 'search', 'search-keyboard', 'spheres']) {
      assert.match(declared, new RegExp(`^l4-657-${state}-${mode}$`, 'm'));
    }
  }
  assert.match(declared, /^l4-657-fastscroll-reduced-motion$/m);
  assert.match(declared, /^l4-657-loading-reduced-motion$/m);
  for (const mode of ['light', 'dark']) {
    assert.match(declared, new RegExp(`^l4-657-fastscroll-recording-${mode}-sheet// BRAND-L4 (#657, Quiet Frame v3 Structure 1 and 6, Signature): source contract
// for the lapis slab, Collections sections and the held sphere. Fails on main,
// which still draws the four-tab blurred pill.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync(path, 'utf8');
const design = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasGalleryDesign.kt');
const sphere = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasHeldSphere.kt');
const tokens = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasTokens.kt');
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const scrub = read('app/src/main/java/nl/atlas/gallery/featuregrid/TimelineScrubHandle.kt');
const selection = read('app/src/main/java/nl/atlas/gallery/featureorganization/SamsungSelectionChrome.kt');
const people = read('app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt');
const declared = read('scripts/ui-evidence.d/657-lapis-slab.txt');

test('the slab holds two places and the search sphere, no People place', () => {
  assert.match(design, /PHOTOS\("Pictures"/);
  assert.match(design, /ALBUMS\("Collections"/);
  assert.match(design, /AtlasSlabPlaces: List<AtlasDestination> = listOf\(AtlasDestination\.PHOTOS, AtlasDestination\.ALBUMS\)/);
  assert.match(design, /AtlasSearchSphere\(/);
  assert.match(design, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)/);
  assert.match(tokens, /val Slab = 24\.dp/);
  assert.doesNotMatch(design, /AtlasDestination\.entries\.forEach/);
  // Opaque slab: nothing captured or blurred behind it.
  assert.doesNotMatch(design, /BlurEffect\(/);
  assert.doesNotMatch(activity, /atlasCaptureTabBackdrop/);
});

test('People and Stories keep a home as Collections sections', () => {
  assert.match(design, /ALBUMS\("Albums"\), PEOPLE\("People"\), STORIES\("Stories"\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.ALBUMS, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.PEOPLE, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSection\.STORIES -> \{ tab = 1; storiesOpen = true \}/);
  assert.match(design, /if \(destination == AtlasDestination\.PEOPLE\) AtlasDestination\.ALBUMS else destination/);
});

test('the held sphere marks fast scroll, selection, filmstrip and loading', () => {
  assert.match(tokens, /val FastScroll = 46\.dp/);
  assert.match(tokens, /val Halo = 2\.dp/);
  assert.match(scrub, /atlas-fast-scroll-sphere/);
  assert.match(scrub, /sphereLabel/);
  assert.match(selection, /AtlasSelectionSphere\(modifier, size\.dp, order\)/);
  assert.match(sphere, /border\(AtlasTokens\.Sphere\.Halo, Color\.White, CircleShape\)/);
  assert.match(viewer, /atlas-filmstrip-sphere/);
  assert.match(viewer, /atlas-filmstrip-ring/);
  assert.match(viewer, /private val STRIP_ITEM_WIDTH = 48\.dp/);
  assert.match(people, /AtlasLoadingArc\(progress, size = 28\.dp, tag = "atlas-people-progress"\)/);
  // Progress keeps Material's semantics: a range when known, indeterminate otherwise.
  assert.match(sphere, /Modifier\.progressSemantics\(fraction\)/);
  assert.match(sphere, /else Modifier\.progressSemantics\(\)/);
  assert.match(activity, /AtlasFirstScanLoading\(\)/);
  // Nothing moves on its own with "remove animations" on.
  assert.match(sphere, /AtlasMotion\.animationsDisabled\(context\)/);
});

test('viewer actions sit on an opaque #3448E0 slab', () => {
  assert.match(tokens, /val ActionPill = Dark\.BrandFill\n/);
  assert.match(viewer, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)\)\.background\(AtlasTokens\.Colors\.Viewer\.ActionPill\)/);
});

test('every brief state is declared as S24+ evidence in both themes', () => {
  for (const mode of ['light', 'dark']) {
    for (const state of ['pictures', 'fastscroll-1', 'fastscroll-2', 'fastscroll-3',
      'fastscroll-4', 'fastscroll-recording', 'selection-3', 'viewer', 'collections-albums', 'collections-stories',
      'collections-people', 'search', 'search-keyboard', 'spheres']) {
      assert.match(declared, new RegExp(`^l4-657-${state}-${mode}$`, 'm'));
    }
  }
  assert.match(declared, /^l4-657-fastscroll-reduced-motion$/m);
  assert.match(declared, /^l4-657-loading-reduced-motion$/m);
  for (const mode of ['light', 'dark']) {
    assert.match(declared, new RegExp(`^l4-657-fastscroll-recording-${mode}-sheet$`, 'm'));
  }
  assert.match(declared, /^l4-657-pictures-font200-dark$/m);
  for (const mode of ["light", "dark", "font200-dark"]) {
    assert.match(declared, new RegExp(`^l5-658-collections-${mode}// BRAND-L4 (#657, Quiet Frame v3 Structure 1 and 6, Signature): source contract
// for the lapis slab, Collections sections and the held sphere. Fails on main,
// which still draws the four-tab blurred pill.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync(path, 'utf8');
const design = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasGalleryDesign.kt');
const sphere = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasHeldSphere.kt');
const tokens = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasTokens.kt');
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const scrub = read('app/src/main/java/nl/atlas/gallery/featuregrid/TimelineScrubHandle.kt');
const selection = read('app/src/main/java/nl/atlas/gallery/featureorganization/SamsungSelectionChrome.kt');
const people = read('app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt');
const declared = read('scripts/ui-evidence.d/657-lapis-slab.txt');

test('the slab holds two places and the search sphere, no People place', () => {
  assert.match(design, /PHOTOS\("Pictures"/);
  assert.match(design, /ALBUMS\("Collections"/);
  assert.match(design, /AtlasSlabPlaces: List<AtlasDestination> = listOf\(AtlasDestination\.PHOTOS, AtlasDestination\.ALBUMS\)/);
  assert.match(design, /AtlasSearchSphere\(/);
  assert.match(design, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)/);
  assert.match(tokens, /val Slab = 24\.dp/);
  assert.doesNotMatch(design, /AtlasDestination\.entries\.forEach/);
  // Opaque slab: nothing captured or blurred behind it.
  assert.doesNotMatch(design, /BlurEffect\(/);
  assert.doesNotMatch(activity, /atlasCaptureTabBackdrop/);
});

test('People and Stories keep a home as Collections sections', () => {
  assert.match(design, /ALBUMS\("Albums"\), PEOPLE\("People"\), STORIES\("Stories"\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.ALBUMS, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.PEOPLE, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSection\.STORIES -> \{ tab = 1; storiesOpen = true \}/);
  assert.match(design, /if \(destination == AtlasDestination\.PEOPLE\) AtlasDestination\.ALBUMS else destination/);
});

test('the held sphere marks fast scroll, selection, filmstrip and loading', () => {
  assert.match(tokens, /val FastScroll = 46\.dp/);
  assert.match(tokens, /val Halo = 2\.dp/);
  assert.match(scrub, /atlas-fast-scroll-sphere/);
  assert.match(scrub, /sphereLabel/);
  assert.match(selection, /AtlasSelectionSphere\(modifier, size\.dp, order\)/);
  assert.match(sphere, /border\(AtlasTokens\.Sphere\.Halo, Color\.White, CircleShape\)/);
  assert.match(viewer, /atlas-filmstrip-sphere/);
  assert.match(viewer, /atlas-filmstrip-ring/);
  assert.match(viewer, /private val STRIP_ITEM_WIDTH = 48\.dp/);
  assert.match(people, /AtlasLoadingArc\(progress, size = 28\.dp, tag = "atlas-people-progress"\)/);
  // Progress keeps Material's semantics: a range when known, indeterminate otherwise.
  assert.match(sphere, /Modifier\.progressSemantics\(fraction\)/);
  assert.match(sphere, /else Modifier\.progressSemantics\(\)/);
  assert.match(activity, /AtlasFirstScanLoading\(\)/);
  // Nothing moves on its own with "remove animations" on.
  assert.match(sphere, /AtlasMotion\.animationsDisabled\(context\)/);
});

test('viewer actions sit on an opaque #3448E0 slab', () => {
  assert.match(tokens, /val ActionPill = Dark\.BrandFill\n/);
  assert.match(viewer, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)\)\.background\(AtlasTokens\.Colors\.Viewer\.ActionPill\)/);
});

test('every brief state is declared as S24+ evidence in both themes', () => {
  for (const mode of ['light', 'dark']) {
    for (const state of ['pictures', 'fastscroll-1', 'fastscroll-2', 'fastscroll-3',
      'fastscroll-4', 'fastscroll-recording', 'selection-3', 'viewer', 'collections-albums', 'collections-stories',
      'collections-people', 'search', 'search-keyboard', 'spheres']) {
      assert.match(declared, new RegExp(`^l4-657-${state}-${mode}$`, 'm'));
    }
  }
  assert.match(declared, /^l4-657-fastscroll-reduced-motion$/m);
  assert.match(declared, /^l4-657-loading-reduced-motion$/m);
, 'm'));
  }
  for (const mode of ['light', 'dark', 'font200-dark']) {
    assert.match(declared, new RegExp(`^l5-658-collections-${mode}// BRAND-L4 (#657, Quiet Frame v3 Structure 1 and 6, Signature): source contract
// for the lapis slab, Collections sections and the held sphere. Fails on main,
// which still draws the four-tab blurred pill.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync(path, 'utf8');
const design = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasGalleryDesign.kt');
const sphere = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasHeldSphere.kt');
const tokens = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasTokens.kt');
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const scrub = read('app/src/main/java/nl/atlas/gallery/featuregrid/TimelineScrubHandle.kt');
const selection = read('app/src/main/java/nl/atlas/gallery/featureorganization/SamsungSelectionChrome.kt');
const people = read('app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt');
const declared = read('scripts/ui-evidence.d/657-lapis-slab.txt');

test('the slab holds two places and the search sphere, no People place', () => {
  assert.match(design, /PHOTOS\("Pictures"/);
  assert.match(design, /ALBUMS\("Collections"/);
  assert.match(design, /AtlasSlabPlaces: List<AtlasDestination> = listOf\(AtlasDestination\.PHOTOS, AtlasDestination\.ALBUMS\)/);
  assert.match(design, /AtlasSearchSphere\(/);
  assert.match(design, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)/);
  assert.match(tokens, /val Slab = 24\.dp/);
  assert.doesNotMatch(design, /AtlasDestination\.entries\.forEach/);
  // Opaque slab: nothing captured or blurred behind it.
  assert.doesNotMatch(design, /BlurEffect\(/);
  assert.doesNotMatch(activity, /atlasCaptureTabBackdrop/);
});

test('People and Stories keep a home as Collections sections', () => {
  assert.match(design, /ALBUMS\("Albums"\), PEOPLE\("People"\), STORIES\("Stories"\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.ALBUMS, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.PEOPLE, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSection\.STORIES -> \{ tab = 1; storiesOpen = true \}/);
  assert.match(design, /if \(destination == AtlasDestination\.PEOPLE\) AtlasDestination\.ALBUMS else destination/);
});

test('the held sphere marks fast scroll, selection, filmstrip and loading', () => {
  assert.match(tokens, /val FastScroll = 46\.dp/);
  assert.match(tokens, /val Halo = 2\.dp/);
  assert.match(scrub, /atlas-fast-scroll-sphere/);
  assert.match(scrub, /sphereLabel/);
  assert.match(selection, /AtlasSelectionSphere\(modifier, size\.dp, order\)/);
  assert.match(sphere, /border\(AtlasTokens\.Sphere\.Halo, Color\.White, CircleShape\)/);
  assert.match(viewer, /atlas-filmstrip-sphere/);
  assert.match(viewer, /atlas-filmstrip-ring/);
  assert.match(viewer, /private val STRIP_ITEM_WIDTH = 48\.dp/);
  assert.match(people, /AtlasLoadingArc\(progress, size = 28\.dp, tag = "atlas-people-progress"\)/);
  // Progress keeps Material's semantics: a range when known, indeterminate otherwise.
  assert.match(sphere, /Modifier\.progressSemantics\(fraction\)/);
  assert.match(sphere, /else Modifier\.progressSemantics\(\)/);
  assert.match(activity, /AtlasFirstScanLoading\(\)/);
  // Nothing moves on its own with "remove animations" on.
  assert.match(sphere, /AtlasMotion\.animationsDisabled\(context\)/);
});

test('viewer actions sit on an opaque #3448E0 slab', () => {
  assert.match(tokens, /val ActionPill = Dark\.BrandFill\n/);
  assert.match(viewer, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)\)\.background\(AtlasTokens\.Colors\.Viewer\.ActionPill\)/);
});

test('every brief state is declared as S24+ evidence in both themes', () => {
  for (const mode of ['light', 'dark']) {
    for (const state of ['pictures', 'fastscroll-1', 'fastscroll-2', 'fastscroll-3',
      'fastscroll-4', 'fastscroll-recording', 'selection-3', 'viewer', 'collections-albums', 'collections-stories',
      'collections-people', 'search', 'search-keyboard', 'spheres']) {
      assert.match(declared, new RegExp(`^l4-657-${state}-${mode}$`, 'm'));
    }
  }
  assert.match(declared, /^l4-657-fastscroll-reduced-motion$/m);
  assert.match(declared, /^l4-657-loading-reduced-motion$/m);
  for (const mode of ['light', 'dark']) {
    assert.match(declared, new RegExp(`^l4-657-fastscroll-recording-${mode}-sheet$`, 'm'));
  }
  assert.match(declared, /^l4-657-pictures-font200-dark$/m);
  for (const mode of ["light", "dark", "font200-dark"]) {
    assert.match(declared, new RegExp(`^l5-658-collections-${mode}// BRAND-L4 (#657, Quiet Frame v3 Structure 1 and 6, Signature): source contract
// for the lapis slab, Collections sections and the held sphere. Fails on main,
// which still draws the four-tab blurred pill.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (path) => readFileSync(path, 'utf8');
const design = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasGalleryDesign.kt');
const sphere = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasHeldSphere.kt');
const tokens = read('app/src/main/java/nl/atlas/gallery/featuredesign/AtlasTokens.kt');
const activity = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const scrub = read('app/src/main/java/nl/atlas/gallery/featuregrid/TimelineScrubHandle.kt');
const selection = read('app/src/main/java/nl/atlas/gallery/featureorganization/SamsungSelectionChrome.kt');
const people = read('app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt');
const declared = read('scripts/ui-evidence.d/657-lapis-slab.txt');

test('the slab holds two places and the search sphere, no People place', () => {
  assert.match(design, /PHOTOS\("Pictures"/);
  assert.match(design, /ALBUMS\("Collections"/);
  assert.match(design, /AtlasSlabPlaces: List<AtlasDestination> = listOf\(AtlasDestination\.PHOTOS, AtlasDestination\.ALBUMS\)/);
  assert.match(design, /AtlasSearchSphere\(/);
  assert.match(design, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)/);
  assert.match(tokens, /val Slab = 24\.dp/);
  assert.doesNotMatch(design, /AtlasDestination\.entries\.forEach/);
  // Opaque slab: nothing captured or blurred behind it.
  assert.doesNotMatch(design, /BlurEffect\(/);
  assert.doesNotMatch(activity, /atlasCaptureTabBackdrop/);
});

test('People and Stories keep a home as Collections sections', () => {
  assert.match(design, /ALBUMS\("Albums"\), PEOPLE\("People"\), STORIES\("Stories"\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.ALBUMS, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSections\(AtlasCollectionsSection\.PEOPLE, onSelectCollectionsSection\)/);
  assert.match(activity, /AtlasCollectionsSection\.STORIES -> \{ tab = 1; storiesOpen = true \}/);
  assert.match(design, /if \(destination == AtlasDestination\.PEOPLE\) AtlasDestination\.ALBUMS else destination/);
});

test('the held sphere marks fast scroll, selection, filmstrip and loading', () => {
  assert.match(tokens, /val FastScroll = 46\.dp/);
  assert.match(tokens, /val Halo = 2\.dp/);
  assert.match(scrub, /atlas-fast-scroll-sphere/);
  assert.match(scrub, /sphereLabel/);
  assert.match(selection, /AtlasSelectionSphere\(modifier, size\.dp, order\)/);
  assert.match(sphere, /border\(AtlasTokens\.Sphere\.Halo, Color\.White, CircleShape\)/);
  assert.match(viewer, /atlas-filmstrip-sphere/);
  assert.match(viewer, /atlas-filmstrip-ring/);
  assert.match(viewer, /private val STRIP_ITEM_WIDTH = 48\.dp/);
  assert.match(people, /AtlasLoadingArc\(progress, size = 28\.dp, tag = "atlas-people-progress"\)/);
  // Progress keeps Material's semantics: a range when known, indeterminate otherwise.
  assert.match(sphere, /Modifier\.progressSemantics\(fraction\)/);
  assert.match(sphere, /else Modifier\.progressSemantics\(\)/);
  assert.match(activity, /AtlasFirstScanLoading\(\)/);
  // Nothing moves on its own with "remove animations" on.
  assert.match(sphere, /AtlasMotion\.animationsDisabled\(context\)/);
});

test('viewer actions sit on an opaque #3448E0 slab', () => {
  assert.match(tokens, /val ActionPill = Dark\.BrandFill\n/);
  assert.match(viewer, /RoundedCornerShape\(AtlasTokens\.Radii\.Slab\)\)\.background\(AtlasTokens\.Colors\.Viewer\.ActionPill\)/);
});

test('every brief state is declared as S24+ evidence in both themes', () => {
  for (const mode of ['light', 'dark']) {
    for (const state of ['pictures', 'fastscroll-1', 'fastscroll-2', 'fastscroll-3',
      'fastscroll-4', 'fastscroll-recording', 'selection-3', 'viewer', 'collections-albums', 'collections-stories',
      'collections-people', 'search', 'search-keyboard', 'spheres']) {
      assert.match(declared, new RegExp(`^l4-657-${state}-${mode}$`, 'm'));
    }
  }
  assert.match(declared, /^l4-657-fastscroll-reduced-motion$/m);
  assert.match(declared, /^l4-657-loading-reduced-motion$/m);
, 'm'));
  }
});

test('the journey uses real pointer taps and waits for a still screen', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/LapisSlabJourneyTest.kt');
  assert.doesNotMatch(journey, /performClick/);
  // L5 opens the category from the actual unified landing, below the named rows.
  const waits = read('app/src/androidTest/java/nl/atlas/gallery/UiWaits.kt');
  const categoryHelper = waits.slice(waits.indexOf('fun ComposeTestRule.openCollectionsCategory('));
  assert.match(journey, /compose\.openCollectionsCategory\("stories",/);
  assert.match(journey, /compose\.openCollectionsCategory\("albums", hasTestTag\("atlas-album-grid"\)\)/);
  assert.match(journey, /compose\.openCollectionsCategory\("people", hasTestTag\("atlas-people-home"\)\)/);
  assert.match(categoryHelper, /performScrollToNode\(category\)/);
  assert.match(categoryHelper, /tap\(category, timeoutMs = timeoutMillis\) \{ exists\(destination\) \}/);
  assert.match(categoryHelper, /waitForNode\(destination, timeoutMillis\)/);
  assert.doesNotMatch(categoryHelper, /performClick/);
  assert.match(journey, /typeText\(hasTestTag\("atlas-search-field"\), "a", KeyboardAfter\.Shown\)/);
  assert.match(journey, /assertAboveKeyboard\(hasTestTag\("atlas-search-field"\)\)/);
  assert.match(journey, /private fun tapNeighbouringFilmstripItem\(\)/);
  const captures = journey.match(/saveUiEvidence\(/g).length;
  const stills = journey.match(/awaitScreenStill\(/g).length;
  assert.ok(stills >= captures, `${stills} still-screen waits for ${captures} captures`);
});

test('the fast-scroll recording is an APNG of real-timing frames plus a timestamped sheet', () => {
  const recorder = read('app/src/androidTest/java/nl/atlas/gallery/FastScrollRecording.kt');
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/LapisSlabJourneyTest.kt');
  for (const chunk of ['acTL', 'fcTL', 'fdAT', 'tEXt']) assert.match(recorder, new RegExp(`"${chunk}"`));
  assert.match(recorder, /SystemClock\.uptimeMillis\(\)/);
  assert.match(recorder, /\$name-sheet\.png/);
  assert.match(journey, /recordFastScroll\(compose, "l4-657-fastscroll-recording-\$mode"\)/);
  assert.match(journey, /times\.zipWithNext\(\)\.all \{ \(a, b\) -> b > a \}/);
});

test('the fast-scroll track keeps its 28 dp width; only the thumb is a 48 dp target', () => {
  const handle = read('app/src/main/java/nl/atlas/gallery/featuregrid/TimelineScrubHandle.kt');
  assert.match(handle, /private val TrackTouchWidth = 28\.dp\n/);
  assert.match(handle, /private val ScrubWidth = nl\.atlas\.gallery\.featuredesign\.AtlasTokens\.Spacing\.MinimumTarget/);
  assert.match(handle, /\.size\(ScrubWidth - TrackTouchWidth, ThumbHeight\)/);
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/LapisSlabJourneyTest.kt');
  assert.match(journey, /tapRightColumnTileWhileScrollerShows\(\)\n/);
});

test('the thumb touch area follows the thumb except under its own finger', () => {
  const handle = read('app/src/main/java/nl/atlas/gallery/featuregrid/TimelineScrubHandle.kt');
  assert.match(handle, /\.offset \{ IntOffset\(0, if \(hitPointerDown\) hitAnchorY else thumbY\) \}/);
  assert.match(handle, /onDown = \{ hitAnchorY = hitPlacedY; hitPointerDown = true \}/);
  assert.match(handle, /onUp = \{ hitPointerDown = false \}/);
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/LapisSlabJourneyTest.kt');
  assert.match(journey, /assertThumbHitAreaOnThumb\(compose, "while dragging from the track/);
  assert.match(journey, /assertThumbHitAreaOnThumb\(compose, "after a drag from the thumb"\)/);
});
