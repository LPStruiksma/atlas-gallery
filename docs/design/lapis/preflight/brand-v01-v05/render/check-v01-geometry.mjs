#!/usr/bin/env node
// BRAND-VE1-V01R (#1530): checks the V01 viewer hit geometry in the generated SVGs.
// Usage (repository root, after build.mjs):
//   node docs/design/lapis/preflight/brand-v01-v05/render/check-v01-geometry.mjs
// Reads every ../states/v01/*.svg, takes each dashed hit bound (data-annot="hit")
// at its exact x, y, width and height, and checks at the assumed 3 px/dp:
//   - width and height >= 48 dp (144 px);
//   - fully inside the app viewport below the status inset and above the nav inset;
//   - no two bounds in a panel overlap or share an edge (gap >= 1 px).
// Writes ../states/v01-geometry.json (every rect plus any failure) and exits 1 on
// any failure. This measures the synthetic drawing only, not an Android runtime.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { DP, VW, VH, STATUS, NAV } from './lib.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const DIR = path.resolve(HERE, '..', 'states', 'v01');
const MIN = 48 * DP;
const out = { assumed: { pxPerDp: DP, minPx: MIN, viewport: [0, STATUS, VW, VH - NAV] }, panels: [], failures: [] };

for (const f of fs.readdirSync(DIR).filter((x) => x.endsWith('.svg')).sort()) {
  const svg = fs.readFileSync(path.join(DIR, f), 'utf8');
  const rects = [];
  for (const m of svg.matchAll(/<rect ([^>]*data-annot="hit"[^>]*)\/>/g)) {
    const a = Object.fromEntries([...m[1].matchAll(/([\w-]+)="([^"]*)"/g)].map((x) => [x[1], x[2]]));
    rects.push({ name: a['data-target'] || '(unnamed)', x: +a.x, y: +a.y, w: +a.width, h: +a.height });
  }
  const fail = (msg) => out.failures.push(`${f}: ${msg}`);
  // Chrome-hidden panels have no drawn controls: the whole media is the show-controls tap target.
  for (const r of rects) {
    if (r.w < MIN || r.h < MIN) fail(`${r.name} ${r.w}x${r.h} px is below ${MIN} px (${(r.w / DP).toFixed(2)} x ${(r.h / DP).toFixed(2)} dp)`);
    if (r.x < 0 || r.x + r.w > VW || r.y < STATUS || r.y + r.h > VH - NAV) fail(`${r.name} [${r.x},${r.y},${r.x + r.w},${r.y + r.h}] leaves the viewport [0,${STATUS},${VW},${VH - NAV}]`);
  }
  for (let i = 0; i < rects.length; i++) for (let j = i + 1; j < rects.length; j++) {
    const a = rects[i], b = rects[j];
    if (a.x < b.x + b.w + 1 && b.x < a.x + a.w + 1 && a.y < b.y + b.h + 1 && b.y < a.y + a.h + 1) fail(`${a.name} and ${b.name} overlap or touch`);
  }
  out.panels.push({ svg: `v01/${f}`, minW: rects.length ? Math.min(...rects.map((r) => r.w)) : null, minH: rects.length ? Math.min(...rects.map((r) => r.h)) : null, targets: rects });
}
fs.writeFileSync(path.resolve(DIR, '..', 'v01-geometry.json'), JSON.stringify(out, null, 1) + '\n');
const n = out.panels.reduce((s, p) => s + p.targets.length, 0);
console.log(`${out.panels.length} V01 panels, ${n} hit bounds, smallest ${Math.min(...out.panels.filter((p) => p.minW).map((p) => p.minW))} x ${Math.min(...out.panels.filter((p) => p.minH).map((p) => p.minH))} px, failures: ${out.failures.length}`);
for (const x of out.failures) console.error(`FAIL ${x}`);
if (out.failures.length) process.exitCode = 1;
