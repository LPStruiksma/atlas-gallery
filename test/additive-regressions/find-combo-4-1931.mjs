import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// FIND-COMBO-4 (#1931) fails on the pre-feature source: recents keep
// Together/Either, and global Search's date chip leads the chip row.
const dir = 'app/src/main/java/nl/atlas/gallery/featuresearch/';
const history = readFileSync(dir + 'SearchHistory.kt', 'utf8');
const controls = readFileSync(dir + 'LocalSearchControls.kt', 'utf8');
assert.match(history, /val peopleMode: SearchPeopleMode = SearchPeopleMode\.TOGETHER/);
assert.match(history, /"either" -> SearchPeopleMode\.EITHER/);
assert.match(controls, /fun replayRecentSearch\(/);
assert.match(controls, /val next = replayRecentSearch\(filters, entry\)/);
const row = controls.indexOf('state = chipRow');
assert.ok(row > 0, 'global chip row has its own scroll state');
assert.ok(controls.indexOf('atlas-search-date-chip', row) < controls.indexOf('atlas-search-person-chip', row),
  'date chip is the first item of the chip row');
