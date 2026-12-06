#!/usr/bin/env node
// Synthetic proposals only. Reuse baseline Quiet Frame helpers read-only.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
import { THEMES, type, rect, text, para, strip, icon, hit, focus,
  statusBar, navBar, resetIds, ANNOT } from '../render/lib.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(HERE, '../../../../../..');
const require = createRequire(import.meta.url);
const options = [
  'Media count, fewest first', 'Media count, most first',
  'Name, A to Z', 'Name, Z to A',
  'Most recent, oldest first', 'Most recent, newest first',
  'First appearance, oldest first', 'First appearance, newest first',
  'Random', 'Random, reverse',
];
const modes = [
  { id: 'text-200', w:1080, h:2340, left:0, right:0, ime:840, scale:2 },
  { id: 'landscape', w:2340, h:1080, left:96, right:96, ime:396, scale:1 },
];
const named = { name:'Maya Jansen', count:'97 photos and 4 videos', date:'Latest 28 October', seed:5 };
const index = [];
const target = (n,x,y,w,h) => {
  if(w<144 || h<144) throw new Error('proposed target below 48 dp: '+n);
  return hit(x,y,w,h)+focus(n,x+w-26,y+26);
};
function chrome(m,t) {
  return rect(0,0,m.w,m.h,t.ground) +
    '<g transform="translate('+m.left+',0)">'+statusBar(t.ink,null,m.w-m.left-m.right)+'</g>' +
    rect(0,76,m.left,m.h-76,t.mist)+rect(m.w-m.right,76,m.right,m.h-76,t.mist);
}
function row(m,t,T,x,y,w,p,sh,n) {
  let s='', yy=y+12;
  for (const [value,role,color] of [[p.name,T.section,t.ink],[p.count,T.secondary,t.ink],[p.date,T.secondary,t.muted]]) {
    const a=para(x+12,yy,value,w-24,role,color); s+=a.svg; yy+=a.h;
  }
  s+=strip(x+12,yy+8,w-24,sh,p.seed); yy+=sh+20;
  return {svg:s+target(n,x,y,w,yy-y),h:yy-y};
}
function keyboard(m,t) {
  // A deliberately assumed system IME, not a measured keyboard or app control.
  const y=m.h-m.ime, w=m.w-m.left-m.right, rh=Math.floor((m.ime-84)/4);
  let s=rect(m.left,y,w,m.ime,t.imeBg);
  for(const [j,letters] of ['qwertyuiop','asdfghjkl','zxcvbnm'].entries()){
    const kw=(w-32)/10, off=(10-letters.length)*kw/2;
    [...letters].forEach((ch,i)=>{
      const x=m.left+16+off+i*kw, ky=y+8+j*rh;
      s+=rect(x+5,ky,kw-10,rh-10,t.imeKey,12)+text(x+kw/2,ky+rh*.62,ch,{size:Math.min(44,rh*.52),fill:t.imeInk,anchor:'middle'});
    });
  }
  s+=rect(m.left+w*.24,y+3*rh+8,w*.52,rh-10,t.imeKey,12);
  return s+navBar(t.imeInk,m.w,m.h);
}
function search(m,t,zero){
  const T=type(m.scale), x=m.left+24, right=m.w-m.right-24, y=88;
  const landscape=m.scale===1, fieldRight=landscape?right-860:right, fieldX=x+156;
  let s=chrome(m,t)+icon('back',x+72,y+72,t.ink)+target(1,x,y,144,144);
  s+=rect(fieldX,y,fieldRight-fieldX,144,t.mist,72);
  s+=text(fieldX+30,y+100,zero?'zq':'ma',{size:T.body.size,fill:t.ink});
  s+=target(2,fieldX,y,fieldRight-fieldX-144,144);
  s+=icon('close',fieldRight-72,y+72,t.ink)+target(3,fieldRight-144,y,144,144);
  const cy=landscape?y:y+160, cx=landscape?fieldRight+18:x;
  const chip=(n,xx,w,label,selected)=>{
    const role=T.nav;
    return rect(xx,cy,w,144,selected?t.fill:t.mist,72)+
      text(xx+w/2,cy+72+role.size*.32,label,{size:role.size,weight:600,fill:selected?t.onBrand:t.text,anchor:'middle'})+
      target(n,xx,cy,w,144);
  };
  s+=chip(4,cx,landscape?280:350,'People',true);
  s+=chip(5,cx+(landscape?296:366),landscape?510:630,'Whole library',false);
  const top=cy+160, bottom=m.h-m.ime, avail=bottom-top;
  if(zero){
    const p=para(x+18,top+Math.max(0,(avail-T.body.lh*2)/2),'No matching people',right-x-36,T.body,t.ink);
    s+=p.svg;
  } else {
    const a=row(m,t,T,x,top,right-x,named,landscape?120:200,6);
    if(a.h>avail) throw new Error(m.id+' result exceeds assumed IME viewport');
    s+=a.svg;
  }
  return s+keyboard(m,t);
}
function sort(m,t){
  const T=type(m.scale), x=m.left+24, right=m.w-m.right-24, end=m.h-84;
  const top=m.scale===2?260:180, start=top+168, cap=end-start-20, rows=[];
  for(const [i,label] of options.entries()){
    const p=para(x+130,0,label,right-x-170,T.body,t.ink);
    rows.push({i,label,h:Math.max(144,p.h+24)});
  }
  // Whole-row scroll snapshots at contiguous positions. These are not pagination UI:
  // selection is immediate and the actual sheet remains one continuous scroll list.
  const pages=[];let current=[], used=0;
  for(const a of rows){
    if(used+a.h>cap && current.length){pages.push(current);current=[];used=0;}
    if(a.h>cap) throw new Error('sort row exceeds viewport: '+a.label);
    current.push(a);used+=a.h;
  }
  if(current.length)pages.push(current);
  return pages.map((items,page)=>{
    let s=chrome(m,t)+text(x+24,190,'People',{size:72,weight:700,fill:t.text,family:T.title.family})+
      rect(m.left,76,m.w-m.left-m.right,end-76,t.scrim);
    s+=rect(m.left,top,m.w-m.left-m.right,m.h-top,t.mist,66);
    s+=rect(m.w/2-48,top+15,96,12,t.muted,6);
    s+=text(x+24,top+116,'Sort people',{size:T.section.size,weight:600,fill:t.ink})+focus(1,right-40,top+95);
    let yy=start;
    for(const a of items){
      const selected=a.i===1;
      s+='<circle cx="'+(x+64)+'" cy="'+(yy+a.h/2)+'" r="30" fill="none" stroke="'+(selected?t.fill:t.muted)+'" stroke-width="6"/>';
      if(selected)s+='<circle cx="'+(x+64)+'" cy="'+(yy+a.h/2)+'" r="16" fill="'+t.fill+'"/>';
      s+=para(x+130,yy+12,a.label,right-x-170,T.body,t.ink).svg+target(a.i+2,x,yy,right-x,a.h);
      yy+=a.h;
    }
    const barH=Math.max(50,Math.round(cap*items.length/options.length));
    const barY=start+Math.round((cap-barH)*page/Math.max(1,pages.length-1));
    s+=rect(right+8,barY,8,barH,t.muted,4)+navBar(t.ink,m.w,m.h);
    return {svg:s,choices:items.map(a=>a.label),page:page+1,pages:pages.length};
  });
}
function browse(m,t){
  const T=type(m.scale), x=m.left+24,right=m.w-m.right-24;
  let s=chrome(m,t);
  s+=icon('back',x+72,160,t.ink)+target(1,x,88,144,144);
  for(const [i,k] of ['sort','search','more'].entries()){
    const xx=right-432+i*144;
    s+=icon(k,xx+72,160,t.ink)+target(i+2,xx,88,144,144);
  }
  s+=text(x+24,360,'People',{size:T.title.size,weight:700,fill:t.text,family:T.title.family});
  const a=row(m,t,T,x,410,right-x,named,200,5);
  s+=a.svg;
  const yy=410+a.h+60;
  // Neutral default, not an invented face, date, name or full-photo strip.
  s+=rect(x+24,yy+20,216,216,t.mist,108)+icon('people',x+132,yy+128,t.muted,1.3);
  const label=para(x+264,yy+24,'Add name',right-x-288,T.section,t.ink);
  const count=para(x+264,yy+24+label.h,'5 faces',right-x-288,T.secondary,t.muted);
  s+=label.svg+count.svg+target(6,x,yy,right-x,Math.max(264,48+label.h+count.h));
  return s+navBar(t.ink,m.w,m.h);
}
function write(m,t,state,body,notes){
  const name=m.id+'-'+state+'-'+t.name;
  const svg='<svg xmlns="http://www.w3.org/2000/svg" width="'+m.w+'" height="'+m.h+'" viewBox="0 0 '+m.w+' '+m.h+'"><title>'+name+'</title>'+body+'</svg>';
  fs.writeFileSync(path.join(HERE,name+'.svg'),svg+'\n');
  index.push({name,theme:t.name,width:m.w,height:m.h,svg:name+'.svg',png:name+'.png',...notes});
}
for(const t of Object.values(THEMES)){
  for(const m of modes){
    for(const zero of [false,true]){
      resetIds();
      write(m,t,zero?'search-empty':'search-results',search(m,t,zero),{assumedIme:m.ime,focus:zero?'Back, edit, clear, People, Whole library, empty announcement':'Back, edit, clear, People, Whole library, named result'});
    }
    resetIds();
    for(const p of sort(m,t))write(m,t,'sort-scroll-'+p.page,p.svg,{scrollPosition:p.page,scrollPositions:p.pages,choices:p.choices,selected:'Media count, most first',action:'Select applies immediately; Back or scrim dismisses without change'});
  }
  resetIds();
  write(modes[0],t,'unnamed',browse(modes[0],t),{focus:'Back, Sort, Search, More, named album, Add name opens review if available',fixtureFaceCount:5});
}
fs.writeFileSync(path.join(HERE,'index.json'),JSON.stringify(index,null,2)+'\n');
if(process.argv.includes('--svg-only')) process.exit(0);
const {chromium}=require('playwright');
const font=(name)=>fs.readFileSync(path.join(ROOT,'app/src/main/res/font',name)).toString('base64');
const css="@font-face{font-family:'Funnel Display';src:url(data:font/ttf;base64,"+font('funnel_display.ttf')+")}"+
  "@font-face{font-family:'Funnel Sans';src:url(data:font/ttf;base64,"+font('funnel_sans.ttf')+")}html,body{margin:0;padding:0}svg{display:block}";
