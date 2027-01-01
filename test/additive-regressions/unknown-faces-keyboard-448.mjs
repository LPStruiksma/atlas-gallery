// #448: the keyboard inset is applied once. Inside MainActivity's scaffold the
// tab pill's bottom padding is already applied, so keyboard-aware screens use
// atlasImePadding (consume what the scaffold applied, then imePadding) instead
// of stacking the full IME inset on top of it (a 350 px dead band on the S24+).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';

const read = (path) => readFileSync(new URL('../../' + path, import.meta.url), 'utf8');
const src = 'app/src/main/java/nl/atlas/gallery/';
const insetsPath = src + 'featuredesign/AtlasImeInsets.kt';

test('atlasImePadding consumes the scaffold bottom padding before the IME inset', () => {
  assert.ok(existsSync(new URL('../../' + insetsPath, import.meta.url)), insetsPath);
  const insets = read(insetsPath);
  assert.match(insets, /val LocalAtlasScaffoldBottomPadding = compositionLocalOf \{ 0\.dp \}/);
  assert.match(insets,
    /consumeWindowInsets\(PaddingValues\(bottom = appliedBottom\)\)\.imePadding\(\)/);
});

test('MainActivity provides exactly the bottom padding its content Column applies', () => {
  const activity = read(src + 'MainActivity.kt');
  assert.match(activity,
    /val appliedBottom = if \(drawUnderBar\) 0\.dp else insets\.calculateBottomPadding\(\)/);
  assert.match(activity, /LocalAtlasScaffoldBottomPadding provides appliedBottom/);
  assert.match(activity, /bottom = appliedBottom\)\)/);
  // Search content sits in the same Column and had the same stacking.
  assert.match(activity, /Modifier\.padding\(top = 12\.dp\)\.atlasImePadding\(\)/);
  assert.doesNotMatch(activity, /\.imePadding\(\)/);
});

