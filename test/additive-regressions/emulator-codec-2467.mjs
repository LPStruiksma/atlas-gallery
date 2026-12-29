import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';

const first = 'Original failure: java.lang.IllegalStateException: c2.android.avc.encoder gave no input buffer at frame 4: waited 30118 ms (limit 30000 ms), last dequeueInputBuffer=-1';
const second = 'java.lang.IllegalStateException: Timed out waiting for c2.android.avc.encoder input at frame 4, last dequeueInputBuffer=-1';
const failure = (name, ...trace) => [`failed: ${name}`, ...trace, `finished: ${name}`];
const one = 'one(nl.atlas.gallery.A)';
const two = 'two(nl.atlas.gallery.B)';

function replay(lines, stalled) {
  const dir = mkdtempSync(join(tmpdir(), 'atlas-codec-'));
  try {
    writeFileSync(join(dir, 'adb'), `#!/bin/bash
if [[ $1 == logcat ]]; then
  echo '12-28 13:27:01.000  110  111 I init    : starting service media.swcodec'
  cat "$FIXTURE"
else
  echo "$*"
fi
`, { mode: 0o755 });
    const log = join(dir, 'codec.txt');
    const input = lines.map(line => '12-28 13:28:01.000 2969 3000 E TestRunner: ' + line + '\n').join('');
    writeFileSync(join(dir, 'fixture'), input);
    const run = spawnSync('python3', ['scripts/ci_codec_watch.py', log], {
      env: { ...process.env, FIXTURE: join(dir, 'fixture'), PATH: dir + ':' + process.env.PATH }, timeout: 5000, encoding: 'utf8',
    });
    assert.equal(run.status, stalled ? 42 : 0, run.stderr);
    assert.ok(readFileSync(log, 'utf8').endsWith('starting service media.swcodec\n' + input));
    if (stalled) {
      assert.match(run.stdout, /::error::.*c2\.android\.avc\.encoder.*one.*two/);
      assert.match(run.stdout, /shell am force-stop nl\.atlas\.gallery\n/);
    } else assert.doesNotMatch(run.stdout, /force-stop|::error::/);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

test('two different tests starved of AVC input end the emulator suite', () => {
  replay([...failure(one, first), ...failure(two, second, '    at example.Fixture.encode(Fixture.kt:42)')], true);
});
test('duplicate traces, cleanup warnings and other encoders leave the suite running', () => {
  replay([...failure(one, first, first), ...failure(one, first), 'c2.android.avc.encoder did not stop (#2369)',
    ...failure(two, second.replace('avc', 'hevc'))], false);
});
