import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// #1040: the 50 MP erase and the two model benchmarks run in their own app
// process after the main suite, exactly once per workflow run, and fail the shard.
const shell = readFileSync(new URL('../../scripts/ci_android_upgrade_emulator.sh', import.meta.url), 'utf8');

test('main suite excludes exactly the classes the isolated run includes', () => {
  const list = shell.match(/^isolated_1040_classes="([^"]+)"$/m);
  assert.ok(list, 'isolated_1040_classes is defined');
  assert.deepEqual(list[1].split(',').sort(), [
    'nl.atlas.gallery.benchmark.ExecutionProviderBenchmarkTest',
    'nl.atlas.gallery.benchmark.VisualSearchModelBenchmarkTest',
    'nl.atlas.gallery.featureaiedit.provider.local.LocalEraseInstrumentedTest',
  ]);
  const main = shell.indexOf('gradle :app:connectedDebugAndroidTest "${shard_args[@]}"');
  assert.ok(main > 0);
  assert.match(shell.slice(main, main + 200), /notClass="\$isolated_1040_classes"/);
  const fn = shell.slice(shell.indexOf('fresh_process_1040() {'), shell.indexOf('\nfresh_process_1040 || isolated_1040_status=$?'));
  assert.ok(fn.length > 0 && shell.indexOf('fresh_process_1040() {') > main);
  assert.match(fn, /testInstrumentationRunnerArguments\.class="\$isolated_1040_classes"/);
  // Unsharded, on one shard only: no shard filter that could leave a shard empty or run a test twice.
  assert.doesNotMatch(fn, /numShards|shardIndex/);
  assert.match(fn, /"\$SHARD_INDEX" != "\$\(\(SHARD_COUNT - 1\)\)"/);
});

test('isolated results stay in the uploaded artifact and a failure fails the shard', () => {
  assert.match(shell, /androidTest-results\/connected-isolated-1040/);
  assert.match(shell, /mv "\$park\/results" "\$results\/connected"/);
  // PRIV-3 (#1238): shard 0 defers the connected-suite exit until the private-work lifecycle ran, so
  // the isolated failure exit is anchored on the isolated status itself, after the fresh-process run.
  const run = shell.indexOf('\nfresh_process_1040 || isolated_1040_status=$?');
  assert.ok(run > 0);
  assert.match(shell.slice(run), /if \[\[ "\$isolated_1040_status" != "0" \]\]; then .*exit "\$isolated_1040_status"; fi/);
});
