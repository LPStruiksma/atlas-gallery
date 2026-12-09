import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// FIND-5: source-level behavior contract; Android interactions and device insets
// require separate exact-head rendered and hardware evidence.
const root = 'app/src/main/java/nl/atlas/gallery/';
const declutter = readFileSync(root + 'DeclutterScreen.kt', 'utf8');
const host = readFileSync(root + 'MainActivity.kt', 'utf8');

assert.match(declutter, /scopedNamedMatches\(pending, searchText\)\s*\{ it\.name \+ " " \+ it\.album \}/,
  'query must filter only the staged pending list, not the full deck');
assert.match(declutter, /actions = \{\s*AtlasSearch\([\s\S]*?initialScope = AtlasSearchScope\.THIS_SCREEN[\s\S]*?onScopeChange\s*=\s*\{\s*scope\s*->/);
assert.match(declutter, /if \(scope == AtlasSearchScope\.LIBRARY\)\s*\{[\s\S]*?if \(pendingCount > 0\)\s*\{[\s\S]*?confirmingLeave = true[\s\S]*?\} else \{\s*searchWholeLibrary\(\)/,
  'only an explicit Whole library choice may leave Declutter, and staged choices ask first (frame D1)');
assert.match(declutter, /val searchWholeLibrary = \{[\s\S]*?onSearchWholeLibrary\(\)\s*\}/,
  'leaving calls the host callback only');
assert.match(declutter, /"Search whole library\?"[\s\S]*?Nothing is moved to Trash\.[\s\S]*?"Search library"[\s\S]*?"Stay"/,
  'D1 dialog names the consequence and offers Stay');
assert.doesNotMatch(declutter.slice(declutter.indexOf('val searchWholeLibrary'), declutter.indexOf('if (confirmingLeave)')),
  /onTrashRequest|session\s*=/, 'leaving must never submit Trash or edit the session');
assert.match(declutter, /suggestionsTool = if \(reviewing\) null else[\s\S]*?"Show staged files"/,
  'frame E: search while swiping offers the staged list and never filters the deck');
assert.match(declutter, /"No staged files yet"[\s\S]*?"No matching staged files"[\s\S]*?Clear the search to see all \$\{pending\.size\}/,
  'S1/S2 copy');
// #702: the review body scrolls behind a separately reserved primary action.
// This source contract fails on the original weighted list + trailing button.
const reviewLayout = declutter.slice(
  declutter.indexOf('if (reviewing) {', declutter.indexOf('AtlasGalleryHeader(')),
  declutter.indexOf('} else if (current == null)')
);
assert.match(reviewLayout,
  /Box\(Modifier\.weight\(1f\)\.fillMaxWidth\(\)[\s\S]*?\.onGloballyPositioned[\s\S]*?\.padding\(bottom = 24\.dp \+ viewportObscuredDp\)\)/,
  'review viewport must reserve 24dp clearance above the popup IME plus the part the keyboard physically covers (#1318)');
assert.match(reviewLayout, /keyboardObscuredPx\(\s*host\.topOnScreen \+ viewportBottomInHostPx, host\.imeTopOnScreen\)/,
  '#1318: Move clearance is the measured screen overlap with the keyboard, not an inset size');
assert.match(reviewLayout,
  /LazyColumn\(\s*Modifier\.fillMaxSize\(\)[\s\S]*?contentPadding = PaddingValues\(bottom = 56\.dp\)/,
  'heading, results and Return need a scrollable body with clearance for the fixed Move action');
assert.match(reviewLayout, /item\s*\{\s*Text\("Review staged files"/,
  'review heading belongs in scrollable body');
assert.match(reviewLayout, /items\(visiblePending,\s*key = \{ it\.uri \}/,
  'long filtered staging lists must remain lazy');
assert.match(reviewLayout,
  /Modifier\.align\(Alignment\.BottomCenter\)[\s\S]*?heightIn\(min = 48\.dp\)[\s\S]*?testTag\("atlas-declutter-trash"\)/,
  'Move must be anchored above the IME at >=48dp, never measured after the list');
assert.match(reviewLayout, /TextButton\(onClick = \{ reviewing = false \}\)/,
  'Return to swiping stays reachable via scrolling');

assert.match(declutter, /onSearchWholeLibrary: \(\) -> Unit/,
  'Declutter needs a dedicated host callback');
assert.match(host, /DeclutterScreen\([\s\S]*?onSearchWholeLibrary = \{[\s\S]*?closeDeclutter\(\)[\s\S]*?tab = 3/,
  'whole-library escape must close Declutter and route to the Search tab');
assert.match(declutter, /onTrashRequest\(pending\)/,
  'search must not replace the staged selection used for explicit Trash approval');
assert.match(declutter, /pending\.size <= maxTrashBatch/,
  '200-item limit must apply to the full staged selection, not filtered matches');
assert.match(declutter, /testTag\("atlas-declutter-verifying"\)/);
assert.match(declutter, /testTag\("atlas-declutter-trash"\)/);
const search = readFileSync('app/src/main/java/nl/atlas/gallery/featuresearch/AtlasSearch.kt', 'utf8');
assert.match(search, /ATLAS_SEARCH_SINGLE_ROW_BELOW_DP = 280/, 'frame L threshold');
// #1318: the host's available height is its height minus the part the
// keyboard physically covers on screen, so a resized host (nothing covered)
// and an unresized host (overlap covered) agree, and nothing counts twice.
assert.match(search, /getInsets\(WindowInsetsCompat\.Type\.ime\(\)\)/, 'single-row switch reads the host window raw IME inset');
assert.match(search, /addOnGlobalLayoutListener[\s\S]*addOnLayoutChangeListener/, 'host geometry is re-read on every host layout pass, also without a resize');
assert.match(search, /atlasSearchSingleRow\(windowHeightDp, keyboardObscuredDp\)/, 'single-row switch subtracts only the covered height');
assert.doesNotMatch(search, /WindowInsets\.ime\.getBottom/, 'Compose IME inset would double-count a resized host');
assert.match(search, /queryField\(Modifier\.width\(240\.dp\)\)\s*scopeChips\(\)\s*closeButton\(\)/,
  'frame L order: field, This screen, Whole library, Close');
console.log('FIND-5 scoped Declutter search handoff contract passed');
