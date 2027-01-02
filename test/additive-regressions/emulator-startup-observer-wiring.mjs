// U12e-B (#1417): the #1416 startup observer must run on every ordinary emulator suite shard,
// start before the runner launches the emulator (so before its built-in `input keyevent 82`
// unlock), stop in an always-run step whose status never replaces the suite's own, and keep
// its raw records as an always-uploaded per-shard artifact. This test reads the workflow text
// and then executes the exact wired commands against a fake adb, the way the runner does.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, mkdir, writeFile, readFile, readdir, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';

const exec = promisify(execFile);
const repo = fileURLToPath(new URL('../../', import.meta.url));
const workflow = await readFile(join(repo, '.github/workflows/build-apk.yml'), 'utf8');
const OBSERVER_DIR = '"$RUNNER_TEMP/atlas-startup-observer"';
const SUITE_COMMAND = 'env ATLAS_PHASES=suite ATLAS_SHARD_INDEX=${{ matrix.shard }} ATLAS_SHARD_COUNT="$parts" bash scripts/ci_android_upgrade_emulator.sh';
// #986: the number of parts comes from the checked-out head, see the last test.
const PARTS = `parts="$(sed -n 's/^SHARD_COUNT = //p' scripts/ci_suite_partition.py)"; if [ \${{ matrix.shard }} -ge "$parts" ]; then echo "::notice::This head divides the suite into $parts parts, so part \${{ matrix.shard }} has nothing to run"; exit 0; fi; `;

function job(name) {
  const start = workflow.indexOf(`\n  ${name}:\n`);
  assert.ok(start >= 0, `job ${name} exists`);
  const rest = workflow.slice(start + 1);
  const next = rest.slice(1).search(/\n  [A-Za-z0-9_-]+:\n/);
  return next < 0 ? rest : rest.slice(0, next + 1);
}
function steps(text) {
  return text.split(/\n      - /).slice(1).map(s => '- ' + s);
}
function runBlock(step) {
  const m = step.match(/\n        run: \|\n((?:          .*\n?|\s*\n)+)/);
  assert.ok(m, 'step has a run block');
  return m[1].split('\n').map(l => l.replace(/^ {10}/, '')).join('\n');
}

const shard = job('emulator-ui-shard');
const shardSteps = steps(shard);
const runnerIndex = shardSteps.findIndex(s => s.includes('uses: reactivecircus/android-emulator-runner@v2'));
const runner = shardSteps[runnerIndex];
const stopIndex = shardSteps.findIndex(s => s.includes('run: |') && s.includes('ci_emulator_startup_observer.sh stop'));
const uploadIndex = shardSteps.findIndex(s => s.includes('name: ATLAS-emulator-startup-observer-shard-${{ matrix.shard }}'));
const preLaunch = (runner ?? '').match(/\n          pre-emulator-launch-script: (.+)\n/)?.[1];
const script = (runner ?? '').match(/\n          script: (.+)(?:\n|$)/)?.[1];

test('every suite shard starts the observer from the runner pre-launch hook, before the emulator and its unlock', () => {
  assert.ok(runnerIndex >= 0, 'suite shard uses the emulator runner');
  assert.ok(preLaunch, 'runner has a one-line pre-emulator-launch-script');
  assert.ok(preLaunch.includes(`bash scripts/ci_emulator_startup_observer.sh start ${OBSERVER_DIR}`), preLaunch);
  // A failed observer start is an evidence gap, not a suite failure: the runner would otherwise
  // core.setFailed() the step. Its exit and the raw log stay visible.
  assert.match(preLaunch, /\|\| echo "::warning::[^"]*exit=\$\?/);
  // The suite command and its shard configuration are unchanged and it is the script's last,
  // foreground command, so its exit stays the step's exit.
  assert.ok(script.endsWith(' & ' + SUITE_COMMAND), script);
  // Five shards unless a U6 carry run (#991) plans one.
  assert.ok(shard.includes("shard: ${{ fromJSON(needs.emulator-carry.outputs.shards || '[0,1,2,3,4]') }}"), 'five shards by default');
  // The upgrade lane is not an ordinary suite shard and stays as it was.
  assert.doesNotMatch(job('emulator-upgrade'), /startup_observer/);
});

