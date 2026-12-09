#!/usr/bin/env python3
"""PLACES-0 (#579): offline nearest-place index and benchmark over public GeoNames data.

Subcommands:
  prepare  build a compact gzip TSV of populated places (feature class P) with EN/NL names
  bench    measure accuracy on synthetic queries, lookup latency and peak memory

GeoNames data is CC BY 4.0 (https://www.geonames.org/export/): any shipped use needs attribution.
No network is used unless `prepare --download` is given; nothing here reads a user's photos,
coordinates or location history. Numbers are only reported when the run actually happened.
"""
import argparse, bisect, gzip, hashlib, io, json, math, os, random, resource, sys, time, tracemalloc, zipfile
from datetime import datetime, timezone
from pathlib import Path

EARTH_KM = 6371.0088
BASE = "https://download.geonames.org/export/dump/"
GRID_DEG = 0.1
MAX_KM_DEFAULT = 15.0
SUB_LOCALITY_CODES = frozenset({"PPLX", "PPLH", "PPLCH", "PPLQ", "PPLW"})
STRATEGIES = ("baseline", "feature_filtered", "admin_parent_mapped")


def haversine_km(lat1, lon1, lat2, lon2):
    p1, p2 = math.radians(lat1), math.radians(lat2)
    a = (math.sin((p2 - p1) / 2) ** 2
         + math.cos(p1) * math.cos(p2) * math.sin(math.radians(lon2 - lon1) / 2) ** 2)
    return EARTH_KM * 2 * math.asin(math.sqrt(min(1.0, max(0.0, a))))


def parse_places(lines):
    """Yield (geonameid, name, lat, lon, population, feature_code, country_code, admin1, admin2, admin3, admin4) for class P."""
    for line in lines:
        f = line.rstrip("\n").split("\t")
        if len(f) < 15 or f[6] != "P":
            continue
        yield (
            int(f[0]), f[1], float(f[4]), float(f[5]), int(f[14] or 0),
            f[7], f[8], f[10], f[11], f[12], f[13],
        )


def parse_alternates(lines, wanted_ids, langs=("en", "nl")):
    """Return {geonameid: {lang: name}}; a preferred name wins, else the first one seen."""
    out = {}
    for line in lines:
        f = line.rstrip("\n").split("\t")
        if len(f) < 8 or f[2] not in langs:
            continue
        gid = int(f[1])
        if gid not in wanted_ids or f[7] == "1":  # skip historic names
            continue
        slot = out.setdefault(gid, {})
        if f[2] not in slot or f[4] == "1":
            slot[f[2]] = f[3]
    return out


def _parse_admin_codes(path):
    if not path.exists():
        return {}
    out = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        f = line.split("\t")
        if len(f) >= 2:
            out[f[0]] = f[1]
    return out


def _sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def _open_member(zip_path, member):
    with zipfile.ZipFile(zip_path) as z:
        return io.TextIOWrapper(io.BytesIO(z.read(member)), encoding="utf-8")


