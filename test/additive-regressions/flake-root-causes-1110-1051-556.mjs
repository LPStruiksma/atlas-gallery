// 2026-11-29 flake audit: launcher ANR dialog (#1110), PERF-A1A unreported frame (#1051),
// album proportions tile cut by the scroll edge (#556).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const shell = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
const album = readFileSync(join(root,
  'app/src/androidTest/java/nl/atlas/gallery/featuregrid/OriginalProportionsAlbumJourneyTest.kt'), 'utf8');

test('error dialogs are off and the launcher record is printed before any install or test', () => {
  const guard = shell.indexOf('\nlauncher_anr_guard_1110\n');
  assert.ok(guard > 0, 'guard is called');
  assert.ok(guard < shell.indexOf('adb install -r "$BASE"'), 'before the first install');
  assert.ok(guard < shell.indexOf(':app:connectedDebugAndroidTest "${shard_args[@]}"'), 'before the suite');
  assert.match(shell, /settings put global hide_error_dialogs 1/);
  assert.match(shell, /logcat -b events -d[\s\S]*?am_anr/);
  assert.match(shell, /dumpsys activity exit-info com\.android\.launcher3/);
  assert.match(shell, /connected_status=\$\?\nlauncher_anr_report_1110 "after the suite"/);
});

test('the launcher guard only reports and restarts: it can never fail or skip the suite', () => {
  const start = shell.indexOf('launcher_anr_report_1110() {');
  const body = shell.slice(start, shell.indexOf('\nlauncher_anr_guard_1110\n', start));
  assert.doesNotMatch(body, /::error::|exit 1|return 1/);
  assert.match(body, /am force-stop com\.android\.launcher3/);
});

test('the launcher record keeps every command\'s full output, stderr and exit status in the uploaded folder', () => {
  const start = shell.indexOf('diag_full_1110() {');
  const body = shell.slice(start, shell.indexOf('launcher_anr_guard_1110() {', start));
  assert.match(body, /timeout 60 "\$@" 2>&1 \|\| status=\$\?/);
  assert.match(body, /echo "===== exit=\$status"/);
  assert.match(body, /full="ui-evidence\/diag-1110-launcher-shard\$\{SHARD_INDEX\}-\$\{phase\}\.txt"/);
  assert.match(body, /EXCERPT, full record in artifact file \$full/);
  assert.match(body, /could not be read; this is not 'no events'/);
  const report = body.slice(body.indexOf('launcher_anr_report_1110() {'));
  assert.doesNotMatch(report, /2>\/dev\/null \|/, 'no read whose failure looks like an empty result');
});

// The predicate is run for real, on lines copied from hosted run logs (job 137345187407).
const predicate = shell.slice(shell.indexOf('perf_a1_reporter_stall() {'),
  shell.indexOf('# PERF-A1A #546: run only on shard 0'));
const diag = (pid, choreo, metric, extra = {}) => {
  const f = { eligible_draws: 1, cached_draws: 1, choreo_cb: choreo, metric_cb: metric, ledger: 1,
    max_ledger: 1, evicted: 0, exact: 0, metric_dropped: 0, delta_seen: 1,
    nearest_delta_ns: 183333326, invalid_completion: 0, ...extra };
  return `event=frame_diag pid=${pid} mode=cold ` + Object.entries(f).map(([k, v]) => `${k}=${v}`).join(' ');
};
const stallCapture = (pid, rows = [[41, 10], [311, 10], [1151, 10], [3851, 10]], extra = {}) =>
  [`event=cached_draw pid=${pid}`, `event=refreshed pid=${pid} grant=1`,
    ...rows.map(([c, m]) => diag(pid, c, m, extra))].join('\n');
const stall = (capture, pid, livePid, fatal = '') => {
  const r = spawnSync('bash', ['-c', predicate + '\nperf_a1_reporter_stall "$1" "$2" "$3" "$4"',
    'bash', capture, pid, livePid, fatal], { encoding: 'utf8' });
  return { ok: r.status === 0, out: r.stdout.trim() };
};

test('PERF-A1A retry needs positive proof of the frame reporter stall', () => {
  const real = stall(stallCapture('24665'), '24665', '24665');
  assert.deepEqual(real, { ok: true, out: 'reason=frame_reporter_stalled metric_cb=10 choreo_cb=41..3851' });
});

