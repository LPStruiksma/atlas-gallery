import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const workflow = readFileSync('.github/workflows/build-apk.yml', 'utf8');
const script = readFileSync('scripts/ci_android_upgrade_emulator.sh', 'utf8');
const suite = workflow.split('  emulator-ui-shard:\n')[1]?.split('\n  emulator-')[0] ?? '';
const upgrade = workflow.split('  emulator-upgrade:\n')[1]?.split('\n  emulator-')[0] ?? '';
const join = workflow.split('  emulator-ui:\n')[1] ?? '';
// Five shards unless a U6 carry run (#991) plans one.
assert.match(suite, /shard: \$\{\{ fromJSON\(needs\.emulator-carry\.outputs\.shards \|\| '\[0,1,2,3,4\]'\) \}\}/);
// #986: 55 min; five balanced shards need about 37 min, 45 on a slow host.
assert.match(suite, /timeout-minutes: 55/);
assert.doesNotMatch(suite, /needs: (?:build|\[[^\]]*(?<!-)\bbuild\b)|path: upgrade-baseline/);
assert.match(suite, /ATLAS_PHASES=suite.*ATLAS_SHARD_COUNT="\$parts"/);
// #1760: suite shards need more AVD RAM than the pixel_6 default 2560 MB.
assert.match(suite, /ram-size: 4096M/);
// U3 (#988) replay in suite shards needs the base androidTest sources.
assert.match(suite, /path: retry-baseline\n\s+sparse-checkout: app\/src\/androidTest/);
assert.match(script, /\[\[ -d retry-baseline \]\] && retry_baseline=retry-baseline/);
assert.match(script, /connected \. "\$retry_baseline"\)/);
assert.match(upgrade, /path: upgrade-baseline/);
assert.match(upgrade, /ATLAS_PHASES=upgrade/);
assert.match(join, /needs: \[build, emulator-build, emulator-upgrade, emulator-ui-shard, emulator-scope, emulator-carry\]/);
assert.match(join, /needs\.emulator-scope\.result/);
assert.match(suite, /needs: \[emulator-scope, emulator-carry, emulator-build\]/);
assert.match(upgrade, /needs: \[emulator-scope, emulator-build\]/);
assert.match(suite, /!cancelled\(\).*workflow_dispatch.*needs\.emulator-scope\.outputs\.ui != 'false'/);
assert.match(upgrade, /!cancelled\(\).*workflow_dispatch.*needs\.emulator-scope\.outputs\.ui != 'false'/);
assert.match(join, /needs\.build\.result/);
assert.match(join, /needs\.emulator-upgrade\.result/);
assert.match(join, /needs\.emulator-ui-shard\.result/);
assert.match(join, /scripts\/ci_ui_evidence\.sh verify/);
assert.match(script, /PHASES="\$\{ATLAS_PHASES:-all\}"/);
assert.match(script, /ATLAS_PHASES/);
assert.match(script, /numShards="\$SHARD_COUNT"/);
assert.match(script, /shardIndex="\$SHARD_INDEX"/);
assert.match(script, /ci_ui_evidence\.sh pull-some/);
console.log('PASS: independent upgrade and five full-suite shards retain aggregate gate');
