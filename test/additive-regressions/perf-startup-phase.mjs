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
for (const stage of 'declared subcomposed launching settled abandoned forgotten relearn frame'.split(' '))
  assert.ok(source('StartupPhaseTrace').includes(stage.toUpperCase()), stage);
// A remember whose result nobody takes is not kept, so its probe is never told that it applied.
assert.match(source('featuregrid/AtlasRatioGallery'), /val entryAfter = if \(inputs == null\) null else remember\(/);
const probes = ['StartupPhaseTrace', 'AtlasApplication', 'EarlyLibrary', 'GalleryRepository', 'MainActivity', 'featureperf/PicturesPhotoWitness'].map(source).join('\n');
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
  function path(stages = 'day constraints inputs effect prefix dispatch worker finished returned published usable row cell media', start = 18700000) {
    const nodes = stages.split(' ');
    const plan = nodes.findIndex(key => ['prefix','complete','retained','reused'].includes(key)) + 1;
    return nodes.map((stage, i) =>
      `event=path stage=${stage} pid=42 origin_ms=900 elapsed_ns=${start+i*4000} ticket=0 catalogue=0 node=${i+1} parent=${i} count=${['published','usable','retained'].includes(stage) ? 6 : 0} total=6 plan=${i+1 >= plan && stage !== 'media' ? plan : 0}`).join('\n') +
      '\n' + raw.replace('generation=0', 'generation=0 media=' + nodes.length);
  }
  const prefix = replay(path());
  assert.match(prefix, /path_trace .*matched .*surface=day .*plan=prefix .*coverage=all/);
  assert.match(prefix, /competitor=1 .*worker_elapsed_ns=4000/);
  // #603: the kept library read from Application on, and published before the first pass is done.
  const at = (log, name, ns) => log.replace(new RegExp(`(phase=${name} .*elapsed_ns=)\\d+`), `$1${ns}`);
  const early = at(at(at(raw, 'io', 1500000), 'read', 11500000), 'commit', 18500000);
  const ahead = replay(early);
  assert.match(ahead, /startup pid=42 outcome=metrics matched .*queue_ns=-10500000 io_ns=10000000 .*commit_to_publish_ns=-500000 /);
  assert.match(replay(at(early, 'read', 16100000)), /startup pid=42 .*read=16100000 after check=16000000/);
  const computed = path().replace('stage=prefix', 'stage=complete');
  const extra = (stage, node, parent, ns, plan = 0) =>
    `event=path stage=${stage} pid=42 origin_ms=900 elapsed_ns=${ns} ticket=0 catalogue=0 node=${node} parent=${parent} count=0 total=6 plan=${plan}`;
  const replacement = [path().replaceAll('count=6', 'count=3'),
    extra('complete', 15, 4, 18737000, 15), extra('dispatch', 16, 15, 18738000, 15),
    extra('worker', 17, 16, 18739000, 15), extra('finished', 18, 17, 18740000, 15),
    extra('returned', 19, 18, 18741000, 15), extra('published', 20, 19, 18742000, 15).replace('count=0','count=6'),
    extra('row', 21, 11, 18743000, 5), extra('cell', 22, 21, 18744000, 5),
    extra('media', 23, 22, 18745000)].join('\n');
  assert.match(replay(replacement), /plan=prefix coverage=partial attempt=5 row=12 cell=13/);
  assert.match(replay(computed), /plan=complete coverage=all/);
  assert.match(replay(path('day constraints inputs effect reused published usable row cell media')),
    /plan=reused .*dispatch_wait_ns=unknown worker_elapsed_ns=unknown worker_overlap_ns=unknown resume_wait_ns=unknown/);
  assert.match(replay(path('day retained usable row cell media')), /plan=retained .*at_effect_ns=unknown/);
  assert.match(replay(path('square media')), /surface=square plan=unknown/);
  // Planning effect entry: INPUTS is node 3 at 18708000, EFFECT node 4 at 18712000 (all siblings parent=3).
  const sib = (stage, node, ns, count = 0) => extra(stage, node, 3, ns).replace('count=0', 'count=' + count);
  const entryAll = [sib('declared', 30, 18708500), sib('subcomposed', 31, 18709000), sib('launching', 32, 18709500),
    sib('settled', 33, 18710000), sib('relearn', 34, 18711000), sib('frame', 35, 18710500, 1),
    sib('frame', 36, 18713000, 2)];
  const entryRun = (lines, base = path()) => replay(base + '\n' + lines.join('\n'));
  const full = entryRun(entryAll);
  // Phase six consumes the same winner plus the timestamped logcat (real PID/TID).
  const analyzer = 'scripts/summarize_perf_a1_startup_trace.py';
  const start = 918710000;
  const trace = {
    bounds: [{start_ts: 890000000, end_ts: 930000000}],
    clocks: [{ts: 895000000, clock_value: 895000000}],
    threads: [{pid: 42, tid: 42, name: 'nl.atlas.gallery', utid: 8, upid: 7}],
    states: ['Running', 'R+', 'S', 'D'].map((state,i) =>
      ({utid: 8, ts: start - 100 + i*500, dur: 500, state})),
    slices: [[-100,1200,'frame'], [100,300,'layout'], [900,1200,'draw']].map(
      ([offset,dur,name],id) => ({utid: 8, ts: start+offset, dur, name, id})),
    loss: []
  };
  function stamped(record) {
    return record.split('\n').filter(l => l.startsWith('event=path '))
      .map(l => '12-30 04:00:00.001  42  42 I ATLAS_PERF_A1: ' + l).join('\n') + '\n' + record;
  }
  function analyze(changes = {}, record = stamped(full)) {
    const input = join(dir,'replay.json');
    writeFileSync(input, JSON.stringify({record, trace: {...trace, ...changes}}));
    const result = spawnSync('python3', ['-B', '-c', `
import json, sys
sys.path.insert(0, 'scripts')
from summarize_perf_a1_startup_trace import analyze
print(json.dumps(analyze(**json.load(open(sys.argv[1])))))
`,input], runOptions);
    assert.equal(result.status, 0, result.stderr);
    return JSON.parse(result.stdout);
  }
  const main = analyze();
  assert.equal(main.start_ns, start);
  assert.equal(main.end_ns, start+2000);
  assert.deepEqual(main.scheduler_ns, {running:400, runnable:500, sleeping:500, blocked:500, unknown:100});
  assert.equal(main.named_ns, 2000);
  assert.equal(main.overlap_ns, 500);
  assert.equal(main.names.layout.running_ns, 300);
  assert.equal(main.names.draw.elapsed_ns, 1100);
  assert.equal(analyze({states:[]}).scheduler_ns.unknown, 2000);
  assert.equal(analyze({slices:[]}).uncovered_ns, 2000);
  assert.equal(analyze({states:[...trace.states,trace.states[0]]}).scheduler_ns.unknown, 500);
  for (const changes of [{clocks:[]}, {clocks:[{ts:42,clock_value:41}]}, {threads:[]},
    {threads:[...trace.threads,...trace.threads]}, {loss:[{name:'overrun',value:1}]},
    ...[{pid:43},{tid:43},{name:'foreign'}].map(change=>({threads:[{...trace.threads[0],...change}]}))]) {
    assert.equal(analyze(changes).status, 'unknown');
  }
  assert.equal(analyze({}, stamped(full).replaceAll('42  42 I','42  43 I')).status, 'unknown');
  assert.equal(analyze({}, stamped(entryRun([...entryAll,sib('effect',37,18711111)]))).status, 'unknown');
  assert.equal(analyze({}, stamped(entryRun([...entryAll,extra('effect',37,25,18711111)]))).status, 'matched');
  const failed = join(dir,'failed');
  writeFileSync(failed+'.status', 'start exit=17\n');
  writeFileSync(failed+'.log', 'PERFETTO raw daemon refusal\n');
  const failure = spawnSync('python3',[analyzer,failed],runOptions);
  assert.equal(failure.status, 0, failure.stderr);
  assert.match(failure.stdout,/unknown.*start exit=17/);
  assert.equal(readFileSync(failed+'.log','utf8'),'PERFETTO raw daemon refusal\n');
  assert.match(full, /entry_status=matched entry_reason=none entry_inputs_to_effect_ns=4000 .*entry_gap_inputs_to_declared_ns=500 entry_gap_declared_to_subcomposed_ns=500 entry_gap_subcomposed_to_launching_ns=500 entry_gap_launching_to_settled_ns=500 entry_gap_settled_to_effect_ns=2000 entry_gaps_sum_ns=4000 entry_unobserved=none entry_applied=observed entry_settled=observed/);
  assert.match(full, /entry_context_inputs_to_relearn_ns=3000 entry_context_relearn_to_effect_ns=1000 entry_frames_before_effect=1 entry_frames_after_effect=1 entry_context_inputs_to_first_frame_ns=2500 entry_context_last_frame_to_effect_ns=1500/);
  assert.match(full, /entry_before_applied=inputs,declared,subcomposed,launching,settled,effect entry_window_before_applied_ns=4000/);
  // Missing optional observations stay unknown and are named.
  assert.match(entryRun([entryAll[0]]), /entry_status=matched .*entry_gap_declared_to_effect_ns=3500 .*entry_unobserved=subcomposed,launching,settled entry_applied=unknown entry_settled=unknown/);
  assert.match(replay(path()), /entry_status=matched .*entry_gap_inputs_to_effect_ns=4000 .*entry_unobserved=declared,subcomposed,launching,settled entry_applied=unknown/);
  assert.match(entryRun([entryAll[0], sib('relearn', 34, 18713000)]), /entry_relearn=after_effect/);
  // Out of order, duplicate, abandoned, inconsistent and retained cases keep the path trace and name the reason.
  assert.match(entryRun([sib('declared', 30, 18709000), sib('subcomposed', 31, 18708500)]), /path_trace .*matched .*entry_status=unknown entry_reason=unordered_inputs_declared_subcomposed_effect entry_points=inputs:18708000,declared:18709000,subcomposed:18708500,effect:18712000/);
  assert.match(entryRun([entryAll[0], sib('declared', 37, 18708600)]), /matched .*entry_reason=duplicate_declared/);
  assert.match(entryRun([entryAll[0], sib('abandoned', 38, 18709000, 1)]), /matched .*entry_reason=abandoned_before_effect_entry/);
  assert.match(entryRun([entryAll[2], sib('abandoned', 38, 18709000, 2)]), /matched .*entry_reason=abandoned_and_applied/);
  assert.match(entryRun([entryAll[0].replace('ticket=0', 'ticket=3')]), /matched .*entry_reason=inconsistent_correlation/);
  assert.match(entryRun([entryAll[0], extra('declared', 39, 2, 18708700)]), /entry_unobserved=subcomposed,launching,settled/);
  assert.match(entryRun([entryAll[0], sib('forgotten', 40, 18711000)]), /entry_forgotten_ns=18711000/);
  assert.match(replay(path('day retained usable row cell media')), /plan=retained .*entry_status=unknown entry_reason=no_winning_effect/);
  assert.match(replay(path('day constraints inputs effect reused published usable row cell media')),
    /plan=reused .*entry_status=matched/);
  // Five processes: per-process reconciliation and median/range for each supported subdivision.
  const withEntry = replay(path() + '\n' + entryAll.join('\n'));
  const entryFiles = [1, 2, 3, 4, 5].map(pid => {
    const file = join(dir, 'entry' + pid);
    writeFileSync(file, withEntry.replaceAll('pid=42', 'pid=' + pid));
    return file;
  });
  const entryRank = spawnSync('bash', ['-ec', host.match(/perf_a1_phase_summary\(\) \{[\s\S]*?\n\}/)[0] +
    '\nperf_a1_phase_summary "$@"', 'bash', ...entryFiles], runOptions);
  assert.ifError(entryRank.error);
  assert.match(entryRank.stdout, /entry pid=1 status=matched reason=none entry_inputs_to_effect_ns=4000 entry_gaps_sum_ns=4000 entry_unobserved=none/);
  assert.match(entryRank.stdout, /entry_gap=settled_to_effect median_ns=2000 min_ns=2000 max_ns=2000/);
  assert.match(entryRank.stdout, /entry_gap=inputs_to_effect median_ns=4000/);
  assert.match(entryRank.stdout, /entry_context=relearn_to_effect median_ns=1000/);
  assert.match(replay(path() + '\n' + extra('cancelled', 15, 4, 18735000)), /unknown .*after cancellation/);
  assert.match(replay(path() + '\n' + extra('cancelled', 15, 4, 18738000)), /path_trace .*matched/);
  assert.match(replay(path().replace('plan=5', 'plan=7')), /unknown .*inconsistent plan/);
  assert.match(replay(path().replace('origin_ms=900', 'origin_ms=901')), /unknown .*path pid or origin/);
  assert.match(replay(path().replace('node=7', 'node=70')), /unknown .*missing node=7/);
  assert.match(replay(path().replace('catalogue=0', 'catalogue=9')), /unknown .*catalogue/);
  assert.match(replay(path().replace('18728000','18752000')), /unknown .*unordered path/);
  assert.match(prefix, /applied_to_compose_ns=0 before_applied_ns=40000/);
  assert.match(replay(path().replace('18800000', '18726000')), /worker_overlap_ns=2000/);
  const post = path().replace('18800000', '18710000');
  const after = replay(post);
  assert.match(after, /gap_applied_to_effect_ns=2000 .*gap_media_to_compose_ns=8000/);
  const confirmation = path()
    .split('\n').filter(line => line.startsWith('event=path')).join('\n') + '\n' +
    withTile(timeline(1,true), 3, 2, [event('pictures',18300000,0), event('witness',18400000,0), ...sharp])
      .replace('generation=0','generation=0 media=14');
  assert.match(replay(confirmation), /path_trace .*matched .*ticket=0 catalogue=0/);
  assert.match(replay(path(), 'retry_reporter_stall'), /unknown reason=retry_reporter_stall/);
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
    writeFileSync(file, after.replaceAll('pid=42', 'pid=' + pid));
    return file;
  });
  function rank(paths) {
    const result = spawnSync('bash', ['-ec', summary + '\nperf_a1_phase_summary "$@"', 'bash', ...paths],
      runOptions);
    assert.ifError(result.error);
    assert.equal(result.status, 0, result.stderr);
    return result.stdout;
  }
  assert.match(rank(files), /path_gap=media_to_compose median_ns=8000 min_ns=8000 max_ns=8000/);
  assert.match(rank(files), /path_context=worker_elapsed median_ns=4000/);
  files.forEach((file,i) => writeFileSync(file, valid.replaceAll('pid=42','pid=' + (i+1))));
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
