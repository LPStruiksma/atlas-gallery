#!/usr/bin/env python3
"""DNA-B1 editorial pre-build frames. SVG 1080 x 2340 phone plus notes."""
import html, os, sys
OUT=sys.argv[1] if len(sys.argv)>1 else os.path.dirname(__file__)
os.makedirs(OUT,exist_ok=True)
W,H=360,780
LIGHT=dict(bg="#FBFBF8",ink="#0E1030",muted="#5A5F7A",rule="#E3E4EC",active="#2639C9",chip="#EDEEF4",secondary="#2639C9")
DARK=dict(bg="#000000",ink="#F2F3F8",muted="#9AA0B8",rule="#24263A",active="#3448E0",chip="#17192B",secondary="#8C9BFF")
# Re-use the independently licensed, committed Lorem Picsum photos from WORLD-START.
PHOTO="../../world-start-1777/photos"
STATE=[
 ("header","Exact copies", "248 files · about 496 MB", "Clear all duplicates", "A stack from the weekend, one keeper and one protected member remain."),
 ("review","Review duplicates", "248 files to Trash · about 496 MB", "Move to Trash", "One tile per exact group; expand to inspect. Selection frozen once reviewed."),
 ("expanded","Review duplicates","248 files to Trash · about 496 MB","Move to Trash","Expanded photo-group members; no internal fixture IDs rendered."),
 ("empty","Exact copies", "Nothing to clear", None,"Every available copy is kept or protected. No enabled destructive action."),
 ("checking","Checking copies","Nothing moved yet","Cancel","Fresh byte, revision, keeper, permission and protection checks happen before asking Android."),
 ("progress","Moving to Trash","200 moved · 48 remaining","Cancel","Verified first round. Android may ask again; never imply an atomic operation."),
 ("first-stop","Stopped","Nothing moved to Trash","Done","First request was cancelled; return to refreshed Exact copies."),
 ("later-stop","Stopped","200 moved · 48 remaining","Done","Second request was denied. Preserve prior verified Trash moves."),
 ("verify-stop","Stopped","200 moved · 48 remaining","Done","Pre-round verification changed. No second request was launched."),
 ("unknown","Stopped","Some outcomes are unknown","Done","No automatic continuation, rollback, or successful-count inference."),
 ("done","248 files moved","Kept and protected copies remain","Done","Done returns to refreshed Exact copies; photos remain the visual anchor.")
]
def esc(s): return html.escape(str(s),quote=True)
def nonlinear(size,scale):
 if scale==1:return size
 k=min(1.,max(0.,(size-14)/16))
 return size*(2-.6*k)
