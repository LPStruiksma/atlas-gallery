#!/usr/bin/env node
// BRAND-VE1-V04R (#1496): checks the proposed hit geometry in the generated V04
// revision SVGs, the same way #1530 checks V01 (check-v01-geometry.mjs).
// Usage (repository root, after build.mjs):
//   node docs/design/lapis/preflight/brand-v01-v05/v04-revision/render/check-geometry.mjs [panels-dir]
// Takes each dashed hit bound (data-annot="hit") at its exact x, y, width, height
// and checks at the assumed 3 px/dp:
//   - width and height >= 48 dp (144 px);
//   - fully inside the app viewport below the status inset and above the nav inset;
//   - every pair of bounds in a panel at least 4 dp (12 px) apart.
// Also fails any hit rect without a data-target name. Writes ../geometry.json and
// exits 1 on any failure. Measures the synthetic drawing only, not Android.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { DP, VW, VH, STATUS, NAV } from '../../render/lib.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const DIR = path.resolve(process.argv[2] || path.resolve(HERE, '..', 'panels'));
const MIN = 48 * DP, GAP = 4 * DP;
const out = { assumed: { pxPerDp: DP, minPx: MIN, minGapPx: GAP, viewport: [0, STATUS, VW, VH - NAV] }, panels: [], failures: [] };

for (const f of fs.readdirSync(DIR).filter((x) => x.endsWith('.svg')).sort()) {
  const svg = fs.readFileSync(path.join(DIR, f), 'utf8');
  const rects = [];
  for (const m of svg.matchAll(/<rect ([^>]*data-annot="hit"[^>]*)\/>/g)) {
    const a = Object.fromEntries([...m[1].matchAll(/([\w-]+)="([^"]*)"/g)].map((x) => [x[1], x[2]]));
    rects.push({ name: a['data-target'] || '(unnamed)', x: +a.x, y: +a.y, w: +a.width, h: +a.height });
  }
  const fail = (msg) => out.failures.push(`${f}: ${msg}`);
  for (const r of rects) {
    if (r.name === '(unnamed)') fail(`hit rect at ${r.x},${r.y} has no data-target (inset helper hit() used?)`);
    if (r.w < MIN || r.h < MIN) fail(`${r.name} ${r.w}x${r.h} px is below ${MIN} px (${(r.w / DP).toFixed(2)} x ${(r.h / DP).toFixed(2)} dp)`);
    if (r.x < 0 || r.x + r.w > VW || r.y < STATUS || r.y + r.h > VH - NAV) fail(`${r.name} [${r.x},${r.y},${r.x + r.w},${r.y + r.h}] leaves the viewport [0,${STATUS},${VW},${VH - NAV}]`);
  }
  for (let i = 0; i < rects.length; i++) for (let j = i + 1; j < rects.length; j++) {
    const a = rects[i], b = rects[j];
    const dx = Math.max(b.x - (a.x + a.w), a.x - (b.x + b.w), 0);
    const dy = Math.max(b.y - (a.y + a.h), a.y - (b.y + b.h), 0);
    const gap = Math.max(dx, dy);
    if (gap < GAP) fail(`${a.name} and ${b.name} are ${gap} px apart (< ${GAP} px)`);
  }
  out.panels.push({ svg: f, targets: rects });
}
fs.writeFileSync(path.resolve(DIR, '..', 'geometry.json'), JSON.stringify(out, null, 1) + '\n');
const all = out.panels.flatMap((p) => p.targets);
console.log(`${out.panels.length} panels, ${all.length} hit bounds, smallest ${Math.min(...all.map((r) => r.w))} x ${Math.min(...all.map((r) => r.h))} px, failures: ${out.failures.length}`);
for (const x of out.failures) console.error(`FAIL ${x}`);
if (out.failures.length) process.exitCode = 1;
