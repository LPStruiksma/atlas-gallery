// 2026-11-29 flake audit: launcher ANR dialog (#1110), PERF-A1A unreported frame (#1051),
// album proportions tile cut by the scroll edge (#556).
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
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
const predicate = shell.slice(shell.indexOf('perf_a1_read_fatal_events() {'),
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
const stall = (capture, pid, livePid, fatal = '', eventsRead = 'ok') => {
  const r = spawnSync('bash', ['-c', predicate + '\nperf_a1_reporter_stall "$1" "$2" "$3" "$4" "$5"',
    'bash', capture, pid, livePid, fatal, eventsRead], { encoding: 'utf8' });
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

// The real read function and the real predicate, with a stub adb on PATH.
const readThenDecide = (adbBody, pid = '24665') => {
  const dir = mkdtempSync(join(tmpdir(), 'perf-a1-'));
  mkdirSync(join(dir, 'bin'));
  writeFileSync(join(dir, 'bin', 'adb'), '#!/bin/bash\n' + adbBody + '\n', { mode: 0o755 });
  const r = spawnSync('bash', ['-euo', 'pipefail', '-c', predicate + `
perf_a1_read_fatal_events "$2" nl.atlas.gallery "$3"
perf_a1_reporter_stall "$1" "$2" "$2" "$PERF_A1_FATAL_EVENTS" "$PERF_A1_EVENTS_READ"`,
    'bash', stallCapture(pid), pid, join(dir, 'record.txt')],
    { encoding: 'utf8', env: { ...process.env, PATH: join(dir, 'bin') + ':' + process.env.PATH } });
  return { ok: r.status === 0, out: r.stdout.trim(), record: readFileSync(join(dir, 'record.txt'), 'utf8') };
};

test('PERF-A1A: a failed crash/ANR read never allows the retry, and the record keeps its error', () => {
  const failed = readThenDecide('echo "error: device offline" >&2; exit 1');
  assert.equal(failed.ok, false);
  assert.equal(failed.out, 'reason=crash_anr_read_failed status=exit_1');
  assert.match(failed.record, /error: device offline\n===== exit=1/);

  const empty = readThenDecide('exit 0');
  assert.deepEqual([empty.ok, empty.out], [false, 'reason=crash_anr_read_failed status=empty_output']);

  const clean = readThenDecide('echo "11-29 22:00:00.000 1 2 I am_proc_start: [0,24665,10123,nl.atlas.gallery,activity]"');
  assert.equal(clean.ok, true);
  assert.match(clean.record, /am_proc_start: \[0,24665,10123,nl\.atlas\.gallery,activity\]\n===== exit=0/, 'whole read kept, not only matches');

  const anr = readThenDecide('echo "11-29 22:00:01.000 1 2 I am_anr  : [0,24665,nl.atlas.gallery,1,Input dispatching timed out]"');
  assert.deepEqual([anr.ok, anr.out], [false, 'reason=crash_or_anr_recorded']);
  const crash = readThenDecide('echo "11-29 22:00:01.000 1 2 I am_crash: [0,24665,nl.atlas.gallery,1,java.lang.IllegalStateException,x,F.kt,1]"');
  assert.deepEqual([crash.ok, crash.out], [false, 'reason=crash_or_anr_recorded']);
  const otherPid = readThenDecide('echo "11-29 22:00:01.000 1 2 I am_anr  : [0,111,nl.atlas.gallery,1,Input]"');
  assert.equal(otherPid.ok, true, 'an older ANR of another process is not this launch');

  assert.deepEqual(stall(stallCapture('24665'), '24665', '24665', ''), { ok: true, out: 'reason=frame_reporter_stalled metric_cb=10 choreo_cb=41..3851' });
  const unread = spawnSync('bash', ['-c', predicate + '\nperf_a1_reporter_stall "$1" 24665 24665 ""', 'bash', stallCapture('24665')], { encoding: 'utf8' });
  assert.equal(unread.stdout.trim(), 'reason=crash_anr_read_failed status=unread', 'no read status means no exception');
});

test('PERF-A1A: the retry is bounded, recorded in full, and never a latency', () => {
  assert.match(shell, /unreported_frames=0 max_unreported_frames=2/);
  assert.match(shell, /if stall_reason="\$\(perf_a1_reporter_stall "\$capture" "\$pid" "\$live_pid" "\$fatal_events" "\$PERF_A1_EVENTS_READ"\)" &&\s+\(\( unreported_frames < max_unreported_frames \)\)/);
  assert.doesNotMatch(shell, /"\$draw_seen" == "1" && "\$match_seen" == "0" \]\] &&/, 'two markers alone never excuse a sample');
  const record = shell.indexOf('attempt_file="ui-evidence/diag-1051-perf-a1-attempt-');
  assert.ok(record > 0 && record < shell.indexOf('if stall_reason='), 'the full attempt record is written before the decision');
  assert.match(shell, /printf '%s\\n' "\$capture"\n\s+\} >"\$attempt_file" \|\| true\n\s+perf_a1_read_fatal_events "\$pid" "\$pkg" "\$attempt_file"/);
  const loop = shell.slice(shell.indexOf('run_perf_a1_cached_frame() ('));
  assert.doesNotMatch(loop.slice(loop.indexOf('attempt_file=')), /logcat -b events[^\n]*2>\/dev\/null/, 'no silent events read in the decision');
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

test('#968: one display for the suite; the rule changes it only when it must, and waits', () => {
  const rule = readFileSync(
    new URL('../../app/src/androidTest/java/nl/atlas/gallery/S24DisplayRule.kt', import.meta.url),
    'utf8',
  );
  const evaluate = rule.slice(
    rule.indexOf('override fun evaluate()'),
    rule.indexOf('private fun changeDisplay'),
  );
  // A display that is already the wanted one is left alone: no change, no reset.
  const untouched = evaluate.slice(evaluate.indexOf('if (found?.mode == wanted)'), evaluate.indexOf('changeDisplay('));
  assert.match(untouched, /base\.evaluate\(\)\s+return/);
  assert.doesNotMatch(untouched, /shell\(/);
  // Otherwise both the change and the way back go through the awaited path,
  // and the way back restores what was found, not a blanket reset.
  assert.equal(evaluate.match(/changeDisplay\(/g).length, 2);
  assert.doesNotMatch(evaluate, /shell\(/);
  assert.match(evaluate, /found\?\.takeIf \{ it\.sizeOverridden \}/);
  assert.match(evaluate, /found\?\.takeIf \{ it\.densityOverridden \}/);
  const change = rule.slice(
    rule.indexOf('private fun changeDisplay'),
    rule.indexOf('* Never fails a test'),
  );
  assert.ok(change.indexOf('display()') < change.indexOf('commands.forEach'));
  assert.ok(change.indexOf('navigationBar()') < change.indexOf('commands.forEach'));
  assert.ok(change.indexOf('commands.forEach') < change.indexOf('awaitNavigationBarRescaled('));
  // It waits for the event (the bar at its rescaled height), not for quiet time,
  // it never fails a test by itself, and a timeout teaches it nothing.
  assert.match(rule, /basis\.toFloat\(\) \* displayNow\.density \/ displayBefore\.density/);
  const wait = rule.slice(
    rule.indexOf('private fun awaitNavigationBarRescaled'),
    rule.indexOf('private fun display()'),
  );
  assert.doesNotMatch(wait, /throw |error\(|check\(|assert/);
  assert.match(wait, /navigation bar did not reach/);
  assert.equal(wait.match(/settled\[displayNow\] = /g).length, 1);
  assert.ok(wait.indexOf('settled[displayNow] = now') < wait.indexOf('SystemClock.sleep(POLL_MS)'));
  assert.match(wait, /if \(settled\.isEmpty\(\)\)/);

  // The shard script sets the display once around the connected suite and puts it back.
  const script = readFileSync(
    new URL('../../scripts/ci_android_upgrade_emulator.sh', import.meta.url),
    'utf8',
  );
  const set = script.indexOf('\ns24_display_968 set\n');
  const suite = script.indexOf('gradle :app:connectedDebugAndroidTest');
  const reset = script.indexOf('\ns24_display_968 reset\n');
  assert.ok(set > 0 && set < suite && suite < reset);
  assert.match(script, /adb shell wm size 1080x2340 \|\| true\n\s+adb shell wm density 450 \|\| true/);
});
