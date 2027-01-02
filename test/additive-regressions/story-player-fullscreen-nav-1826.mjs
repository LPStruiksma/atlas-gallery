// #1826: a story is a full-screen place and must not inherit Collections' slab.
// Source contract for the existing Scaffold; runtime evidence is supplied separately.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/MainActivity.kt', import.meta.url), 'utf8');
const scaffold = source.slice(source.indexOf('    Scaffold(\n'), source.indexOf('    ) { insets ->', source.indexOf('    Scaffold(\n')));

test('only active Story playback hides ordinary slab navigation while retaining the selection branch', () => {
  assert.ok(scaffold.startsWith('    Scaffold(\n'), 'read the real host Scaffold');
  assert.match(scaffold, /bottomBar = \{(?:\s|\/\/[^\n]*\n)*if \(!settingsOpen && !statusOpen &&\s*!\(tab == 1 && storiesOpen && \(storyOfPersonPage\(navigation\) != null \|\|\s*storyPlayback\.resolvedOrNull\(storyDeck,\s*storyTokens\?\.grantEpoch, storyTokens\?\.catalogRevision\) != null\)\)\) \{/,
    'Only a live Story player (not its grid or after close), or the page of one person\'s Story (#586), hides the Scaffold bottomBar');
  assert.match(scaffold, /if \(photosSelection != null\) \{/,
    'the existing selection bar remains available outside Stories');
  assert.match(scaffold, /\} else if \(!\(tab == 1 && \(trashOpen && trashOwnBar \|\|\s*photoDnaOpen && !trashOpen && photoDnaPlanning\.clear\.open\)\)\) \{(?:\s|\/\/[^\n]*\n)*AtlasGalleryNavigation\(/,
    'only the own bars of Trash (#1188) and Clear all duplicates (#1198) take the ordinary slab\'s place');
});

test('story close and story viewer keep their original navigation behavior', () => {
  assert.match(source, /AtlasCollectionsSection\.STORIES -> \{ tab = 1; storiesOpen = true \}/);
  assert.match(source, /tab == 1 && storiesOpen -> \{\s*(?:\/\/[^\n]*\s*)*(?:val storyScenes = rememberStoryScenes\([^{}]*?\)\s*)?AtlasStoriesScreen\(/);
  // #586: a Story opened from a person's page goes back to that page.
  assert.match(source, /onBack = \{ if \(storyOfPersonPage\(navigation\) != null\) vm\.popNav\(\) else storiesOpen = false \}/);
  assert.match(source, /if \(target != null\) openViewer\(curationRecords, target\)/);
  // ONE-7 (#1222): Exact copies and Similar photos draw beneath the slab as well, as Clean up does.
  assert.match(source, /\(tab == 0 \|\| \(tab == 1 && !storiesOpen\)\)/,
    'Collections and its pages draw beneath the slab, the Stories grid stays above it');
});

// The player clears its position on close; the host must observe that exact
// Compose state so the regular Collections slab reappears on the Stories grid.
test('closing Story playback restores the normal navigation slab on the Stories grid', () => {
  assert.match(source, /val storyPlayback = rememberStoryPlaybackState\(storyDeck\)/);
  assert.match(scaffold, /storyPlayback\.resolvedOrNull\(storyDeck,\s*storyTokens\?\.grantEpoch, storyTokens\?\.catalogRevision\) != null/);
  assert.doesNotMatch(scaffold, /!\(tab == 1 && storiesOpen\)\)/,
    'the route may remain open after its player closes');
});
