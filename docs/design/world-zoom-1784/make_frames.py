#!/usr/bin/env python3
"""WORLD-ZOOM #1784: nine synthetic 1080x2340 photo-frame SVG prototypes.

Reuses the WORLD-START land lattice, photo assets and orthographic projection.
This is design evidence only, not Android implementation or emulator proof.
Run: python3 docs/design/world-zoom-1784/make_frames.py
"""
import html
import os
from pathlib import Path

HERE = Path(__file__).resolve().parent
START = HERE.parent / "world-start-1777"
import json
import math

LAND = json.loads((START / "land-points.json").read_text())
OUT = HERE / "frames"
OUT.mkdir(exist_ok=True)
PHOTO_DIR = os.path.relpath(START / "photos", OUT)
PLACES = {
    "Amsterdam": (52.37, 4.90, 2140, "164"),
    "Lisbon": (38.72, -9.14, 610, "308"),
    "Lake Garda": (45.60, 10.60, 880, "10"),
    "Santorini": (36.40, 25.40, 420, "49"),
    "Tuscany": (43.30, 11.30, 300, "116"),
    "Dolomites": (46.40, 11.80, 260, "287"),
    "London": (51.50, -0.13, 190, "122"),
    "Porto": (41.15, -8.61, 140, "244"),
    "Barcelona": (41.39, 2.17, 120, "57"),
    "Copenhagen": (55.68, 12.57, 90, "188"),
    "Marrakech": (31.63, -7.99, 80, "28"),
    "New York": (40.71, -74.00, 160, "122"),
    "Reykjavik": (64.15, -21.90, 60, "29"),
}
assert sum(v[2] for v in PLACES.values()) == 5450
W, H = 360, 780
LIGHT = {"bg":"#FBFBF8","ink":"#0E1030","sub":"#5A5F7A","mist":"#F2F3F8","globe":"#E4E7F2","land":"#75809C","chip":"#FFFFFF","blue":"#2639C9"}
DARK = {"bg":"#000000","ink":"#F2F3F8","sub":"#9AA0B8","mist":"#14152A","globe":"#191C3D","land":"#9AA0B8","chip":"#14152A","blue":"#3448E0"}

def txt(x,y,value,size,c,weight=400,anchor="start"):
    return f'<text x="{x}" y="{y}" text-anchor="{anchor}" font-family="Funnel Sans, sans-serif" font-size="{size}" font-weight="{weight}" fill="{c}">{html.escape(value)}</text>'

def photo(pid,x,y,w,h,r=8):
    href=f'{PHOTO_DIR}/picsum-{pid}.jpg'
    clip = f"crop-{pid}-{str(x).replace(chr(46), chr(95))}-{str(y).replace(chr(46), chr(95))}"
    return f'<defs><clipPath id="{clip}"><rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}"/></clipPath></defs><image href="{href}" x="{x}" y="{y}" width="{w}" height="{h}" preserveAspectRatio="xMidYMid slice" clip-path="url(#{clip})"/>'

def project(lat,lon,cx,cy,R,lon0=6,lat0=40):
    p=math.radians(lat); l=math.radians(lon-lon0); p0=math.radians(lat0)
    visible=math.sin(p0)*math.sin(p)+math.cos(p0)*math.cos(p)*math.cos(l)
    return (cx+R*math.cos(p)*math.sin(l),cy-R*(math.cos(p0)*math.sin(p)-math.sin(p0)*math.cos(p)*math.cos(l)),visible)