def cmd_prepare(a):
    src = Path(a.source)
    src.mkdir(parents=True, exist_ok=True)
    countries = [c.strip().upper() for c in a.country.split(",") if c.strip()]
    files = {}
    for cc in countries:
        files[f"places_{cc}" if len(countries) > 1 else "places"] = (f"{cc}.zip", BASE + f"{cc}.zip", f"{cc}.txt")
        files[f"alt_{cc}" if len(countries) > 1 else "alt"] = (f"alt-{cc}.zip", BASE + f"alternatenames/{cc}.zip", f"{cc}.txt")
    if a.download:
        import urllib.request
        for _, (fn, url, _) in files.items():
            if not (src / fn).exists():
                urllib.request.urlretrieve(url, src / fn)  # exact error propagates if blocked
        for admin_fn in ("admin1CodesASCII.txt", "admin2Codes.txt"):
            if a.include_admin_names and not (src / admin_fn).exists():
                urllib.request.urlretrieve(BASE + admin_fn, src / admin_fn)
    manifest = {
        "country": countries[0] if len(countries) == 1 else countries,
        "countries": countries,
        "licence": "CC BY 4.0, attribution to GeoNames required",
        "built_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%MZ"),
        "inputs": {},
    }
    for name, (fn, url, _) in files.items():
        p = src / fn
        manifest["inputs"][name] = {"url": url, "file": fn, "bytes": p.stat().st_size, "sha256": _sha256(p)}
    admin1_map = _parse_admin_codes(src / "admin1CodesASCII.txt")
    admin2_map = _parse_admin_codes(src / "admin2Codes.txt")
    for admin_fn in ("admin1CodesASCII.txt", "admin2Codes.txt"):
        p = src / admin_fn
        if p.exists():
            manifest["inputs"][admin_fn] = {"url": BASE + admin_fn, "file": admin_fn, "bytes": p.stat().st_size, "sha256": _sha256(p)}

    places = []
    alts = {}
    for cc in countries:
        p_key = f"places_{cc}" if len(countries) > 1 else "places"
        a_key = f"alt_{cc}" if len(countries) > 1 else "alt"
        cc_places = list(parse_places(_open_member(src / files[p_key][0], files[p_key][2])))
        cc_ids = {p[0] for p in cc_places}
        places.extend(cc_places)
        alts.update(parse_alternates(_open_member(src / files[a_key][0], files[a_key][2]), cc_ids))

    out = Path(a.output)
    with gzip.open(out, "wt", encoding="utf-8", compresslevel=9) as fh:
        for gid, name, lat, lon, pop, fc, cc, a1, a2, a3, a4 in sorted(places):
            n = alts.get(gid, {})
            a1_name = admin1_map.get(f"{cc}.{a1}", "") if a1 else ""
            a2_name = admin2_map.get(f"{cc}.{a1}.{a2}", "") if (a1 and a2) else ""
            fh.write("\t".join([
                str(gid), name, f"{lat:.4f}", f"{lon:.4f}", str(pop),
                n.get("en", ""), n.get("nl", ""),
                fc, cc, a1, a2, a3, a4, a1_name, a2_name,
            ]) + "\n")
    manifest.update(
        rows=len(places),
        rows_with_en=sum(1 for p in places if "en" in alts.get(p[0], {})),
        rows_with_nl=sum(1 for p in places if "nl" in alts.get(p[0], {})),
        filtered_bytes=out.stat().st_size,
        filtered_bytes_uncompressed=sum(len(l.encode()) for l in gzip.open(out, "rt", encoding="utf-8")),
    )
    Path(str(out) + ".manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    print(json.dumps(manifest, indent=2))


class PlaceIndex:
    """Grid-bucket nearest-place lookup. Nearest point only: no polygon or border knowledge."""

    def __init__(self, rows):
        self.cells = {}
        for row in rows:
            if len(row) == 7:
                gid, name, lat, lon, pop, en, nl = row
                fc, cc, a1, a2, a3, a4, a1_name, a2_name = "PPL", "", "", "", "", "", "", ""
            else:
                gid, name, lat, lon, pop, en, nl, fc, cc, a1, a2, a3, a4, a1_name, a2_name = row
            self.cells.setdefault((math.floor(lat / GRID_DEG), math.floor(lon / GRID_DEG)), []).append(
                (lat, lon, gid, name, pop, en, nl, fc, cc, a1, a2, a3, a4, a1_name, a2_name))

        self.latitude_rows = {}
        for (y, _), bucket in self.cells.items():
            self.latitude_rows.setdefault(y, []).append(bucket)

    @classmethod
    def load(cls, path):
        rows = []
        with gzip.open(path, "rt", encoding="utf-8") as fh:
            for line in fh:
                f = line.rstrip("\n").split("\t")
                if len(f) <= 7:
                    rows.append((int(f[0]), f[1], float(f[2]), float(f[3]), int(f[4]), f[5], f[6]))
                else:
                    f = f + [""] * max(0, 15 - len(f))
                    rows.append((
                        int(f[0]), f[1], float(f[2]), float(f[3]), int(f[4]), f[5], f[6],
                        f[7], f[8], f[9], f[10], f[11], f[12], f[13], f[14],
                    ))
        return cls(rows)

    def _candidates(self, lat, lon, max_km):
        delta = math.degrees(max_km / EARTH_KM) + 1e-10
        lo = math.floor(max(-90.0, lat - delta) / GRID_DEG)
        hi = math.floor(min(90.0, lat + delta) / GRID_DEG)
        hits = []
        for y in range(lo, hi + 1):
            for bucket in self.latitude_rows.get(y, ()):
                for r in bucket:
                    d = haversine_km(lat, lon, r[0], r[1])
                    if d <= max_km:
                        hits.append((d, r))
        hits.sort(key=lambda item: (item[0], item[1][2]))
        return hits

    def nearest(self, lat, lon, max_km=MAX_KM_DEFAULT):
        """(distance_km, row) of the closest place within max_km, else None. Ties: lower geonameid."""
        # Great-circle distance is at least the absolute latitude difference
        # times the Earth's radius. Search ALL occupied longitude buckets in
        # the resulting latitude band: no longitude lower bound or early
        # stop, so polar narrowing and antimeridian wrap cannot hide a hit.
        # The tiny margin includes cell-boundary floating-point roundoff.
        delta = math.degrees(max_km / EARTH_KM) + 1e-10
        lo = math.floor(max(-90.0, lat - delta) / GRID_DEG)
        hi = math.floor(min(90.0, lat + delta) / GRID_DEG)
        best = None
        for y in range(lo, hi + 1):
            for bucket in self.latitude_rows.get(y, ()):
                for r in bucket:
                    d = haversine_km(lat, lon, r[0], r[1])
                    if d <= max_km and (best is None or (d, r[2]) < (best[0], best[1][2])):
                        best = (d, r)
        return best

    def resolve(self, lat, lon, max_km=MAX_KM_DEFAULT, strategy="baseline"):
        """Resolve (lat, lon) using a named strategy and return structured provenance."""
        if strategy not in STRATEGIES:
            raise ValueError(f"Unknown strategy: {strategy}")
        hits = self._candidates(lat, lon, max_km)
        if not hits:
            return None
        raw_d, raw_r = hits[0]
        raw_ties = sum(1 for d, _ in hits if abs(d - raw_d) < 1e-9)
        raw_info = {
            "geonameid": raw_r[2], "name": raw_r[3], "feature_code": raw_r[7],
            "country_code": raw_r[8], "km": round(raw_d, 3), "tie_count": raw_ties,
        }

        chosen = None
        reason = "direct_nearest"
        if strategy == "baseline":
            chosen = hits[0]
        elif strategy == "feature_filtered":
            filtered = [h for h in hits if h[1][7] not in SUB_LOCALITY_CODES]
            if not filtered:
                return {
                    "selected": None, "raw_nearest": raw_info,
                    "resolution_reason": "all_candidates_sub_locality",
                    "containment_proven": False,
                }
            chosen = filtered[0]
            reason = "direct_nearest" if chosen[1][2] == raw_r[2] else "excluded_sub_locality"
        elif strategy == "admin_parent_mapped":
            if raw_r[7] not in SUB_LOCALITY_CODES and raw_r[4] > 0:
                chosen = hits[0]
            else:
                admin_key = (raw_r[8], raw_r[9], raw_r[10], raw_r[11], raw_r[12])
                has_admin = any(admin_key[1:])
                same_admin_pop = []
                if has_admin:
                    same_admin_pop = [
                        h for h in hits
                        if h[1][7] not in SUB_LOCALITY_CODES
                        and h[1][4] > 0
                        and (h[1][8], h[1][9], h[1][10], h[1][11], h[1][12]) == admin_key
                    ]
                if same_admin_pop:
                    chosen = min(same_admin_pop, key=lambda h: (-h[1][4], h[0], h[1][2]))
                    reason = "direct_nearest" if chosen[1][2] == raw_r[2] else "promoted_via_admin_key"
                elif raw_r[7] not in SUB_LOCALITY_CODES:
                    chosen = hits[0]
                    reason = "direct_nearest_small_town"
                else:
                    filtered = [h for h in hits if h[1][7] not in SUB_LOCALITY_CODES]
                    if not filtered:
                        return {
                            "selected": None, "raw_nearest": raw_info,
                            "resolution_reason": "all_candidates_sub_locality_no_admin_parent",
                            "containment_proven": False,
                        }
                    chosen = filtered[0]
                    reason = "fallback_nearest_non_sub_locality"

        d, r = chosen
        tie_count = sum(1 for hd, _ in hits if abs(hd - d) < 1e-9)
        return {
            "selected": {
                "geonameid": r[2], "name": r[3], "en": r[5], "nl": r[6],
                "feature_code": r[7], "country_code": r[8],
                "admin1": r[9], "admin2": r[10], "admin3": r[11], "admin4": r[12],
                "admin1_name": r[13], "admin2_name": r[14],
                "population": r[4], "km": round(d, 2), "tie_count": tie_count,
            },
            "raw_nearest": raw_info,
            "resolution_reason": reason,
            "containment_proven": False,
        }


def pct(sorted_vals, q):
    return sorted_vals[min(len(sorted_vals) - 1, int(q * len(sorted_vals)))]


def _run_strategy_bench(index, queries, lat_lon, strategy):
    results = []
    for q in queries["cases"]:
        res = index.resolve(q["lat"], q["lon"], q.get("max_km", MAX_KM_DEFAULT), strategy=strategy)
        got = None if res is None or res["selected"] is None else res["selected"]
        names = set() if got is None else {got["name"], got["en"], got["nl"]}
        ok = (not q["expect_any"] and got is None) or bool(set(q["expect_any"]) & names)
        expected_labels = q.get("expect_labels", {})
        if q["kind"] == "label" or expected_labels:
            # Label coverage means actual translations in each requested field,
            # not a match against the primary name or another language.
            ok = ok and got is not None and bool(expected_labels) and all(
                bool(got[lang]) and got[lang] in accepted
                for lang, accepted in expected_labels.items())
        if "expect_country" in q:
            ok = ok and got is not None and got["country_code"] == q["expect_country"]
        entry = {
            "id": q["id"], "kind": q["kind"], "ok": ok,
            "expected": q["expect_any"], "expected_labels": expected_labels,
            "got": got,
        }
        if "expect_country" in q:
            entry["expected_country"] = q["expect_country"]
        if res is not None:
            entry["raw_nearest"] = res["raw_nearest"]
            entry["resolution_reason"] = res["resolution_reason"]
            entry["containment_proven"] = res["containment_proven"]
        results.append(entry)

    times = []
    for lat, lon in lat_lon:
        s = time.perf_counter()
        if strategy == "baseline":
            index.nearest(lat, lon)
        else:
            index.resolve(lat, lon, strategy=strategy)
        times.append((time.perf_counter() - s) * 1000)
    times.sort()
    per_kind = {}
    for r in results:
        per_kind.setdefault(r["kind"], []).append(r["ok"])
    return {
        "strategy": strategy,
        "lookups": len(times),
        "latency_ms": {k: round(pct(times, q), 4) for k, q in (("p50", .5), ("p95", .95), ("p99", .99))},
        "accuracy_by_kind": {k: f"{sum(v)}/{len(v)}" for k, v in per_kind.items()},
        "passed": sum(1 for r in results if r["ok"]),
        "total": len(results),
        "failed_ids": [r["id"] for r in results if not r["ok"]],
        "cases": results,
    }


def cmd_bench(a):
    queries = json.loads(Path(a.queries).read_text())
    tracemalloc.start()
    t0 = time.perf_counter()
    index = PlaceIndex.load(a.index)
    load_s = time.perf_counter() - t0
    _, peak = tracemalloc.get_traced_memory()
    tracemalloc.stop()
    rng = random.Random(579)
    lat0, lat1, lon0, lon1 = a.bbox
    lat_lon = [(rng.uniform(lat0, lat1), rng.uniform(lon0, lon1)) for _ in range(a.samples)]

    base_meta = {
        "index": str(a.index),
        "index_bytes": os.path.getsize(a.index),
        "places": sum(len(v) for v in index.cells.values()),
        "load_seconds": round(load_s, 3),
        "python_heap_peak_bytes_during_load": peak,
        "process_max_rss_kb": resource.getrusage(resource.RUSAGE_SELF).ru_maxrss,
        "host": "python %s (desktop-class; NOT a phone measurement)" % sys.version.split()[0],
    }

    if a.strategy == "all":
        runs = {s: _run_strategy_bench(index, queries, lat_lon, s) for s in STRATEGIES}
        report = {**base_meta, "strategies": runs}
        print(json.dumps(report, indent=2, ensure_ascii=False))
        return 0 if all(r["passed"] == r["total"] for r in runs.values()) else 1

    run = _run_strategy_bench(index, queries, lat_lon, a.strategy)
    report = {**base_meta, **run}
    print(json.dumps(report, indent=2, ensure_ascii=False))
    return 0 if run["passed"] == run["total"] else 1


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("prepare")
    p.add_argument("--source", required=True, help="directory holding (or receiving) the GeoNames zips")
    p.add_argument("--output", required=True)
    p.add_argument("--country", default="NL", help="comma-separated ISO country codes, e.g. NL or NL,BE")
    p.add_argument("--download", action="store_true", help="fetch from download.geonames.org")
    p.add_argument("--include-admin-names", action="store_true", help="fetch admin1/admin2 code names with --download")
    p.set_defaults(fn=cmd_prepare)
    b = sub.add_parser("bench")
    b.add_argument("--index", required=True)
    b.add_argument("--queries", default=str(Path(__file__).with_name("places_queries.json")))
    b.add_argument("--samples", type=int, default=20000)
    b.add_argument("--strategy", default="baseline", choices=(*STRATEGIES, "all"))
    b.add_argument("--bbox", nargs=4, type=float, default=[50.75, 53.55, 3.35, 7.2],
                   metavar=("LAT0", "LAT1", "LON0", "LON1"))
    b.set_defaults(fn=cmd_bench)
    a = ap.parse_args(argv)
    return a.fn(a) or 0


if __name__ == "__main__":
    sys.exit(main())
