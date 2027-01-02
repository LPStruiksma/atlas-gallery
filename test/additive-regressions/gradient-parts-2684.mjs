// #2684: one gradient of more than two parts crashes the emulator that runs our tests (signal 11 in its
// SwiftShader): Skia looks the colours of such a gradient up in an array, with an index it computes for every
// pixel. The app draws a longer fade as gradients of one part (drawDarkInParts). This check names a new
// one before CI loses machines to it. A gradient whose colours come from a variable is not counted.
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { test } from 'node:test';

const files = (dir) => readdirSync(dir, { withFileTypes: true }).flatMap((e) =>
  e.isDirectory() ? files(join(dir, e.name)) : e.name.endsWith('.kt') ? [join(dir, e.name)] : []);

/** The top-level arguments of the call that opens at [open]. */
function args(source, open) {
  const out = [''];
  let depth = 0;
  for (let i = open; i < source.length; i++) {
    const c = source[i];
    if ('([{'.includes(c)) { if (depth++ === 0) continue; }
    if (')]}'.includes(c) && --depth === 0) return out.map((a) => a.trim()).filter(Boolean);
    if (c === ',' && depth === 1) out.push(''); else out[out.length - 1] += c;
  }
  return out;
}

/** The parts of a gradient: a hard edge, two colours at one place, is not a part. */
function parts(source, open) {
  const given = args(source, open);
  const list = given.find((a) => /^(colors\s*=\s*)?(listOf|intArrayOf)\(/.test(a));
  if (list) return args(list, list.indexOf('(')).length - 1;
  const places = given.filter((a) => /\sto\s/.test(a)).map((a) => a.split(/\sto\s/)[0].trim());
  return Math.max(0, new Set(places).size - 1);
}

const call = /\b(?:(?:vertical|horizontal|linear|radial|sweep)Gradient|(?:Linear|Radial|Sweep)Gradient(?:Shader)?)\(/g;

test('the count reads both ways to write a gradient', () => {
  const at = (s) => parts(s, s.indexOf('('));
  assert.equal(at('verticalGradient(0f to A.copy(alpha = 0f), .5f to f(b, c), 1f to C, startY = 2f)'), 2);
  assert.equal(at('verticalGradient(0f to A, .5f to B, .5f to C, 1f to D)'), 2);
  assert.equal(at('verticalGradient(0f to A, .5f to B, .6f to C, 1f to D)'), 3);
  assert.equal(at('verticalGradient(listOf(A, B.copy(1f, 2f), C, D), endY = h)'), 3);
  assert.equal(at('linearGradient(palette)'), 0);
});

test('no gradient in the app or its emulator tests has more than two parts', () => {
  const found = [];
  for (const file of [...files('app/src/main/java'), ...files('app/src/androidTest/java')]) {
    const source = readFileSync(file, 'utf8');
    for (const m of source.matchAll(call)) {
      const n = parts(source, m.index + m[0].length - 1);
      if (n > 2) found.push(`${file}:${source.slice(0, m.index).split('\n').length} has ${n} parts`);
    }
  }
  assert.deepEqual(found, [], 'draw each part on its own, like drawDarkInParts');
});
