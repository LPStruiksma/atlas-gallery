#!/usr/bin/env python3
"""PLACE-SEARCH: build app/src/main/assets/maps/places.bin, the places Search can find photos in.

It answers "which photos were taken in Paris", never "what is this photo's town called": a photo is
found by where it lies among the populated places around it, and no photo is given a name.

Sources (nothing is downloaded by the app, and nothing here is about anybody's photos):
- GeoNames, CC BY 4.0, https://www.geonames.org. Credit: "GeoNames (CC BY 4.0)". From
  https://download.geonames.org/export/dump/ : cities500.zip, NL.zip, BE.zip, allCountries.zip,
  alternateNamesV2.zip (each unpacked), countryInfo.txt
- Natural Earth 1:10m land and minor islands, public domain, from
  https://github.com/nvkelso/natural-earth-vector/tree/ca96624a56bd078437bca8184e78163e5039ad19/geojson
  : ne_10m_land.geojson, ne_10m_minor_islands.geojson. Only to tell which places share an island.
- Only to know which names are ordinary words too: the English words of npm an-array-of-english-words 2.0.0
  (index.json, MIT) and the Dutch ones of OpenTaal (basiswoorden-gekeurd.txt, BSD or CC BY 3.0) as words-en.json
  and words-nl.txt

Format, read by featureplaces/PlaceAtlas.kt. The file is one zlib stream; in it, big-endian:
  int32 magic 0x41504C31 ("APL1"), int32 areas, int32 points, then the columns one after another.
  areas:  per area byte kind (1 country, 2 region, 3 district, 4 island), byte country number, int32 GeoNames id
  then per column int32 length and its bytes; number columns are zigzag varints:
  points: lat, lon (1e-4 degree), GeoNames id, region, district, island: each as the step from the point before
          population: one byte round(10 log2(n + 1)); part: one byte, 1 for a part of a town
          head: how many points further the main town of its municipality is (0 itself, 2^20 none)
  names:  UTF-8, one line per point, then one per area: its spellings with a tab in between, the one to show first
  words:  UTF-8, one line per spelling that is an ordinary English or Dutch word as well ("nice", "best"), folded
  region: area number + 1, or minus the country number where there is no region; district and island 0 for none

Run (needs numpy and shapely; about a minute):
  python3 make_places_bin.py <folder with the unpacked files> ../../app/src/main/assets/maps/places.bin
"""
import collections, hashlib, json, os, struct, sys, unicodedata, zlib
import numpy as np
import shapely

DROP = {'PPLH', 'PPLCH', 'PPLQ', 'PPLW', 'PPLR'}     # gone, or not a place where people live
PART = {'PPLX', 'STLMT'}                              # a part of a town
# The level of GeoNames' own division that is the municipality.
MUNICIPALITY = {'NL': 2, 'BE': 4, 'FR': 4, 'IT': 3, 'PT': 2, 'ES': 3, 'DE': 4, 'GB': 2, 'GR': 3}
VILLAGES = ('NL', 'BE')                               # every village, also those under 500 people
# A name people know as a town is no ordinary word, whatever the dictionary holds ("paris", "java"), but these are both.
KNOWN = 100_000
BOTH = set('nice bath reading split mobile orange turkey china jersey guinea hull cork male van man phoenix buffalo '
           'corona wells essen bergen hamm halle gent sale'.split())
COUNTRY, REGION, DISTRICT, ISLAND = 1, 2, 3, 4
NO_HEAD = 1 << 20


def rows(path):
    with open(path, encoding='utf-8') as lines:
        for line in lines:
            yield line.rstrip('\n').split('\t')


def tenths(degrees):
    """In 1e-4 degree, about ten metres."""
    return round(float(degrees) * 1e4)


def xyz(lat, lon):
    lat, lon = np.radians(lat), np.radians(lon)
    return np.c_[np.cos(lat) * np.cos(lon), np.cos(lat) * np.sin(lon), np.sin(lat)] * 6371


