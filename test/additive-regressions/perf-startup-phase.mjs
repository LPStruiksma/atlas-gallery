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
const probes = ['StartupPhaseTrace', 'AtlasApplication', 'GalleryRepository', 'MainActivity', 'featureperf/PicturesPhotoWitness'].map(source).join('\n');
for (const phase of [...phases, ...'scan scanned fresh observed visible pictures witness applied decoded'.split(' ')]) assert.ok(probes.includes('StartupPhase.' + phase.toUpperCase()), phase);
assert.match(host, /record_cold_attempt "\$proved_by" "\$ms"/);
assert.match(host, /record_cold_attempt retry_reporter_stall/);
assert.match(host, /record_cold_attempt retry_fresh_before_draw/);
const event = (name, ns, ticket, catalogue = 0, vsync = 0) =>
  `event=startup phase=${name} pid=42 origin_ms=900 elapsed_ns=${ns} vsync_ns=${vsync}` +
  (ticket === undefined ? '' : ` ticket=${ticket} catalogue=${catalogue}`);
const base = phases.map((name, i) => event(name, (i+1)*1000000,
  name === 'published' ? 0 : name === 'refresh' ? 1 : undefined, 0, name === 'complete' ? 76 : 0));
function timeline(ticket, cachedSeen = false) {
  return [...base.filter(line => !line.includes('phase=draw ')),
    event('scan', 18010000, 1, -1), event('scanned', 18500000, 1, -1),
    event('fresh', 18550000, 1), event('observed', 18600000, 1),
    event('visible', 18650000, 1),
    ...(cachedSeen || !ticket ? [event('observed', 18100000, 0), event('visible', 18200000, 0)] : []),
    event('pictures', ticket ? 18700000 : 18300000, ticket),
    event('witness', ticket ? 18750000 : 18400000, ticket),
    event('applied', 18800000, ticket), event('decoded', 18900000, ticket),
    event('draw', 19000000, ticket, 0, 76),
    `event=cached_draw pid=42 confirmed_by_ticket=${ticket || 'none'}`].join('\n');
}
const raw = timeline(0);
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
  assert.match(valid, /source=original .*scan_overlap_ns=100000/);
  const confirmed = timeline(1);
  assert.match(replay(confirmed), /source=confirmed cache_ui=unobserved_superseded/);
  assert.match(replay(timeline(1, true)), /published_to_observed_ns=100000 .*source=confirmed cache_ui=observed/);
  assert.match(replay(confirmed), /published_to_observed_ns=600000/);
  assert.match(replay(confirmed.replace(event('scan', 18010000, 1, -1), '')), /unknown .*scan/);
  assert.match(replay(confirmed.replace('phase=observed ', 'phase=missing ')), /unknown .*observed/);
  assert.match(replay(confirmed.replace('18550000', '18300000')), /unknown .*unordered scan/);
  assert.match(replay(confirmed.replace('phase=applied', 'phase=absent')), /unknown .*applied/);
  assert.match(replay(confirmed.replace('ticket=1 catalogue=0', 'ticket=1 catalogue=1')), /unknown .*catalogue/);
  assert.match(replay(confirmed.replace('vsync_ns=76 ticket=1', 'vsync_ns=76 ticket=2')), /unknown .*ticket/);
  assert.match(replay(confirmed.replace('phase=visible pid=42', 'phase=visible pid=43')), /unknown .*43/);
  assert.match(replay(raw + '\n' + event('draw', 19500000, 1, 0, 77)), /source=original/);
  assert.match(replay(confirmed.replace('confirmed_by_ticket=1', 'confirmed_by_ticket=2')), /unknown .*confirmed_by_ticket=2/);
  const later = raw.replace('vsync_ns=76', 'vsync_ns=77') + '\n' +
    ['pictures', 'witness', 'applied', 'decoded'].map((name, i) => event(name, 19100000+i, 1)).join('\n') +
    '\n' + event('draw', 19500000, 1, 0, 77);
  assert.match(replay(later), /draw_to_accepted_ns=500000 .*first_source=original source=confirmed/);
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
  assert.match(rank(files), /subdivision=applied_to_decoded median_ns=100000/);
  assert.doesNotMatch(rank(files), /interval=(io|refresh|registration)/);
  assert.match(rank([...files.slice(1), files[1]]), /unknown: 4\/5/);
  assert.match(replay(raw.replace('14000000', '15500000')), /matched /); // IO can end after commit
  assert.match(replay(raw.replace('phase=read', 'phase=absent')), /unknown .*read/);
  assert.match(replay(raw.replace('14000000', '11000000')), /unknown .*io.*read/);
  assert.match(replay(raw.replace('pid=42', 'pid=43')), /unknown .*43/);
  assert.match(replay(raw.replace('vsync_ns=76', 'vsync_ns=77')), /unknown .*vsync/);
  assert.match(replay(raw.replace('origin_ms=900', 'origin_ms=899')), /unknown .*origin/);
  assert.match(replay(raw.replace('20000000', '20100000')), /unknown .*inconsistent/);
  for (const reason of ['commit', 'retry_reporter_stall', 'retry_fresh_before_draw', 'failed_missing_refresh', 'failed_pid', 'failed_no_completion']) {
    assert.match(replay(raw + '\nraw reason=metric_cb frozen', reason), new RegExp('unknown .*' + reason));
  }
} finally { rmSync(dir, {recursive: true, force: true}); }
