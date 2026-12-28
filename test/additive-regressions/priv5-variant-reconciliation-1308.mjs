// #1308 PRIV-5A variant reconciliation. Offline only: fixtures run the real
// reconciliation code; the frozen ZIP and the archived live acquisition are
// re-checked from bytes. A green run earns no provenance credit by itself.
import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const dir = join(root, 'docs', 'testing');
const script = join(dir, 'priv5_variant_reconciliation.py');
const py = (...args) =>
  execFileSync('python3', ['-I', script, ...args], { encoding: 'utf8', maxBuffer: 1 << 26 });
const sha = (f) => createHash('sha256').update(readFileSync(join(dir, f))).digest('hex');

test('frozen evidence hashes match the preservation report', () => {
  const report = readFileSync(join(dir, 'PRIV5_BOOTSTRAP_EVIDENCE.md'), 'utf8');
  for (const f of ['priv5-bootstrap-evidence.zip', 'priv5-candidate-verification-metadata.xml', 'priv5_provenance_probe.py']) {
    assert.ok(report.includes(sha(f)), `${f} hash is in the preservation report`);
  }
});

test('row set is derived from provenance.jsonl: 46 rows, 42 AAR + 4 JAR, incl. Guava 697 and 700', () => {
  const d = JSON.parse(py('derive'));
  assert.equal(d.count, 46);
  assert.ok(d.rows.includes(697) && d.rows.includes(700));
  assert.ok(!d.rows.includes(1112) && !d.rows.includes(1114), 'Kotlin rows stay out');
});

test('offline fixtures through the real reconciliation code', () => {
  const results = py('fixtures').trim().split('\n').map((l) => JSON.parse(l));
  assert.ok(results.length >= 28);
  for (const r of results) assert.ok(r.ok, `${r.case}: ${r.result} ${r.reason}`);
  const names = results.map((r) => r.case).join('|');
  for (const needle of ['valid alias', 'sibling', 'ambiguous', 'absent', 'mismatch', 'malformed',
    'missing canonical', 'path escape', 'noncanonical redirect', '429', 'sidecar', 'offline re-check']) {
    assert.ok(names.includes(needle), `fixture covers ${needle}`);
  }
});

test('archived acquisition re-verifies offline from archived bytes', () => {
  const out = JSON.parse(py('verify', join(dir, 'priv5-variant-evidence.zip')).trim().split('\n').pop());
  assert.deepEqual(out, { rows: 46, discrepancies: 0 });
});

test('the report records the archive hash', () => {
  const md = readFileSync(join(dir, 'PRIV5_VARIANT_RECONCILIATION.md'), 'utf8');
  assert.ok(md.includes(sha('priv5-variant-evidence.zip')));
});
