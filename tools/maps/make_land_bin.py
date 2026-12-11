#!/usr/bin/env python3
"""TRIP-ROUTE (#1786): build app/src/main/assets/maps/ne_50m_land.bin.

Source: Natural Earth 1:50m land (public domain, https://www.naturalearthdata.com),
as packaged by world-atlas (`land-50m.json`, topojson, ISC licence):
  curl -sL https://cdn.jsdelivr.net/npm/world-atlas@2/land-50m.json -o land-50m.json

Format (big-endian), read by featurestories/TripCoastline.kt:
  int32  magic 0x41544C31 ("ATL1")
  int32  ring count
  per ring:
    int32 x4  bounding box minLon, minLat, maxLon, maxLat in 1e-4 degrees (a ring cut at the
              antimeridian is unwrapped to one continuous ring, so lon may pass +-180)
    varint    point count
    per point: zigzag varint delta of lon, then lat, in 1e-4 degrees (first from 0)

Run: python3 make_land_bin.py land-50m.json ../../app/src/main/assets/maps/ne_50m_land.bin
"""
import json, struct, sys


def rings_of(tj):
    sx, sy = tj["transform"]["scale"]
    tx, ty = tj["transform"]["translate"]
    arcs = []
    for a in tj["arcs"]:
        x = y = 0
        pts = []
        for dx, dy in a:
            x += dx; y += dy
            pts.append((x * sx + tx, y * sy + ty))
        arcs.append(pts)

    def ring(idx):
        pts = []
        for i in idx:
            a = arcs[i] if i >= 0 else arcs[~i][::-1]
            pts.extend(a if not pts else a[1:])
        return pts

    out = []

    def geom(g):
        t = g["type"]
        if t == "GeometryCollection":
            for gg in g["geometries"]:
                geom(gg)
        elif t == "Polygon":
            out.extend(ring(r) for r in g["arcs"])
        elif t == "MultiPolygon":
            for p in g["arcs"]:
                out.extend(ring(r) for r in p)
    geom(tj["objects"]["land"])
    return out


def varint(n):
    b = bytearray()
    while True:
        c = n & 0x7F
        n >>= 7
        if n:
            b.append(c | 0x80)
        else:
            b.append(c)
            return bytes(b)


def zz(n):
    return (n << 1) ^ (n >> 63)


def main(src, dst):
    rings = rings_of(json.load(open(src)))
    body = bytearray()
    count = 0
    for r in rings:
        q = []
        prev = None
        for lon, lat in r:
            # Rings cut at the antimeridian (Afro-Eurasia with Chukotka, Fiji) are made
            # continuous, so no chord crosses the whole map; maxLon may then pass 180.
            if prev is not None:
                while lon - prev > 180: lon -= 360
                while lon - prev < -180: lon += 360
            prev = lon
            p = (round(lon * 1e4), round(lat * 1e4))
            if not q or q[-1] != p:
                q.append(p)
        if len(q) < 4:
            continue
        lons = [p[0] for p in q]; lats = [p[1] for p in q]
        if abs(q[-1][0] - q[0][0]) > 1_800_000:
            # A ring that circles the pole (Antarctica) closes along the pole, not across the map.
            q += [(q[-1][0], -900_000), (q[0][0], -900_000)]
            lons = [p[0] for p in q]; lats = [p[1] for p in q]
        body += struct.pack(">iiii", min(lons), min(lats), max(lons), max(lats))
        body += varint(len(q))
        px = py = 0
        for x, y in q:
            body += varint(zz(x - px)) + varint(zz(y - py))
            px, py = x, y
        count += 1
    with open(dst, "wb") as f:
        f.write(struct.pack(">ii", 0x41544C31, count))
        f.write(body)
    print(count, "rings,", 8 + len(body), "bytes")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
