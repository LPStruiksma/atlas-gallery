// #2288 and #24: two steps of build-apk.yml, run here as they stand in the workflow.
// Synthetic Git repositories only; no network, no Gradle, no emulator.
import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const repoRoot = fileURLToPath(new URL('../../', import.meta.url));
const workflow = readFileSync(join(repoRoot, '.github/workflows/build-apk.yml'), 'utf8');

/** The `run: |` text of the step with this name. */
function stepScript(name) {
  const start = workflow.indexOf(`      - name: ${name}\n`);
  assert.notEqual(start, -1, `step "${name}" is in the workflow`);
  const step = workflow.slice(start).split(/\n      - /)[0].split(/\n  \S/)[0];
  const run = step.split('\n        run: |\n')[1];
  assert.ok(run, `step "${name}" has a run block`);
  return run.split('\n').map((line) => line.replace(/^ {10}/, '')).join('\n');
}

function run(cwd, command, args, env = {}) {
  const r = spawnSync(command, args, { cwd, encoding: 'utf8', env: { ...process.env, ...env } });
  assert.ifError(r.error);
  return { status: r.status, out: (r.stdout ?? '') + (r.stderr ?? '') };
}
const git = (cwd, ...args) => {
  const r = run(cwd, 'git', ['-c', 'user.name=t', '-c', 'user.email=t@example.invalid',
    '-c', 'init.defaultBranch=main', '-c', 'advice.detachedHead=false', ...args]);
  assert.equal(r.status, 0, r.out);
  return r.out.trim();
};
function inTemp(body) {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-build-guards-'));
  try { return body(dir); } finally { rmSync(dir, { recursive: true, force: true }); }
}
function commit(repo, message, files) {
  for (const [path, text] of Object.entries(files)) {
    mkdirSync(join(repo, path, '..'), { recursive: true });
    if (text === null) rmSync(join(repo, path)); else writeFileSync(join(repo, path), text);
  }
  git(repo, 'add', '-A');
  git(repo, 'commit', '-qm', message);
  return git(repo, 'rev-parse', 'HEAD');
}

test('the missing-file checker passes its own tests', () => {
  const r = run(repoRoot, 'python3', ['-m', 'unittest', 'discover', '-s', 'scripts', '-p', 'test_ci_require_test_files.py', '-v']);
  process.stdout.write(r.out);
  assert.equal(r.status, 0, r.out);
  assert.match(r.out, /Ran [1-9][0-9]* tests? in /);
});

test('a branch from before a new build test gets the cure, not NO TESTS RAN (#2288)', () => inTemp((dir) => {
  const origin = join(dir, 'origin');
  mkdirSync(origin);
  git(origin, 'init', '-q');
  git(origin, 'config', 'uploadpack.allowAnySHA1InWant', 'true');
  const before = commit(origin, 'before', {
    '.github/workflows/build-apk.yml': "jobs:\n  build:\n    steps:\n      - run: python3 -m unittest discover -s scripts -p 'test_a.py'\n",
    'scripts/test_a.py': '',
  });
  const main = commit(origin, 'main adds a test', {
    '.github/workflows/build-apk.yml': "jobs:\n  build:\n    steps:\n      - run: python3 -m unittest discover -s scripts -p 'test_a.py'\n      - run: python3 -m unittest discover -s scripts -p 'test_b.py'\n",
    'scripts/test_b.py': '',
    'scripts/ci_require_test_files.py': readFileSync(join(repoRoot, 'scripts/ci_require_test_files.py'), 'utf8'),
  });
  const script = stepScript('Name a test file this branch lacks before NO TESTS RAN hides it');
  const check = (head, workflowSha) => {
    const checkout = mkdtempSync(join(dir, 'checkout-'));
    const temp = mkdtempSync(join(dir, 'runner-'));
    git(checkout, 'init', '-q');
    git(checkout, 'remote', 'add', 'origin', `file://${origin}`);
    git(checkout, 'fetch', '-q', '--depth=1', 'origin', head);
    git(checkout, 'checkout', '-q', '--detach', 'FETCH_HEAD');
    return run(checkout, 'bash', ['-c', script], { RUNNER_TEMP: temp, WORKFLOW_SHA: workflowSha, MAIN_SHA: main });
  };
  const old = check(before, main);
  assert.equal(old.status, 1, old.out);
  assert.match(old.out, new RegExp(
    `::error::scripts/test_b\\.py is missing from this branch: it predates main ${main}\\. Merge main into the branch and push again\\.`));
  const current = check(main, main);
  assert.equal(current.status, 0, current.out);
  // No proof of a missing file is no reason to stop.
  const unreadable = check(before, '0'.repeat(40));
  assert.equal(unreadable.status, 0, unreadable.out);
  assert.match(unreadable.out, /::notice::Cannot read the running workflow/);
}));

test('a manual run of main upgrades from the commit before it; every other run is as it was (#24)', () => inTemp((dir) => {
  const origin = join(dir, 'origin');
  mkdirSync(origin);
  git(origin, 'init', '-q');
  const first = commit(origin, 'first', { 'app.txt': '1' });
  const second = commit(origin, 'second', { 'app.txt': '2' });
  git(origin, 'checkout', '-q', '-b', 'topic');
  const topic = commit(origin, 'topic', { 'app.txt': '3' });
  git(origin, 'config', 'uploadpack.allowAnySHA1InWant', 'true');
  const compare = stepScript('Compare a manual run of main with the commit before it');
  const guard = stepScript('Refuse falsely identical baseline and candidate APK sources');
  const upgrade = (candidate, manual) => {
    const work = mkdtempSync(join(dir, 'work-'));
    const baseline = join(work, 'upgrade-baseline');
    mkdirSync(baseline);
    for (const [repo, sha, depth] of [[work, candidate, 1], [baseline, second, manual ? 2 : 1]]) {
      git(repo, 'init', '-q');
      git(repo, 'remote', 'add', 'origin', `file://${origin}`);
      git(repo, 'fetch', '-q', `--depth=${depth}`, 'origin', sha);
      git(repo, 'checkout', '-q', '--detach', 'FETCH_HEAD');
    }
    if (manual) {
      const r = run(work, 'bash', ['-c', compare]);
      assert.equal(r.status, 0, r.out);
    }
    return { baseline: git(baseline, 'rev-parse', 'HEAD'), guard: run(work, 'bash', ['-c', guard]) };
  };
  const main = upgrade(second, true);
  assert.equal(main.baseline, first);
  assert.equal(main.guard.status, 0, main.guard.out);
  const branch = upgrade(topic, true);
  assert.equal(branch.baseline, second);
  assert.equal(branch.guard.status, 0, branch.guard.out);
  // The guard itself still stops equal revisions.
  const equal = upgrade(second, false);
  assert.equal(equal.guard.status, 1);
  assert.match(equal.guard.out, /Need distinct baseline and candidate Git revisions/);

  assert.match(workflow, /if: github\.event_name == 'workflow_dispatch'\n        shell: bash\n        run: \|\n          set -euo pipefail\n          if \[\[ "\$\(git rev-parse HEAD\)"/);
  assert.match(workflow, /fetch-depth: \$\{\{ github\.event_name == 'workflow_dispatch' && 2 \|\| 1 \}\}/);
}));