def globe(t,small=False,empty=False,america=False):
    cx,cy,R=180,(348 if small else 370),(104 if small else 142)
    lon0,lat0=(-82,35) if america else (6,40)
    o=[f'<circle cx="{cx}" cy="{cy}" r="{R}" fill="{t["globe"]}"/>']
    dots=[]
    for lat,lon in LAND:
        x,y,v=project(lat,lon,cx,cy,R,lon0,lat0)
        if v>0.02: dots.append(f'<circle cx="{x:.2f}" cy="{y:.2f}" r=".85" opacity="{.18+.36*v:.2f}"/>')
    o.append(f'<g fill="{t["land"]}">'+''.join(dots)+'</g>')
    if empty: return ''.join(o)
    pins=[]
    for name,(lat,lon,count,pid) in PLACES.items():
        x,y,v=project(lat,lon,cx,cy,R,lon0,lat0)
        if v<=.05:continue
        pins.append((name,x,y,count,pid))
        diameter=min(11,4.5+math.log10(count)*1.3)
        o.append(f'<circle cx="{x:.2f}" cy="{y:.2f}" r="{diameter/2+1.6:.2f}" fill="{t["bg"]}"/><circle cx="{x:.2f}" cy="{y:.2f}" r="{diameter/2:.2f}" fill="{t["blue"]}"/>')
    # Photo chips are backed by WORLD-START licensed photos, not placeholders.
    names=["New York"] if america else ["Amsterdam","Lisbon","Lake Garda","Santorini"]
    offsets={"Amsterdam":(9,-42),"Lisbon":(-128,28),"Lake Garda":(9,14),"Santorini":(9,45),"New York":(10,-22)}
    for name,x,y,count,pid in pins:
        if name not in names:continue
        dx,dy=offsets[name]; bx=max(6,min(228,x+dx)); by=max(210,min(480,y+dy))
        o.append(f'<rect x="{bx:.1f}" y="{by:.1f}" width="126" height="43" rx="21.5" fill="{t["chip"]}" opacity=".96"/>')
        o.append(photo(pid,round(bx+4,2),round(by+4,2),35,35,18))
        o.append(txt(round(bx+44,2),round(by+27,2),name,12,t["ink"],600))
    return ''.join(o)

