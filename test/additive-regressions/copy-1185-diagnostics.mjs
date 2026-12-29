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
  // LIMIT-1 (#1196): a selection copies through the round store, each photo with its own whole reason.
  assert.ok(activity.includes('batchOps.transfer(plan, grants)'));
  const store = read('featureorganization/MediaStoreBatchRounds.kt');
  const apply = store.slice(store.indexOf('override suspend fun apply('), store.indexOf('private companion object'));
  assert.ok(apply.includes('MediaStoreAlbumTransfer.copy(context, step, target)'));
  assert.ok(apply.includes('Log.w(TRANSFER_LOG, "step failed COPY", failure)'));
  assert.ok(apply.includes('BatchItemResult(BatchItemState.FAILED, failure.toString())'));
  assert.ok(apply.includes('copied.failureReason'));
  assert.ok(apply.includes('throw cancel'));
  // TIDY-1C (#944): Declutter filing keeps its own step runner, outside AtlasApp.
  const runner = read('DeclutterFilingFlow.kt');
  const step = runner.slice(runner.indexOf('suspend fun runAlbumTransferSteps('), runner.indexOf('class DeclutterFilingFlow('));
  assert.ok(step.includes('Log.w(TRANSFER_LOG, "step failed ${plan.mode.name}", failure)'));
  assert.ok(step.includes('throw cancel'));
});