def fmt(v):return f"{v:.2f}"
def draw(kind,title,sub,action,note,theme,scale):
 t=LIGHT if theme=="light" else DARK
 a=[]
 def rect(x,y,w,h,fill,rx=0,stroke=None):
  a.append(f'<rect x="{fmt(x)}" y="{fmt(y)}" width="{fmt(w)}" height="{fmt(h)}" rx="{rx}" fill="{fill}"'+(f' stroke="{stroke}"' if stroke else "")+'/>')
 def txt(x,y,s,size=14,weight=400,color="ink",family="Funnel Sans",anchor="start"):
  a.append(f'<text x="{fmt(x)}" y="{fmt(y)}" text-anchor="{anchor}" font-family="{family},sans-serif" font-size="{fmt(nonlinear(size,scale))}" font-weight="{weight}" fill="{t.get(color,color)}">{esc(s)}</text>')
 def image(pid,x,y,w,h):
  a.append(f'<image href="{PHOTO}/picsum-{pid}.jpg" x="{x}" y="{y}" width="{w}" height="{h}" preserveAspectRatio="xMidYMid slice"/>')
 def sphere(x,y,active=True):
  a.append(f'<circle cx="{x}" cy="{y}" r="11" fill="{t["bg"]}" stroke="#FFFFFF" stroke-width="2"/><circle cx="{x}" cy="{y}" r="8" fill="{t["active"] if active else t["muted"]}"/>')
  if active:a.append(f'<path d="M{x-4} {y} l3 3 6 -7" fill="none" stroke="#FFFFFF" stroke-width="1.8"/>')
 def button(label):
  if not label:return
  by=H-24-14-58
  rect(20,by,320,58,t["active"],22)
  txt(180,by+36,label,16,600,"#FFFFFF",anchor="middle")
 def header(label):
  txt(20,22,"9:41",13,600)
  txt(340,22,"●  ▰",12,600,anchor="end")
  txt(20,72,"‹",34,300)
  txt(20,116,label,32,700,family="Funnel Display")
  rect(20,133,320,1,t["rule"])
 def group(y,name,count,pid,protect=True,expanded=False):
  image(pid,20,y,112,104)
  txt(148,y+25,name,17,600)
  txt(148,y+53,count,13,400,"muted")
  sphere(316,y+24)
  txt(148,y+80,"Keep 1 · Protected 1" if protect else "Keep 1",12,500,"muted")
  if expanded:
   rect(20,y+116,320,1,t["rule"])
   image(pid,20,y+134,58,58)
   sphere(67,y+146,False)
   txt(94,y+157,"Keep this copy",14,600)
   txt(94,y+178,"Stays in your library",12,400,"muted")
   image(pid,20,y+200,58,58)
   txt(94,y+221,"Protected copy",14,600)
   txt(94,y+241,"Stays in your library",12,400,"muted")
   image(pid,20,y+266,58,58)
   sphere(67,y+277)
   txt(94,y+286,"247 more go to Trash",14,600)
  return y+(420 if expanded else 120)
 rect(0,0,W,H,t["bg"])
 if kind in ("header","empty"):
  header("Exact copies")
  image("164",20,151,320,178)
  txt(20,360,sub,14,500,"muted")
  if kind=="header":
   rect(20,379,320,64,t["active"],21)
   txt(180,405,"Clear all duplicates",15,600,"#FFFFFF",anchor="middle")
   txt(180,425,"248 files · about 496 MB",12,400,"#FFFFFF",anchor="middle")
   txt(20,482,"Exact groups",21,700,family="Funnel Display")
   group(501,"Weekend photographs","+248 copies go to Trash","164")
  else:
   rect(20,385,320,58,t["chip"],20)
   txt(180,419,"No copies to clear",15,600,"muted",anchor="middle")
   group(478,"Weekend photographs","2 protected or kept","164")
 elif kind in ("review","expanded"):
  header("Review duplicates")
  image("164",20,151,320,178)
  txt(20,360,"248 files to Trash · about 496 MB",14,600)
  txt(20,386,"Keeps one of each. Protected copies stay.",12,400,"muted")
  txt(20,432,"Exact groups",21,700,family="Funnel Display")
  group(448,"Weekend photographs","+248 copies go to Trash","164",expanded=(kind=="expanded"))
  if kind=="review":
   group(581,"Garden portraits","2 kept or protected","49")
  button(action)
 else:
  header(title)
  image("164",20,152,320,260)
  rect(20,430,320,1,t["rule"])
  txt(20,476,sub,19,600)
  if kind=="checking":
   txt(20,512,"Checking all reviewed copies",14,400,"muted")
  elif kind=="progress":
   txt(20,512,"Android may ask again",14,400,"muted")
  elif kind=="first-stop":
   txt(20,512,"No copies were moved.",14,400,"muted")
  elif kind=="later-stop":
   txt(20,512,"The next request was declined.",14,400,"muted")
  elif kind=="verify-stop":
   txt(20,512,"Copies changed. Further moves stopped.",13,400,"muted")
  elif kind=="unknown":
   txt(20,512,"Check Trash to see what moved.",14,400,"muted")
  elif kind=="done":
   txt(20,512,"Back to Exact copies",14,400,"muted")
  button(action)
 rect(126,768,108,4,t["ink"],2)
 # Phone within 1080px, notes to right; all callout content outside the screenshot.
 phone="".join(a)
 notes=(f'<rect x="1140" y="0" width="880" height="2340" fill="#F4F4F7"/>'
        f'<text x="1210" y="180" font-size="54" font-family="sans-serif" fill="#0E1030">{esc(kind.upper())}</text>'
        f'<text x="1210" y="245" font-size="30" font-family="sans-serif" fill="#5A5F7A">{theme} · {scale*100}% font</text>'
        f'<foreignObject x="1210" y="335" width="730" height="1700"><div xmlns="http://www.w3.org/1999/xhtml" style="font:35px/1.5 sans-serif;color:#0E1030">{esc(note)}<p>48 dp minimum targets; 36 dp status and 24 dp gesture insets. One Atlas review; Android owns consent. Photos are licensed fixtures, not owner media. Header and summary are not guaranteed runtime layout.</p></div></foreignObject>')
 return f'<svg xmlns="http://www.w3.org/2000/svg" width="2020" height="2340" viewBox="0 0 2020 2340"><g transform="scale(3)">{phone}</g>{notes}</svg>\n'
for kind,title,sub,act,note in STATE:
 for theme in ("light","dark"):
  for s in (1,2):
   name=f"{kind}-{theme}-{s*100}.svg"
   with open(os.path.join(OUT,name),"w") as f:f.write(draw(kind,title,sub,act,note,theme,s))
print("Wrote",len(STATE)*4,"design SVGs")
