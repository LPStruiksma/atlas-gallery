"""Richer synthetic photo scenes (no real photos). Each returns SVG body for viewBox 0 0 vw 100."""
import random

def ridge(r, vw, base, amp, n, rough):
    pts = []
    y = base
    for k in range(n + 1):
        x = vw * k / n
        y = base - amp * (0.5 + 0.5 * r.random()) if k % 2 else base - amp * rough * r.random()
        pts.append(f"{x:.1f} {y:.1f}")
    return "M0 100 L" + " L".join(pts) + f" L{vw:.1f} 100Z"

def mix(c1, c2, t):
    a = [int(c1[i:i+2], 16) for i in (1, 3, 5)]
    b = [int(c2[i:i+2], 16) for i in (1, 3, 5)]
    return "#%02X%02X%02X" % tuple(round(a[j] + (b[j] - a[j]) * t) for j in range(3))

PAL = {
    "alpine":  ("#6E9BD1", "#DCE8F4", "#3B4A63", "#22303F"),
    "dusk":    ("#2B2350", "#F2A07B", "#3A2C4F", "#1A1428"),
    "lake":    ("#86B5E0", "#EEF4F8", "#4D6B55", "#2A3F2E"),
    "beach":   ("#7CC3E8", "#F3F7F9", "#E3CFA4", "#C9A877"),
    "city":    ("#1C2B4A", "#E7896A", "#141B2C", "#0B1020"),
    "forest":  ("#A8C6D9", "#E8EFE8", "#3E5E3A", "#1F3320"),
    "dunes":   ("#F0B37E", "#FBE6CF", "#D98C4F", "#A85E2C"),
    "field":   ("#9CC7E8", "#F4F7F2", "#7BA24E", "#4E7A2E"),
    "snow":    ("#9DB6D6", "#F4F6FA", "#C9D4E2", "#8EA0BA"),
}

