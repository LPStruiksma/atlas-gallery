import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (p) => readFileSync(new URL(`../../app/src/main/java/nl/atlas/gallery/${p}`, import.meta.url), 'utf8');

test('#1854 Delete folder only ever asks Android to Trash the planned set', () => {
  const flow = read('featureorganization/FolderTrashFlow.kt');
  const runner = read('featureorganization/FolderTrashRunner.kt');
  assert.match(runner, /planAlbumTrash\(scope\(folder\), records, TrashPlan\.MAX_BATCH\)/);
  assert.match(flow, /MediaStore\.createTrashRequest\(context\.contentResolver,\s*plan\.uris\.map\(Uri::parse\), true\)/);
  for (const source of [flow, runner]) {
    assert.doesNotMatch(source, /createDeleteRequest|\.delete\(|chunked|AlertDialog/);
  }
  assert.match(read('PhotosHeader.kt'), /if \(canDeleteFolder\) add\(AtlasHeaderMenuItem\("Delete folder"/);
});
