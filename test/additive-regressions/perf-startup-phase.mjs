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
const tile = (stage, ns, id = 2, layer = 0, generation = 0, ticket = 0) =>
  `event=tile stage=${stage} pid=42 origin_ms=900 elapsed_ns=${ns} ticket=${ticket} catalogue=0 tile=${id} layer=${layer} generation=${generation}`;
function withTile(log, layer = 3, generation = 2, events = []) {
  return [tile('compose', 18760000), tile('apply', 18820000), ...events,
    log.replace(/phase=decoded .*/, line => line + ` tile=2 layer=${layer} generation=${generation}`)].join('\n');
}
const sharp = [tile('compose', 18755000, 1), tile('success', 18770000, 1, 3, 1),
  tile('dispose', 18780000, 1), tile('request', 18780000, 2, 3),
  tile('loading', 18790000, 2, 3, 1), tile('loading', 18810000, 2, 3, 2),
  tile('success', 18850000, 2, 3, 2)];
const raw = withTile(timeline(0), 3, 2, sharp);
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
  assert.match(valid, /tile_trace .*matched .*layer=sharp .*loading_to_apply_ns=10000 apply_to_success_ns=30000 success_to_decoded_ns=50000/);
  assert.match(valid, /pre_applied_ns=40000 .*load_overlap_ns=10000/);
  for (const [layer, name] of [[1, 'fallback'], [2, 'micro']]) {
    const sync = replay(withTile(timeline(0), layer, 0, [tile('available', 18790000, 2, layer)]));
    assert.match(sync, new RegExp('layer=' + name + ' .*mode=synchronous .*applied_to_apply_ns=20000 apply_to_decoded_ns=80000'));
  }
  assert.match(replay(withTile(timeline(0), 2, 1, [tile('loading', 18830000, 2, 2, 1),
    tile('success', 18840000, 2, 2, 1)])), /layer=micro .*mode=asynchronous/);
  assert.match(replay(withTile(timeline(0), 3, 2, sharp.slice(0,-1))), /success_ns=unknown/);
  assert.match(replay(withTile(timeline(0), 3, 1, sharp)), /unknown .*superseded/);
  assert.match(replay(raw.replace('tile=2', 'tile=9')), /unknown .*compose/);
  assert.match(replay(raw.replace('pid=42', 'pid=43')), /unknown .*43/);
  assert.match(replay(raw.replace('origin_ms=900', 'origin_ms=899')), /unknown .*origin/);
  assert.match(replay(timeline(0)), /tile_trace .*unknown .*tile/);
  assert.match(replay(withTile(timeline(0), 3, 0, [tile('available', 18770000, 2, 3),
    tile('success', 18840000, 2, 3)])), /mode=unknown .*loading_ns=unknown success_ns=18840000/);
  assert.match(replay(raw.replace('stage=apply', 'stage=dispose')), /unknown .*disposed/);
  assert.match(replay(raw.replace('catalogue=0 tile=2', 'catalogue=1 tile=2')), /unknown .*catalogue/);
  assert.match(replay(raw.replace('18850000', '18800000')), /unknown .*success before loading/);
  assert.match(replay(raw + '\n' + tile('apply', 18870000)), /apply_ns=18820000/);
  assert.match(replay(raw.replace('18760000', '18890000')), /unknown .*before compose/);
  assert.match(replay(raw + '\n' + tile('miss', 18765000, 2, 3)), /miss_ns=18765000/);
  const confirmed = timeline(1);
  assert.match(replay(withTile(timeline(1, true), 3, 2, [
    event('pictures', 18300000, 0), event('witness', 18400000, 0), ...sharp])), /tile_trace .*matched .*start_ticket=0 decoded_ticket=1/);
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
  assert.match(replay(later), /tile_trace .*matched .*decoded_ticket=0/);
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
  assert.match(rank(files), /tile_gap=success_to_decoded median_ns=50000/);
  assert.match(rank(files), /tile_context=load_elapsed median_ns=40000 min_ns=40000 max_ns=40000/);
  assert.doesNotMatch(rank(files), /interval=(io|refresh|registration)/);
  assert.match(rank([...files.slice(1), files[1]]), /unknown: 4\/5/);
  writeFileSync(files[0], valid.replaceAll('pid=42', 'pid=1').replace('tile_trace pid=1', 'tile_trace pid=6'));
  assert.match(rank(files), /tile ranking unknown/);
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
