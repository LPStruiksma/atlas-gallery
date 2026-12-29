"""PLACES-1 (#2108): offline boundary containment spike. Inputs are local files.

prepare and bench build and time an index of Natural Earth or geoBoundaries. raw asks the
same probes of any GeoJSON border file, without that index."""
import argparse
import json
import math
import mmap
import resource
import sys
import time
from collections import defaultdict
from pathlib import Path
from struct import Struct

HERE = Path(__file__).resolve().parent
DEFAULT = HERE / "boundary_queries.json"
sys.path.insert(0, str(HERE.parents[1]))
from tools.places_geonames.places_geonames import _sha256, pct

REV = "ca96624a56bd078437bca8184e78163e5039ad19"
URL = f"https://raw.githubusercontent.com/nvkelso/natural-earth-vector/{REV}/"
LAYERS = ["countries", "states_provinces", "counties"]
MUNICIPAL = "municipal"
PINS = {
    "NLD": ("ADM2", "7e6843778f1d7392041f3a402681f5f0ef412e3e161efd54fdb4562a5e58de19"),
    "BEL": ("ADM4", "c020edd379953e85a424b409181d7eeea03a91e8076f8983a685c55fba2e3172"),
}
UNIT = 1_000_000
PAD = 100  # microdegrees on either axis, including across geohash cell edges
INT, POINT, BLOCK = Struct(">I"), Struct(">ii"), Struct(">iiiI")
CELLS = 1 << 15


def cell(x, y):
    # Three geohash characters, longitude bit first.
    col = min(255, max(0, int((x / UNIT + 180) * 256 / 360)))
    row = min(127, max(0, int((y / UNIT + 90) * 128 / 180)))
    return sum(((col >> i & 1) << (2*i)) | ((row >> i & 1) << (2*i+1))
               for i in range(8))


class Writer:
    """Big-endian cell directory -> component offsets -> label and edge blocks."""

    def __init__(self, out, magic=b"PLS1"):
        self.out = out
        self.cells = defaultdict(list)
        out.write(magic + bytes(4 * CELLS))

    def add(self, level, country, name, rings):
        self.component(f"{level}/{country}/{name}", rings)

    def component(self, label, rings):
        out = self.out
        offset = out.tell()
        label = label.encode()
        out.write(INT.pack(len(label)) + label)
        xs, ys = zip(*rings[0])
        step = 360 / 256
        # Enumerate every cell intersecting the expanded exterior box.
        for i in range(math.floor((min(xs)-PAD/UNIT)/step), math.floor((max(xs)+PAD/UNIT)/step)+1):
            for j in range(math.floor((min(ys)-PAD/UNIT)/step), math.floor((max(ys)+PAD/UNIT)/step)+1):
                key = cell((i+.5)*step*UNIT, (j+.5)*step*UNIT)
                self.cells[key].append(offset)
        for ring in rings:
            if len(ring) < 4 or ring[0] != ring[-1]:
                raise ValueError((label, ring))
            points = [(round(x*UNIT), round(y*UNIT)) for x, y in ring]
            for i in range(0, len(points)-1, 32):
                block = points[i:i+33]
                bx, by = zip(*block)
                out.write(BLOCK.pack(min(by), max(by), max(bx), len(block)))
                out.write(b"".join(POINT.pack(*p) for p in block))
        out.write(BLOCK.pack(0, 0, 0, 0))

    def finish(self):
        for key, offsets in self.cells.items():
            pos = self.out.tell()
            self.out.seek(4 + 4*key)
            self.out.write(INT.pack(pos))
            self.out.seek(pos)
            self.out.write(INT.pack(len(offsets)))
            for offset in offsets:
                self.out.write(INT.pack(offset))


