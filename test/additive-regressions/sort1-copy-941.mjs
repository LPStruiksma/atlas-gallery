// #941: the existing tenant CI discovers this test on every exact PR head.
import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { cpSync, mkdtempSync, readFileSync, writeFileSync, appendFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const evidence = fileURLToPath(new URL('../../docs/design/evidence/sort1-rev3/', import.meta.url));
function run(command, args) {
  const result = spawnSync(command, args, { encoding: 'utf8', timeout: 30000 });
  assert.ifError(result.error);
  return { status: result.status, output: (result.stdout ?? '') + (result.stderr ?? '') };
}
function pass(result) {
  process.stdout.write(result.output);
  assert.equal(result.status, 0, result.output);
}
test('SORT-1: all 24 SVGs are deterministic and pass the mechanical audit', () => {
  const generated = run(process.execPath, [join(evidence, 'generate.mjs'), '--check']);
  pass(generated);
  assert.match(generated.output, /Checked 24 synthetic SVGs/);
  const audit = run('python3', [join(evidence, 'audit.py')]);
  pass(audit);
  assert.match(audit.output, /PASS: 24 SVGs/);
});
test('SORT-1: copy audit ignores non-rendered annotations but rejects both visible patterns', (t) => {
  const scratch = mkdtempSync(join(tmpdir(), 'sort1-copy-'));
  t.after(() => rmSync(scratch, { recursive: true, force: true }));
  const dir = join(scratch, 'evidence');
  cpSync(evidence, dir, { recursive: true });
  const svg = join(dir, 'search-relevance-light.svg');
  const original = readFileSync(svg, 'utf8');
  const copy = '234 matching media for canal';
  assert.ok(original.includes(copy));
  const audit = () => run('python3', [join(dir, 'audit.py')]);
  const noise = 'Relevance has no direction · external design note';
  appendFileSync(join(dir, 'generate.mjs'), '\n// ' + noise + '\n');
  const annotated = original.replace('</svg>', '<!-- ' + noise + ' --><metadata>' + noise + '</metadata></svg>')
    .replace(copy, '<desc>' + noise + '</desc>' + copy);
  writeFileSync(svg, annotated);
  pass(audit());
  for (const [label, visible] of [
    ['literal sentence', 'Relevance has no direction'],
    ['sentence split across text spans', 'Relevance <tspan>has no direction</tspan>'],
    ['literal separator', 'Results · 234 media'],
    ['XML-escaped separator', 'Results &#xB7; 234 media'],
    ['XML-escaped sentence', 'Relevance has no &#100;irection'],
  ]) {
    writeFileSync(svg, annotated.replace(copy, visible));
    const result = audit();
    assert.equal(result.status, 1, label + ': ' + result.output);
    assert.match(result.output, /search-relevance-light\.svg: forbidden UI copy/, label);
  }
  writeFileSync(svg, annotated);
  pass(audit());
});