const browser=await chromium.launch();
const page=await browser.newPage({deviceScaleFactor:1});
const report=[];
try{
  for(const e of index){
    await page.setViewportSize({width:e.width,height:e.height});
    await page.setContent('<style>'+css+'</style>'+fs.readFileSync(path.join(HERE,e.svg),'utf8'));
    await page.evaluate(async()=>{await document.fonts.load("40px 'Funnel Sans'");await document.fonts.load("700 40px 'Funnel Display'");await document.fonts.ready;});
    const result=await page.evaluate(()=>{
      const svg=document.querySelector('svg'),w=+svg.getAttribute('width'),h=+svg.getAttribute('height');
      const clipped=[...svg.querySelectorAll('text')].filter(el=>{const b=el.getBoundingClientRect();return b.left<0||b.top<0||b.right>w||b.bottom>h;}).map(el=>el.textContent);
      return {clipped,fontsOk:document.fonts.check("40px 'Funnel Sans'")&&document.fonts.check("700 40px 'Funnel Display'")};
    });
    await page.screenshot({path:path.join(HERE,e.png)});
    report.push({...e,...result});
  }
} finally {await browser.close();}
fs.writeFileSync(path.join(HERE,'render-report.json'),JSON.stringify(report,null,2)+'\n');
if(report.some(e=>!e.fontsOk||e.clipped.length))process.exitCode=1;