def features(source, level, layer):
    stem = f"ne_10m_admin_{level}_{layer}"
    if level == 1:
        import shapefile  # PyShp, preparation only
        for ext in ("shp", "dbf"):
            path = source / f"{stem}.{ext}"
            print(URL + "10m_cultural/" + path.name, path.stat().st_size, _sha256(path))
        with shapefile.Reader(str(source / stem)) as reader:
            for record in reader.iterShapeRecords(fields=["adm0_a3", "name"]):
                yield record.__geo_interface__
    else:
        path = source / f"{stem}.geojson"
        print(URL + "geojson/" + path.name, path.stat().st_size, _sha256(path))
        yield from json.loads(path.read_bytes())["features"]


def municipalities(source, pins=PINS):
    for code, (level, expected) in pins.items():
        path = source / f"geoBoundaries-{code}-{level}.geojson"
        digest = _sha256(path)
        if digest != expected:
            raise ValueError(f"{path}: SHA-256 {digest}, expected {expected}")
        rows = json.loads(path.read_bytes())["features"]
        print(path.name, path.stat().st_size, digest, "features", len(rows))
        ids = set()
        for row in rows:
            p = row["properties"]
            key, name = p["shapeID"], p["shapeName"]
            if ((p["shapeGroup"], p["shapeType"]) != (code, level)
                    or not key or "/" in key or key in ids or not name):
                raise ValueError((path, p))
            ids.add(key)
            geom = row["geometry"]
            polygons = geom["coordinates"]
            if geom["type"] == "Polygon":
                polygons = [polygons]
            elif geom["type"] != "MultiPolygon":
                raise ValueError(geom["type"])
            yield f"{code}/{level}/{key}/{name}", polygons


def build_municipal(path, areas):
    with path.open("wb") as out:
        writer = Writer(out, b"PLS2")
        for label, polygons in areas:
            for rings in polygons:
                writer.component(label, rings)
        writer.finish()


def prepare(args):
    if args.country == MUNICIPAL:
        start = time.perf_counter_ns()
        build_municipal(args.output, municipalities(args.source))
        elapsed = time.perf_counter_ns() - start
        print("geoBoundaries municipal bytes", args.output.stat().st_size, _sha256(args.output),
              "build ns", elapsed, "max RSS KiB", resource.getrusage(resource.RUSAGE_SELF).ru_maxrss)
        return
    with args.output.open("wb") as out:
        writer = Writer(out)
        for level, layer in enumerate(LAYERS):
            count = 0
            for feature in features(args.source, level, layer):
                p = {k.lower(): v for k, v in feature["properties"].items()}
                country = p["adm0_a3"]
                if args.country != "global" and country not in ("NLD", "BEL"):
                    continue
                geom = feature["geometry"]
                polygons = geom["coordinates"]
                if geom["type"] == "Polygon":
                    polygons = [polygons]
                elif geom["type"] != "MultiPolygon":
                    raise ValueError(geom["type"])
                for rings in polygons:
                    writer.add(level, country, p["name"], rings)
                count += 1
            print(layer, count)
        writer.finish()
    print("Made with Natural Earth (public domain)", args.country, args.output.stat().st_size,
          _sha256(args.output))


def load(path):
    with path.open("rb") as f:
        return mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ)


def contains(data, pos, x, y):
    # Odd-even across shell and holes. Only skip blocks that cannot touch
    # the tolerance disk or cross the horizontal ray to the east.
    inside = False
    while True:
        low, high, east, n = BLOCK.unpack_from(data, pos)
        pos += BLOCK.size
        if not n:
            return inside
        if low-PAD <= y <= high+PAD and east+PAD >= x:
            a, b = POINT.unpack_from(data, pos)
            for i in range(1, n):
                c, d = POINT.unpack_from(data, pos + i*8)
                dx, dy = c-a, d-b
                t = max(0, min(1, ((x-a)*dx+(y-b)*dy) / (dx*dx+dy*dy or 1)))
                if (x-a-t*dx)**2 + (y-b-t*dy)**2 <= PAD**2:
                    return None
                if (b > y) != (d > y) and x < a + dx*(y-b)/dy:
                    inside = not inside
                a, b = c, d
        pos += 8*n


