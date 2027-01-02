// FIND-1 (#180): every page's search looks for the described scene through the one scene search of
// #2098, over the page's own photos only, on the Search key and never while typing.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = name => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + name, import.meta.url), 'utf8');
const main = read('MainActivity.kt');
const page = read('PageScenes.kt');
const overview = read('OverviewSearchHost.kt');
const person = read('PersonPageRoute.kt');
const stories = read('featurestories/StorySearch.kt');
const storiesPage = read('featurestories/AtlasStoriesScreen.kt');
const state = read('featuresearch/ScopedSearchState.kt');

test('FIND-1 all pages share one scene search', () => {
  for (const [name, source] of Object.entries({ overview, person, stories })) {
    assert.match(source, /rememberPageScenes\(/, name);
    assert.doesNotMatch(source, /SceneSearchEffects\(/, `${name} asks through PageScenes`);
  }
  assert.equal(page.match(/SceneSearchEffects\(host/g)?.length, 1);
});

test('FIND-1 a page looks through its own photos', () => {
  assert.match(page, /media = photos\.orEmpty\(\)/);
  assert.match(overview, /rememberPageScenes\(search, base, words,/, 'the page, not the library');
  assert.match(stories, /storyPhotos\(deck, library\)/, 'only what the stories show');
});

test('FIND-1 only the Search key asks', () => {
  assert.match(page, /if \(search\.submits == 0\) return null/);
  assert.match(state, /var submitted: SubmittedSearch\? by mutableStateOf\(null\)\n\s*private set/);
  for (const [name, source] of Object.entries({ main, person, storiesPage })) {
    const submit = source.match(/onSubmitted = \{[\s\S]{0,80}?\.submit\([\w.]*\)/);
    assert.ok(submit, `${name} submits on the Search key`);
  }
});

test('FIND-1 best first is no date order, so it has no date headers', () => {
  // What the page then shows is PageSearchScenesJvmTest's; here: every layout is told the same order.
  assert.match(main, /order = pageSearch\.sortOf\(sort\)\) \{ batchSelection \}/);
  assert.match(main, /val pageOrder = pictures\.order\n/);
  assert.match(main, /sort = pageOrder\?\.timelineSort\(\) \?: TimelineSort\.RANDOM/);
  assert.match(main, /mediaSort = pageOrder,/);
  assert.match(main, /dateMillisOf = pageOrder\?\.dateMillisOf\(\)/);
});
