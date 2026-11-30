import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

test('L5 selects dated direct members, distinguishes album collisions and keeps category order', () => {
  const host = readFileSync('app/src/main/java/nl/atlas/gallery/MainActivity.kt', 'utf8');
  const landing = host.slice(host.indexOf('tab == 1 && collectionsLandingOpen -> {'),
    host.indexOf('tab == 1 -> Column', host.indexOf('tab == 1 && collectionsLandingOpen -> {')));
  assert.match(landing, /recentCollectionMembers\(albums, 2\)/);
  assert.match(landing, /recentCollectionMembers\(importedMembers \+ nativeMembers, 4\)/);
  assert.match(landing, /row\.locationLabel/);
  assert.match(host, /AtlasAlbumsScreen\([\s\S]*?albums = albums,/);
  assert.doesNotMatch(landing, /(?:albums|reviewedRows\.orEmpty\(\)|nativeRows\.orEmpty\(\))\.take\(2\)/);
});