def frame(name,theme="light",sheet=False,america=False,empty=False,year=False,big=False):
    t=LIGHT if theme=="light" else DARK
    o=[f'<svg xmlns="http://www.w3.org/2000/svg" width="1080" height="2340" viewBox="0 0 360 780">',
       f'<title>{html.escape(name)} · WORLD-ZOOM #1784 design study</title>',
       '<desc>Synthetic 1080 by 2340 Pixel Atlas Pictures screen. Reference licensed sample-photo files under world-start-1777/photos. The scene is design evidence and not a running Android screenshot.</desc>',
       '<defs><clipPath id="round8"><rect width="360" height="780" rx="8"/></clipPath><clipPath id="round18"><rect width="360" height="780" rx="18"/></clipPath></defs>',
       f'<rect width="360" height="780" fill="{t["bg"]}"/>',txt(20,25,"9:41",14,t["ink"],600)]
    if year:
        o.extend([txt(20,114,"2025",42,t["ink"],700),txt(20,149,"Year · saved at September 2025",13,t["sub"]),
                  txt(20,201,"September",20,t["ink"],600)])
        photo_ids=["164","308","10","49","116","287","122","244","57"]
        for i,pid in enumerate(photo_ids):
            x=16+(i%3)*110;y=219+(i//3)*110
            o.append(photo(pid,x,y,104,104))
        o.append(txt(20,585,"Your position is preserved",14,t["sub"]))
    else:
        if big:
            # Large text is reflowed, not merely enlarged inside the normal layout.
            if sheet:
                o.append(txt(20,118,"World",72,t["ink"],700))
                o.append(txt(20,162,"No photo places yet" if empty else "13 places · 5,450 photos",22,t["sub"]))
                o.append(txt(20,192,"1,200 without a location",20,t["sub"]))
            else:
                o.append(txt(20,132,"World",84,t["ink"],700))
                o.append(txt(20,180,"No photos with" if empty else "13 places",28,t["sub"]))
                o.append(txt(20,216,"places yet" if empty else "5,450 photos",28,t["sub"]))
                o.append(txt(20,250,"1,200 without a location",23,t["sub"]))
                # Only the idle large-text globe moves down to protect the count lines.
                o.append('<g transform="translate(0 65)">')
        else:
            o.append(txt(20,118,"World",46,t["ink"],700))
            o.append(txt(20,162,"No photos with places yet" if empty else "13 places · 5,450 photos",14,t["sub"]))
            o.append(txt(20,183,"1,200 photos without a location" if empty else "1,200 without a location",14,t["sub"]))
        o.append(globe(t,small=big,empty=empty,america=america))
        if big and not sheet:
            o.append('</g>')
        if america:o.append(txt(22,557,"Drag to turn your world",14,t["sub"]))
    if sheet:
        y=388 if not big else 212
        o.extend([f'<rect x="0" y="{y}" width="360" height="{684-y}" rx="28" fill="{t["bg"]}"/>',
                  f'<rect x="155" y="{y+12}" width="50" height="4" rx="2" fill="{t["sub"]}"/>',
                  txt(20,y+(86 if big else 51),"Amsterdam",60 if big else 32,t["ink"],700),
                  txt(20,y+(138 if big else 79),"2,140 photos",32 if big else 16,t["sub"])])
        if not big:
            for j,pid in enumerate(["164","308","116"]):o.append(photo(pid,20+108*j,y+93,100,72))
            btny=y+184
        else:
            o.append(txt(20,y+183,"Latest photos",30,t["ink"],600))
            o.append(photo("164",20,y+197,150,70))
            btny=y+306
        o.append(f'<rect x="20" y="{btny}" width="320" height="58" rx="24" fill="{t["blue"]}"/>')
        o.append(txt(180,btny+36,"Open",28 if big else 18,"#FFFFFF",600,"middle"))
        if big:
            o.append(txt(20,btny+91,"Swipe down or Back",24,t["sub"]))
            o.append(txt(20,btny+119,"to close",24,t["sub"]))
        else:
            o.append(txt(20,btny+88,"Swipe down or Back to close",13,t["sub"]))
    if not sheet:
        y=595 if big else 585
        if big:
            # At 200%, present choices in two rows rather than clipping.
            for j,word in enumerate(["Day","Month","Year","World"]):
                x=20+(j%2)*166;yy=560+(j//2)*55
                o.append(f'<rect x="{x}" y="{yy}" width="154" height="48" rx="21" fill="{t["blue"] if word=="World" and not year or word=="Year" and year else t["mist"]}"/>')
                o.append(txt(x+77,yy+32,word,24,"#FFFFFF" if word=="World" and not year or word=="Year" and year else t["ink"],600,"middle"))
        else:
            o.append(f'<rect x="18" y="{y}" width="324" height="54" rx="25" fill="{t["mist"]}"/>')
            for j,word in enumerate(["Day","Month","Year","World"]):
                x=19+j*81
                active=word==("Year" if year else "World")
                if active:o.append(f'<rect x="{x}" y="{y+4}" width="80" height="46" rx="22" fill="{t["blue"]}"/>')
                o.append(txt(x+40,y+34,word,14,"#FFFFFF" if active else t["ink"],600,"middle"))
    # Shared Pictures/Collections navigation slab (not a third World tab).
    o.append(f'<rect x="20" y="684" width="320" height="57" rx="28" fill="{t["blue"]}"/>')
    o.append(f'<rect x="26" y="690" width="155" height="45" rx="23" fill="{t["bg"]}"/>')
    o.append(txt(103,720,"Pictures",22 if big else 15,t["blue"],600,"middle"))
    o.append(txt(260,720,"Collections",22 if big else 15,"#FFFFFF",600,"middle"))
    o.append(f'<rect x="126" y="765" width="108" height="4" rx="2" fill="{t["ink"]}"/>')
    o.append('</svg>')
    (OUT/f'{name}.svg').write_text(''.join(o),encoding="utf-8")

for filename,options in [
    ("01-world-idle-light",{}),
    ("02-place-sheet-light",{"sheet":True}),
    ("03-rotate-light",{"america":True}),
    ("04-no-gps-light",{"empty":True}),
    ("05-year-return-light",{"year":True}),
    ("06-world-idle-dark",{"theme":"dark"}),
    ("07-place-sheet-dark",{"theme":"dark","sheet":True}),
    ("08-world-idle-font200",{"big":True}),
    ("09-place-sheet-font200",{"sheet":True,"big":True}),
]: frame(filename,**options)
print("Wrote 9 SVG phone frames to",OUT)