def scene(i, kind, vw):
    r = random.Random(i * 7919)
    s1, s2, g1, g2 = PAL[kind]
    o = [f'<linearGradient id="sky{i}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{s1}"/><stop offset="0.75" stop-color="{s2}"/></linearGradient>',
         f'<radialGradient id="glow{i}" cx="{0.2+0.6*r.random():.2f}" cy="0.35" r="0.5"><stop offset="0" stop-color="#FFF6E0" stop-opacity="0.75"/><stop offset="1" stop-color="#FFF6E0" stop-opacity="0"/></radialGradient>']
    b = [f'<rect width="{vw:.1f}" height="100" fill="url(#sky{i})"/>', f'<rect width="{vw:.1f}" height="100" fill="url(#glow{i})"/>']
    # clouds
    for _ in range(r.randint(1, 4)):
        cx, cy = r.random() * vw, 8 + r.random() * 25
        b.append(f'<ellipse cx="{cx:.1f}" cy="{cy:.1f}" rx="{8+r.random()*16:.1f}" ry="{2+r.random()*3:.1f}" fill="#FFFFFF" opacity="{0.25+r.random()*0.35:.2f}" filter="url(#soft)"/>')
    if kind in ("dusk", "dunes", "beach", "field") and r.random() < 0.8:
        b.append(f'<circle cx="{vw*(0.2+0.6*r.random()):.1f}" cy="{30+r.random()*14:.1f}" r="{4+r.random()*4:.1f}" fill="#FFF3D1" opacity="0.95"/>')
    if kind in ("alpine", "snow", "lake", "dusk", "forest"):
        for k in range(4):
            col = mix(s2, g1 if k < 3 else g2, 0.3 + k * 0.22)
            b.append(f'<path d="{ridge(r, vw, 52 + k*9, 26 - k*5, 8 + k*3, 0.4)}" fill="{col}"/>')
            if kind in ("alpine", "snow") and k == 0:
                b.append(f'<path d="{ridge(r, vw, 40, 14, 8, 0.2)}" fill="#FFFFFF" opacity="0.55" transform="translate(0 6)"/>')
    if kind == "lake":
        b.append(f'<rect y="74" width="{vw:.1f}" height="26" fill="{mix(s1, g2, 0.45)}"/>')
        for _ in range(6):
            b.append(f'<rect x="{r.random()*vw:.1f}" y="{76+r.random()*22:.1f}" width="{6+r.random()*18:.1f}" height="0.6" fill="#FFFFFF" opacity="0.45"/>')
    if kind == "beach":
        b.append(f'<rect y="58" width="{vw:.1f}" height="20" fill="{mix(s1, "#1F5F86", 0.6)}"/>')
        b.append(f'<path d="M0 74 Q{vw*0.3:.1f} 70 {vw*0.6:.1f} 75 T{vw:.1f} 73 V100 H0Z" fill="{g1}"/>')
        b.append(f'<path d="M0 74 Q{vw*0.3:.1f} 70 {vw*0.6:.1f} 75 T{vw:.1f} 73" fill="none" stroke="#FFFFFF" stroke-width="1.2" opacity="0.8"/>')
    if kind == "city":
        x = 0
        while x < vw:
            w = 5 + r.random() * 9; h = 25 + r.random() * 45
            b.append(f'<rect x="{x:.1f}" y="{100-h:.1f}" width="{w:.1f}" height="{h:.1f}" fill="{g1 if r.random()<.5 else g2}"/>')
            for wy in range(int(100 - h + 3), 98, 4):
                for wx in range(int(x + 1), int(x + w - 1), 3):
                    if r.random() < 0.35:
                        b.append(f'<rect x="{wx}" y="{wy}" width="1.2" height="1.6" fill="#FFD9A0" opacity="0.85"/>')
            x += w + 0.6
    if kind == "forest":
        for k in range(int(vw / 4)):
            x = r.random() * vw; h = 18 + r.random() * 22; base = 88 + r.random() * 12
            b.append(f'<path d="M{x:.1f} {base-h:.1f} L{x+4+h*0.12:.1f} {base:.1f} L{x-4-h*0.12:.1f} {base:.1f}Z" fill="{g2}" opacity="{0.8+r.random()*0.2:.2f}"/>')
    if kind == "dunes":
        for k in range(3):
            y = 60 + k * 12
            b.append(f'<path d="M0 {y+6} Q{vw*0.35:.1f} {y-10} {vw*0.7:.1f} {y+2} T{vw:.1f} {y-2} V100 H0Z" fill="{mix(g1, g2, k*0.4)}"/>')
    if kind == "field":
        b.append(f'<path d="M0 66 Q{vw*0.5:.1f} 58 {vw:.1f} 64 V100 H0Z" fill="{g1}"/>')
        for _ in range(int(vw * 0.9)):
            x, y = r.random() * vw, 70 + r.random() * 30
            col = r.choice(["#F6E05E", "#F28CA0", "#FFFFFF", "#F4A259"])
            b.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="{0.4+(y-70)/30*1.1:.2f}" fill="{col}"/>')
    if kind == "snow":
        b.append(f'<path d="M0 78 Q{vw*0.4:.1f} 70 {vw:.1f} 76 V100 H0Z" fill="#F6F8FB"/>')
    # grain + vignette for a photographic feel
    b.append(f'<rect width="{vw:.1f}" height="100" fill="url(#vig)"/>')
    return "".join(o), "".join(b)

COMMON = ('<filter id="soft"><feGaussianBlur stdDeviation="1.6"/></filter>'
          '<filter id="grain" x="0" y="0" width="100%" height="100%"><feTurbulence type="fractalNoise" baseFrequency="0.9" numOctaves="2" seed="3"/>'
          '<feColorMatrix values="0 0 0 0 0.5  0 0 0 0 0.5  0 0 0 0 0.5  0 0 0 0.9 0"/></filter>'
          '<radialGradient id="vig" cx="0.5" cy="0.5" r="0.75"><stop offset="0.6" stop-color="#000" stop-opacity="0"/><stop offset="1" stop-color="#000" stop-opacity="0.28"/></radialGradient>')
