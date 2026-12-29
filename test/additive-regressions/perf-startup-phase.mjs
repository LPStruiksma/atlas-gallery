import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { readFileSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const host = readFileSync('scripts/ci_android_upgrade_emulator.sh', 'utf8');
const helper = host.match(/perf_a1_phases\(\) \{[\s\S]*?\n\}/)?.[0];
assert.ok(helper, 'retain phases for every attempt');
const phases = 'app thumbnails grant granted installed exit activity content registered compose vm enqueue io read commit check checked published draw complete refresh'.split(' ');
const source = name => readFileSync('app/src/main/java/nl/atlas/gallery/' + name + '.kt', 'utf8');
const probes = ['StartupPhaseTrace', 'AtlasApplication', 'GalleryRepository', 'MainActivity'].map(source).join('\n');
for (const phase of phases) assert.ok(probes.includes('StartupPhase.' + phase.toUpperCase()), phase);
assert.match(host, /record_cold_attempt "\$proved_by" "\$ms"/);
assert.match(host, /record_cold_attempt retry_reporter_stall/);
assert.match(host, /record_cold_attempt retry_fresh_before_draw/);
const raw = phases.map((name, i) =>
  `event=startup phase=${name} pid=42 origin_ms=900 elapsed_ns=${(i+1)*1000000} vsync_ns=${['draw', 'complete'].includes(name) ? 76 : 0}`).join('\n');
const runOptions = { stdio: ['ignore', 'pipe', 'pipe'], timeout: 10000, encoding: 'utf8' };
const dir = mkdtempSync(join(tmpdir(), 'atlas-phase-'));
let attempt = 0;
try {
  function replay(capture, outcome = 'metrics') {
    const file = join(dir, String(++attempt));
    const result = spawnSync('bash', ['-ec', helper + '\nperf_a1_phases "$1" 42 "$2" 20.000 <<<"$3"', 'bash', file, outcome, capture],
      runOptions);
    assert.ifError(result.error);
    assert.equal(result.status, 0, result.stderr);
    const record = readFileSync(file, 'utf8');
    assert.ok(record.includes(capture));
    return record;
  }
  const valid = replay('unrelated log line\n' + raw);
  assert.match(valid, /matched .*compose_ns=5000000 .*io_ns=1000000/);
  const summary = host.match(/perf_a1_phase_summary\(\) \{[\s\S]*?\n\}/)[0];
  const files = [1, 2, 3, 4, 5].map(pid => {
    const file = join(dir, 'pid' + pid);
    writeFileSync(file, valid.replaceAll('pid=42', 'pid=' + pid));
    return file;
  });
  function rank(paths) {
    const result = spawnSync('bash', ['-ec', summary + '\nperf_a1_phase_summary "$@"', 'bash', ...paths],
      runOptions);
    assert.ifError(result.error);
    assert.equal(result.status, 0, result.stderr);
    return result.stdout;
  }
  assert.match(rank(files), /startup interval=compose median_ns=5000000/);
  assert.doesNotMatch(rank(files), /interval=(io|refresh|registration)/);
  assert.match(rank([...files.slice(1), files[1]]), /unknown: 4\/5/);
  assert.match(replay(raw.replace('14000000', '15500000')), /matched /); // IO can end after commit
  assert.match(replay(raw.replace('phase=read', 'phase=absent')), /unknown .*read/);
  assert.match(replay(raw.replace('14000000', '11000000')), /unknown .*io.*read/);
  assert.match(replay(raw.replace('pid=42', 'pid=43')), /unknown .*43/);
  assert.match(replay(raw.replace('vsync_ns=76', 'vsync_ns=77')), /unknown .*vsync/);
  assert.match(replay(raw.replace('origin_ms=900', 'origin_ms=899')), /unknown .*origin/);
  assert.match(replay(raw.replace('20000000', '20100000')), /unknown .*inconsistent/);
  for (const reason of ['commit', 'retry_reporter_stall', 'failed_no_completion']) {
    assert.match(replay(raw + '\nraw reason=metric_cb frozen', reason), new RegExp('unknown .*' + reason));
  }
} finally { rmSync(dir, {recursive: true, force: true}); }
