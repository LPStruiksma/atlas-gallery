import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const main = readFileSync("app/src/main/java/nl/atlas/gallery/MainActivity.kt", "utf8");
const people = readFileSync("app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt", "utf8");
const membership = readFileSync("app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleAlbumChipMembership.kt", "utf8");

// The three in-screen surfaces must share the same existing chip renderer and
// source-bounded search engine; merely showing chip UI is not enough.
assert.match(main, /val scopedActive = \(overviewQuery\.isNotBlank\(\) \|\| overviewFacets\.hasScopedChips\(\)\)/);
assert.match(main, /scopedMediaMatches\(overviewBase, sorted, people, overviewQuery,[\s\S]*?facets = overviewFacets\)/);
assert.match(main, /ScopedMediaSearchSnapshot\(overviewBase, sorted, people,[\s\S]*?overviewFacets\)/);
assert.match(main, /currentScopedMediaSearchOrNull\(scopedResult,[\s\S]*?overviewFacets\)/);
assert.match(main, /rememberScopedFacetSuggestions\([\s\S]*?overviewBase\.takeIf/);
assert.match(main, /ScopedFacetPanel\([\s\S]*?overviewFacets\.withSuggestion\(source\)/);
// A text-only scoped search with no suggestions must still show its fixed scope chip.
assert.match(main, /overviewFacets\.hasScopedChips\(\) \|\| scopedSuggestions\.isNotEmpty\(\) \|\| overviewQuery\.isNotBlank\(\)/);
assert.match(main, /onClosed = \{ overviewFacets = LocalSearchFacets\(\) \}/);
assert.match(people, /ScopedFacetPanel\(scopedChips, emptyList\(\), albumSuggestions/);
assert.match(membership, /SearchAlbumLocation\(item\.volumeName, item\.relativePath\) in chosen/);
assert.match(people, /peopleAlbumChipMembership\(importedPhotoRows, nativePhotoRows,/);
assert.match(people, /val albumMembership = remember\(importedPhotoRows, nativePhotoRows, scopedChips\)/);
assert.match(people, /is PeopleGridTile\.Imported -> tile\.profile\.personId in albumMembership\.first/);
assert.match(people, /is PeopleGridTile\.Native -> tile\.tile\.person in albumMembership\.second/);
assert.match(people, /nameMatches && albumMatches/);
assert.match(people, /onClosed = \{ scopedChips = LocalSearchFacets\(\) \}/);
// Retained query/chips must reopen the search bar on rotation, not hide active filters.
const sharedSearch = readFileSync("app/src/main/java/nl/atlas/gallery/featuresearch/AtlasSearch.kt", "utf8");
assert.match(sharedSearch, /remember \{ mutableStateOf\(initialExpanded \|\| isSearchActive\) \}/);
assert.match(sharedSearch, /LaunchedEffect\(isSearchActive\) \{\s*if \(isSearchActive\) expanded = true/);
assert.match(main, /isSearchActive = overviewQuery\.isNotBlank\(\) \|\| overviewFacets\.hasScopedChips\(\)/);
assert.match(people, /isSearchActive = searchText\.isNotBlank\(\) \|\| scopedChips\.hasScopedChips\(\)/);
console.log("FIND-COMBO-3 source-bound chip integration contracts present.");

// Fixed-scope context must be explicit, not an unlabelled generic chip tray.
const panel = readFileSync("app/src/main/java/nl/atlas/gallery/featuresearch/ScopedFacetSearch.kt", "utf8");
assert.ok(panel.includes("Inside $scopeLabel, also matching"));
assert.ok(main.includes("scopeLabel = when {"));
assert.match(people, /scopeLabel = "People"/);
// A plain People name query must still show the non-removable People scope chip,
// even before album suggestions exist or optional album chips are selected.
assert.match(people, /scopedChips\.hasScopedChips\(\) \|\| albumSuggestions\.isNotEmpty\(\) \|\| searchText\.isNotBlank\(\)/);

// The current screen is a permanent, non-removable scope token, independent
// of selected optional chips. Removable chips retain their existing action.
assert.match(panel, /scopeLabel != null \|\| chips\.isNotEmpty\(\)/);
assert.match(panel, /testTag\("atlas-scoped-fixed-chip"\)/);
assert.match(panel, /enabled = false/);
assert.match(panel, /testTag\("atlas-scoped-chip"\)/);

// Lifecycle: Back and rotation reuse in-memory entry search, while the
// saved route format excludes all typed queries and selected identities.
const navigation = readFileSync("app/src/main/java/nl/atlas/gallery/NavPageState.kt", "utf8");
const store = readFileSync("app/src/main/java/nl/atlas/gallery/ScopedSearchEntryStore.kt", "utf8");
assert.match(main, /val overviewSearch = vm\.scopedSearch/);
assert.match(main, /overviewSearch\.entry\(currentOverviewEntry, searchGrant\)/);
assert.match(main, /LaunchedEffect\(searchGrant\) \{ overviewSearch\.onGrant\(searchGrant\) \}/);
assert.doesNotMatch(main, /LaunchedEffect\(overviewRoute, searchGrant\)/);
assert.match(people, /val searchState = rememberPeopleScopedSearch\(currentPermissionEpoch\)/);
assert.match(store, /HashMap<Any, ScopedSearchEntryState>/);
assert.match(store, /route\.scopedSearchKey/);
assert.match(store, /fun onGrant\(grant: String\?\)/);
assert.match(navigation, /fun encode\(\): List<String> = listOf\(/);
assert.doesNotMatch(navigation, /overviewQuery|scopedChips|searchText/);


// A fresh navigation entry must not inherit the parent's transient search
// identity. In-place edits retain it and Back returns the earlier entry.
assert.match(navigation, /fun GalleryNavigation\.pushCopy\(\): GalleryNavigation =[\s\S]*?state\.copy\(scopedSearchKey = Any\(\)\)/);
assert.match(navigation, /if \(draft\.page\(true\) == top\.page\(true\)\) return editCurrent \{ draft \}/);
assert.match(navigation, /GalleryNavigation\(pages \+ navRoute\(draft\.copy\(scopedSearchKey = Any\(\)\), nested = true\)\)/);
assert.match(navigation, /if \(below >= 0\) return GalleryNavigation\(pages\.take\(below \+ 1\)\)/);
assert.match(navigation, /internal fun GalleryNavigation\.popped\(\): GalleryNavigation\?/);
assert.match(store, /if \(grant != grantKey\) \{\s*entries\.clear\(\)/);
assert.match(store, /if \(epoch != grant\) \{\s*state\.query\.value = ""\s*state\.facets\.value = LocalSearchFacets\(\)/);