test('a detached timer ends the capture 60 s into the suite script, before any test runs', () => {
  assert.ok(script.startsWith(PARTS), script);
  const timer = script.slice(PARTS.length, script.length - SUITE_COMMAND.length - 3);
  assert.equal(timer, '(sleep 60; bash scripts/ci_emulator_startup_observer.sh stop "$RUNNER_TEMP/atlas-startup-observer"; echo "startup window stop exit=$?") >> "$RUNNER_TEMP/atlas-startup-observer/window-stop.log" 2>&1 < /dev/null');
});

test('stop runs always, after the runner and before every upload, and never changes the job result', () => {
  assert.ok(stopIndex > runnerIndex, 'stop after the runner');
  const stop = shardSteps[stopIndex];
  assert.match(stop, /\n        if: always\(\)\n/);
  assert.doesNotMatch(stop, /continue-on-error/);
  const body = runBlock(stop);
  assert.ok(body.includes(`ci_emulator_startup_observer.sh stop ${OBSERVER_DIR}`) || body.includes('ci_emulator_startup_observer.sh stop "$dir"'), body);
  assert.match(body, /\|\| rc=\$\?/);
  for (const [i, s] of shardSteps.entries()) {
    if (s.includes('uses: actions/upload-artifact@')) assert.ok(i > stopIndex, 'stop before upload ' + i);
  }
  assert.ok(uploadIndex > stopIndex, 'observer upload after stop');
  const upload = shardSteps[uploadIndex];
  assert.match(upload, /\n        if: always\(\)\n/);
  assert.match(upload, /path: \$\{\{ runner\.temp \}\}\/atlas-startup-observer\//);
  assert.match(upload, /if-no-files-found: warn/);
  // The aggregate only downloads suite evidence (newest attempt per shard, #2694);
  // the observer artifact must not join that merge.
  assert.ok(!'ATLAS-emulator-startup-observer-shard-0'.startsWith('ATLAS-android-UI-evidence-shard-'));
  const summary = job('emulator-ui');
  assert.match(summary, /python3 scripts\/ci_latest_artifacts\.py "\$GITHUB_RUN_ID" 'ATLAS-android-UI-evidence-shard-\*' shards/);
  assert.match(summary, /python3 scripts\/ci_latest_artifacts\.py "\$PRIOR_RUN" 'ATLAS-android-UI-evidence-shard-\[0-9\]' prior/);
  assert.doesNotMatch(summary, /actions\/download-artifact/);
  assert.doesNotMatch(summary, /gh run download "\$PRIOR_RUN"/);
});

const fakeAdb = [
  '#!/usr/bin/env bash',
  '[[ $1 == -e ]] || exit 91',
  'shift',
  'printf "%s\\n" "$*" >> "$FAKE_ROOT/calls"',
  'case "$*" in',
  '  get-state) echo device ;;',
  '  "logcat -b all -v threadtime") echo "BOOT buffered launcher record"; trap \'exit 0\' TERM; while :; do sleep 0.1; done ;;',
  '  "shell date -u +%s.%N") echo "1760000000.5" ;;',
  '  "shell getevent -lt") echo "getevent raw"; sleep 0.2 ;;',
  '  *) echo "raw $*" ;;',
  'esac',
  '',
].join('\n');

test('the wired start line and stop step run as the runner and Actions run them', { timeout: 40000 }, async t => {
  const root = await mkdtemp(join(tmpdir(), 'atlas-observer-wiring-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const bin = join(root, 'bin');
  const temp = join(root, 'runner temp');
  await mkdir(bin);
  await mkdir(temp);
  await writeFile(join(bin, 'adb'), fakeAdb, { mode: 0o700 });
  const env = { ...process.env, PATH: `${bin}:${process.env.PATH}`, RUNNER_TEMP: temp, FAKE_ROOT: root };
  delete env.ADB;
  delete env.ANDROID_SERIAL;
  const out = join(temp, 'atlas-startup-observer');
  const stopBody = runBlock(shardSteps[stopIndex]);
  // Actions' `shell: bash` is `bash --noprofile --norc -eo pipefail {0}`.
  const stop = () => exec('bash', ['--noprofile', '--norc', '-eo', 'pipefail', '-c', stopBody], { cwd: repo, env, timeout: 20000 });

  // Pre-suite exit: the runner never reached the pre-launch hook. Stop still passes.
  const early = await stop();
  assert.match(early.stdout, /observer stop exit=0/);

  // The runner calls exec('sh', ['-c', line]) and waits for it; it must return promptly.
  const began = Date.now();
  await exec('sh', ['-c', preLaunch], { cwd: repo, env, timeout: 10000 });
  assert.ok(Date.now() - began < 8000, 'pre-launch hook returns while the observer keeps running');
  const log = () => readFile(join(out, 'observer.log'), 'utf8').catch(() => '');
  const deadline = Date.now() + 15000;
  while (!(await readdir(out)).some(n => n.startsWith('snapshot-')) || !(await log()).includes('logcat begin')) {
    assert.ok(Date.now() < deadline, 'observer captured logcat and a snapshot');
    await delay(100);
  }
  await delay(1200);
  // The runner's `sh -c` script line: the timer is detached (the line returns with the suite's
  // own exit) and later stops the observer. Same text, with the 60 s shortened and a stand-in suite.
  const line = script.replace('(sleep 60;', '(sleep 1;').replace(SUITE_COMMAND, 'exit 7').replaceAll('${{ matrix.shard }}', '0');
  assert.notEqual(line, script);
  const suite = await exec('sh', ['-c', line], { cwd: repo, env, timeout: 10000 }).then(() => 0, e => e.code);
  assert.equal(suite, 7, 'suite exit is the step exit');
  while (!(await readFile(join(out, 'window-stop.log'), 'utf8').catch(() => '')).includes('startup window stop exit=0')) {
    assert.ok(Date.now() < deadline + 15000, 'window timer stopped the observer');
    await delay(100);
  }
  assert.match(await log(), /worker exit=0/);
  const stopped = await stop();
  assert.match(stopped.stdout, /observer stop exit=0/);
  assert.match(await log(), /already stopped; worker exit=0/);
  assert.match(await readFile(join(out, 'logcat.raw'), 'utf8'), /BOOT buffered launcher record/);
  assert.match(await readFile(join(out, 'observer-stop.status'), 'utf8'), /stop exit=0/);
  // A second stop (e.g. a re-run step) is harmless.
  assert.match((await stop()).stdout, /observer stop exit=0/);
  const calls = await readFile(join(root, 'calls'), 'utf8');
  assert.doesNotMatch(calls, /shell input |logcat -c|reboot|kill-server|settings put/);
});

// A pull request runs main's newest workflow with the scripts of its own head.
test('a head with fewer parts runs them as before, and a part it does not have ends green at once', async t => {
  const root = await mkdtemp(join(tmpdir(), 'atlas-suite-parts-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  await mkdir(join(root, 'scripts'));
  await mkdir(join(root, 'atlas-startup-observer'));
  await writeFile(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'echo "suite $ATLAS_PHASES part $ATLAS_SHARD_INDEX of $ATLAS_SHARD_COUNT"\n');
  const run = async (count, part) => {
    await writeFile(join(root, 'scripts/ci_suite_partition.py'), `import re\nSHARD_COUNT = ${count}\nPREFIX = "x"\n`);
    const line = script.replace('(sleep 60;', '(sleep 0;').replaceAll('${{ matrix.shard }}', part);
    return (await exec('sh', ['-c', line], { cwd: root, env: { ...process.env, RUNNER_TEMP: root }, timeout: 10000 })).stdout.trim();
  };
  assert.equal(await run(4, 3), 'suite suite part 3 of 4');
  assert.equal(await run(4, 4), '::notice::This head divides the suite into 4 parts, so part 4 has nothing to run');
  assert.equal(await run(5, 4), 'suite suite part 4 of 5');
  // The real file names as many parts as the workflow starts.
  const own = (await readFile(join(repo, 'scripts/ci_suite_partition.py'), 'utf8')).match(/^SHARD_COUNT = (\d+)$/m)[1];
  assert.equal(JSON.parse(shard.match(/outputs\.shards \|\| '(\[[^\]]*\])'/)[1]).length, Number(own));
});
