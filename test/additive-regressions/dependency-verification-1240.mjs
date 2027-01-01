// #1240 PRIV-5: the committed list of library digests, and the script that refreshes it.
// Offline: the comparison inside scripts/refresh_dependency_verification.sh runs as it is, with
// only its one network function (`fetch`) replaced by a made-up repository.
import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const read = (path) => readFileSync(join(root, path), 'utf8');
const METADATA = 'gradle/verification-metadata.xml';
const FROZEN = 'docs/testing/priv5-candidate-verification-metadata.xml';
const SCRIPT = 'scripts/refresh_dependency_verification.sh';

const script = read(SCRIPT);
const compare = script.slice(script.indexOf('# BEGIN COMPARE'), script.indexOf('# END COMPARE'));

// {"group:module:version:file": [every digest listed for it]}
const listed = (xml) => {
  const out = {};
  for (const [, g, m, v, body] of xml.matchAll(/<component group="([^"]+)" name="([^"]+)" version="([^"]+)">(.*?)<\/component>/gs)) {
    for (const [, file, digests] of body.matchAll(/<artifact name="([^"]+)">(.*?)<\/artifact>/gs)) {
      out[`${g}:${m}:${v}:${file}`] = [...digests.matchAll(/value="([0-9a-f]+)"/g)].map((d) => d[1]);
    }
  }
  return out;
};

test('the committed list is strict: descriptors checked, one SHA-256 per file, nothing waved through', () => {
  const xml = read(METADATA);
  assert.match(xml, /<configuration>\s*<verify-metadata>true<\/verify-metadata>\s*<verify-signatures>false<\/verify-signatures>\s*<\/configuration>/);
  assert.doesNotMatch(xml, /trusted-artifacts|ignored-key|trusted-key|key-server|also-trust|<md5|<sha1|<sha512|<pgp/);
  const files = listed(xml);
  assert.ok(Object.keys(files).length > 1000);
  for (const [file, digests] of Object.entries(files)) {
    assert.equal(digests.length, 1, file);
    assert.match(digests[0], /^[0-9a-f]{64}$/, file);
  }
});

test('no file of the reviewed inventory of 2026-12 is trusted under another digest', () => {
  const now = listed(read(METADATA));
  const frozen = Object.entries(listed(read(FROZEN)));
  assert.equal(frozen.length, 1349);
  // A file may leave the list when its version is no longer used. It may not change.
  for (const [file, digests] of frozen) if (now[file]) assert.deepEqual(now[file], digests, file);
});

test('every AAPT2 is listed for the Mac fallback as well as for Linux', () => {
  const files = Object.keys(listed(read(METADATA))).filter((f) => f.startsWith('com.android.tools.build:aapt2:'));
  const linux = files.filter((f) => f.endsWith('-linux.jar'));
  assert.ok(linux.length >= 1);
  for (const file of linux) assert.ok(files.includes(file.replace(/linux\.jar$/, 'osx.jar')), file);
});

test('no build, workflow or other script refreshes the list or loosens the check', () => {
  const places = ['settings.gradle.kts', 'build.gradle.kts', 'app/build.gradle.kts', 'baselineprofile/build.gradle.kts', 'gradle.properties',
    ...readdirSync(join(root, '.github/workflows')).map((f) => `.github/workflows/${f}`),
    ...readdirSync(join(root, 'scripts')).filter((f) => f.endsWith('.sh') && `scripts/${f}` !== SCRIPT).map((f) => `scripts/${f}`)];
  for (const path of places) {
    assert.doesNotMatch(read(path), /write-verification-metadata|dependency-verification[= ](?:off|lenient)|dependency\.verification[= ](?:off|lenient)|refresh_dependency_verification/, path);
  }
});

const A = 'a'.repeat(64);
const B = 'b'.repeat(64);
const SETTINGS = '<verify-metadata>true</verify-metadata><verify-signatures>false</verify-signatures>';
const xmlOf = (files, settings = SETTINGS) => '<?xml version="1.0" encoding="UTF-8"?>'
  + `<verification-metadata xmlns="https://schema.gradle.org/dependency-verification"><configuration>${settings}</configuration><components>`
  + Object.entries(files).map(([file, digests]) => {
    const [g, m, v, name] = file.split(':');
    return `<component group="${g}" name="${m}" version="${v}"><artifact name="${name}">`
      + [digests].flat().map((d) => `<sha256 value="${d}" origin="x"/>`).join('') + '</artifact></component>';
  }).join('') + '</components></verification-metadata>';

