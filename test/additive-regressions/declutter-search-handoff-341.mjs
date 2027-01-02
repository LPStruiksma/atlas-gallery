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
assert.match(declutter, /if \(scope == AtlasSearchScope\.LIBRARY\)[\s\S]*?requestLeave\(wholeLibrary = true\)/,
  'library choice uses the same discard guard as Back');
assert.match(declutter, /fun requestLeave\(wholeLibrary: Boolean = false\)[\s\S]*?if \(pendingCount > 0\) confirmingLeave = wholeLibrary[\s\S]*?else if \(wholeLibrary\) searchWholeLibrary\(\)/);
assert.match(declutter, /val searchWholeLibrary = \{[\s\S]*?onSearchWholeLibrary\(\)\s*\}/);
// ONE-14C (#1900): the shared AtlasConfirm (its Cancel lives there).
assert.match(declutter, /AtlasConfirm\([\s\S]*?"Discard your choices\?"[\s\S]*?set-aside choices will be lost\.[\s\S]*?actionLabel = "Discard"[\s\S]*?cancelTag = "atlas-declutter-leave-stay"/);
assert.doesNotMatch(declutter.slice(declutter.indexOf('fun requestLeave'), declutter.indexOf('LaunchedEffect(completedBatch)')),
  /onTrashRequest|session\s*=/, 'leaving must never submit Trash or edit the session');
assert.match(declutter, /suggestionsTool = if \(reviewing\) null else[\s\S]*?"Show what you set aside"/,
  'frame E: search while swiping offers the staged list and never filters the deck');
assert.match(declutter, /"Nothing set aside yet"[\s\S]*?"Nothing you set aside matches"[\s\S]*?Clear the search to see all \$\{pending\.size\}/,
  'S1/S2 copy');
// #702: the non-scrolling sibling reserves the actual measured action height.
const reviewLayout = declutter.slice(
  declutter.indexOf('if (reviewing) {', declutter.indexOf('AtlasGalleryHeader(')),
  declutter.indexOf('} else if (current == null')
);
assert.match(reviewLayout,
  /Column\(Modifier\.weight\(1f\)\.fillMaxWidth\(\)[\s\S]*?\.onGloballyPositioned[\s\S]*?\.padding\(bottom = 24\.dp \+ viewportObscuredDp\)\)/,
  'review viewport reserves the measured physical keyboard overlap and 24dp clearance (#1318)');
assert.match(reviewLayout, /keyboardObscuredPx\(\s*host\.topOnScreen \+ viewportBottomInHostPx, host\.imeTopOnScreen\)/,
  'counted Delete clearance uses measured screen overlap rather than double-counted inset');
assert.match(reviewLayout, /LazyColumn\(\s*Modifier\.weight\(1f\)\.fillMaxWidth\(\)/);
assert.match(reviewLayout, /item\s*\{\s*Text\("\$pendingCount set aside"/);
assert.match(reviewLayout, /itemsIndexed\(visiblePending,\s*key = \{ _, media -> media\.uri \}/);
assert.match(reviewLayout, /Modifier\.fillMaxWidth\(\)\.heightIn\(min = 56\.dp\)[\s\S]*?testTag\("atlas-declutter-trash"\)/);
assert.match(reviewLayout, /TextButton\(onClick = \{ reviewing = false \}, enabled = !verifying\)/);
assert.match(declutter, /onSearchWholeLibrary: \(\) -> Unit/,
  'Declutter needs a dedicated host callback');
assert.match(host, /DeclutterRouteBody\([\s\S]*?onSearchWholeLibrary = \{[\s\S]*?closeDeclutter\(\)[\s\S]*?tab = 3/,
  'whole-library escape must close Declutter and route to the Search tab');
assert.match(declutter, /onTrashRequest\(batch\)/,
  'search must not replace the staged selection used for explicit Trash approval');
assert.match(declutter, /pending\.take\(maxTrashBatch\)/,
  '200-item round comes from the full staged selection, not filtered matches');
assert.match(declutter, /testTag\("atlas-declutter-verifying"\)/);
assert.match(declutter, /validationError != null[\s\S]*?testTag\("atlas-declutter-validation-error"\)/,
  'stale-row refusal remains visible beyond the transient Toast');
assert.match(host, /declutterTrashError = reason[\s\S]*?Log\.w\("ATLAS_DECLUTTER", reason\)/,
  'stale metadata rejection records the exact reason for diagnostics');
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
