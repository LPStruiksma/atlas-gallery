// DISPOSABLE #579 hosted evidence experiment. Never merge this file.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const tools = fileURLToPath(new URL('../../tools/places_geonames/', import.meta.url));
const download = String.raw`
import hashlib, json, platform, sys, urllib.request
from datetime import datetime, timezone
from pathlib import Path
url, target = sys.argv[1:]
print(json.dumps({"url": url, "utc": datetime.now(timezone.utc).isoformat(),
                  "python": sys.version, "platform": platform.platform()}), flush=True)
digest = hashlib.sha256()
size = 0
with urllib.request.urlopen(url, timeout=20) as response:
    print(json.dumps({"url": url, "final_url": response.geturl(), "http_status": response.status,
                      "last_modified": response.headers.get("Last-Modified"),
                      "content_length": response.headers.get("Content-Length")}), flush=True)
    with Path(target).open("wb") as out:
        while chunk := response.read(1024 * 1024):
            out.write(chunk)
            digest.update(chunk)
            size += len(chunk)
print(json.dumps({"url": url, "bytes": size, "sha256": digest.hexdigest(),
                  "license": "CC BY 4.0; attribution: GeoNames"}), flush=True)
`;

test('DISPOSABLE PLACES-0 public NL archive evidence; never merge', () => {
  const temp = mkdtempSync(join(tmpdir(), 'places-public-probe-'));
  const index = join(temp, 'nl-places.tsv.gz');
  const results = [];
  function run(name, args, timeout) {
    console.log(JSON.stringify({name, args, timeout_ms: timeout}));
    const result = spawnSync('python3', ['-u', ...args], {
      encoding: 'utf8', timeout, killSignal: 'SIGKILL', maxBuffer: 8 * 1024 * 1024,
    });
    console.log(name + ' stdout:\n' + (result.stdout ?? ''));
    console.log(name + ' stderr:\n' + (result.stderr ?? ''));
    if (result.error) console.log(result.error.stack);
    const record = {name, status: result.status, signal: result.signal,
                    error: result.error?.message, code: result.error?.code};
    console.log(JSON.stringify(record));
    results.push(record);
    return result.status === 0 && !result.error;
  }
  try {
    console.log(JSON.stringify({node: process.version, platform: process.platform, arch: process.arch,
      scope: 'Netherlands only; no global or administrative-boundary inference',
      samples: 20000, attribution: 'https://www.geonames.org/export/'}));
    const places = run('public places download', ['-c', download,
      'https://download.geonames.org/export/dump/NL.zip', join(temp, 'NL.zip')], 35000);
    const alt = run('public alternate names download', ['-c', download,
      'https://download.geonames.org/export/dump/alternatenames/NL.zip', join(temp, 'alt-NL.zip')], 35000);
    if (places && alt) {
      const prepared = run('prepare public NL index', [join(tools, 'places_geonames.py'),
        'prepare', '--source', temp, '--output', index, '--country', 'NL'], 25000);
      if (prepared) run('bench public NL index', [join(tools, 'places_geonames.py'),
        'bench', '--index', index, '--samples', '20000'], 90000);
      else console.log('Benchmark not executed: prepare failed; see original output above.');
    } else console.log('Prepare and benchmark not executed: public input download failed; see original output above.');
    run('synthetic regression', [join(tools, 'test_places_geonames.py')], 15000);
    console.log('Raw process outcomes: ' + JSON.stringify(results));
    assert.ok(results.every(x => x.status === 0 && !x.error), 'One or more experiment processes failed; raw stdout/stderr and status above. Accuracy failure is evidence, not a reason to retry.');
  } finally {
    rmSync(temp, {recursive: true, force: true});
  }
});