def lookup(data, lat, lon):
    if lat is None or lon is None or not (-90 <= lat <= 90 and -180 <= lon <= 180):
        return "unknown"
    x, y = lon*UNIT, lat*UNIT
    pos, = INT.unpack_from(data, 4 + 4*cell(x, y))
    if not pos:
        return "unknown"
    municipal = data[:4] == b"PLS2"
    area = None
    hits = {}
    for i in range(INT.unpack_from(data, pos)[0]):
        start, = INT.unpack_from(data, pos+4+i*4)
        size, = INT.unpack_from(data, start)
        end = start+4+size
        inside = contains(data, end, x, y)
        if inside is None:
            return "ambiguous"
        if inside:
            label = data[start+4:end].decode()
            if municipal:
                if area is not None and area != label:
                    return "ambiguous"
                area = label
                continue
            level, code, name = label.split("/", 2)
            if hits.setdefault(level, (code, name)) != (code, name):
                return "ambiguous"
    if municipal:
        return area or "unknown"
    if "0" not in hits:
        return "unknown"
    code = hits["0"][0]
    if any(c != code for c, _ in hits.values()):
        return "ambiguous"
    names = [code]
    for level in ("1", "2"):
        if level not in hits:
            break
        names.append(hits[level][1])
    return "/".join(names)


def queries(path, world, municipal=False):
    config = json.loads(path.read_text())
    cases = json.loads((path.parent / config["base"]).read_text())["cases"]
    for q in cases:
        if "expect_country" in q:
            code = {"NL": "NLD", "BE": "BEL"}[q["expect_country"]]
            if municipal:
                level = {"NLD": "ADM2", "BEL": "ADM4"}[code]
                q["expected"] = "/".join((code, level, config["municipality"][q["id"]]))
            else:
                q["expected"] = code + "/" + config["admin1"][q["id"]]
        elif world and q["id"] == "border-germany-inland":
            q["expected"] = "DEU/Niedersachsen"
        else:
            q["expected"] = "unknown"
    return cases + (config["extra"] if world else [])


def matches(expected, actual):
    if actual in ("unknown", "ambiguous"):
        return actual == expected
    code, level, key, name = actual.split("/", 3)
    return bool(key) and expected == "/".join((code, level, name))


def bench(args):
    municipal = args.country == MUNICIPAL
    cases = queries(args.queries, args.country == "global", municipal)
    stats = defaultdict(list)
    with load(args.index) as data:
        if data[:4] != (b"PLS2" if municipal else b"PLS1"):
            raise ValueError(data[:4])
        for q in cases:
            got = lookup(data, q["lat"], q["lon"])
            ok = matches(q["expected"], got) if municipal else got == q["expected"]
            stats[q["kind"]].append(ok)
            print(q["id"], q["expected"], got, ok)
        print({k: f"{sum(v)}/{len(v)}" for k, v in stats.items()})
        benchmark(data, cases, args.samples)
    return int(not all(map(all, stats.values())))


def benchmark(data, cases, samples):
    times = []
    for i in range(samples):
        q = cases[i % len(cases)]
        start = time.perf_counter_ns()
        lookup(data, q["lat"], q["lon"])
        times.append(time.perf_counter_ns()-start)
    times.sort()
    print("bytes", len(data), "samples", len(times), "p50/p95/p99 ns",
          *(pct(times, p) for p in (.5, .95, .99)), "max RSS KiB",
          resource.getrusage(resource.RUSAGE_SELF).ru_maxrss)


def around(polygon, x, y):
    """Plain odd-even test with a ray to the north, on source coordinates."""
    inside = False
    for ring in polygon:
        for (a, b, *_), (c, d, *_) in zip(ring, ring[1:]):
            if (a > x) != (c > x) and b + (d-b)*(x-a)/(c-a) > y:
                inside = not inside
    return inside


