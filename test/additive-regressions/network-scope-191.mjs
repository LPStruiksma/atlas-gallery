import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

// #191 (parent #183): INTERNET exists for explicitly user-initiated AI Edit and, since
// USAGE-2 (#2160), for the owner's opt-in daily usage upload to one private repository.
// Background intelligence (scanner, People, visual index, search) stays on-device,
// so no Kotlin source outside those two packages may reach the network.
const root = fileURLToPath(new URL('../../', import.meta.url));
const SRC = join(root, 'app/src/main/java');
const ALLOWED_DIR = 'nl/atlas/gallery/featureaiedit/';
const UPLOAD_DIR = 'nl/atlas/gallery/usageupload/';
const UPLOAD_URL = 'https://api.github.com/repos/LPStruiksma/autodev-private/contents/atlas/usage/';
const SAFE_JAVA_NET = new Set(['URI', 'URLEncoder', 'URLDecoder', 'URISyntaxException']);

// Any java.net use other than the pure string/URI helpers, including wildcard
// imports and fully qualified names; plus javax.net, HTTP client libraries,
// stream/connection openers, sockets, WebView and DownloadManager.
const BANNED = [
  /\bjavax\.net\b/,
  /\b(okhttp3|io\.ktor|retrofit2|com\.android\.volley|org\.apache\.http|android\.net\.http)\b/,
  /\.\s*(openStream|openConnection)\s*\(/,
  /\b(HttpURLConnection|HttpsURLConnection|URLConnection|Socket|ServerSocket|DatagramSocket|SocketFactory|WebView|DownloadManager|Cronet\w*)\b/,
];

export function networkViolations(text) {
  const found = [];
  for (const m of text.matchAll(/\bjava\.net\.(\*|\w+)/g)) {
    if (!SAFE_JAVA_NET.has(m[1])) found.push(m[0]);
  }
  for (const re of BANNED) {
    const m = text.match(re);
    if (m) found.push(m[0]);
  }
  return found;
}

function kotlinFiles(dir) {
  const out = [];
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    if (statSync(p).isDirectory()) out.push(...kotlinFiles(p));
    else if (name.endsWith('.kt')) out.push(p);
  }
  return out;
}

export function offenders(srcRoot) {
  const out = [];
  for (const file of kotlinFiles(srcRoot)) {
    const rel = relative(srcRoot, file).split('\\').join('/');
    if (rel.startsWith(ALLOWED_DIR) || rel.startsWith(UPLOAD_DIR)) continue;
    const hits = networkViolations(readFileSync(file, 'utf8'));
    if (hits.length) out.push(`${rel}: ${hits.join(', ')}`);
  }
  return out;
}

test('manifest declares INTERNET with the AI Edit scope comment and no cleartext', () => {
  const manifest = readFileSync(join(root, 'app/src/main/AndroidManifest.xml'), 'utf8');
  assert.match(manifest, /<!--[^>]*AI Edit[^>]*featureaiedit[\s\S]*?-->\s*<uses-permission android:name="android\.permission\.INTERNET"/);
  assert.match(manifest, /usesCleartextTraffic="false"/);
});

test('only featureaiedit/ and usageupload/ sources may use the network', () => {
  assert.deepEqual(offenders(SRC), [], `network use outside ${ALLOWED_DIR} and ${UPLOAD_DIR}`);
});

/** Every address literal in the usage upload package, and every place that opens one. */
export function uploadScope(files) {
  const code = files.map((text) => text.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|\s)\/\/.*$/gm, '$1'));
  return {
    addresses: code.flatMap((t) => [...t.matchAll(/"([a-z][a-z0-9+.-]*:\/\/[^"$]*)/gi)].map((m) => m[1])),
    opened: code.flatMap((t) => [...t.matchAll(/(?<!\w)(?:URL|URI|URI\.create)\(([^)]*)\)/g)].map((m) => m[1])),
  };
}

test('the usage upload talks only to the private usage folder, over one checked address', () => {
  const files = kotlinFiles(join(SRC, UPLOAD_DIR)).map((f) => readFileSync(f, 'utf8'));
  const { addresses, opened } = uploadScope(files);
  // content://media is what the privacy filter looks for, not an address it opens.
  assert.deepEqual(addresses.filter((a) => !a.startsWith('content://media')), [UPLOAD_URL]);
  assert.deepEqual(opened, ['"$CONTENTS$day/$name"']);
  assert.ok(files.some((t) => t.includes('instanceFollowRedirects = false')), 'a redirect could carry the key elsewhere');
  const extra = uploadScope(['val a = URL("https://example.invalid/x")']);
  assert.deepEqual(extra, { addresses: ['https://example.invalid/x'], opened: ['"https://example.invalid/x"'] });
});

test('the fence catches known bypasses outside featureaiedit/ and allows them inside', () => {
  const tmp = mkdtempSync(join(tmpdir(), 'net191-'));
  try {
    const bypasses = {
      wildcard: 'import java.net.*\nfun f() = URL("https://example.invalid").openStream()',
      qualified: 'fun f() = java.net.URL("https://example.invalid").readText()',
      openStream: 'import java.net.URL\nfun f() = URL("https://example.invalid").openStream()',
      connection: 'import java.net.HttpURLConnection\nfun f(c: HttpURLConnection) = c.connect()',
      socket: 'fun f() = java.net.Socket("example.invalid", 443)',
      javax: 'import javax.net.ssl.HttpsURLConnection',
      okhttp: 'import okhttp3.OkHttpClient',
      webview: 'import android.webkit.WebView',
    };
    for (const [name, body] of Object.entries(bypasses)) {
      const outside = join(tmp, 'nl/atlas/gallery', `${name}.kt`);
      const inside = join(tmp, ALLOWED_DIR, `${name}.kt`);
      for (const p of [outside, inside]) {
        mkdirSync(dirname(p), { recursive: true });
        writeFileSync(p, `package x\n${body}\n`);
      }
    }
    const found = offenders(tmp);
    assert.equal(found.length, Object.keys(bypasses).length, found.join('\n'));
    assert.ok(found.every((f) => !f.startsWith(ALLOWED_DIR)));
    // Pure URI helpers stay allowed everywhere.
    assert.deepEqual(networkViolations('import java.net.URI\nimport java.net.URLDecoder'), []);
  } finally {
    rmSync(tmp, { recursive: true, force: true });
  }
});