test('Unknown faces list uses atlasImePadding, keeps 16 dp under Create, compacts its header', () => {
  const screen = read(src + 'featurepeopleui/UnknownFacesReviewScreen.kt');
  assert.match(screen, /fillMaxSize\(\)\.atlasImePadding\(\)/);
  assert.doesNotMatch(screen, /\.imePadding\(\)/);
  assert.match(screen, /NAME_FORM_KEYBOARD_MARGIN = 16\.dp/);
  assert.match(screen, /nameFormView\.bringIntoView\(Rect\(/);
  // #1890 (Lukas 2026-12-11): with the keyboard form needing the room, the faces header
  // is an ordinary list item, pinned (stickyHeader) only otherwise.
  assert.match(screen, /val faces = @Composable \{\s*key\(selectionScope\) \{\s*UnknownGroupHeader\(group, clearFaces\(group\), clusterFacePreview, compact = false\) \{[^}]*\}\s*\}\s*\}\s*if \(compactHeader\) \{/);
  assert.match(screen, /if \(compactHeader\) \{[^{}]*?item\("faces \$place"\) \{ faces\(\) \}\s*\} else \{\s*stickyHeader\("faces \$place"\) \{\s*Box\([^\n]*\) \{ faces\(\) \}/);
  assert.match(screen, /stickyHeaderPx = \{ if \(compactHeader\) 0 else stickyHeaderPx\.intValue \}/);
  assert.match(screen, /derivedStateOf \{[\s\S]*?reviewImeInsets\.getBottom\(reviewDensity\) > 0/);
  // The request keeps the field below the sticky header, which it measures.
  assert.match(screen, /onSizeChanged \{ stickyHeaderPx\.intValue = it\.height \}/);
  assert.match(screen, /else -> minOf\(0f, nameFieldTop - headerPx\)/);
  // Without a pinned header it asks from the field itself; with room for the whole form, from "Who is this?".
  assert.match(screen, /val top = when \{\s*headerPx <= 0 -> nameFieldTop\s*headerPx \+ nameFormSize\.height \+ margin <= listPx\(\) -> -headerPx\.toFloat\(\)/);
  // It never asks for more than the list shows: then the field itself would be cut off.
  assert.match(screen, /minOf\(nameFormSize\.height \+ margin, top \+ listPx\(\)\)/);
});

test('AI Edit is a full-screen route whose safeDrawing already consumes the IME', () => {
  const aiEdit = read(src + 'featureaiedit/ui/AiEditScreen.kt');
  assert.match(aiEdit, /\.windowInsetsPadding\(WindowInsets\.safeDrawing\)/);
  assert.doesNotMatch(aiEdit, /\.imePadding\(\)/);
});

test('real-Activity keyboard evidence is declared and measured', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  assert.match(journey, /createAndroidComposeRule<MainActivity>\(\)/);
  assert.match(journey, /KeyboardRule\(TestKeyboard\.Fixed\)/);
  assert.match(journey, /abs\(list\.bottom - keyboardTop\) <= 2f/);
  const declared = read('scripts/ui-evidence.d/448-unknown-faces-keyboard.txt')
    .split('\n').filter((line) => line && !line.startsWith('#'));
  for (const state of ['a-closed', 'b-opening', 'c-open-empty', 'd-open-typed',
    'e-landscape', 'f-font130']) {
    for (const theme of ['light', 'dark']) {
      assert.ok(declared.includes(`unknown-ime-448-${state}-${theme}`), `${state} ${theme}`);
    }
  }
});

test('real-Activity evidence exercises an eligible suggestion and duplicate-name actions', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  assert.match(journey, /fun eligibleSuggestionAndDuplicateNameStayAboveKeyboard\(/);
  assert.match(journey, /store\.completeEmbeddings\(/);
  assert.match(journey, /PeopleReviewAction\.NameCluster\(/);
  assert.match(journey, /group\.suggestion\?\.person == person/);
  assert.match(journey, /hasText\("Looks like someone you know\?"\)/);
  assert.match(journey, /hasText\("Create another \$SUGGESTED_NAME"\)/);
  assert.match(journey, /Back dismisses keyboard, not group/);
  const declared = read('scripts/ui-evidence.d/448-unknown-faces-keyboard.txt')
    .split('\n').filter((line) => line && !line.startsWith('#'));
  for (const state of ['g-open-suggestion', 'h-open-duplicate']) {
    for (const theme of ['light', 'dark']) {
      assert.ok(declared.includes(`unknown-ime-448-${state}-${theme}`), `${state} ${theme}`);
    }
  }
});

test('opening evidence fails closed and interactive controls have measured target sizes', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  const opening = journey.slice(journey.indexOf('private fun captureOpening'), journey.indexOf('private fun focusNameField'));
  assert.match(opening, /WindowInsetsAnimation\.Callback/);
  assert.match(opening, /ready\.await\(15, java\.util\.concurrent\.TimeUnit\.SECONDS\)/);
  assert.doesNotMatch(opening, /runCatching/);
  assert.match(opening, /takeScreenshot\(\)/);
  assert.match(opening, /after in intermediate && after >= before/);
  assert.match(journey, /private fun assertMinimumTarget/);
  assert.match(journey, /48 \* compose\.activity\.resources\.displayMetrics\.density/);
  assert.match(journey, /assertMinimumTarget\(createMatcher\)/);
});

test('two same-name synthetic albums exercise both duplicate actions', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  const screen = read(src + 'featurepeopleui/UnknownFacesReviewScreen.kt');
  assert.match(journey, /PHOTOS \+ 2/);
  assert.match(journey, /state\.names\.values\.count \{ it == SUGGESTED_NAME \} == 2/);
  assert.match(journey, /for \(index in 1\.\.2\)/);
  assert.match(journey, /assertMinimumTarget\(add\)/);
  assert.match(screen, /duplicates\.take\(5\)\.forEachIndexed/);
  assert.match(screen, /Include eligible suggestions in the same keyboard-aware bring-into-view region/);
});

// Actual hit bounds, not the painted Material button size, are the 48dp contract.
test('keyboard proof measures actual touch bounds and preserves the exact viewport gate', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  assert.match(journey, /val touch = node\.touchBoundsInRoot/);
  assert.match(journey, /touch\.width >= minPx - 1f && touch\.height >= minPx - 1f/);
  assert.match(journey, /abs\(list\.bottom - keyboardTop\) <= 2f/);
  assert.match(journey, /viewportDiagnostics\(\)/);
});

test('#1057 compares normal and suggestion IME geometry without replacing acceptance gates', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  for (const signal of ['before-focus', 'after-focus', 'after-opening-frame',
    'after-keyboard-and-product-settle', 'physicalImeTop', 'TYPE_INPUT_METHOD',
    'getBoundsInScreen', 'getLocationOnScreen', 'getLocationInWindow',
    'getGlobalVisibleRect', 'softInputMode', 'rawIme', 'navInset',
    'unclippedWindow', 'visibleWindow', 'atlas-unknown-group-header-compact',
    'atlas-group-create-person']) assert.ok(journey.includes(signal), signal);
  assert.match(journey, /captureOpening\(theme\)/);
  assert.match(journey, /focusNameField\("\$theme g-open-suggestion"\)/);
  assert.match(journey, /observeDisplacement\("\$theme g-open-suggestion", "after-keyboard-and-product-settle"\)/);
  assert.match(journey, /observeDisplacement\("\$theme c-open-empty", "after-keyboard-and-product-settle"\)/);
  assert.match(journey, /abs\(list\.bottom - keyboardTop\) <= 2f/);
  assert.match(journey, /touch\.width >= minPx - 1f && touch\.height >= minPx - 1f/);
});

test('real-Activity keyboard journeys enter People through the current Collections navigation', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  assert.match(journey, /private fun openPeople\(\) \{\s*compose\.openPeopleSection\(\)\s*awaitTag\("atlas-people-home"\)/);
  assert.doesNotMatch(journey, /"atlas-nav-people"/);
});

test('openReview reuses the People home route instead of reopening Collections', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  const openReview = journey.slice(journey.indexOf('private fun openReview()'),
    journey.indexOf('private fun headerBounds()'));
  // #1834: an active review is reused before any navigation; People is entered
  // only while the People home is absent and the review is still not active.
  assert.match(openReview,
    /if \(!compose\.exists\(hasTestTag\("atlas-people-home"\), useUnmergedTree = true\)\) \{[\s\S]*?if \(!reviewActive\(\)\) openPeople\(\)/);
  assert.ok(openReview.indexOf('if (reviewActive())') < openReview.indexOf('openPeople()'));
});

test('eligible suggestion compacts the sticky header before obscuring the title', () => {
  const screen = read(src + 'featurepeopleui/UnknownFacesReviewScreen.kt');
  assert.match(screen, /val hasEligibleSuggestion = visiblePeople\?\.let/);
  assert.match(screen, /eligibleScoredGroupSuggestions\(/);
  assert.match(screen, /remember\(reviewDensity, hasEligibleSuggestion\)/);
  assert.match(screen, /listHeightPx < with\(reviewDensity\) \{ COMPACT_HEADER_BELOW\.roundToPx\(\) \} \|\|[\s\S]*?hasEligibleSuggestion/);
  assert.match(screen, / members\.take\(6\)\.forEachIndexed/);
  assert.match(screen, /screenWidthDp < 420\) 32\.dp else 44\.dp/);
});

// #1536: a physically offset ViewRoot is not equivalent to consuming the IME;
// the People review must explicitly disable Android's implicit adjustPan.
test('People review uses scoped resize for oversized suggestion bringIntoView', () => {
  const route = read(src + 'PeopleDiscoveryHost.kt');
  const body = route.slice(route.indexOf('internal fun PeopleReviewRoute('),
    route.indexOf('internal fun sampleVisualVideo('));
  assert.match(body, /SOFT_INPUT_ADJUST_RESIZE/);
  assert.match(body, /SOFT_INPUT_MASK_ADJUST\.inv\(\)/);
  assert.match(body, /DisposableEffect\(reviewWindow\)/);
  assert.match(body, /onDispose \{ reviewWindow\.restoreSoftInputMode\(previous\) \}/);
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  assert.match(journey, /softInputMode/);
  assert.match(journey, /abs\(list\.bottom - keyboardTop\) <= 2f/);
});

// #1577: the long suggestion must not make the keyboard form taller than its viewport.
test('long suggestion labels remain bounded while Add and Not stay reachable', () => {
  const screen = read(src + 'featurepeopleui/UnknownFacesReviewScreen.kt');
  const suggestion = screen.slice(screen.indexOf('suggestions.forEach { album ->'),
    screen.indexOf('\n        }', screen.indexOf('suggestions.forEach { album ->')));
  assert.match(suggestion, /Text\(album\.name,[\s\S]*?maxLines = 2,[\s\S]*?overflow = TextOverflow\.Ellipsis/);
  assert.match(suggestion, /Text\("Not \$\{album\.name\}",[\s\S]*?maxLines = 1,[\s\S]*?overflow = TextOverflow\.Ellipsis/);
  assert.match(suggestion, /widthIn\(max = 120\.dp\)/);
  assert.match(suggestion, /Text\("Add"\)/);
  assert.match(suggestion, /RejectSuggestion\(group\.id, album\.person\)/);
});


test('#1834 openReview reuses an active review before any navigation and retains failure context', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  const route = journey.slice(journey.indexOf('private fun openReview()'),
    journey.indexOf('private fun headerBounds()'));
  assert.match(route, /if \(reviewActive\(\)\) \{\s*steady\(\)\s*return/);
  assert.ok(route.indexOf('if (reviewActive())') < route.indexOf('openPeople()'),
    'review route must be checked before invoking the Collections navigation helper');
  assert.match(route, /compose\.awaitThat\("Unknown review or actionable People entry"\)/);
  assert.match(route, /if \(!reviewActive\(\)\) openPeople\(\)/);
  assert.match(route, /if \(!reviewActive\(\)\) \{[\s\S]*?compose\.tap\(tile\)/);
  assert.match(route, /compose\.tap\(tile\) \{ reviewActive\(\) \}/);
  assert.match(route, /val tile = unknownEntry\(\)/);
  assert.match(journey, /hasTestTag\("atlas-people-review"\) and hasClickAction\(\)/);
  // #1646: an "Add name" row opens its own group's page, so it is no way into the review.
  assert.doesNotMatch(journey, /hasTestTag\("atlas-people-unnamed"\) and hasClickAction\(\)/);
  assert.doesNotMatch(route, /hideKeyboard|sendKeyDownUpSync|performClick/);
  assert.match(route, /reviewRouteDiagnostics\(\)/);
  assert.match(route, /failure\.stackTraceToString\(\)/);
  assert.match(journey, /compose\.onRoot\(useUnmergedTree = true\)\.printToString\(\)/);

});

// #1834 (run 48825918436): in landscape the system pans the window (decor at y=-87), so the
// keyboard top must be compared with node bounds in the same (Compose window) space. The
// physical ±2 px invariant itself is unchanged.
test('keyboard contract maps the keyboard top into Compose window coordinates', () => {
  const journey = read('app/src/androidTest/java/nl/atlas/gallery/UnknownFacesKeyboardInsetsTest.kt');
  const kit = read('app/src/androidTest/java/nl/atlas/gallery/testkit/Keyboard.kt');
  assert.match(journey, /decorView\.getLocationInWindow\(it\)/);
  assert.match(journey, /val keyboardTop = windowHeight - keyboard \+ windowOffset/);
  assert.match(journey, /abs\(list\.bottom - keyboardTop\) <= 2f/);
  assert.match(journey, /assertAboveKeyboard\(createMatcher, clearance, windowOffsetPx = windowOffset\)/);
  assert.match(kit, /windowOffsetPx: Int = 0/);
  assert.match(kit, /val keyboardTop = windowHeight - keyboard \+ windowOffsetPx/);
});