def raw_municipal(areas, lat, lon):
    """Unrounded, northward ray. Check the border disk on the original segments."""
    if lat is None or lon is None or not (-90 <= lat <= 90 and -180 <= lon <= 180):
        return "unknown"
    hits = set()
    radius = PAD / UNIT
    for label, polygons in areas:
        for polygon in polygons:
            for ring in polygon:
                for (a, b), (c, d) in zip(ring, ring[1:]):
                    if (min(a, c)-radius <= lon <= max(a, c)+radius
                            and min(b, d)-radius <= lat <= max(b, d)+radius):
                        dx, dy = c-a, d-b
                        dot = (lon-a)*dx + (lat-b)*dy
                        if dot <= 0:
                            distance = math.hypot(lon-a, lat-b)
                        elif dot >= dx*dx + dy*dy:
                            distance = math.hypot(lon-c, lat-d)
                        else:
                            distance = abs((lon-a)*dy - (lat-b)*dx) / math.hypot(dx, dy)
                        if distance <= radius:
                            return "ambiguous"
            if around(polygon, lon, lat):
                hits.add(label)
    return "ambiguous" if len(hits) > 1 else next(iter(hits), "unknown")


def compare(args):
    areas = list(municipalities(args.source))
    good = True
    with load(args.index) as data:
        if data[:4] != b"PLS2":
            raise ValueError(data[:4])
        for q in queries(args.queries, False, municipal=True):
            raw_hit = raw_municipal(areas, q["lat"], q["lon"])
            indexed = lookup(data, q["lat"], q["lon"])
            expected = q["expected"]
            ok = matches(expected, raw_hit) and matches(expected, indexed) and raw_hit == indexed
            print(q["id"], "expected", expected, "raw", raw_hit, "indexed", indexed, ok)
            good &= ok
    return int(not good)


def raw(args):
    """Same probes on untouched GeoJSON polygons, without index, rounding or border band."""
    layers = []
    for path in args.layers:
        shapes = []
        for feature in json.loads(path.read_bytes())["features"]:
            p = {k.lower(): v for k, v in feature["properties"].items()}
            geom = feature["geometry"]
            polygons = geom["coordinates"] if geom["type"] == "MultiPolygon" else [geom["coordinates"]]
            shapes.append((f"{p.get('adm0_a3') or p.get('shapegroup')}/{p.get('name') or p.get('shapename')}", polygons))
        points = sum(len(ring) for _, polygons in shapes for polygon in polygons for ring in polygon)
        print(path.name, path.stat().st_size, _sha256(path), "features", len(shapes), "points", points)
        layers.append(shapes)
    good = True
    for q in queries(args.queries, False):
        hits = [[name for name, polygons in shapes if any(around(p, q["lon"], q["lat"]) for p in polygons)]
                for shapes in layers]
        # The points expect NLD, BEL or neither. Any other country is neither.
        want = {q["expected"].split("/")[0]} - {"unknown"}
        ok = {name.split("/")[0] for layer in hits for name in layer} & {"NLD", "BEL"} == want
        good &= ok
        print(q["id"], *want or {"unknown"}, " ".join(",".join(h) or "-" for h in hits), ok)
    return int(not good)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(required=True)
    p = sub.add_parser("prepare")
    p.add_argument("--source", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    p.set_defaults(fn=prepare)
    b = sub.add_parser("bench")
    b.add_argument("--index", type=Path, required=True)
    b.add_argument("--queries", type=Path, default=DEFAULT)
    b.add_argument("--samples", type=int, default=20000)
    b.set_defaults(fn=bench)
    r = sub.add_parser("raw", help=raw.__doc__)
    r.add_argument("layers", type=Path, nargs="+")
    r.add_argument("--queries", type=Path, default=DEFAULT)
    r.set_defaults(fn=raw)
    c = sub.add_parser("compare", help="compare pinned municipalities with index and expectations")
    c.add_argument("--source", type=Path, required=True)
    c.add_argument("--index", type=Path, required=True)
    c.add_argument("--queries", type=Path, default=DEFAULT)
    c.set_defaults(fn=compare)
    for command in (p, b):
        command.add_argument("--country", choices=("NL,BE", "global", MUNICIPAL), default="NL,BE")
    args = parser.parse_args()
    return args.fn(args)


if __name__ == "__main__":
    sys.exit(main())
