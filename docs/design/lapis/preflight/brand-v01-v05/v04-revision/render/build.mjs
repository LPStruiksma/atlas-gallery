#!/usr/bin/env node
// BRAND-VE1-V04R (#1496): writes the corrective V04 panels as SVG.
// Usage (repository root):
//   node docs/design/lapis/preflight/brand-v01-v05/v04-revision/render/build.mjs
//   node docs/design/lapis/preflight/brand-v01-v05/v04-revision/render/png.mjs
//   node docs/design/lapis/preflight/brand-v01-v05/v04-revision/render/check-geometry.mjs
// Output: ../panels/<state>-<theme>.svg and ../panels/index.json. Deterministic.
// Reads the shared #1488 helpers (../../render/lib.mjs) without changing them.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { THEMES, panel, resetIds } from '../../render/lib.mjs';
import { v04r } from './states.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const OUT = path.resolve(HERE, '..', 'panels');
fs.mkdirSync(OUT, { recursive: true });
const index = [];
let overflow = 0;
for (const theme of ['light', 'dark']) {
  for (const p of v04r(theme, THEMES[theme])) {
    resetIds();
    const svg = panel({ id: p.state, ...p })
      .replace('Synthetic illustration for atlas-gallery #1488.', 'Synthetic illustration for atlas-gallery #1496 (V04 revision, #1488 helpers).');
    if (svg.includes('data-overflow="true"')) { overflow++; console.error(`note overflow: ${p.state} ${theme}`); }
    const file = `${p.state}-${theme}.svg`;
    fs.writeFileSync(path.join(OUT, file), svg + '\n');
    index.push({ state: p.state, theme, svg: file, summary: (p.notes.find((n) => n.h === 'State') || { items: [''] }).items[0] });
  }
}
fs.writeFileSync(path.join(OUT, 'index.json'), JSON.stringify(index, null, 1) + '\n');
console.log(`wrote ${index.length} panels to ${path.relative(process.cwd(), OUT)}${overflow ? `, ${overflow} with note overflow` : ''}`);
if (overflow) process.exitCode = 1;
