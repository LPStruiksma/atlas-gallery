# PLACES-0 public NL hosted probe — raw evidence

Source: [disposable #1432](https://github.com/LPStruiksma/atlas-gallery/pull/1432), head `e55e781e37ef1fb423acd3d52a116053fc98ff6e`, [run 47079261692, static job 144158547028](https://github.com/LPStruiksma/atlas-gallery/actions/runs/47079261692/job/144158547028), 2026-12-03 UTC. Closed unmerged. This is the complete public probe output segment, including the synthetic regression and assertion trace, with GitHub timestamp/TAP comment prefixes removed from the subprocess lines for readability. The linked full job log is the authoritative record; unrelated job output is not copied. The second manifest (three rows) is generated synthetic fixture data, **not** a public archive measurement. Public dataset attribution: GeoNames, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), [data export](https://www.geonames.org/export/). No archive is committed.

```text
{"node":"v22.23.5","platform":"linux","arch":"x64","scope":"Netherlands only; no global or administrative-boundary inference","samples":20000,"attribution":"https://www.geonames.org/export/"}
{"name":"public places download","args":["-c","\\nimport hashlib, json, platform, sys, urllib.request\\nfrom datetime import datetime, timezone\\nfrom pathlib import Path\\nurl, target = sys.argv[1:]\\nprint(json.dumps({\\"url\\": url, \\"utc\\": datetime.now(timezone.utc).isoformat(),\\n                  \\"python\\": sys.version, \\"platform\\": platform.platform()}), flush=True)\\ndigest = hashlib.sha256()\\nsize = 0\\nwith urllib.request.urlopen(url, timeout=20) as response:\\n    print(json.dumps({\\"url\\": url, \\"final_url\\": response.geturl(), \\"http_status\\": response.status,\\n                      \\"last_modified\\": response.headers.get(\\"Last-Modified\\"),\\n                      \\"content_length\\": response.headers.get(\\"Content-Length\\")}), flush=True)\\n    with Path(target).open(\\"wb\\") as out:\\n        while chunk := response.read(1024 * 1024):\\n            out.write(chunk)\\n            digest.update(chunk)\\n            size += len(chunk)\\nprint(json.dumps({\\"url\\": url, \\"bytes\\": size, \\"sha256\\": digest.hexdigest(),\\n                  \\"license\\": \\"CC BY 4.0; attribution: GeoNames\\"}), flush=True)\\n","https://download.geonames.org/export/dump/NL.zip","/tmp/places-public-probe-tY7148/NL.zip"],"timeout_ms":35000}
public places download stdout:
{"url": "https://download.geonames.org/export/dump/NL.zip", "utc": "2026-12-03T09:46:35.152071+00:00", "python": "3.14.4 (main, Aug 20 2026, 10:41:58) [GCC 15.2.0]", "platform": "Linux-7.0.0-1020-azure-x86_64-with-glibc2.43"}
{"url": "https://download.geonames.org/export/dump/NL.zip", "final_url": "https://download.geonames.org/export/dump/NL.zip", "http_status": 200, "last_modified": "Thu, 03 Dec 2026 02:53:05 GMT", "content_length": "728187"}
{"url": "https://download.geonames.org/export/dump/NL.zip", "bytes": 728187, "sha256": "2ed011ab43062e4a3b478154519b44e354e23983b622a001a68c8c69067eb1e0", "license": "CC BY 4.0; attribution: GeoNames"}
public places download stderr:
{"name":"public places download","status":0,"signal":null}
{"name":"public alternate names download","args":["-c","\\nimport hashlib, json, platform, sys, urllib.request\\nfrom datetime import datetime, timezone\\nfrom pathlib import Path\\nurl, target = sys.argv[1:]\\nprint(json.dumps({\\"url\\": url, \\"utc\\": datetime.now(timezone.utc).isoformat(),\\n                  \\"python\\": sys.version, \\"platform\\": platform.platform()}), flush=True)\\ndigest = hashlib.sha256()\\nsize = 0\\nwith urllib.request.urlopen(url, timeout=20) as response:\\n    print(json.dumps({\\"url\\": url, \\"final_url\\": response.geturl(), \\"http_status\\": response.status,\\n                      \\"last_modified\\": response.headers.get(\\"Last-Modified\\"),\\n                      \\"content_length\\": response.headers.get(\\"Content-Length\\")}), flush=True)\\n    with Path(target).open(\\"wb\\") as out:\\n        while chunk := response.read(1024 * 1024):\\n            out.write(chunk)\\n            digest.update(chunk)\\n            size += len(chunk)\\nprint(json.dumps({\\"url\\": url, \\"bytes\\": size, \\"sha256\\": digest.hexdigest(),\\n                  \\"license\\": \\"CC BY 4.0; attribution: GeoNames\\"}), flush=True)\\n","https://download.geonames.org/export/dump/alternatenames/NL.zip","/tmp/places-public-probe-tY7148/alt-NL.zip"],"timeout_ms":35000}
public alternate names download stdout:
{"url": "https://download.geonames.org/export/dump/alternatenames/NL.zip", "utc": "2026-12-03T09:46:36.320891+00:00", "python": "3.14.4 (main, Aug 20 2026, 10:41:58) [GCC 15.2.0]", "platform": "Linux-7.0.0-1020-azure-x86_64-with-glibc2.43"}
{"url": "https://download.geonames.org/export/dump/alternatenames/NL.zip", "final_url": "https://download.geonames.org/export/dump/alternatenames/NL.zip", "http_status": 200, "last_modified": "Thu, 03 Dec 2026 03:00:40 GMT", "content_length": "445861"}
{"url": "https://download.geonames.org/export/dump/alternatenames/NL.zip", "bytes": 445861, "sha256": "cb71de6a1b94c7b47592999faef27f83967bf11a5c96ca14e7ff852179f0c64e", "license": "CC BY 4.0; attribution: GeoNames"}
public alternate names download stderr:
{"name":"public alternate names download","status":0,"signal":null}
{"name":"prepare public NL index","args":["/home/runner/work/atlas-gallery/atlas-gallery/tools/places_geonames/places_geonames.py","prepare","--source","/tmp/places-public-probe-tY7148","--output","/tmp/places-public-probe-tY7148/nl-places.tsv.gz","--country","NL"],"timeout_ms":25000}
prepare public NL index stdout:
{
  "country": "NL",
  "licence": "CC BY 4.0, attribution to GeoNames required",
  "built_utc": "2026-12-03T09:46Z",
  "inputs": {
    "places": {
      "url": "https://download.geonames.org/export/dump/NL.zip",
      "file": "NL.zip",
      "bytes": 728187,
      "sha256": "2ed011ab43062e4a3b478154519b44e354e23983b622a001a68c8c69067eb1e0"
    },
    "alt": {
      "url": "https://download.geonames.org/export/dump/alternatenames/NL.zip",
      "file": "alt-NL.zip",
      "bytes": 445861,
      "sha256": "cb71de6a1b94c7b47592999faef27f83967bf11a5c96ca14e7ff852179f0c64e"
    }
  },
  "rows": 7799,
  "rows_with_en": 1096,
  "rows_with_nl": 1379,
  "filtered_bytes": 117555,
  "filtered_bytes_uncompressed": 320841
}
prepare public NL index stderr:
{"name":"prepare public NL index","status":0,"signal":null}
{"name":"bench public NL index","args":["/home/runner/work/atlas-gallery/atlas-gallery/tools/places_geonames/places_geonames.py","bench","--index","/tmp/places-public-probe-tY7148/nl-places.tsv.gz","--samples","20000"],"timeout_ms":90000}
bench public NL index stdout:
{
  "index": "/tmp/places-public-probe-tY7148/nl-places.tsv.gz",
  "index_bytes": 117555,
  "places": 7799,
  "load_seconds": 0.06,
  "python_heap_peak_bytes_during_load": 3053792,
  "process_max_rss_kb": 32472,
  "host": "python 3.14.4 (desktop-class; NOT a phone measurement)",
  "lookups": 20000,
  "latency_ms": {
    "p50": 0.6547,
    "p95": 1.1985,
    "p99": 1.5653
  },
  "accuracy_by_kind": {
    "nl-town": "3/4",
    "coast": "2/2",
    "border": "2/2",
    "label": "0/1"
  },
  "cases": [
    {
      "id": "town-utrecht",
      "kind": "nl-town",
      "ok": true,
      "expected": [
        "Utrecht"
      ],
      "expected_labels": {},
      "got": {
        "name": "Utrecht",
        "en": "Utrecht",
        "nl": "Utrecht",
        "km": 0.33
      }
    },
    {
      "id": "town-groningen",
      "kind": "nl-town",
      "ok": true,
      "expected": [
        "Groningen"
      ],
      "expected_labels": {},
      "got": {
        "name": "Groningen",
        "en": "Groningen",
        "nl": "Groningen",
        "km": 0.32
      }
    },
    {
      "id": "town-maastricht",
      "kind": "nl-town",
      "ok": false,
      "expected": [
        "Maastricht"
      ],
      "expected_labels": {},
      "got": {
        "name": "Binnenstad",
        "en": "",
        "nl": "",
        "km": 0.08
      }
    },
    {
      "id": "town-small-vlieland",
      "kind": "nl-town",
      "ok": true,
      "expected": [
        "Oost-Vlieland",
        "Vlieland"
      ],
      "expected_labels": {},
      "got": {
        "name": "Oost-Vlieland",
        "en": "",
        "nl": "",
        "km": 1.22
      }
    },
    {
      "id": "coast-den-helder",
      "kind": "coast",
      "ok": true,
      "expected": [
        "Den Helder"
      ],
      "expected_labels": {},
      "got": {
        "name": "Den Helder",
        "en": "Den Helder",
        "nl": "Den Helder",
        "km": 0.63
      }
    },
    {
      "id": "sea-north-sea-offshore",
      "kind": "coast",
      "ok": true,
      "expected": [],
      "expected_labels": {},
      "got": null
    },
    {
      "id": "border-germany-inland",
      "kind": "border",
      "ok": true,
      "expected": [],
      "expected_labels": {},
      "got": null
    },
    {
      "id": "border-belgium-inland",
      "kind": "border",
      "ok": true,
      "expected": [],
      "expected_labels": {},
      "got": null
    },
    {
      "id": "label-en-nl-den-haag",
      "kind": "label",
      "ok": false,
      "expected": [
        "The Hague",
        "Den Haag",
        "'s-Gravenhage"
      ],
      "expected_labels": {
        "en": [
          "The Hague"
        ],
        "nl": [
          "Den Haag",
          "'s-Gravenhage"
        ]
      },
      "got": {
        "name": "Centrum",
        "en": "",
        "nl": "",
        "km": 0.03
      }
    }
  ]
}
bench public NL index stderr:
{"name":"bench public NL index","status":1,"signal":null}
{"name":"synthetic regression","args":["/home/runner/work/atlas-gallery/atlas-gallery/tools/places_geonames/test_places_geonames.py"],"timeout_ms":15000}
synthetic regression stdout:
{
  "country": "NL",
  "licence": "CC BY 4.0, attribution to GeoNames required",
  "built_utc": "2026-12-03T09:46Z",
  "inputs": {
    "places": {
      "url": "https://download.geonames.org/export/dump/NL.zip",
      "file": "NL.zip",
      "bytes": 396,
      "sha256": "a4466c03e21d1e547f597276b7964ab814eb77a7461584c3c3bfa4ed8f97d46f"
    },
    "alt": {
      "url": "https://download.geonames.org/export/dump/alternatenames/NL.zip",
      "file": "alt-NL.zip",
      "bytes": 189,
      "sha256": "90f62b69bcc62323658018308948ad5c6254d42ac9343cf40cd91f205fca5762"
    }
  },
  "rows": 3,
  "rows_with_en": 1,
  "rows_with_nl": 1,
  "filtered_bytes": 87,
  "filtered_bytes_uncompressed": 94
}
synthetic regression stderr:
.........
----------------------------------------------------------------------
Ran 9 tests in 0.024s
OK
{"name":"synthetic regression","status":0,"signal":null}
Raw process outcomes: [{"name":"public places download","status":0,"signal":null},{"name":"public alternate names download","status":0,"signal":null},{"name":"prepare public NL index","status":0,"signal":null},{"name":"bench public NL index","status":1,"signal":null},{"name":"synthetic regression","status":0,"signal":null}]
Subtest: DISPOSABLE PLACES-0 public NL archive evidence; never merge
2026-12-03T09:46:51.3194401Z not ok 217 - DISPOSABLE PLACES-0 public NL archive evidence; never merge
2026-12-03T09:46:51.3195184Z   ---
2026-12-03T09:46:51.3195560Z   duration_ms: 16221.950424
2026-12-03T09:46:51.3196018Z   type: 'test'
2026-12-03T09:46:51.3197180Z   location: '/home/runner/work/atlas-gallery/atlas-gallery/test/additive-regressions/places-geonames-public-probe.mjs:33:1'
2026-12-03T09:46:51.3198682Z   failureType: 'testCodeFailure'
2026-12-03T09:46:51.3200032Z   error: 'One or more experiment processes failed; raw stdout/stderr and status above. Accuracy failure is evidence, not a reason to retry.'
2026-12-03T09:46:51.3201278Z   code: 'ERR_ASSERTION'
2026-12-03T09:46:51.3201748Z   name: 'AssertionError'
2026-12-03T09:46:51.3202180Z   expected: true
2026-12-03T09:46:51.3202586Z   actual: false
2026-12-03T09:46:51.3203011Z   operator: '=='
2026-12-03T09:46:51.3203440Z   stack: |-
2026-12-03T09:46:51.3204783Z     TestContext.<anonymous> (file:///home/runner/work/atlas-gallery/atlas-gallery/test/additive-regressions/places-geonames-public-probe.mjs:68:12)
2026-12-03T09:46:51.3206281Z     Test.runInAsyncScope (node:async_hooks:214:14)
2026-12-03T09:46:51.3207035Z     Test.run (node:internal/test_runner/test:1047:25)
2026-12-03T09:46:51.3207803Z     Test.start (node:internal/test_runner/test:944:17)
2026-12-03T09:46:51.3209009Z     startSubtestAfterBootstrap (node:internal/test_runner/harness:296:17)
2026-12-03T09:46:51.3209780Z   ...
Subtest: PLACES-0 synthetic nearest-place and translated-label regressions
2026-12-03T09:46:51.3284856Z ok 218 - PLACES-0 synthetic nearest-place and translated-label regressions
2026-12-03T09:46:51.3285515Z   ---
2026-12-03T09:46:51.3285849Z   duration_ms: 99.53494
2026-12-03T09:46:51.3286239Z   type: 'test'
2026-12-03T09:46:51.3286560Z   ...
relaunch-durability-31: source contracts pass
```
