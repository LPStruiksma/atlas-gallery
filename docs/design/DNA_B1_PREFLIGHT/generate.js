function frames(){
var out={};
function frame(name,dark,s,kind){
var c=dark?['#000000','#14152A','#F2F3F8','#9AA0B8','#3448E0','#8C9BFF']:['#FFFFFF','#F2F3F8','#0E1030','#5A5F7A','#2639C9','#2639C9'];var a=[];
function rect(x,y,w,h,r,f){a.push('<rect x="'+x+'" y="'+y+'" width="'+w+'" height="'+h+'" rx="'+r+'" fill="'+f+'"/>');}
function t(x,y,v,z,f,b,anchor){a.push('<text x="'+x+'" y="'+y+'" font-family="Funnel Sans, sans-serif" font-size="'+(z*s)+'" font-weight="'+(b?600:400)+'" fill="'+f+'" text-anchor="'+(anchor||'start')+'">'+v+'</text>');}
function lines(x,y,v,z,f,b){v.forEach(function(q,i){t(x,y+i*Math.ceil(z*1.35*s),q,z,f,b);});}
function button(x,y,w,h,v,primary){rect(x,y,w,h,24,primary?c[4]:c[1]);t(x+w/2,y+h/2+5*s,v,15,primary?'#FFFFFF':c[2],true,'middle');}
function photo(x,y,w,h,sel,alt){rect(x,y,w,h,8,alt?'#B9A28D':'#A8C8D1');a.push('<path d="M'+x+' '+Math.round(y+h*.82)+' L'+Math.round(x+w*.34)+' '+Math.round(y+h*.31)+' L'+Math.round(x+w*.61)+' '+Math.round(y+h*.7)+' L'+Math.round(x+w*.83)+' '+Math.round(y+h*.43)+' L'+(x+w)+' '+Math.round(y+h*.8)+' V'+(y+h)+' H'+x+' Z" fill="'+(alt?'#735A4D':'#426F70')+'"/>');if(sel){a.push('<circle cx="'+(x+w-11)+'" cy="'+(y+11)+'" r="9" fill="'+c[4]+'" stroke="white" stroke-width="2"/><path d="M'+(x+w-15)+' '+(y+11)+' l3 3 6 -6" stroke="white" stroke-width="1.7" fill="none"/>');}}
function row(y,label,detail,sel,alt){photo(24,y,64,58,sel,alt);t(102,y+20*s,label,14,c[2],true);t(102,y+20*s+19*s,detail,14,c[3],false);}
function back(){a.push('<path d="M35 44 L24 55 L35 66 M24 55 H49" fill="none" stroke="'+c[2]+'" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/>');}
rect(0,0,384,832,0,c[0]);a.push('<g font-family="sans-serif" font-size="12" fill="'+c[3]+'"><text x="24" y="23">9:41</text><text x="360" y="23" text-anchor="end">100%</text></g>');rect(140,817,104,4,2,c[3]);
if(kind==='header'||kind==='empty'){
back();if(s===2){lines(24,132,['Exact','copies'],38,c[5],true);}else{t(24,118,'Exact copies',38,c[5],true);}
var y=s===2?256:144;
if(kind==='empty'){rect(24,y,336,56,24,c[1]);t(192,y+34,'No copies to clear',15,c[3],true,'middle');lines(24,y+88,['All copies are kept or protected.','More than one may stay.'],15,c[2],false);row(y+150,'Keep','Copy B01',false,true);row(y+222,'Protected','Copy B02',false,true);}
else{rect(24,y,336,s===2?104:72,24,c[4]);lines(42,y+(s===2?43:29),['Clear all duplicates','248 files, 496 MB'],15,'#FFFFFF',true);var g=y+(s===2?144:102);lines(24,g,[s===2?'248 copies to Trash.':'248 copies will go to Trash.'],15,c[2],false);t(24,g+33*s,'Group A: 250 copies',18,c[2],true);row(g+46*s,'Keep','A001',false,false);row(g+46*s+(s===2?87:72),'Protected','A002',false,false);row(g+46*s+(s===2?174:144),'Selected','A003',true,false);if(s===1){row(g+262,'Selected','A004',true,false);t(24,g+339,'Scroll for 246 more selected copies',14,c[3],false);t(24,g+381,'Group B: 2 protected or kept',18,c[2],true);}}
}else if(kind==='review'||kind==='review-end'){
back();t(24,s===2?128:118,'Review',38,c[5],true);var y=s===2?168:151;
lines(24,y,s===2?['Keeps one of each.','248 files go to Trash.']:['Keeps one of each. 248 files go to Trash.'],15,c[2],false);var n=y+(s===2?86:31);lines(24,n,s===2?['About 496 MB.','Protected copies stay.']:['About 496 MB. Protected copies stay.'],14,c[3],false);n+=s===2?83:26;lines(24,n,s===2?['Two Android requests.']:['Two Android requests (200, then 48).'],14,c[3],false);n+=s===2?48:30;t(24,n,kind==='review-end'?(s===2?'Last copies':'End of reviewed list'):'Group A: 250 copies',18,c[2],true);var r=n+12;
if(kind==='review-end'){if(s===2){row(r,'Selected','A250',true,false);row(r+84,'Keep','B01',false,true);row(r+168,'Protected','B02',false,true);}else{row(r,'Selected','A249',true,false);row(r+72,'Selected','A250',true,false);t(24,r+153,'Group B: 2 copies',18,c[2],true);row(r+165,'Keep','B01',false,true);row(r+237,'Protected','B02',false,true);}}
else{row(r,'Keep','A001',false,false);row(r+(s===2?84:72),'Protected','A002',false,false);row(r+(s===2?168:144),'Selected','A003',true,false);if(s===1){row(r+216,'Selected','A004',true,false);t(24,r+292,'Scroll to inspect the remaining copies',14,c[3],false);}}
if(s===2){rect(0,650,384,158,0,c[0]);button(24,656,336,68,'Move to Trash',true);button(24,734,336,58,'Cancel',false);}else{rect(0,726,384,82,0,c[0]);button(24,738,130,56,'Cancel',false);button(166,738,194,56,'Move to Trash',true);}
}else{
back();if(kind==='complete'){t(24,s===2?128:118,'Trash',38,c[5],true);}else{t(24,118,'Exact copies',38,c[5],true);}var y=kind==='complete'?220:230;
if(kind==='checking'||kind==='progress'){a.push('<path d="M156 188 Q192 144 228 188" fill="none" stroke="'+c[4]+'" stroke-width="3"/><circle cx="209" cy="164" r="12" fill="'+c[4]+'"/>');}
var content={checking:[['Checking the selected','files again…'],['Nothing has moved yet.'],'Cancel'],progress:[['Moving 200 of 248','to Trash'],['200 moved. 48 still to move.'],'Cancel'],first:[['Stopped'],['Nothing was moved to Trash.'],'Done'],denial:[['Stopped'],['200 moved, 48 remaining.','The second request was declined.'],'Done'],verify:[['Stopped'],['200 moved, 48 remaining.','Some copies changed.','No further request was made.'],'Done'],unknown:[['Stopped'],['200 moved, 48 unknown.','Check Trash before trying again.'],'Done'],complete:[['Moved 248 files','to Trash'],s===2?['Kept and protected','copies are still in','your library.']:['Kept and protected copies','are still in your library.'],'Done']}[kind];
lines(24,y,content[0],18,c[2],true);lines(24,y+content[0].length*Math.ceil(18*1.35*s)+24,content[1],15,c[3],false);button(24,s===2?708:738,336,s===2?80:56,content[2],true);
}
out[name+'.svg']='<svg xmlns="http://www.w3.org/2000/svg" width="1080" height="2340" viewBox="0 0 384 832">'+a.join('')+'</svg>\n';
}
frame('01-header-light-100',false,1,'header');frame('02-header-dark-100',true,1,'header');frame('03-all-protected-empty',false,1,'empty');frame('04-review-light-100',false,1,'review');frame('05-review-scroll-end',false,1,'review-end');frame('06-checking',false,1,'checking');frame('07-progress',true,1,'progress');frame('08-first-stop',false,1,'first');frame('09-later-denial',false,1,'denial');frame('10-verification-stop',false,1,'verify');frame('11-unknown',true,1,'unknown');frame('12-completion-100',false,1,'complete');frame('13-header-200',false,2,'header');frame('14-review-200',false,2,'review');frame('15-completion-200',false,2,'complete');frame('16-review-scroll-end-200',false,2,'review-end');return out;
}

function manifest(){let members=[];for(let i=1;i<=250;i++)members.push({id:"A"+String(i).padStart(3,"0"),group:"A",bytes:2000000,state:i===1?"keep":i===2?"protected":"selected"});members.push({id:"B01",group:"B",bytes:2400000,state:"keep"},{id:"B02",group:"B",bytes:2400000,state:"protected"});return {synthetic:true,selectedCount:248,estimatedBytesToTrash:496000000,requestCap:200,members};}

if (typeof require !== 'undefined' && require.main === module) {
  const fs = require('fs'), path = require('path');
  for (const [name, svg] of Object.entries(frames())) fs.writeFileSync(path.join(__dirname,name),svg);
  fs.writeFileSync(path.join(__dirname,'manifest.json'), JSON.stringify(manifest(),null,2)+'\n');
}
