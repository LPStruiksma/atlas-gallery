// DNA-B1 docs-only synthetic editorial frame source. Reproducible, not runtime proof.
// Usage: node make_editorial_frames.js [output directory]
const STATES=[
  [
    "header",
    "Exact copies",
    "248 files · about 496 MB",
    "Clear all duplicates",
    "Header action stages eligible exact copies; kept and protected members stay."
  ],
  [
    "review",
    "Review duplicates",
    "248 files to Trash · about 496 MB",
    "Move to Trash",
    "One Atlas review, grouped by the original photograph; no system dialog drawn."
  ],
  [
    "expanded",
    "Review duplicates",
    "248 files to Trash · about 496 MB",
    "Move to Trash",
    "Expanded representative group: one keeper, one protected member, 248 eligible copies."
  ],
  [
    "empty",
    "Exact copies",
    "Nothing to clear",
    null,
    "No eligible copies; keepers and every protected copy remain."
  ],
  [
    "checking",
    "Checking copies",
    "Nothing moved yet",
    "Cancel",
    "Fresh byte, revision, keeper, protection, permission and scope checks precede Android consent."
  ],
  [
    "progress",
    "Moving to Trash",
    "200 moved · 48 remaining",
    "Cancel",
    "Only confirmed MediaStore outcomes counted; Android may ask again."
  ],
  [
    "first-stop",
    "Stopped",
    "Nothing moved to Trash",
    "Done",
    "First request was cancelled before any verified move."
  ],
  [
    "later-stop",
    "Stopped",
    "200 moved · 48 remaining",
    "Done",
    "Later Android denial leaves previously verified moves in recoverable Trash."
  ],
  [
    "verify-stop",
    "Stopped",
    "200 moved · 48 remaining",
    "Done",
    "Media changed before the next request; no additional consent launched."
  ],
  [
    "unknown",
    "Stopped",
    "Some outcomes are unknown",
    "Done",
    "Ambiguous MediaStore state stops continuation; no inferred counts, rollback or retries."
  ],
  [
    "done",
    "248 files moved",
    "Kept and protected copies remain",
    "Done",
    "All eligible copies verified in Trash; Done returns to refreshed Exact copies."
  ]
];
function renderFrame(s,theme,zoom){
const [kind,title,sub,action,note]=s;
const big=zoom===200;
const p=theme==="light"?
{bg:"#FBFBF8",ink:"#0E1030",muted:"#5A5F7A",rule:"#E3E4EC",active:"#2639C9",chip:"#EDEEF4",brand:"#2639C9"}:
{bg:"#000000",ink:"#F2F3F8",muted:"#9AA0B8",rule:"#24263A",active:"#3448E0",chip:"#17192B",brand:"#8C9BFF"};
const svg=[],defs=[];
const f=n=>Number(n).toFixed(2);
const e=v=>String(v).replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;").replace(/"/g,"&quot;");
const fs=n=>big?n*(2-0.6*Math.min(1,Math.max(0,(n-14)/16))):n;
function rect(x,y,w,h,fill,rad=0,stroke){svg.push(`<rect x="${f(x)}" y="${f(y)}" width="${f(w)}" height="${f(h)}" rx="${rad}" fill="${fill}"${stroke?` stroke="${stroke}"`:""}/>`);}
function rawText(x,y,s,size=14,weight=400,color="ink",font="Funnel Sans",anchor="start"){
svg.push(`<text x="${f(x)}" y="${f(y)}" text-anchor="${anchor}" font-family="${font},sans-serif" font-size="${f(fs(size))}" font-weight="${weight}" fill="${p[color]||color}">${e(s)}</text>`);
}
function measure(s,size){return [...s].reduce((a,c)=>a+((c===" ")?0.27:/[MW@]/.test(c)?0.85:/[.,:·iIl1]/.test(c)?0.31:0.54),0)*fs(size);}
function wrapText(x,y,s,size,weight,color,maxW,leading=1.19,font="Funnel Sans",limit=4){
const words=String(s).split(/\s+/),lines=[],current=[];
for(const word of words){
const trial=[...current,word].join(" ");
if(current.length && measure(trial,size)>maxW){lines.push(current.join(" "));current.length=0;current.push(word);}else{current.push(word);}
}
if(current.length)lines.push(current.join(" "));
const out=lines.slice(0,limit);
out.forEach((v,i)=>rawText(x,y+i*fs(size)*leading,v,size,weight,color,font));
return y+(out.length-1)*fs(size)*leading;
}
function photo(id,x,y,w,h,pid){
defs.push(`<clipPath id="${id}"><rect x="${x}" y="${y}" width="${w}" height="${h}" rx="4"/></clipPath>`);
svg.push(`<image href="../world-start-1777/photos/picsum-${pid}.jpg" x="${x}" y="${y}" width="${w}" height="${h}" preserveAspectRatio="xMidYMid slice" clip-path="url(#${id})"/>`);
}
function selection(x,y,status){
svg.push(`<circle cx="${x}" cy="${y}" r="11" fill="${p.bg}" stroke="${p.ink}" stroke-width="1.5"/>`);
if(status==="selected"){svg.push(`<circle cx="${x}" cy="${y}" r="8" fill="${p.active}"/><path d="M${x-4} ${y} l3 3 6 -7" fill="none" stroke="#FFFFFF" stroke-width="1.8"/>`);}
if(status==="keep"){svg.push(`<circle cx="${x}" cy="${y}" r="6" fill="none" stroke="${p.brand}" stroke-width="2"/>`);}
if(status==="protected"){svg.push(`<path d="M${x} ${y-7} l7 3 v5 q0 6 -7 9 q-7 -3 -7 -9 v-5 Z" fill="none" stroke="${p.brand}" stroke-width="1.9"/>`);}
}
function actionButton(label){if(!label)return;const y=680;rect(20,y,320,64,p.active,21);rawText(180,y+39,label,16,600,"#FFFFFF","Funnel Sans","middle");}
function status(){rawText(20,23,"9:41",13,600);rawText(339,23,"●  ▰",12,600,"ink","Funnel Sans","end");rect(126,768,108,4,p.ink,2);}
function heading(label){
rawText(19,80,"‹",34,300);
const y=116,baseSize=32,maxWidth=314;
const last=wrapText(20,y,label,baseSize,700,"ink",maxWidth,1.05,"Funnel Display",2);
const ruleY=Math.max(138,last+20);rect(20,ruleY,320,1,p.rule);return ruleY;
}
function group(y,label,count,pid,includeSecond=false){
photo(`group-${y}`,20,y,108,104,pid);
wrapText(146,y+25,label,16,600,"ink",166,1.12,"Funnel Sans",2);
const countY=big?y+66:y+50;
const countEnd=wrapText(146,countY,count,12,500,"muted",163,1.04,"Funnel Sans",big?3:2);
selection(324,y+20,"selected");
// Keep the keeper/protection summary below every wrapped count line. At 200%
// the count can occupy two or three lines, so fixed y+88 collides with it.
const statusY=Math.max(y+88,countEnd+fs(12)*1.2);
if(includeSecond)rawText(146,statusY,"Keep 1 · Protected 1",11,500,"muted");
return Math.max(y+112,includeSecond?statusY+fs(11)*0.45:y+112);
}
function noteBox(){
const noteText=`${note} This is an editorial design concept, not Android execution. 48 dp targets; 36 dp status and 24 dp gesture insets. Atlas review precedes Android-owned consent. Existing licensed synthetic photos, no owner media. Exact font and Compose wrapping require runtime proof.`;
const lines=noteText.replace(/&/g,"&amp;").replace(/</g,"&lt;").replace(/>/g,"&gt;");
return `<rect x="1140" y="0" width="880" height="2340" fill="#F4F4F7"/><text x="1210" y="180" font-size="54" font-family="sans-serif" fill="#0E1030">${e(kind.toUpperCase())}</text><text x="1210" y="249" font-size="30" font-family="sans-serif" fill="#5A5F7A">${e(theme)} · ${zoom}% font</text><foreignObject x="1210" y="337" width="735" height="1760"><div xmlns="http://www.w3.org/1999/xhtml" style="font:35px/1.48 sans-serif;color:#0E1030">${lines}</div></foreignObject>`;
}
rect(0,0,360,780,p.bg);
status();
const rule=heading(title);
if(kind==="header"||kind==="empty"){
const heroY=rule+16,heroH=big?Math.max(120,326-heroY):172;
photo("hero",20,heroY,320,heroH,"164");
const sumEnd=wrapText(20,357,sub,14,500,"muted",320,1.22);
if(kind==="header"){
const by=Math.max(410,sumEnd+24),bh=big?106:76;
rect(20,by,320,bh,p.active,20);
rawText(180,by+(big?37:30),"Clear all duplicates",15,600,"#FFFFFF","Funnel Sans","middle");
wrapText(39,by+(big?76:55),"248 files · about 496 MB",12,400,"#FFFFFF",280,1.0);
rawText(20,by+bh+47,"Exact groups",21,700,"ink","Funnel Display");
group(by+bh+68,"Exact photo group","+248 go to Trash","164",true);
}else{
rect(20,425,320,65,p.chip,20);rawText(180,465,"No copies to clear",14,600,"muted","Funnel Sans","middle");
rawText(20,543,"Kept and protected",20,700,"ink","Funnel Display");
photo("protected",20,566,88,87,"164");
wrapText(126,603,"No eligible copies",13,600,"muted",205);
selection(319,588,"protected");
}
}else if(kind==="review"){
const heroY=rule+16,heroH=Math.max(112,322-heroY);
photo("hero",20,heroY,320,heroH,"164");
const sumEnd=wrapText(20,349,"248 files to Trash · about 496 MB",14,600,"ink",320,1.14);
const nextY=sumEnd+30;
const explEnd=wrapText(20,nextY,"Keeps one of each. Protected copies stay.",12,400,"muted",320,1.14);
const sectionY=Math.max(428,explEnd+34);
rawText(20,sectionY,"Exact groups",21,700,"ink","Funnel Display");
const gY=sectionY+21;
group(gY,"Exact photo group","+248 copies go to Trash","164",true);
if(!big){group(gY+119,"Another exact group","2 kept or protected","49",false);}
else rawText(20,652,"1 more protected group",12,500,"muted");
actionButton(action);
}else if(kind==="expanded"){
rawText(20,rule+39,"Exact photo group",19,700,"ink","Funnel Display");
photo("mini",20,rule+58,108,87,"164");
wrapText(148,rule+93,"248 copies to Trash",13,600,"ink",182);
const top=Math.max(317,rule+159);
rawText(20,top,"Review members",20,700,"ink","Funnel Display");
const rows=[
{pid:"164",name:"Keep this copy",more:"Stays in your library",state:"keep"},
{pid:"164",name:"Protected copy",more:"Stays in your library",state:"protected"},
{pid:"164",name:"248 copies to Trash",more:"Selected for this review",state:"selected"}
];
rows.forEach((row,i)=>{
const y=top+24+i*91;
photo("member"+i,20,y,77,76,row.pid);
wrapText(111,y+26,row.name,13,600,"ink",185,1.08);
wrapText(111,y+55,row.more,11,400,"muted",199,1.06);
selection(319,y+15,row.state);
if(i<2)rect(111,y+83,229,1,p.rule);
});
actionButton(action);
}else{
const heroY=rule+16,heroH=Math.max(184,400-heroY);
photo("hero",20,heroY,320,heroH,"164");
const last=wrapText(20,455,sub,19,600,"ink",320,1.11);
const msgs={
checking:"Checking reviewed copies",
progress:"Android may ask again",
"first-stop":"No copies were moved.",
"later-stop":"The next request was declined.",
"verify-stop":"Copies changed. No further moves.",
unknown:"Check Trash to see what moved.",
done:"Done returns to Exact copies"
};
wrapText(20,last+43,msgs[kind],13,400,"muted",320,1.16);
actionButton(action);
}
const drawing=`<defs>${defs.join("")}</defs>${svg.join("")}`;
return `<svg xmlns="http://www.w3.org/2000/svg" width="2020" height="2340" viewBox="0 0 2020 2340"><g transform="scale(3)">${drawing}</g>${noteBox()}</svg>\n`;
}
if (require.main === module) {
  const fs=require('node:fs'),path=require('node:path');
  const out=path.resolve(process.argv[2]||__dirname);
  fs.mkdirSync(out,{recursive:true});
  for(const s of STATES)for(const theme of ['light','dark'])for(const zoom of [100,200]){
    fs.writeFileSync(path.join(out,`${s[0]}-${theme}-${zoom}.svg`),renderFrame(s,theme,zoom));
  }
  process.stdout.write('Wrote 44 synthetic SVGs to '+out+'\\n');
}
module.exports={STATES,renderFrame};
