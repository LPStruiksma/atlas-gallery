import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = path => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + path, import.meta.url), 'utf8');
test('COPY-1 records distinct failed operations and preserves unexpected exception detail', () => {
  const copy = read('featureorganization/MediaStoreAlbumTransfer.kt');
  const plan = read('featureorganization/AlbumTransferPlan.kt');
  const activity = read('MainActivity.kt');
  for (const reason of ['Copy insert: provider returned null', 'Copy input: provider returned null stream', 'Copy output: provider returned null stream', 'Copy bytes: copied=', 'Copy publish: updated=']) assert.ok(copy.includes(reason), reason);
  for (const reason of ['Copy date: provider did not return pending destination path', 'Copy date: setting pending destination modified time failed']) assert.ok(plan.includes(reason), reason);
  assert.ok(copy.includes('albumCopyModifiedTimeFailure(path, millis)'));
  assert.ok(copy.includes('return failedCopy(checkNotNull(failure.failureReason))'));
  assert.ok(copy.includes('Log.w("ATLAS_TRANSFER", reason)'));
  assert.ok(copy.includes('if (!published) withContext(NonCancellable)'));
  const step = activity.slice(activity.indexOf('suspend fun runAlbumTransfer('), activity.indexOf('fun finishAlbumTransfer('));
  assert.ok(step.includes('Log.w(TRANSFER_LOG, "step failed ${plan.mode.name}", failure)'));
  assert.ok(step.includes('throw cancel'));
});
