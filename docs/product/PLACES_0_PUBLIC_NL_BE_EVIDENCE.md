# PLACES-0 public NL + BE locality correction experiment — raw evidence

Source: local cloud VM run on official GeoNames public dumps (`NL.zip`, `alternatenames/NL.zip`, `BE.zip`, `alternatenames/BE.zip`, `admin1CodesASCII.txt`, `admin2Codes.txt`), retrieved 2026-12-06T02:47Z. Public dataset attribution: GeoNames, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), [data export](https://www.geonames.org/export/). No archive is committed.

## Download provenance

| File | URL | HTTP | Last-Modified | Bytes | SHA-256 | Retrieved UTC |
| --- | --- | --- | --- | --- | --- | --- |
| `NL.zip` | https://download.geonames.org/export/dump/NL.zip | 200 | Sat, 05 Dec 2026 11:59:53 GMT | 728187 | `a27296249e34ebb3227bffbfa9f8c917956bdcf2493057cd3d673b8ac0f9c35d` | 2026-12-06T02:47:32.010130+00:00 |
| `alt-NL.zip` | https://download.geonames.org/export/dump/alternatenames/NL.zip | 200 | Sat, 05 Dec 2026 12:07:49 GMT | 445861 | `d531c889e3ab45e4f2988861b5561ba4f6fda6a2fe6dab53d9665a80eb82984b` | 2026-12-06T02:47:33.027987+00:00 |
| `BE.zip` | https://download.geonames.org/export/dump/BE.zip | 200 | Sat, 05 Dec 2026 11:55:41 GMT | 680256 | `e148b4568164f90446c244bf26b5e617e4b80a1961ec0e7fa88e2f2bb799d1cb` | 2026-12-06T02:47:33.934540+00:00 |
| `alt-BE.zip` | https://download.geonames.org/export/dump/alternatenames/BE.zip | 200 | Sat, 05 Dec 2026 12:06:25 GMT | 481716 | `eb54aa7c3b5efbb97e20400238203aa70c549a570b1bb1ee6f0f84c1186d4ffb` | 2026-12-06T02:47:34.940627+00:00 |
| `admin1CodesASCII.txt` | https://download.geonames.org/export/dump/admin1CodesASCII.txt | 200 | Sat, 05 Dec 2026 12:03:06 GMT | 151571 | `2e4867f5397acb056ea26377601b57af37cb4c81399770225018e9e439e91ad3` | 2026-12-06T02:47:35.609910+00:00 |
| `admin2Codes.txt` | https://download.geonames.org/export/dump/admin2Codes.txt | 200 | Sat, 05 Dec 2026 12:03:06 GMT | 2371543 | `7777f97cd30112d82330156b68a68fdf5dcc9be5ec4e410577776b7486e4a7da` | 2026-12-06T02:47:36.737086+00:00 |

## Raw command output (complete stdout, stderr, exit codes)

```text
utc: 2026-12-06T02:50:04.128755+00:00
python: 3.12.16 (main, Nov 17 2026, 23:02:19) [GCC 13.3.0]
platform: Linux-6.18.65-x86_64-with-glibc2.39

=== prepare_nl ===
cmd: python3 tools/places_geonames/places_geonames.py prepare --source /tmp/geonames-exp --output /tmp/geonames-exp/nl-places.tsv.gz --country NL
exit_code: 0
--- stdout ---
{
  "country": "NL",
  "countries": [
    "NL"
  ],
  "licence": "CC BY 4.0, attribution to GeoNames required",
  "built_utc": "2026-12-06T02:50Z",
  "inputs": {
    "places": {
      "url": "https://download.geonames.org/export/dump/NL.zip",
      "file": "NL.zip",
      "bytes": 728187,
      "sha256": "a27296249e34ebb3227bffbfa9f8c917956bdcf2493057cd3d673b8ac0f9c35d"
    },
    "alt": {
      "url": "https://download.geonames.org/export/dump/alternatenames/NL.zip",
      "file": "alt-NL.zip",
      "bytes": 445861,
      "sha256": "d531c889e3ab45e4f2988861b5561ba4f6fda6a2fe6dab53d9665a80eb82984b"
    },
    "admin1CodesASCII.txt": {
      "url": "https://download.geonames.org/export/dump/admin1CodesASCII.txt",
      "file": "admin1CodesASCII.txt",
      "bytes": 151571,
      "sha256": "2e4867f5397acb056ea26377601b57af37cb4c81399770225018e9e439e91ad3"
    },
    "admin2Codes.txt": {
      "url": "https://download.geonames.org/export/dump/admin2Codes.txt",
      "file": "admin2Codes.txt",
      "bytes": 2371543,
      "sha256": "7777f97cd30112d82330156b68a68fdf5dcc9be5ec4e410577776b7486e4a7da"
    }
  },
  "rows": 7799,
  "rows_with_en": 1096,
  "rows_with_nl": 1379,
  "filtered_bytes": 165003,
  "filtered_bytes_uncompressed": 682377
}

=== bench_nl_all ===
cmd: python3 tools/places_geonames/places_geonames.py bench --index /tmp/geonames-exp/nl-places.tsv.gz --queries tools/places_geonames/places_queries.json --samples 20000 --strategy all
exit_code: 1
--- stdout ---
{
  "index": "/tmp/geonames-exp/nl-places.tsv.gz",
  "index_bytes": 165003,
  "places": 7799,
  "load_seconds": 0.264,
  "python_heap_peak_bytes_during_load": 6145148,
  "process_max_rss_kb": 31992,
  "host": "python 3.12.16 (desktop-class; NOT a phone measurement)",
  "strategies": {
    "baseline": {
      "strategy": "baseline",
      "lookups": 20000,
      "latency_ms": {
        "p50": 1.5998,
        "p95": 2.8762,
        "p99": 3.2057
      },
      "accuracy_by_kind": {
        "nl-town": "3/4",
        "coast": "2/2",
        "border": "2/2",
        "label": "0/1"
      },
      "passed": 7,
      "total": 9,
      "failed_ids": [
        "town-maastricht",
        "label-en-nl-den-haag"
      ],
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
            "geonameid": 2745912,
            "name": "Utrecht",
            "en": "Utrecht",
            "nl": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "09",
            "admin2": "0344",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Utrecht",
            "admin2_name": "Gemeente Utrecht",
            "population": 376435,
            "km": 0.33,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2745912,
            "name": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.328,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2755251,
            "name": "Groningen",
            "en": "Groningen",
            "nl": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "04",
            "admin2": "0014",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Groningen",
            "admin2_name": "Gemeente Groningen",
            "population": 244807,
            "km": 0.32,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2755251,
            "name": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.317,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 13591987,
            "name": "Binnenstad",
            "en": "",
            "nl": "",
            "feature_code": "PPLX",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0935",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Maastricht",
            "population": 0,
            "km": 0.08,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 13591987,
            "name": "Binnenstad",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.083,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "02",
            "admin2": "0096",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Friesland",
            "admin2_name": "Gemeente Vlieland",
            "population": 1202,
            "km": 1.22,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 1.221,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2757220,
            "name": "Den Helder",
            "en": "Den Helder",
            "nl": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "07",
            "admin2": "0400",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Holland",
            "admin2_name": "Gemeente Den Helder",
            "population": 59569,
            "km": 0.63,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2757220,
            "name": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.631,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 11525101,
            "name": "Centrum",
            "en": "",
            "nl": "",
            "feature_code": "PPLX",
            "country_code": "NL",
            "admin1": "11",
            "admin2": "0518",
            "admin3": "5",
            "admin4": "",
            "admin1_name": "South Holland",
            "admin2_name": "Gemeente Den Haag",
            "population": 0,
            "km": 0.03,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 11525101,
            "name": "Centrum",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.026,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        }
      ]
    },
    "feature_filtered": {
      "strategy": "feature_filtered",
      "lookups": 20000,
      "latency_ms": {
        "p50": 1.6495,
        "p95": 2.9438,
        "p99": 3.3397
      },
      "accuracy_by_kind": {
        "nl-town": "4/4",
        "coast": "2/2",
        "border": "2/2",
        "label": "1/1"
      },
      "passed": 9,
      "total": 9,
      "failed_ids": [],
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
            "geonameid": 2745912,
            "name": "Utrecht",
            "en": "Utrecht",
            "nl": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "09",
            "admin2": "0344",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Utrecht",
            "admin2_name": "Gemeente Utrecht",
            "population": 376435,
            "km": 0.33,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2745912,
            "name": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.328,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2755251,
            "name": "Groningen",
            "en": "Groningen",
            "nl": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "04",
            "admin2": "0014",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Groningen",
            "admin2_name": "Gemeente Groningen",
            "population": 244807,
            "km": 0.32,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2755251,
            "name": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.317,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "town-maastricht",
          "kind": "nl-town",
          "ok": true,
          "expected": [
            "Maastricht"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2751283,
            "name": "Maastricht",
            "en": "Maastricht",
            "nl": "Maastricht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0935",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Maastricht",
            "population": 122378,
            "km": 0.19,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 13591987,
            "name": "Binnenstad",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.083,
            "tie_count": 1
          },
          "resolution_reason": "excluded_sub_locality",
          "containment_proven": false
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
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "02",
            "admin2": "0096",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Friesland",
            "admin2_name": "Gemeente Vlieland",
            "population": 1202,
            "km": 1.22,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 1.221,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2757220,
            "name": "Den Helder",
            "en": "Den Helder",
            "nl": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "07",
            "admin2": "0400",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Holland",
            "admin2_name": "Gemeente Den Helder",
            "population": 59569,
            "km": 0.63,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2757220,
            "name": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.631,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
          "ok": true,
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
            "geonameid": 2747373,
            "name": "The Hague",
            "en": "The Hague",
            "nl": "Den Haag",
            "feature_code": "PPLG",
            "country_code": "NL",
            "admin1": "11",
            "admin2": "0518",
            "admin3": "",
            "admin4": "",
            "admin1_name": "South Holland",
            "admin2_name": "Gemeente Den Haag",
            "population": 474292,
            "km": 0.79,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 11525101,
            "name": "Centrum",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.026,
            "tie_count": 1
          },
          "resolution_reason": "excluded_sub_locality",
          "containment_proven": false
        }
      ]
    },
    "admin_parent_mapped": {
      "strategy": "admin_parent_mapped",
      "lookups": 20000,
      "latency_ms": {
        "p50": 1.6665,
        "p95": 2.9912,
        "p99": 3.354
      },
      "accuracy_by_kind": {
        "nl-town": "4/4",
        "coast": "2/2",
        "border": "2/2",
        "label": "1/1"
      },
      "passed": 9,
      "total": 9,
      "failed_ids": [],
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
            "geonameid": 2745912,
            "name": "Utrecht",
            "en": "Utrecht",
            "nl": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "09",
            "admin2": "0344",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Utrecht",
            "admin2_name": "Gemeente Utrecht",
            "population": 376435,
            "km": 0.33,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2745912,
            "name": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.328,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2755251,
            "name": "Groningen",
            "en": "Groningen",
            "nl": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "04",
            "admin2": "0014",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Groningen",
            "admin2_name": "Gemeente Groningen",
            "population": 244807,
            "km": 0.32,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2755251,
            "name": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.317,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "town-maastricht",
          "kind": "nl-town",
          "ok": true,
          "expected": [
            "Maastricht"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2751283,
            "name": "Maastricht",
            "en": "Maastricht",
            "nl": "Maastricht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0935",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Maastricht",
            "population": 122378,
            "km": 0.19,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 13591987,
            "name": "Binnenstad",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.083,
            "tie_count": 1
          },
          "resolution_reason": "promoted_via_admin_key",
          "containment_proven": false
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
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "02",
            "admin2": "0096",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Friesland",
            "admin2_name": "Gemeente Vlieland",
            "population": 1202,
            "km": 1.22,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 1.221,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2757220,
            "name": "Den Helder",
            "en": "Den Helder",
            "nl": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "07",
            "admin2": "0400",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Holland",
            "admin2_name": "Gemeente Den Helder",
            "population": 59569,
            "km": 0.63,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 2757220,
            "name": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.631,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
          "ok": true,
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
            "geonameid": 2747373,
            "name": "The Hague",
            "en": "The Hague",
            "nl": "Den Haag",
            "feature_code": "PPLG",
            "country_code": "NL",
            "admin1": "11",
            "admin2": "0518",
            "admin3": "",
            "admin4": "",
            "admin1_name": "South Holland",
            "admin2_name": "Gemeente Den Haag",
            "population": 474292,
            "km": 0.79,
            "tie_count": 1
          },
          "raw_nearest": {
            "geonameid": 11525101,
            "name": "Centrum",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.026,
            "tie_count": 1
          },
          "resolution_reason": "fallback_nearest_non_sub_locality",
          "containment_proven": false
        }
      ]
    }
  }
}

=== prepare_nl_be ===
cmd: python3 tools/places_geonames/places_geonames.py prepare --source /tmp/geonames-exp --output /tmp/geonames-exp/nl-be-places.tsv.gz --country NL,BE
exit_code: 0
--- stdout ---
{
  "country": [
    "NL",
    "BE"
  ],
  "countries": [
    "NL",
    "BE"
  ],
  "licence": "CC BY 4.0, attribution to GeoNames required",
  "built_utc": "2026-12-06T02:51Z",
  "inputs": {
    "places_NL": {
      "url": "https://download.geonames.org/export/dump/NL.zip",
      "file": "NL.zip",
      "bytes": 728187,
      "sha256": "a27296249e34ebb3227bffbfa9f8c917956bdcf2493057cd3d673b8ac0f9c35d"
    },
    "alt_NL": {
      "url": "https://download.geonames.org/export/dump/alternatenames/NL.zip",
      "file": "alt-NL.zip",
      "bytes": 445861,
      "sha256": "d531c889e3ab45e4f2988861b5561ba4f6fda6a2fe6dab53d9665a80eb82984b"
    },
    "places_BE": {
      "url": "https://download.geonames.org/export/dump/BE.zip",
      "file": "BE.zip",
      "bytes": 680256,
      "sha256": "e148b4568164f90446c244bf26b5e617e4b80a1961ec0e7fa88e2f2bb799d1cb"
    },
    "alt_BE": {
      "url": "https://download.geonames.org/export/dump/alternatenames/BE.zip",
      "file": "alt-BE.zip",
      "bytes": 481716,
      "sha256": "eb54aa7c3b5efbb97e20400238203aa70c549a570b1bb1ee6f0f84c1186d4ffb"
    },
    "admin1CodesASCII.txt": {
      "url": "https://download.geonames.org/export/dump/admin1CodesASCII.txt",
      "file": "admin1CodesASCII.txt",
      "bytes": 151571,
      "sha256": "2e4867f5397acb056ea26377601b57af37cb4c81399770225018e9e439e91ad3"
    },
    "admin2Codes.txt": {
      "url": "https://download.geonames.org/export/dump/admin2Codes.txt",
      "file": "admin2Codes.txt",
      "bytes": 2371543,
      "sha256": "7777f97cd30112d82330156b68a68fdf5dcc9be5ec4e410577776b7486e4a7da"
    }
  },
  "rows": 20472,
  "rows_with_en": 1424,
  "rows_with_nl": 1746,
  "filtered_bytes": 402363,
  "filtered_bytes_uncompressed": 1863932
}

=== bench_nl_be_all ===
cmd: python3 tools/places_geonames/places_geonames.py bench --index /tmp/geonames-exp/nl-be-places.tsv.gz --queries tools/places_geonames/places_queries_nl_be.json --samples 20000 --strategy all --bbox 49.5 53.55 2.5 7.2
exit_code: 1
--- stdout ---
{
  "index": "/tmp/geonames-exp/nl-be-places.tsv.gz",
  "index_bytes": 402363,
  "places": 20472,
  "load_seconds": 0.827,
  "python_heap_peak_bytes_during_load": 16975643,
  "process_max_rss_kb": 63932,
  "host": "python 3.12.16 (desktop-class; NOT a phone measurement)",
  "strategies": {
    "baseline": {
      "strategy": "baseline",
      "lookups": 20000,
      "latency_ms": {
        "p50": 2.1575,
        "p95": 8.4332,
        "p99": 9.3784
      },
      "accuracy_by_kind": {
        "nl-town": "4/5",
        "coast": "2/2",
        "border": "2/3",
        "be-city": "3/4",
        "label": "0/1"
      },
      "passed": 11,
      "total": 15,
      "failed_ids": [
        "town-maastricht",
        "border-baarle-hertog-exclave",
        "be-liege",
        "label-en-nl-den-haag"
      ],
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
            "geonameid": 2745912,
            "name": "Utrecht",
            "en": "Utrecht",
            "nl": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "09",
            "admin2": "0344",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Utrecht",
            "admin2_name": "Gemeente Utrecht",
            "population": 376435,
            "km": 0.33,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2745912,
            "name": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.328,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2755251,
            "name": "Groningen",
            "en": "Groningen",
            "nl": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "04",
            "admin2": "0014",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Groningen",
            "admin2_name": "Gemeente Groningen",
            "population": 244807,
            "km": 0.32,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2755251,
            "name": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.317,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 13591987,
            "name": "Binnenstad",
            "en": "",
            "nl": "",
            "feature_code": "PPLX",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0935",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Maastricht",
            "population": 0,
            "km": 0.08,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 13591987,
            "name": "Binnenstad",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.083,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "02",
            "admin2": "0096",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Friesland",
            "admin2_name": "Gemeente Vlieland",
            "population": 1202,
            "km": 1.22,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 1.221,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "town-vaals-nl",
          "kind": "nl-town",
          "ok": true,
          "expected": [
            "Vaals"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2745906,
            "name": "Vaals",
            "en": "Vaals",
            "nl": "Vaals",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0981",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Vaals",
            "population": 6970,
            "km": 0.09,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2745906,
            "name": "Vaals",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.089,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2757220,
            "name": "Den Helder",
            "en": "Den Helder",
            "nl": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "07",
            "admin2": "0400",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Holland",
            "admin2_name": "Gemeente Den Helder",
            "population": 59569,
            "km": 0.63,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2757220,
            "name": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.631,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
          "id": "border-kanne-be",
          "kind": "border",
          "ok": true,
          "expected": [
            "Kanne",
            "Neerkanne"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2790369,
            "name": "Neerkanne",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VLI",
            "admin3": "73",
            "admin4": "73066",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie Limburg",
            "population": 0,
            "km": 0.51,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2790369,
            "name": "Neerkanne",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.507,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "border-baarle-hertog-exclave",
          "kind": "border",
          "ok": false,
          "expected": [
            "Baarle-Hertog"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2746221,
            "name": "Tommel",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "06",
            "admin2": "0744",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Brabant",
            "admin2_name": "Gemeente Baarle-Nassau",
            "population": 0,
            "km": 0.74,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2746221,
            "name": "Tommel",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.736,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-brussels",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Brussels",
            "Brussel"
          ],
          "expected_labels": {
            "en": [
              "Brussels"
            ],
            "nl": [
              "Brussel"
            ]
          },
          "got": {
            "geonameid": 2800866,
            "name": "Brussels",
            "en": "Brussels",
            "nl": "Brussel",
            "feature_code": "PPLC",
            "country_code": "BE",
            "admin1": "BRU",
            "admin2": "BRU",
            "admin3": "21",
            "admin4": "",
            "admin1_name": "Brussels Capital",
            "admin2_name": "Bruxelles-Capitale",
            "population": 1019022,
            "km": 0.5,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2800866,
            "name": "Brussels",
            "feature_code": "PPLC",
            "country_code": "BE",
            "km": 0.496,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-antwerp",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Antwerp",
            "Antwerpen"
          ],
          "expected_labels": {
            "en": [
              "Antwerp"
            ],
            "nl": [
              "Antwerpen"
            ]
          },
          "got": {
            "geonameid": 2803138,
            "name": "Antwerp",
            "en": "Antwerp",
            "nl": "Antwerpen",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VAN",
            "admin3": "11",
            "admin4": "11002",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie Antwerpen",
            "population": 529247,
            "km": 0.2,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2803138,
            "name": "Antwerp",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.196,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-bruges",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Bruges",
            "Brugge"
          ],
          "expected_labels": {
            "en": [
              "Bruges"
            ],
            "nl": [
              "Brugge"
            ]
          },
          "got": {
            "geonameid": 2800931,
            "name": "Brugge",
            "en": "Bruges",
            "nl": "Brugge",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VWV",
            "admin3": "31",
            "admin4": "31005",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie West-Vlaanderen",
            "population": 118509,
            "km": 0.06,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2800931,
            "name": "Brugge",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.056,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-liege",
          "kind": "be-city",
          "ok": false,
          "expected": [
            "Liège",
            "Luik"
          ],
          "expected_labels": {
            "en": [
              "Liège"
            ],
            "nl": [
              "Luik"
            ]
          },
          "got": {
            "geonameid": 2793742,
            "name": "La Boverie",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "WAL",
            "admin2": "WLG",
            "admin3": "62",
            "admin4": "62063",
            "admin1_name": "Wallonia",
            "admin2_name": "Province de Liège",
            "population": 0,
            "km": 0.27,
            "tie_count": 2
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2793742,
            "name": "La Boverie",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.266,
            "tie_count": 2
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 11525101,
            "name": "Centrum",
            "en": "",
            "nl": "",
            "feature_code": "PPLX",
            "country_code": "NL",
            "admin1": "11",
            "admin2": "0518",
            "admin3": "5",
            "admin4": "",
            "admin1_name": "South Holland",
            "admin2_name": "Gemeente Den Haag",
            "population": 0,
            "km": 0.03,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 11525101,
            "name": "Centrum",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.026,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        }
      ]
    },
    "feature_filtered": {
      "strategy": "feature_filtered",
      "lookups": 20000,
      "latency_ms": {
        "p50": 2.2478,
        "p95": 8.6375,
        "p99": 9.7239
      },
      "accuracy_by_kind": {
        "nl-town": "5/5",
        "coast": "2/2",
        "border": "2/3",
        "be-city": "3/4",
        "label": "1/1"
      },
      "passed": 13,
      "total": 15,
      "failed_ids": [
        "border-baarle-hertog-exclave",
        "be-liege"
      ],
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
            "geonameid": 2745912,
            "name": "Utrecht",
            "en": "Utrecht",
            "nl": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "09",
            "admin2": "0344",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Utrecht",
            "admin2_name": "Gemeente Utrecht",
            "population": 376435,
            "km": 0.33,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2745912,
            "name": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.328,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2755251,
            "name": "Groningen",
            "en": "Groningen",
            "nl": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "04",
            "admin2": "0014",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Groningen",
            "admin2_name": "Gemeente Groningen",
            "population": 244807,
            "km": 0.32,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2755251,
            "name": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.317,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "town-maastricht",
          "kind": "nl-town",
          "ok": true,
          "expected": [
            "Maastricht"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2751283,
            "name": "Maastricht",
            "en": "Maastricht",
            "nl": "Maastricht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0935",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Maastricht",
            "population": 122378,
            "km": 0.19,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 13591987,
            "name": "Binnenstad",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.083,
            "tie_count": 1
          },
          "resolution_reason": "excluded_sub_locality",
          "containment_proven": false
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
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "02",
            "admin2": "0096",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Friesland",
            "admin2_name": "Gemeente Vlieland",
            "population": 1202,
            "km": 1.22,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 1.221,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "town-vaals-nl",
          "kind": "nl-town",
          "ok": true,
          "expected": [
            "Vaals"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2745906,
            "name": "Vaals",
            "en": "Vaals",
            "nl": "Vaals",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0981",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Vaals",
            "population": 6970,
            "km": 0.09,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2745906,
            "name": "Vaals",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.089,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2757220,
            "name": "Den Helder",
            "en": "Den Helder",
            "nl": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "07",
            "admin2": "0400",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Holland",
            "admin2_name": "Gemeente Den Helder",
            "population": 59569,
            "km": 0.63,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2757220,
            "name": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.631,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
          "id": "border-kanne-be",
          "kind": "border",
          "ok": true,
          "expected": [
            "Kanne",
            "Neerkanne"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2790369,
            "name": "Neerkanne",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VLI",
            "admin3": "73",
            "admin4": "73066",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie Limburg",
            "population": 0,
            "km": 0.51,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2790369,
            "name": "Neerkanne",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.507,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "border-baarle-hertog-exclave",
          "kind": "border",
          "ok": false,
          "expected": [
            "Baarle-Hertog"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2746221,
            "name": "Tommel",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "06",
            "admin2": "0744",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Brabant",
            "admin2_name": "Gemeente Baarle-Nassau",
            "population": 0,
            "km": 0.74,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2746221,
            "name": "Tommel",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.736,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-brussels",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Brussels",
            "Brussel"
          ],
          "expected_labels": {
            "en": [
              "Brussels"
            ],
            "nl": [
              "Brussel"
            ]
          },
          "got": {
            "geonameid": 2800866,
            "name": "Brussels",
            "en": "Brussels",
            "nl": "Brussel",
            "feature_code": "PPLC",
            "country_code": "BE",
            "admin1": "BRU",
            "admin2": "BRU",
            "admin3": "21",
            "admin4": "",
            "admin1_name": "Brussels Capital",
            "admin2_name": "Bruxelles-Capitale",
            "population": 1019022,
            "km": 0.5,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2800866,
            "name": "Brussels",
            "feature_code": "PPLC",
            "country_code": "BE",
            "km": 0.496,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-antwerp",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Antwerp",
            "Antwerpen"
          ],
          "expected_labels": {
            "en": [
              "Antwerp"
            ],
            "nl": [
              "Antwerpen"
            ]
          },
          "got": {
            "geonameid": 2803138,
            "name": "Antwerp",
            "en": "Antwerp",
            "nl": "Antwerpen",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VAN",
            "admin3": "11",
            "admin4": "11002",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie Antwerpen",
            "population": 529247,
            "km": 0.2,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2803138,
            "name": "Antwerp",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.196,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-bruges",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Bruges",
            "Brugge"
          ],
          "expected_labels": {
            "en": [
              "Bruges"
            ],
            "nl": [
              "Brugge"
            ]
          },
          "got": {
            "geonameid": 2800931,
            "name": "Brugge",
            "en": "Bruges",
            "nl": "Brugge",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VWV",
            "admin3": "31",
            "admin4": "31005",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie West-Vlaanderen",
            "population": 118509,
            "km": 0.06,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2800931,
            "name": "Brugge",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.056,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-liege",
          "kind": "be-city",
          "ok": false,
          "expected": [
            "Liège",
            "Luik"
          ],
          "expected_labels": {
            "en": [
              "Liège"
            ],
            "nl": [
              "Luik"
            ]
          },
          "got": {
            "geonameid": 2793742,
            "name": "La Boverie",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "WAL",
            "admin2": "WLG",
            "admin3": "62",
            "admin4": "62063",
            "admin1_name": "Wallonia",
            "admin2_name": "Province de Liège",
            "population": 0,
            "km": 0.27,
            "tie_count": 2
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2793742,
            "name": "La Boverie",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.266,
            "tie_count": 2
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "label-en-nl-den-haag",
          "kind": "label",
          "ok": true,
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
            "geonameid": 2747373,
            "name": "The Hague",
            "en": "The Hague",
            "nl": "Den Haag",
            "feature_code": "PPLG",
            "country_code": "NL",
            "admin1": "11",
            "admin2": "0518",
            "admin3": "",
            "admin4": "",
            "admin1_name": "South Holland",
            "admin2_name": "Gemeente Den Haag",
            "population": 474292,
            "km": 0.79,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 11525101,
            "name": "Centrum",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.026,
            "tie_count": 1
          },
          "resolution_reason": "excluded_sub_locality",
          "containment_proven": false
        }
      ]
    },
    "admin_parent_mapped": {
      "strategy": "admin_parent_mapped",
      "lookups": 20000,
      "latency_ms": {
        "p50": 2.2272,
        "p95": 8.6106,
        "p99": 9.6239
      },
      "accuracy_by_kind": {
        "nl-town": "5/5",
        "coast": "2/2",
        "border": "1/3",
        "be-city": "4/4",
        "label": "1/1"
      },
      "passed": 13,
      "total": 15,
      "failed_ids": [
        "border-kanne-be",
        "border-baarle-hertog-exclave"
      ],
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
            "geonameid": 2745912,
            "name": "Utrecht",
            "en": "Utrecht",
            "nl": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "09",
            "admin2": "0344",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Utrecht",
            "admin2_name": "Gemeente Utrecht",
            "population": 376435,
            "km": 0.33,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2745912,
            "name": "Utrecht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.328,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2755251,
            "name": "Groningen",
            "en": "Groningen",
            "nl": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "04",
            "admin2": "0014",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Groningen",
            "admin2_name": "Gemeente Groningen",
            "population": 244807,
            "km": 0.32,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2755251,
            "name": "Groningen",
            "feature_code": "PPLA",
            "country_code": "NL",
            "km": 0.317,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "town-maastricht",
          "kind": "nl-town",
          "ok": true,
          "expected": [
            "Maastricht"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2751283,
            "name": "Maastricht",
            "en": "Maastricht",
            "nl": "Maastricht",
            "feature_code": "PPLA",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0935",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Maastricht",
            "population": 122378,
            "km": 0.19,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 13591987,
            "name": "Binnenstad",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.083,
            "tie_count": 1
          },
          "resolution_reason": "promoted_via_admin_key",
          "containment_proven": false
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
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "02",
            "admin2": "0096",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Friesland",
            "admin2_name": "Gemeente Vlieland",
            "population": 1202,
            "km": 1.22,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2749334,
            "name": "Oost-Vlieland",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 1.221,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "town-vaals-nl",
          "kind": "nl-town",
          "ok": true,
          "expected": [
            "Vaals"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2745906,
            "name": "Vaals",
            "en": "Vaals",
            "nl": "Vaals",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "05",
            "admin2": "0981",
            "admin3": "",
            "admin4": "",
            "admin1_name": "Limburg",
            "admin2_name": "Gemeente Vaals",
            "population": 6970,
            "km": 0.09,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2745906,
            "name": "Vaals",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.089,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
            "geonameid": 2757220,
            "name": "Den Helder",
            "en": "Den Helder",
            "nl": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "07",
            "admin2": "0400",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Holland",
            "admin2_name": "Gemeente Den Helder",
            "population": 59569,
            "km": 0.63,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 2757220,
            "name": "Den Helder",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.631,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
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
          "id": "border-kanne-be",
          "kind": "border",
          "ok": false,
          "expected": [
            "Kanne",
            "Neerkanne"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2788088,
            "name": "Riemst",
            "en": "",
            "nl": "",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VLI",
            "admin3": "73",
            "admin4": "73066",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie Limburg",
            "population": 15809,
            "km": 4.16,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2790369,
            "name": "Neerkanne",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.507,
            "tie_count": 1
          },
          "resolution_reason": "promoted_via_admin_key",
          "containment_proven": false
        },
        {
          "id": "border-baarle-hertog-exclave",
          "kind": "border",
          "ok": false,
          "expected": [
            "Baarle-Hertog"
          ],
          "expected_labels": {},
          "got": {
            "geonameid": 2759554,
            "name": "Baarle-Nassau",
            "en": "Baarle-Nassau",
            "nl": "Baarle-Nassau",
            "feature_code": "PPL",
            "country_code": "NL",
            "admin1": "06",
            "admin2": "0744",
            "admin3": "",
            "admin4": "",
            "admin1_name": "North Brabant",
            "admin2_name": "Gemeente Baarle-Nassau",
            "population": 6845,
            "km": 1.0,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2746221,
            "name": "Tommel",
            "feature_code": "PPL",
            "country_code": "NL",
            "km": 0.736,
            "tie_count": 1
          },
          "resolution_reason": "promoted_via_admin_key",
          "containment_proven": false
        },
        {
          "id": "be-brussels",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Brussels",
            "Brussel"
          ],
          "expected_labels": {
            "en": [
              "Brussels"
            ],
            "nl": [
              "Brussel"
            ]
          },
          "got": {
            "geonameid": 2800866,
            "name": "Brussels",
            "en": "Brussels",
            "nl": "Brussel",
            "feature_code": "PPLC",
            "country_code": "BE",
            "admin1": "BRU",
            "admin2": "BRU",
            "admin3": "21",
            "admin4": "",
            "admin1_name": "Brussels Capital",
            "admin2_name": "Bruxelles-Capitale",
            "population": 1019022,
            "km": 0.5,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2800866,
            "name": "Brussels",
            "feature_code": "PPLC",
            "country_code": "BE",
            "km": 0.496,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-antwerp",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Antwerp",
            "Antwerpen"
          ],
          "expected_labels": {
            "en": [
              "Antwerp"
            ],
            "nl": [
              "Antwerpen"
            ]
          },
          "got": {
            "geonameid": 2803138,
            "name": "Antwerp",
            "en": "Antwerp",
            "nl": "Antwerpen",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VAN",
            "admin3": "11",
            "admin4": "11002",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie Antwerpen",
            "population": 529247,
            "km": 0.2,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2803138,
            "name": "Antwerp",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.196,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-bruges",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Bruges",
            "Brugge"
          ],
          "expected_labels": {
            "en": [
              "Bruges"
            ],
            "nl": [
              "Brugge"
            ]
          },
          "got": {
            "geonameid": 2800931,
            "name": "Brugge",
            "en": "Bruges",
            "nl": "Brugge",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "VLG",
            "admin2": "VWV",
            "admin3": "31",
            "admin4": "31005",
            "admin1_name": "Flanders",
            "admin2_name": "Provincie West-Vlaanderen",
            "population": 118509,
            "km": 0.06,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2800931,
            "name": "Brugge",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.056,
            "tie_count": 1
          },
          "resolution_reason": "direct_nearest",
          "containment_proven": false
        },
        {
          "id": "be-liege",
          "kind": "be-city",
          "ok": true,
          "expected": [
            "Liège",
            "Luik"
          ],
          "expected_labels": {
            "en": [
              "Liège"
            ],
            "nl": [
              "Luik"
            ]
          },
          "got": {
            "geonameid": 2792413,
            "name": "Liège",
            "en": "Liège",
            "nl": "Luik",
            "feature_code": "PPL",
            "country_code": "BE",
            "admin1": "WAL",
            "admin2": "WLG",
            "admin3": "62",
            "admin4": "62063",
            "admin1_name": "Wallonia",
            "admin2_name": "Province de Liège",
            "population": 195278,
            "km": 0.87,
            "tie_count": 1
          },
          "expected_country": "BE",
          "raw_nearest": {
            "geonameid": 2793742,
            "name": "La Boverie",
            "feature_code": "PPL",
            "country_code": "BE",
            "km": 0.266,
            "tie_count": 2
          },
          "resolution_reason": "promoted_via_admin_key",
          "containment_proven": false
        },
        {
          "id": "label-en-nl-den-haag",
          "kind": "label",
          "ok": true,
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
            "geonameid": 2747373,
            "name": "The Hague",
            "en": "The Hague",
            "nl": "Den Haag",
            "feature_code": "PPLG",
            "country_code": "NL",
            "admin1": "11",
            "admin2": "0518",
            "admin3": "",
            "admin4": "",
            "admin1_name": "South Holland",
            "admin2_name": "Gemeente Den Haag",
            "population": 474292,
            "km": 0.79,
            "tie_count": 1
          },
          "expected_country": "NL",
          "raw_nearest": {
            "geonameid": 11525101,
            "name": "Centrum",
            "feature_code": "PPLX",
            "country_code": "NL",
            "km": 0.026,
            "tie_count": 1
          },
          "resolution_reason": "fallback_nearest_non_sub_locality",
          "containment_proven": false
        }
      ]
    }
  }
}
```