test('PERF-A1A: every other no-match state stays a hard failure', () => {
  const pid = '24665';
  const cases = {
    'metrics still arriving, no match (witness regression)':
      [stallCapture(pid, [[41, 10], [311, 280], [1151, 1100], [3851, 3800]]), pid, pid, '', 'frame_metrics_still_arriving'],
    'no diagnostic snapshots': [`event=cached_draw pid=${pid}`, pid, pid, '', 'diagnostics_missing snapshots=0'],
    'only two snapshots': [stallCapture(pid, [[41, 10], [311, 10]]), pid, pid, '', 'diagnostics_missing snapshots=2'],
    'process died': [stallCapture(pid), pid, '', '', 'process_dead_or_replaced'],
    'process replaced': [stallCapture(pid), pid, '24999', '', 'process_dead_or_replaced'],
    'ANR recorded for the PID': [stallCapture(pid), pid, pid, `am_anr  : [0,${pid},nl.atlas.gallery,1,Input]`, 'crash_or_anr_recorded'],
    'frame evicted from the ledger': [stallCapture(pid, undefined, { ledger: 0, evicted: 1 }), pid, pid, '', 'not_the_stall_signature'],
    'metrics dropped': [stallCapture(pid, undefined, { metric_dropped: 3 }), pid, pid, '', 'not_the_stall_signature'],
    'invalid completion': [stallCapture(pid, undefined, { invalid_completion: 1 }), pid, pid, '', 'not_the_stall_signature'],
    'UI thread not drawing': [stallCapture(pid, [[41, 10], [41, 10], [41, 10], [41, 10]]), pid, pid, '', 'ui_thread_not_drawing'],
    'snapshots from another PID': [stallCapture('111').replace('cached_draw pid=111', `cached_draw pid=${pid}`), pid, pid, '', 'diagnostics_missing snapshots=0'],
    'frame was matched': [stallCapture(pid) + `\nevent=vsync_match pid=${pid}`, pid, pid, '', 'frame_was_matched'],
    'no cached draw': [stallCapture(pid).replace(`event=cached_draw pid=${pid}\n`, ''), pid, pid, '', 'no_cached_draw'],
  };
  for (const [name, [capture, p, live, fatal, reason]] of Object.entries(cases)) {
    assert.deepEqual(stall(capture, p, live, fatal), { ok: false, out: 'reason=' + reason }, name);
  }
});

test('PERF-A1A: the retry is bounded, recorded in full, and never a latency', () => {
  assert.match(shell, /unreported_frames=0 max_unreported_frames=2/);
  assert.match(shell, /if stall_reason="\$\(perf_a1_reporter_stall "\$capture" "\$pid" "\$live_pid" "\$fatal_events"\)" &&\s+\(\( unreported_frames < max_unreported_frames \)\)/);
  assert.doesNotMatch(shell, /"\$draw_seen" == "1" && "\$match_seen" == "0" \]\] &&/, 'two markers alone never excuse a sample');
  const record = shell.indexOf('attempt_file="ui-evidence/diag-1051-perf-a1-attempt-');
  assert.ok(record > 0 && record < shell.indexOf('if stall_reason='), 'the full attempt record is written before the decision');
  assert.match(shell, /printf '%s\\n' "\$capture"\n\s+echo "===== crash\/ANR events for pid \$pid"/);
  // Still five exact-match samples, each in its own process, and a third miss is red.
  assert.match(shell, /"\$\{#times\[@\]\}" == "5" && "\$\{#pids\[@\]\}" == "\$\(\( 5 \+ invalid_attempts \+ unreported_frames \)\)"/);
  assert.match(shell, /::error::PERF-A1A has no attributable completed cached grid frame/);
  assert.match(shell, /frame=completed\$ \]\]/, 'the exact completed-frame line is still the only accepted sample');
});

test('album proportions: only a tile that is whole on screen is pixel-checked', () => {
  assert.match(album, /isFullyInside\(galleryBounds\) && it\.isWholeOnScreen\(\)/);
  assert.match(album, /boundsInRoot\.width - size\.width\) <= 1f && abs\(boundsInRoot\.height - size\.height\) <= 1f/);
  assert.match(album, /throw AssertionError\("IMG_HEADER_FIXTURE_\$step is not one colour after 30 s: \$detail", timeout\)/);
  assert.match(album, /every fixture shape must have been checked/, 'a skipped tile must still be checked later');
});
