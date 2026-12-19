// Deterministic design-only renderer. Node 18+. Use from the source directory.
import {writeFileSync} from "node:fs";
import {dirname,join} from "node:path";
import {fileURLToPath} from "node:url";
const photos=[{"n":"Mila","crop":[382,441,245,262]},{"n":"Daan","crop":[735,820,232,264]},{"n":"Mum and Dad","crop":[575,1768,146,139]},{"n":"Sanne","crop":[814,1767,146,139]},{"n":"Beach","crop":[69,475,241,247]},{"n":"Coast","crop":[429,1145,238,262]}];
const colors={"light":{"bg":"#FBFBF8","ink":"#0E1030","muted":"#5A5F7A","rule":"#E3E4EC","active":"#2639C9","row":"#F1F1EE","alt":"#FBFBF8"},"dark":{"bg":"#000000","ink":"#F2F3F8","muted":"#9AA0B8","rule":"#24263A","active":"#3448E0","row":"#14151B","alt":"#000000"}};
function frame(theme,large){
let c=colors[theme],a=[],ids=0;
const line=(s)=>a.push(s);
const box=(x,y,w,h,fill,rx=0)=>line(`<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${rx}" fill="${fill}"/>`);
const text=(x,y,s,size,col=c.ink,weight=500,anchor="start")=>line(`<text x="${x}" y="${y}" font-family="Arial,sans-serif" font-size="${size}" font-weight="${weight}" fill="${col}" text-anchor="${anchor}">${s.replace(/&/g,"&amp;")}</text>`);
function photo(x,y,w,h,crop,rad=12){const id="img"+ids++;const [sx,sy,sw,sh]=crop;
line(`<defs><clipPath id="${id}"><rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${rad}"/></clipPath></defs><g clip-path="url(#${id})"><svg x="${x}" y="${y}" width="${w}" height="${h}" viewBox="${sx} ${sy} ${sw} ${sh}" preserveAspectRatio="xMidYMid slice"><image x="0" y="0" width="1080" height="2337" href="source-editorial.jpg"/></svg></g>`)}
line(`<?xml version="1.0" encoding="UTF-8"?>`);
line(`<svg xmlns="http://www.w3.org/2000/svg" width="1080" height="2340" viewBox="0 0 1080 2340" role="img" aria-label="Synthetic SEND-TO-PEOPLE Editorial ${theme}${large?" 200 percent":""} preflight frame, not Android output">`);
box(0,0,1080,2340,c.bg);
text(54,large?104:132,"Atlas",54,c.active,700);
text(54,large?233:250,"6 selected",large?85:83,c.ink,700);
line(`<line x1="54" y1="${large?266:285}" x2="1026" y2="${large?266:285}" stroke="${c.rule}" stroke-width="3"/>`);
box(54,large?301:319,972,large?120:132,c.active,60);
text(540,large?378:402,"Share selected photos",51,"#FFFFFF",700,"middle");
text(54,large?459:501,"Sunday, Amsterdam",large?33:39,c.muted);
const tileY=large?481:521,tileH=large?153:174;
for(let i=0;i<6;i++){let x=54+(i%3)*325,y=tileY+Math.floor(i/3)*(tileH+10), cx=x+277,cy=y+37;
photo(x,y,312,tileH,photos[i].crop);
line(`<circle cx="${cx}" cy="${cy}" r="30" fill="${c.active}" stroke="#FFFFFF" stroke-width="5"/>`);
text(cx,cy+12,String(i+1),32,"#FFFFFF",700,"middle")}
const sheet=large?853:955;
box(0,sheet,1080,2340-sheet,c.bg,52);box(485,sheet+19,110,8,c.rule,4);
if(large){text(54,967,"Send to the people",66,c.ink,700);text(54,1045,"in them",66,c.ink,700);text(54,1120,"4 reviewed people",40,c.muted)}else{text(54,1090,"Send to the people in them",55,c.ink,700);text(54,1164,"4 reviewed people",37,c.muted)}
const listY=large?1170:1220,rowH=large?244:186;
line(`<defs><clipPath id="peopleScroll"><rect x="46" y="${listY}" width="990" height="${large?820:760}"/></clipPath></defs><g clip-path="url(#peopleScroll)">`);
for(let i=0;i<4;i++){const p=photos[i],y=listY+i*rowH;box(54,y+5,972,rowH-14,i%2?c.alt:c.row,12);photo(74,y+(large?28:20),large?132:142,large?132:142,p.crop);
if(large){const label=p.n==="Mila"?["Mila van de","Waterlinie"]:p.n==="Daan"?["Daan"]:p.n==="Mum and Dad"?["Mum and","Dad"]:["Sanne Alexandra","van Noord"];text(240,y+90,label[0],56,c.ink,700);if(label[1])text(240,y+148,label[1],56,c.ink,700);text(240,y+205,"in 1 photo",39,c.muted)}else{text(247,y+83,p.n,45,c.ink,700);text(247,y+138,"in 1 photo",35,c.muted);text(982,y+105,"›",56,c.ink,500,"end")}}
line(`</g>`);
if(large){box(1037,1170,7,820,c.rule,3);box(1037,1260,7,266,c.muted,3)}
const footer=large?1986:1998;
box(0,footer,1080,2340-footer,c.bg);line(`<line x1="0" y1="${footer}" x2="1080" y2="${footer}" stroke="${c.rule}" stroke-width="3"/>`);
box(54,footer+35,972,118,c.active,59);text(540,footer+112,"Send to all 4",51,"#FFFFFF",700,"middle");
box(54,footer+175,972,113,c.row,56);text(540,footer+248,"Other ways",48,c.ink,700,"middle");
line("</svg>");return a.join("\n")+"\n";
}
const dir=dirname(fileURLToPath(import.meta.url));
for(const [name,theme,large] of [["13-editorial-evidence-light.svg","light",false],["14-editorial-evidence-dark.svg","dark",false],["15-editorial-evidence-font200.svg","light",true]]) writeFileSync(join(dir,name),frame(theme,large),"utf8");