def points(src):
    found = {f[0]: f for f in rows(f'{src}/cities500.txt')}
    for country in VILLAGES:
        for f in rows(f'{src}/{country}.txt'):
            if f[6] == 'P':
                found.setdefault(f[0], f)
    kept = [f for f in found.values() if f[7] not in DROP]
    # Half-degree cells, row after row: near places stand near each other, and the app finds a cell by its number.
    kept.sort(key=lambda f: ((tenths(f[4]) + 900_000) // 5000, (tenths(f[5]) + 1_800_000) // 5000, tenths(f[5]), int(f[0])))
    return kept


def municipalities(pts, at):
    """Per point its municipality, and per municipality its main town."""
    keys, members = [], collections.defaultdict(list)
    for i, f in enumerate(pts):
        level = MUNICIPALITY.get(f[8]) or (4 if f[13] else 3 if f[12] else 0)
        key = (f[8],) + tuple(f[10:10 + level]) if level and f[9 + level] else None
        keys.append(key)
        if key:
            members[key].append(i)
    head = {}
    for key, inside in members.items():
        towns = [i for i in inside if pts[i][7] not in PART]
        if not towns:
            continue
        main = max(towns, key=lambda i: (int(pts[i][14]), pts[i][7].startswith('PPLA'), -int(pts[i][0])))
        if key[0] not in MUNICIPALITY:
            # Elsewhere the deepest level may be a whole county: only one that is as small as its town counts.
            away = np.linalg.norm(at[inside] - at[main], axis=1)
            if np.quantile(away, .9) > max(6, .02 * max(1, int(pts[main][14])) ** .45):
                continue
        head[key] = main
    return [key if key in head else None for key in keys], head


def fold(name):
    plain = ''.join(c for c in unicodedata.normalize('NFD', name) if not unicodedata.combining(c)).lower()
    return plain.translate({ord('ł'): 'l', ord('ø'): 'o', ord('đ'): 'd', ord('ı'): 'i', ord('ß'): 'ss', ord('æ'): 'ae', ord('œ'): 'oe'})


def latin(name):
    return all(c < '\u0250' or '\u1e00' <= c < '\u2070' for c in name)


def islands(src, pts, features):
    """Per point the island it lies on (a GeoNames island row), for islands that are not a country of their own."""
    shapes = []
    for name in ('ne_10m_land', 'ne_10m_minor_islands'):
        with open(f'{src}/{name}.geojson', encoding='utf-8') as f:
            for feature in json.load(f)['features']:
                shape = shapely.geometry.shape(feature['geometry'])
                shapes += list(getattr(shape, 'geoms', [shape]))
    size = np.array([s.area * np.cos(np.radians(s.centroid.y)) * 12364 for s in shapes])  # km2
    small = np.array(shapes)[size < 800_000]
    size = size[size < 800_000]
    tree = shapely.STRtree(small)
    lon, lat = np.array([float(f[5]) for f in pts]), np.array([float(f[4]) for f in pts])
    on = {}
    for point, shape in zip(*tree.query(shapely.points(lon, lat), predicate='dwithin', distance=.01)):
        if point not in on or size[shape] < size[on[point]]:
            on[point] = shape
    named = collections.defaultdict(list)
    where = shapely.points([float(f[5]) for f in features], [float(f[4]) for f in features])
    for feature, shape in zip(*tree.query(where, predicate='dwithin', distance=.02)):
        named[shape].append(feature)
    of_country = collections.Counter(f[8] for f in pts)
    held = collections.defaultdict(collections.Counter)
    for point, shape in on.items():
        held[shape][pts[point][8]] += 1
    chosen = {}
    for shape, countries in held.items():
        if any(n >= .85 * of_country[c] and of_country[c] > 3 for c, n in countries.items()):
            continue
        middle = small[shape].centroid

        def off(i):  # how far from the middle its point stands; a rock before the coast has its own at the edge
            return np.hypot((float(features[i][5]) - middle.x) * np.cos(np.radians(middle.y)),
                            float(features[i][4]) - middle.y) * 111 / size[shape] ** .5
        near = [i for i in named[shape] if off(i) < .35]
        near = [i for i in near if features[i][7] == 'ISL'] or near
        if near:
            chosen[shape] = features[max(near, key=lambda i: (
                len(features[i][3].split(',')) if features[i][3] else 0, int(features[i][14]), -int(features[i][0])))]
    return {point: chosen[shape] for point, shape in on.items() if shape in chosen}


def main(src, target):
    pts = points(src)
    at = xyz(np.array([float(f[4]) for f in pts]), np.array([float(f[5]) for f in pts]))
    town_of, head = municipalities(pts, at)
    country = {f[0]: (f[4], int(f[16]), [x.split('-')[0] for x in f[15].split(',')])
               for f in rows(f'{src}/countryInfo.txt') if not f[0].startswith('#') and f[16] not in ('', '0')}
    numbers = {c: i + 1 for i, c in enumerate(sorted(country))}

    divisions, features = {}, []
    for f in rows(f'{src}/allCountries.txt'):
        if f[6] == 'A' and f[7] in ('ADM1', 'ADM2'):
            divisions[(f[8], f[10]) if f[7] == 'ADM1' else (f[8], f[10], f[11])] = f
        elif f[6] == 'T' and f[7] in ('ISL', 'ISLS') and f[8] in country:
            features.append(f)
    island = islands(src, pts, features)

    kind, called = {}, {}
    for c, (name, gid, _) in country.items():
        kind[gid], called[gid] = COUNTRY, (name, c)
    region, district = [], []
    for i, f in enumerate(pts):
        one, two = divisions.get((f[8], f[10])), divisions.get((f[8], f[10], f[11])) if f[11] else None
        if two is not None and MUNICIPALITY.get(f[8]) == 2 and town_of[i]:
            main_town = head[town_of[i]]
            name = two[1].removeprefix('Gemeente ')
            if fold(name) == fold(pts[main_town][1]) or fold(name) in map(fold, pts[main_town][3].split(',')):
                two = None                            # the town is the municipality
        region.append(one and int(one[0]))
        district.append(two and int(two[0]))
        for row, k in ((one, REGION), (two, DISTRICT)):
            if row is not None and int(row[0]) not in kind:
                kind[int(row[0])], called[int(row[0])] = k, (row[1].removeprefix('Gemeente '), row[8])
        if i in island and int(island[i][0]) not in kind:
            kind[int(island[i][0])], called[int(island[i][0])] = ISLAND, (island[i][1], island[i][8])
    people = {int(f[0]): int(f[14]) for f in pts}
    for f in pts:
        called.setdefault(int(f[0]), (f[1], f[8]))

    spelled = collections.defaultdict(list)
    for f in rows(f'{src}/alternateNamesV2.txt'):
        gid = int(f[1])
        if gid in called and len(f[2]) in (2, 4) and f[6] != '1' and f[7] != '1' and latin(f[3]):
            spelled[gid].append((f[2], f[3], f[4] == '1'))

    def names(gid):
        name, c = called[gid]
        k, n = kind.get(gid, 0), people.get(gid, 0)

        def pick(language, most):
            best = sorted((x for x in spelled.get(gid, ()) if x[0] == language), key=lambda x: (not x[2], x[1]))
            return [x[1] for x in best[:most]]
        out = pick('en', 5 if k == COUNTRY else 2)
        out = out[:1] + [name] + pick('nl', 3 if k == COUNTRY else 2) + out[1:]
        if k or n >= 1000:
            for language in country.get(c, ('', 0, ()))[2][:3]:
                out += pick(language, 2)
        if k == COUNTRY or n >= 500_000:
            out += [x for x in pick('abbr', 3) if len(x) >= 3 and x.isupper()]
        seen, kept = set(), []
        for x in map(str.strip, out):
            folded = fold(x)
            if folded and folded not in seen and '\t' not in x and len(x) <= 60:
                seen.add(folded)
                kept.append(x)
        return kept or [name]

    areas = sorted(kind, key=lambda g: (kind[g], called[g][1], g))
    number = {gid: i + 1 for i, gid in enumerate(areas)}

    spellings = {g: names(g) for g in list(people) + areas}
    with open(f'{src}/words-en.json', encoding='utf-8') as f:
        words = set(json.load(f))
    with open(f'{src}/words-nl.txt', encoding='utf-8') as f:
        words |= {fold(w.strip()) for w in f if w.strip().islower()}
    known = {fold(x) for g, all_of_it in spellings.items() for x in all_of_it
             if people.get(g, 0) >= KNOWN or kind.get(g) in (COUNTRY, REGION, ISLAND)} - BOTH
    ordinary = sorted({fold(x) for all_of_it in spellings.values() for x in all_of_it} & (words | BOTH) - known)

    def varints(values):
        out = bytearray()
        for v in values:
            v = v * 2 if v >= 0 else -v * 2 - 1
            while v > 127:
                out.append(v & 127 | 128)
                v >>= 7
            out.append(v)
        return bytes(out)

    def steps(values):
        return varints(b - a for a, b in zip([0] + values, values))
    columns = [
        steps([tenths(f[4]) for f in pts]), steps([tenths(f[5]) for f in pts]),
        steps([int(f[0]) for f in pts]),
        steps([number[g] if g else -numbers.get(f[8], 0) for g, f in zip(region, pts)]),
        steps([number[g] if g else 0 for g in district]),
        steps([number[int(island[i][0])] if i in island else 0 for i in range(len(pts))]),
        bytes(min(255, round(float(np.log2(int(f[14]) + 1)) * 10)) for f in pts),
        bytes(1 if f[7] in PART else 0 for f in pts),
        varints(head[key] - i if key else NO_HEAD for i, key in enumerate(town_of)),
        ''.join('\t'.join(spellings[g]) + '\n' for g in [int(f[0]) for f in pts] + areas).encode(),
        ''.join(word + '\n' for word in ordinary).encode(),
    ]
    raw = struct.pack('>iii', 0x41504C31, len(areas), len(pts))
    raw += b''.join(struct.pack('>BBi', kind[g], numbers[called[g][1]], g) for g in areas)
    raw += b''.join(struct.pack('>i', len(c)) + c for c in columns)
    with open(target, 'wb') as f:
        f.write(zlib.compress(raw, 9))
    for name in sorted(os.listdir(src)):
        if name.endswith(('.txt', '.json', '.geojson')):
            with open(f'{src}/{name}', 'rb') as f:
                print(hashlib.file_digest(f, 'sha256').hexdigest(), os.path.getsize(f'{src}/{name}'), name)
    print(len(ordinary), 'ordinary words;', len(pts), 'points,', dict(collections.Counter(kind.values())), 'areas,', os.path.getsize(target), 'bytes',
          hashlib.sha256(open(target, 'rb').read()).hexdigest())


if __name__ == '__main__':
    main(*sys.argv[1:])
