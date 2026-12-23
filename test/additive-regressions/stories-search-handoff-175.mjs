// FIND-6 (#804): Stories searches its own stories; Whole library is a step to the blank Search tab.
// Source contract only: StoriesSearchInTheAppJvmTest and StoriesSearchJourneyTest run it.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const base = 'app/src/main/java/nl/atlas/gallery/';
const stories = readFileSync(base + 'featurestories/AtlasStoriesScreen.kt', 'utf8');
const host = readFileSync(base + 'MainActivity.kt', 'utf8');

// Only the current, still allowed cards are searched, by title and caption; a new grant or library ends the words.
assert.match(stories, /var searchText by remember\(currentGrantEpoch, currentCatalogRevision\) \{ mutableStateOf\(""\) \}/);
assert.match(stories, /scopedNamedMatches\(\s*currentStoryCardsOrEmpty\(deck, currentGrantEpoch, currentCatalogRevision\), searchText\s*\) \{ it\.title \+ " " \+ it\.caption \}/);
// Leaving drops the words and any story that plays or waits to come back, before the host moves on.
assert.match(stories, /if \(scope == AtlasSearchScope\.LIBRARY && onSearchWholeLibrary != null\) \{\s*searchText = ""\s*playback\.close\(\)\s*onSearchWholeLibrary\(\)/);
// The Search tab opens blank, also after an earlier search there, and Back can return to Stories.
const handoff = host.slice(host.indexOf('AtlasStoriesScreen(\n'))
  .match(/onSearchWholeLibrary = \{([\s\S]*?)\n {28}\},/)[1];
for (const step of [/vm\.jumpNav\(\)/, /storiesOpen = false/, /overviewQuery = ""/,
  /searchSession = searchSession\.copy\(facets = LocalSearchFacets\(\)\)/, /tab = 3/]) assert.match(handoff, step);
console.log('FIND-6 Stories search contract passed');
