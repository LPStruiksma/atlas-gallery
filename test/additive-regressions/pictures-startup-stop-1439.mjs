// #1439 (BRAND-L8-F2): the emulator script, the test manifest and the release seam. What the app
// itself does is proven by PicturesStartupStopTest, PicturesStartupJvmTest, PicturesTopJvmTest,
// DayRowsStartupPrefixTest and GalleryPublishedInventoryTest.
import test from 'node:test';
import assert from 'node:assert/strict';
import { chmodSync, existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const read = path => readFileSync(join(root, path), 'utf8');
const device = name => read('app/src/androidTest/java/nl/atlas/gallery/' + name + '.kt');
const between = (code, from, to) => {
  const start = code.indexOf(from);
  assert.ok(start >= 0, 'missing: ' + from);
  const end = code.indexOf(to, start);
  assert.ok(end > start, 'missing after it: ' + to);
  return code.slice(start, end);
};

test('the failing-scan seam does nothing in a release build', () => {
  assert.doesNotMatch(read('app/src/release/java/nl/atlas/gallery/PicturesScanTestSeam.kt'),
    /hook|throw|Mutable/);
});

test('device tests start on one known stop, also in single-class and retry runs', () => {
  // The shard script starts classes with its own arguments, so the listener
  // lives in the test manifest and not in a command line.
  const manifest = read('app/src/androidTest/AndroidManifest.xml');
  assert.match(manifest, /android:name="listener"\s+android:value="nl\.atlas\.gallery\.testkit\.PicturesStopListener"/);
  assert.ok(device('testkit/PicturesStopListener').includes('class PicturesStopListener'));
});

test('every phase the emulator script starts exists as a device test', () => {
  // A typo here otherwise shows only as "OK (0 tests)" after half an hour of CI.
  const host = read('scripts/ci_android_upgrade_emulator.sh');
  const fixture = device('PerfA1CachedFirstFrameBenchmarkTest');
  const calls = [...host.matchAll(/a1_phase ("?\$?[\w-]+"?) (\w+)(?: "?\$?[\w-]+"?)?(?: (Pictures\w+))?/g)];
  assert.ok(calls.length >= 12, 'found ' + calls.length + ' phases');
  for (const [text, phase, method, owner] of calls) {
    assert.ok(fixture.includes('@Test fun ' + method + '()'), text);
    if (!phase.includes('$')) assert.ok(fixture.includes('"' + phase + '"'), text);
    if (owner) assert.ok(fixture.includes('class ' + owner + ' '), text);
  }
  for (const tag of ['ATLAS_PICTURES_PLAN', 'ATLAS_PICTURES_FRAME', 'ATLAS_PICTURES_STARTUP']) {
    assert.ok(host.includes(tag + ':I'), tag);
    assert.equal(spawnSync('git', ['-C', root, 'grep', '-qF', '"' + tag + '"', '--', 'app/src/main']).status, 0,
      tag + ' is logged by the app');
  }
  assert.ok(existsSync(join(root, 'scripts/ui-evidence.d/1439-pictures-startup.txt')));
});

test('the scale run comes before the upgrade suite, on release code and only on an emulator', () => {
  const host = read('scripts/ci_android_upgrade_emulator.sh');
  const entry = between(host, 'if [[ "${ATLAS_PERF_A1_SCALE:-0}" == "1" ]]; then',
    'gradle -p upgrade-baseline :app:assembleDebug');
  assert.match(entry, /GITHUB_ACTIONS/);
  assert.match(entry, /ro\.kernel\.qemu/);
  // #603: a debug build runs interpreted and answers nothing about a phone.
  assert.match(entry, /:app:assembleNonMinifiedRelease/);
  assert.doesNotMatch(entry, /assembleDebug /);
  assert.ok(existsSync(join(root, between(entry, 'cp app/', ' app/src/nonMinifiedRelease').slice(3))));
  // perf-a1-scale.yml looks for this line as it stands.
  assert.match(entry, /^ *run_perf_a1_cached_frame 150000$/m);
  assert.match(entry, /^ *run_perf_a1_cached_frame 250000$/m);
  assert.match(entry, /^  exit "\$scale_status"$/m);
});

test('the library the host places has the names, days and shapes the device test expects', () => {
  const run = spawnSync('python3', [join(root, 'scripts/test_generate_perf_a1_library.py')], { encoding: 'utf8' });
  assert.equal(run.status, 0, run.stdout + run.stderr);
  const library = read('scripts/generate_perf_a1_library.py');
  const fixture = device('PerfA1CachedFirstFrameBenchmarkTest');
  assert.match(library, /day = \(index - 1\) \/\/ 9 if index <= FIRST else \(index - 1 - FIRST\) \/\/ 6/);
  assert.match(library, /^FIRST = 150_000$/m);
  assert.match(library, /^NEWEST = 1_700_000_000$/m);
  assert.match(fixture, /if \(index <= 150_000\) \(index - 1\) \/ 9 else \(index - 150_001\) \/ 6/);
  assert.match(fixture, /1_700_000_000_000L - day \* 86_400_000L/);
  assert.match(library, /SHAPES = \(\(96, 160\), \(160, 96\), \(96, 96\), \(72, 192\), \(192, 72\), \(128, 96\)\)/);
  assert.match(fixture, /listOf\(96 to 160, 160 to 96, 96 to 96,\s+72 to 192, 192 to 72, 128 to 96\)/);
  for (const name of ['ATLAS-PerfA1A', 'IMG_PERFA1A_']) {
    assert.ok(library.includes('"' + name + '"') && fixture.includes('"' + name + '"'), name);
  }
});

// The cold-start arm itself, run with an `adb` that answers like a phone: every start is a new
// process that logs a cached page, a completed frame, the refresh, the stop and the warm return.
const coldStarts = (rows, ticket, phase = 'INSTRUMENTATION_STATUS_CODE: 1\\nINSTRUMENTATION_STATUS_CODE: 0\\n\\nOK (1 test)',
  compiled = 'speed-profile') => {
  const host = read('scripts/ci_android_upgrade_emulator.sh');
  const from = host.indexOf('perf_a1_read_fatal_events() {');
  const arm = host.slice(from, host.indexOf('\n)\n', host.indexOf('run_perf_a1_cached_frame() (', from)) + 3);
  const dir = mkdtempSync(join(tmpdir(), 'atlas-1439-'));
  try {
    writeFileSync(join(dir, 'pid'), '1000');
    writeFileSync(join(dir, 'adb'), `#!/usr/bin/env bash
echo "$*" >> "${dir}/calls"
pid="$(cat "${dir}/pid")"
case "$*" in
  devices) printf 'List of devices attached\\nemulator-5554\\tdevice\\n' ;;
  *ro.kernel.qemu*) echo 1 ;;
  *ro.product.model*) echo synthetic ;;
  *ro.build.version.sdk*) echo 35 ;;
  *"am instrument"*) printf '${phase}\\n' ;;
  *"am force-stop"*) echo $((pid + 1)) > "${dir}/pid" ;;
  *"shell pidof"*) echo "$pid" ;;
  *"dumpsys package dexopt"*) printf '%s\\n' 'Dexopt state:' '  [com.other]' '    path: /x/base.apk' \\
      '      x86_64: [status=verify] [reason=install] [primary-abi]' '  [nl.atlas.gallery]' '    path: /y/base.apk' \\
      '      x86_64: [status=${compiled}] [reason=cmdline] [primary-abi]' '        [location is /y/oat/x86_64/base.odex]' ;;
  *"logcat -d"*ATLAS_PERF_A1:I*) printf '%s\\n' \\
      "event=stage stage=sort pid=$pid rows=0 elapsed_ms=0.010 cpu_ms=0.010 began_ms=1.000" \\
      "event=stage stage=decode pid=999 rows=${rows} elapsed_ms=1.000 cpu_ms=1.000 began_ms=1.000" \\
      "event=stage stage=decode pid=$pid rows=${rows} elapsed_ms=$((100 + pid % 10 * 10)).000 cpu_ms=90.000 began_ms=200.000" \\
      "event=stage stage=sort pid=$pid rows=${rows} elapsed_ms=50.500 cpu_ms=40.000 began_ms=400.000" \\
      "event=stage stage=sort pid=$pid rows=${rows} elapsed_ms=999.000 cpu_ms=999.000 began_ms=9000.000" \\
      "event=stage stage=first_rows pid=$pid rows=${rows} elapsed_ms=7.250 cpu_ms=6.000 began_ms=460.000" \\
      "event=cached_draw pid=$pid confirmed_by_ticket=${ticket}" "event=vsync_match pid=$pid" \\
      "mode=cold pid=$pid elapsed_ms=900.000 cached=1 draw=grid frame=completed" "event=refreshed pid=$pid grant=1" \\
      "event=stopped pid=$pid" "mode=warm pid=$pid elapsed_ms=100.000 cached=0 draw=grid frame=completed" ;;
  *"logcat -d"*ATLAS_PICTURES_STARTUP:I*) echo "pid=$pid surface=day stop=MEDIUM" ;;
esac
`);
    chmodSync(join(dir, 'adb'), 0o755);
    spawnSync('git', ['init', '-q', dir]);
    spawnSync('git', ['-C', dir, '-c', 'user.name=x', '-c', 'user.email=x', 'commit', '-q', '--allow-empty', '-m', 'x']);
    const run = spawnSync('bash', ['-c', arm + '\nRUNNER=runner\nrun_perf_a1_cached_frame ' + rows], {
      cwd: dir, encoding: 'utf8', timeout: 120_000,
      env: { ...process.env, GITHUB_ACTIONS: 'true', PATH: dir + ':' + process.env.PATH } });
    const lines = (run.stdout + run.stderr).split('\n');
    return { status: run.status, lines, calls: readFileSync(join(dir, 'calls'), 'utf8').split('\n'),
      count: text => lines.filter(line => line.includes(text)).length };
  } finally { rmSync(dir, { recursive: true, force: true }); }
};

test('150,000 photos: the first page comes from the cache, five times', () => {
  const run = coldStarts(150000, 'none');
  assert.equal(run.status, 0, run.lines.join('\n'));
  assert.equal(run.count('sample mode=cold'), 5);
  assert.equal(run.count('first_draw=cache'), 5);
  assert.equal(run.count('invalid_attempts=0'), 1);
});

test('each start names the steps over the whole library, and the middle of five comes out', () => {
  for (const rows of [150000, 250000]) {
    const run = coldStarts(rows, 'none');
    assert.equal(run.status, 0, run.lines.join('\n'));
    assert.equal(run.count('compiled=speed-profile fixture_rows=' + rows + ' record='), 1);
    // The first run of a step over every photo counts: not the empty list before it, not the one after the scan.
    assert.equal(run.count('sample stages index=1 pid=1001 decode_ms=110.000 decode_cpu_ms=90.000 sort_ms=50.500 ' +
      'sort_cpu_ms=40.000 first_rows_ms=7.250 first_rows_cpu_ms=6.000 all_rows_ms=none all_rows_cpu_ms=none ' +
      'decode_sort_ms=160.500 compiled=speed-profile fixture_rows=' + rows), 1, run.lines.join('\n'));
    assert.equal(run.count('aggregate stages p50_decode_ms=130.000(n=5) '), 1);
    assert.equal(run.count(' p50_all_rows_ms=none(n=0) '), 1);
    assert.equal(run.count(' p50_decode_sort_ms=180.500(n=5) compiled=speed-profile '), 1);
    const handed = run.calls.findIndex(call => call.includes('action.INSTALL_PROFILE nl.atlas.gallery/'));
    const compiling = run.calls.findIndex(call => call.includes('compile -m speed-profile -f nl.atlas.gallery'));
    assert.ok(handed >= 0 && handed < compiling, 'Android has the profile before it compiles: ' + handed + ', ' + compiling);
    assert.equal(run.calls.filter(call => call.includes('atlasPerfA1Phase cleanup ')).length, 0,
      'the next size builds on this library');
  }
});

test('numbers of a build that Android did not compile are marked as such', () => {
  const run = coldStarts(150000, 'none', undefined, 'verify');
  assert.equal(run.count('::warning::PERF-A1A Android reports compiled=verify: these numbers are diagnostic, not the decision'), 1);
  assert.equal(run.count('aggregate stages '), 1);
  assert.equal(run.lines.filter(line => line.includes('aggregate stages ') && line.includes(' compiled=verify ')).length, 1);
});

test('150,000 photos: a first page that waited for the scan is no sample, and three of them fail', () => {
  const run = coldStarts(150000, '7');
  assert.equal(run.status, 1);
  assert.equal(run.count('sample mode=cold'), 0);
  assert.equal(run.count('reason=first_draw_waited_for_scan first_draw=scan_ticket_7'), 2);
  assert.equal(run.count('::error::PERF-A1A the first Pictures page waited for the scan: pid=1003'), 1);
  assert.equal(run.calls.filter(call => call.includes('atlasPerfA1Phase seed ')).length, 3,
    'each new attempt starts from the seeded cache, not from the one the app saved');
});

test('six photos: the scan is over before any page, so that is only counted', () => {
  // The start-up cases that follow want other stops than this phone has; the timed part is done.
  const run = coldStarts(6, '1');
  assert.equal(run.count('sample mode=cold'), 5);
  assert.equal(run.count('first_draw=scan_ticket_1'), 5);
  assert.equal(run.count('after_scan=5'), 1);
});

test('a phase whose test was skipped does not pass', () => {
  // What the runner prints for assumeTrue(false): the start, status -4, and still "OK (1 test)".
  const run = coldStarts(6, 'none', 'INSTRUMENTATION_STATUS_CODE: 1\\nINSTRUMENTATION_STATUS_CODE: -4\\n\\nOK (1 test)');
  assert.equal(run.status, 1);
  assert.equal(run.count('::error::PERF-A1A seed instrumentation did not pass, or its test was skipped'), 1);
  assert.equal(run.count('sample mode=cold'), 0);
});