// repository: {url: text of a .sha256 or .module file}. A URL that is not in it answers 404,
// {status: n} answers that HTTP error each time.
function refresh(baseline, generated, repository = {}, settings = SETTINGS) {
  const dir = mkdtempSync(join(tmpdir(), 'dependency-verification-'));
  try {
    writeFileSync(join(dir, 'baseline.xml'), xmlOf(baseline));
    writeFileSync(join(dir, 'generated.xml'), xmlOf(generated, settings));
    writeFileSync(join(dir, 'repository.json'), JSON.stringify(repository));
    writeFileSync(join(dir, 'compare.py'), compare);
    writeFileSync(join(dir, 'drive.py'), [
      'import json, sys, hashlib, urllib.error',
      'scope = {"__name__": "compare"}',
      'exec(open(sys.argv[1] + "/compare.py").read(), scope)',
      'repository = json.load(open(sys.argv[1] + "/repository.json"))',
      'def fetch(url, whole=False):',
      '    answer = repository.get(url)',
      '    if answer is None: return None',
      '    if isinstance(answer, dict): raise urllib.error.HTTPError(url, answer["status"], "made up", {}, None)',
      '    data = answer.encode()',
      '    return hashlib.sha256(data).hexdigest(), data',
      'scope["fetch"] = fetch',
      'scope["time"].sleep = lambda seconds: None',
      'd = sys.argv[1]',
      'try: scope["main"](d + "/baseline.xml", d + "/generated.xml", d + "/result.xml", "")',
      'except scope["Stop"] as error: sys.exit("STOP: " + str(error))',
    ].join('\n'));
    const run = spawnSync('python3', ['-I', join(dir, 'drive.py'), dir], { encoding: 'utf8' });
    const result = join(dir, 'result.xml');
    return { ok: run.status === 0, text: run.stdout + run.stderr, list: existsSync(result) ? listed(readFileSync(result, 'utf8')) : null };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}
const GOOGLE = 'https://dl.google.com/dl/android/maven2/';
const CENTRAL = 'https://repo.maven.apache.org/maven2/';
const CENTRAL_2 = 'https://repo1.maven.org/maven2/';
const OLD = { 'g.h:old:1:old-1.jar': A };
const stopped = (run, why) => {
  assert.ok(!run.ok, run.text);
  assert.match(run.text, why);
  assert.equal(run.list, null, 'nothing is written');
};

test('the same file with another digest stops the refresh, also when a repository serves that digest', () => {
  stopped(refresh(OLD, { 'g.h:old:1:old-1.jar': B }, { [`${CENTRAL}g/h/old/1/old-1.jar.sha256`]: B }),
    /STOP g\.h:old:1:old-1\.jar: trusted digest a{64}, Gradle now got b{64}/);
});

test('a second digest next to the trusted one stops the refresh', () => {
  stopped(refresh(OLD, { 'g.h:old:1:old-1.jar': [A, B] }), /needs exactly one SHA-256 and no alternative/);
});

test('a new version is accepted with the digest of its repository, and what is not used any more stays', () => {
  const run = refresh(OLD, { 'g.h:old:2:old-2.jar': B }, { [`${CENTRAL}g/h/old/2/old-2.jar.sha256`]: `${B}  old-2.jar\n` });
  assert.ok(run.ok, run.text);
  assert.deepEqual(run.list, { 'g.h:old:1:old-1.jar': [A], 'g.h:old:2:old-2.jar': [B] });
  assert.match(run.text, /no longer requested: g\.h:old:1:old-1\.jar/);
});

test('a new file with another digest than its repository has stops the refresh', () => {
  stopped(refresh(OLD, { ...OLD, 'g.h:new:1:new-1.jar': B }, { [`${GOOGLE}g/h/new/1/new-1.jar.sha256`]: A }),
    /STOP g\.h:new:1:new-1\.jar: Google Maven has digest a{64}.*Gradle used b{64}/);
});

test('a new file that no repository has stops the refresh', () => {
  stopped(refresh(OLD, { ...OLD, 'g.h:new:1:new-1.jar': B }), /not in any repository/);
});

test('without a published digest the bytes of the repository decide', () => {
  const bytes = 'the library';
  const digest = spawnSync('python3', ['-c', `import hashlib; print(hashlib.sha256(b"${bytes}").hexdigest())`], { encoding: 'utf8' }).stdout.trim();
  const repository = { [`${CENTRAL}g/h/new/1/new-1.jar`]: bytes };
  assert.ok(refresh(OLD, { ...OLD, 'g.h:new:1:new-1.jar': digest }, repository).ok);
  stopped(refresh(OLD, { ...OLD, 'g.h:new:1:new-1.jar': B }, repository), /SHA-256|has digest/);
});

test('a refusal (429) is no answer: the other address of Maven Central is asked, else the refresh stops', () => {
  const files = { ...OLD, 'g.h:new:1:new-1.jar': B };
  const path = 'g/h/new/1/new-1.jar.sha256';
  assert.ok(refresh(OLD, files, { [CENTRAL + path]: { status: 429 }, [CENTRAL_2 + path]: B }).ok);
  stopped(refresh(OLD, files, { [CENTRAL + path]: { status: 429 }, [CENTRAL_2 + path]: { status: 429 } }),
    /no usable answer after 6 tries.*HTTPError 429/);
});

test('a file under another name is found through its checked module descriptor only', () => {
  const descriptor = (url) => JSON.stringify({ variants: [{ files: [{ name: 'ui.aar', url, sha256: B }] }] });
  const sha = (text) => spawnSync('python3', ['-c', 'import hashlib,sys; print(hashlib.sha256(sys.stdin.buffer.read()).hexdigest())'], { input: text, encoding: 'utf8' }).stdout.trim();
  const run = (url, listedDigest, at) => refresh(OLD, {
    ...OLD, 'g.h:ui:1:ui-1.module': listedDigest ?? sha(descriptor(url)), 'g.h:ui:1:ui.aar': B,
  }, { [`${GOOGLE}g/h/ui/1/ui-1.module`]: descriptor(url), [`${GOOGLE}${at}.sha256`]: B });
  const good = run('ui-1.aar', null, 'g/h/ui/1/ui-1.aar');
  assert.ok(good.ok, good.text);
  assert.ok(run('../1-jre/ui-1-jre.aar', null, 'g/h/ui/1-jre/ui-1-jre.aar').ok, 'a sibling version, as Guava has');
  stopped(run('../../other/1/other-1.aar', null, 'g/h/other/1/other-1.aar'), /points outside its own module/);
  stopped(run('ui-1.aar', A, 'g/h/ui/1/ui-1.aar'), /ui-1\.module/);
});

test('a new AAPT2 is listed for Linux and macOS, whichever of the two Gradle ran on', () => {
  const at = (os) => `com/android/tools/build/aapt2/9/aapt2-9-${os}.jar.sha256`;
  const files = { ...OLD, 'com.android.tools.build:aapt2:9:aapt2-9-linux.jar': A };
  const run = refresh(OLD, files, { [GOOGLE + at('linux')]: A, [GOOGLE + at('osx')]: B });
  assert.ok(run.ok, run.text);
  assert.deepEqual(run.list['com.android.tools.build:aapt2:9:aapt2-9-osx.jar'], [B]);
  stopped(refresh(OLD, files, { [GOOGLE + at('linux')]: A }), /aapt2-9-osx\.jar is in no repository/);
  const mac = refresh(OLD, { ...OLD, 'com.android.tools.build:aapt2:9:aapt2-9-osx.jar': B }, { [GOOGLE + at('linux')]: A, [GOOGLE + at('osx')]: B });
  assert.deepEqual(mac.list?.['com.android.tools.build:aapt2:9:aapt2-9-linux.jar'], [A], mac.text);
});

test('looser settings in a fresh list stop the refresh', () => {
  stopped(refresh(OLD, OLD, {}, '<verify-metadata>false</verify-metadata><verify-signatures>false</verify-signatures>'), /settings must be exactly/);
  stopped(refresh(OLD, OLD, {}, `${SETTINGS}<trusted-artifacts><trust group="g.h"/></trusted-artifacts>`), /settings must be exactly/);
});
