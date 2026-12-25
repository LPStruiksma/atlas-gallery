// Renders each V06–V10 contact sheet into light (x=0) and dark (x=1080) 1080x2340 PNGs.
// Usage: REPO=<repo root> node render.mjs <dir with SVGs> <output dir>
// Needs: npm i @resvg/resvg-js@2.6.2 (resolved from NODE_PATH-style createRequire at $RESVG_DIR).
import {createRequire} from 'module';
import fs from 'fs';import path from 'path';import crypto from 'crypto';
const {Resvg}=createRequire((process.env.RESVG_DIR||process.cwd())+'/')('@resvg/resvg-js');
const [src,out]=process.argv.slice(2);
const root=process.env.REPO;
const names=['v06-declutter-photo-dna','v07-settings-whats-new','v08-stories','v09-albums','v10-selection'];
for(const n of names){
  const svg=fs.readFileSync(path.join(src,n+'.svg'),'utf8');
  for(const [theme,x] of [['light',0],['dark',1080]]){
    // Only the root size/viewBox change (window onto one 1080x2340 panel); drawing content is untouched.
    const s=svg.replace('width="2160" height="2340" viewBox="0 0 2160 2340"',`width="1080" height="2340" viewBox="${x} 0 1080 2340"`);
    if(s===svg) throw new Error('no header match '+n);
    const r=new Resvg(s,{font:{fontFiles:[root+'/app/src/main/res/font/funnel_display.ttf',root+'/app/src/main/res/font/funnel_sans.ttf'],loadSystemFonts:false,defaultFontFamily:'Funnel Sans'}});
    const png=r.render().asPng();
    fs.writeFileSync(path.join(out,`${n.split('-')[0]}-${theme}.png`),png);
  }
}
