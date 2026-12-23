// FIND-6 (#804): Stories searches its own stories; Whole library is a step to the blank Search tab.
// Source contract only: StoriesSearchInTheAppJvmTest and StoriesSearchJourneyTest run it.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const base = 'app/src/main/java/nl/atlas/gallery/';
const stories = readFileSync(base + 'featurestories/AtlasStoriesScreen.kt', 'utf8');
const host = readFileSync(base + 'MainActivity.kt', 'utf8');

// Only the current, still allowed cards are searched, by title and caption, and after the Search key by the scenes in them (#180).
// The host keeps the words with the page, and another photo grant ends them (#1920).
assert.match(stories, /var searchText by search\.queryState\s+val allCards = currentStoryCardsOrEmpty\(deck, currentGrantEpoch, currentCatalogRevision\)/);
assert.match(stories, /val titled = scopedNamedMatches\(allCards, searchText\) \{ it\.title \+ " " \+ it\.caption \}/);
assert.match(stories, /storyMatches\(allCards, titled, tiles, bestFirst\)/);
// Leaving drops the words and any story that plays or waits to come back, before the host moves on.
assert.match(stories, /if \(scope == AtlasSearchScope\.LIBRARY && onSearchWholeLibrary != null\) \{\s*searchText = ""\s*playback\.close\(\)\s*onSearchWholeLibrary\(\)/);
// The Search tab opens blank, also after an earlier search there, and Back can return to Stories.
const handoff = host.slice(host.indexOf('AtlasStoriesScreen(\n'))
  .match(/onSearchWholeLibrary = \{([\s\S]*?)\n {28}\},/)[1];
for (const step of [/vm\.jumpNav\(\)/, /storiesOpen = false/, /overviewSearch\.query = ""/,
  /searchTab\.change\(LocalSearchFacets\(\)\)/, /tab = 3/]) assert.match(handoff, step);
console.log('FIND-6 Stories search contract passed');
