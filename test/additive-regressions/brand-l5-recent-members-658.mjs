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

test('L5 keeps fenced People projections above transient detail and category routes', () => {
  const host = readFileSync('app/src/main/java/nl/atlas/gallery/MainActivity.kt', 'utf8');
  const app = host.slice(host.indexOf('private fun AtlasAppState.AtlasApp('));
  const landing = app.indexOf('tab == 1 && collectionsLandingOpen -> {');
  const projection = app.indexOf('val collectionCards = rememberAsyncReviewedPeopleCards(');
  const native = app.indexOf('var nativeProjection by remember');
  const firstEarlyReturn = app.indexOf('if (access && !publishedGallery.showable(grants))');
  assert.ok(projection >= 0 && native >= 0 && projection < firstEarlyReturn && native < firstEarlyReturn);
  assert.ok(firstEarlyReturn < landing);
  assert.match(app, /val collectionsGrant = currentCollectionsGrant\(publishedGallery, grants, awaitingScopedRefresh\)/);
  // The People tab shares this already grant-fenced projection; it must never activate without a current grant.
  assert.match(app, /val collectionProjectionActive = \(collectionsLandingOpen \|\| collectionsVisited \|\| tab == 2\) && collectionsGrant != null/);
  assert.match(app, /rememberAsyncReviewedPeopleCards\(\s*media, people, collectionsGrant\.orEmpty\(\),\s*active = collectionProjectionActive,\s*collectionHiddenAlbums = hiddenAlbums\)/);
  assert.match(app, /val grant = collectionsGrant \?: return@LaunchedEffect/);
  assert.match(app, /active = collectionProjectionActive/);
  assert.match(app, /if \(!collectionProjectionActive\) return@LaunchedEffect/);
});
