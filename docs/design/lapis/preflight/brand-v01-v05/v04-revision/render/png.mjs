#!/usr/bin/env node
// BRAND-VE1-V04R (#1496): rasterises ../panels/*.svg (adapted from the #1488 png.mjs) at native size
// (device scale 1) with Chromium via Playwright, using the bundled Funnel fonts
// from app/src/main/res/font so the PNGs show the intended faces. The SVG files
// themselves fall back to Arial when opened without those fonts.
// Usage (repository root): node docs/design/lapis/preflight/brand-v01-v05/v04-revision/render/png.mjs
// Also writes ../panels/overview.png (25% scale contact sheet, NOT native).
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const { chromium } = require('playwright');
const HERE = path.dirname(fileURLToPath(import.meta.url));
const STATES = path.resolve(HERE, '..', 'panels');
const ROOT = path.resolve(HERE, '../../../../../../..');
const font = (f) => fs.readFileSync(path.join(ROOT, 'app/src/main/res/font', f)).toString('base64');
const CSS = `@font-face{font-family:'Funnel Display';src:url(data:font/ttf;base64,${font('funnel_display.ttf')})}
@font-face{font-family:'Funnel Sans';src:url(data:font/ttf;base64,${font('funnel_sans.ttf')})}
html,body{margin:0;padding:0;background:#fff}svg{display:block}`;
const only = process.argv.slice(2);
const index = JSON.parse(fs.readFileSync(path.join(STATES, 'index.json'), 'utf8')).map((e) => ({ child: 'v04r', ...e }));
const browser = await chromium.launch();
const page = await browser.newPage({ deviceScaleFactor: 1 });
const report = [];
for (const child of [...new Set(index.map((e) => e.child))]) {
  if (only.length && !only.includes(child)) continue;
  const entries = index.filter((e) => e.child === child);
  for (const e of entries) {
    const svg = fs.readFileSync(path.join(STATES, e.svg), 'utf8');
    const [, w, h] = svg.match(/width="(\d+)" height="(\d+)"/);
    await page.setViewportSize({ width: +w, height: +h });
    await page.setContent(`<!doctype html><html><head><style>${CSS}</style></head><body>${svg}</body></html>`);
    await page.evaluate(async () => { await document.fonts.load("700 40px 'Funnel Display'"); await document.fonts.load("40px 'Funnel Sans'"); await document.fonts.load("600 40px 'Funnel Sans'"); await document.fonts.ready; });
    const fontsOk = await page.evaluate(() => document.fonts.check("40px 'Funnel Sans'") && document.fonts.check("40px 'Funnel Display'"));
    // Measure real text extents (Funnel metrics): board text past the panel edge,
    // or app text past the viewport, is reported as clipped.
    const clipped = await page.evaluate(() => {
      const svg = document.querySelector('svg');
      const W = +svg.getAttribute('width');
      const vp = svg.querySelector('g[data-viewport]');
      const [vw, vh] = vp.getAttribute('data-viewport').split('x').map(Number);
      const out = [];
      for (const t of svg.querySelectorAll('text')) {
        const b = t.getBBox();
        const inVp = vp.contains(t);
        const limit = inVp ? vw : W;
        if (inVp && b.y > vh) continue; // below a portrait viewport is never drawn
        if (b.x + b.width > limit + 1 || b.x < -1) out.push(`${inVp ? 'viewport' : 'board'}: ${t.textContent.slice(0, 60)}`);
      }
      return out;
    });
    const out = path.join(STATES, e.svg.replace(/\.svg$/, '.png'));
    await page.screenshot({ path: out, clip: { x: 0, y: 0, width: +w, height: +h } });
    report.push({ ...e, png: e.svg.replace(/\.svg$/, '.png'), width: +w, height: +h, fontsOk, clippedText: clipped });
    if (clipped.length) console.error(`clipped text in ${e.svg}:\n  ${clipped.join('\n  ')}`);
  }
  // Overview: light row above dark row, 25% scale.
  const states = [...new Set(entries.map((e) => e.state))];
  const cells = ['light', 'dark'].map((th) => states.map((s) => {
    const e = entries.find((x) => x.state === s && x.theme === th);
    return `<img src="data:image/png;base64,${fs.readFileSync(path.join(STATES, e.svg.replace(/\.svg$/, '.png'))).toString('base64')}" style="height:585px;margin:8px">`;
  }).join('')).map((r) => `<div style="display:flex;align-items:flex-start">${r}</div>`).join('');
  await page.setViewportSize({ width: 800, height: 600 });
  await page.setContent(`<!doctype html><html><body style="margin:0;background:#d0d0d0;display:inline-block"><div style="display:inline-block">${cells}</div></body></html>`);
  const box = await page.evaluate(() => { const r = document.body.firstElementChild.getBoundingClientRect(); return { w: Math.ceil(r.width), h: Math.ceil(r.height) }; });
  await page.setViewportSize({ width: box.w, height: box.h });
  await page.screenshot({ path: path.join(STATES, 'overview.png'), fullPage: true });
}
await browser.close();
// Palette-quantise (Pillow) when available; otherwise keep the 24-bit PNGs.
const pngs = report.map((r) => path.join(STATES, r.png)).concat(fs.readdirSync(STATES).filter((f) => f === 'overview.png').map((f) => path.join(STATES, f)));
const q = spawnSync('python3', ['-I', path.join(HERE, '../../render/quantize.py'), ...pngs], { stdio: 'inherit' });
console.log(q.status === 0 ? 'quantised to 256 colours' : `quantise skipped (exit ${q.status}): PNGs stay 24-bit`);
const prev = fs.existsSync(path.join(STATES, 'render-index.json')) ? JSON.parse(fs.readFileSync(path.join(STATES, 'render-index.json'), 'utf8')) : [];
const merged = [...prev.filter((p) => !report.some((r) => r.svg === p.svg)), ...report].sort((a, b) => a.svg.localeCompare(b.svg));
fs.writeFileSync(path.join(STATES, 'render-index.json'), JSON.stringify(merged, null, 1) + '\n');
const nClip = report.filter((r) => r.clippedText.length).length;
console.log(`rendered ${report.length} PNGs; fonts loaded in ${report.filter((r) => r.fontsOk).length}; panels with clipped text: ${nClip}`);
if (nClip) process.exitCode = 1;
