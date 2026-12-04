#!/usr/bin/env python3
"""PRIV-5A evidence only; never installs or trusts verification metadata."""
import concurrent.futures
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

ROOTS = (
    "https://dl.google.com/dl/android/maven2/",
    "https://repo.maven.apache.org/maven2/",
    "https://plugins.gradle.org/m2/",
)
HOSTS = {"dl.google.com", "maven.google.com", "repo.maven.apache.org",
         "repo1.maven.org", "plugins.gradle.org", "plugins-artifacts.gradle.org"}
TASKS = (
    ":app:testDebugUnitTest", ":app:assembleDebug",
    ":app:assembleDebugAndroidTest", ":app:assembleRelease",
    ":app:assembleNonMinifiedRelease", ":baselineprofile:assembleNonMinifiedRelease",
)
UNEXECUTED = (":app:connectedDebugAndroidTest", ":app:generateBaselineProfile")
HEX = re.compile(r"^[0-9a-fA-F]{64}$")
MAC = re.compile(r"(?:osx|darwin|macos|mac[-_](?:aarch|arm|x86))", re.I)
LINUX = re.compile(r"linux(?:[-_](?:x86_64|aarch_64|aarch64|arm64|amd64|x64|x86|arm))?", re.I)


def canonical(url):
    p = urllib.parse.urlsplit(url)
    return (p.scheme == "https" and p.hostname in HOSTS and p.port in (None, 443)
            and not p.username and not p.password)


class CanonicalRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not canonical(newurl):
            raise urllib.error.HTTPError(newurl, code, "Noncanonical redirect: " + newurl,
                                         headers, fp)
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def retrieve(url, mode):
    """No Gradle cache, repository mirrors, or shared artifact bytes."""
    result = {"url": url, "final_url": url, "mode": mode}
    try:
        if not canonical(url):
            raise ValueError("Noncanonical URL: " + url)
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), CanonicalRedirect())
        with opener.open(urllib.request.Request(url, headers={"User-Agent": "Atlas-PRIV5A-probe/1"}),
                         timeout=30) as response:
            result.update(final_url=response.geturl(), http_status=response.status)
            if not canonical(response.geturl()):
                raise ValueError("Noncanonical final URL: " + response.geturl())
            if mode == "bytes":
                digest = hashlib.sha256()
                count = 0
                while chunk := response.read(1024 * 1024):
                    digest.update(chunk)
                    count += len(chunk)
                result.update(sha256=digest.hexdigest(), bytes=count)
            else:
                result["text"] = response.read().decode("utf-8")
    except (OSError, ValueError, UnicodeError, http.client.HTTPException) as exc:
        result["error"] = repr(exc)
        if isinstance(exc, urllib.error.HTTPError):
            result.update(http_status=exc.code, final_url=exc.geturl())
    return result


def artifact_path(group, module, version, name):
    return "/".join(urllib.parse.quote(p, safe="") for p in
                    [*group.split("."), module, version, name])


def published_digest(record):
    value = record.get("text", "").strip()
    parts = value.split(maxsplit=1)
    if (parts and HEX.fullmatch(parts[0]) and "error" not in record
            and record.get("http_status") == 200 and canonical(record.get("final_url", ""))):
        if len(parts) == 1:
            return parts[0].lower()
        # GNU sha256sum format: optional marker followed by the actual filename.
        expected = urllib.parse.unquote(urllib.parse.urlsplit(record["url"]).path.rsplit("/", 1)[-1])
        if expected.endswith(".sha256") and parts[1].lstrip("*") == expected[:-7]:
            return parts[0].lower()
    return None


def compare(group, module, version, name, candidate, get=retrieve):
    """Three outcomes; every attempted canonical retrieval is retained."""
    attempts = []
    observed = []
    rel = artifact_path(group, module, version, name)
    for root in ROOTS:
        url = root + rel
        digest = get(url + ".sha256", "text")
        attempts.append(digest)
        remote = published_digest(digest)
        source = "published-sha256"
        if remote is None:
            # Missing digest is not evidence; separately retrieve canonical bytes.
            # A malformed or otherwise unavailable digest is recorded, not silently trusted.
            if digest.get("http_status") in (404, 410):
                data = get(url, "bytes")
                attempts.append(data)
                remote = data.get("sha256") if "error" not in data else None
                source = "independent-canonical-bytes"
            else:
                continue
        if (remote is not None and HEX.fullmatch(remote)
                and attempts[-1].get("http_status") == 200
                and canonical(attempts[-1].get("final_url", ""))):
            observed.append({"source": source, "sha256": remote,
                             "final_url": attempts[-1]["final_url"]})
            if remote in candidate:
                break
    # More than one accepted local hash is not a single verified candidate.
    matched = len(candidate) == 1 and any(x["sha256"] == candidate[0] for x in observed)
    status = "match" if matched else ("mismatch" if observed and len(candidate) == 1 else "unverified")
    return {"group": group, "module": module, "version": version, "file": name,
            "candidate_sha256": candidate, "status": status, "observed": observed,
            "attempts": attempts}


def self_test():
    candidate = ["a" * 64]

    def mismatch(url, mode):
        return {"url": url, "final_url": url, "http_status": 200, "text": "b" * 64}

    def missing(url, mode):
        return {"url": url, "final_url": url, "http_status": 404,
                "error": "HTTPError(404, 'Not Found')", "mode": mode}

    def fallback(url, mode):
        if mode == "text":
            return missing(url, mode)
        return {"url": url, "final_url": url, "http_status": 200, "sha256": candidate[0]}

    def malformed(url, mode):
        return {"url": url, "final_url": url, "http_status": 200, "text": "not a digest"}

    def redirected(url, mode):
        return {"url": url, "final_url": "https://example.invalid/artifact",
                "http_status": 200, "text": candidate[0]}

    cases = [(mismatch, "mismatch"), (missing, "unverified"), (fallback, "match"),
             (malformed, "unverified"), (redirected, "unverified")]
    for get, expected in cases:
        row = compare("synthetic", "example", "1", "example-1.jar", candidate, get)
        print(json.dumps({"test": get.__name__, "expected": expected, "actual": row}), flush=True)
        if row["status"] != expected:
            raise AssertionError(f"{get.__name__}: {row['status']} != {expected}")


def metadata_rows(path):
    ns = {"v": "https://schema.gradle.org/dependency-verification"}
    root = ET.parse(path).getroot()
    rows = []
    for c in root.findall(".//v:component", ns):
        for a in c.findall("v:artifact", ns):
            hashes = [h.attrib["value"].lower() for h in a.findall("v:sha256", ns)]
            rows.append((c.attrib["group"], c.attrib["name"], c.attrib["version"],
                         a.attrib["name"], hashes))
    if not rows:
        raise ValueError("No component artifacts in " + str(path))
    return rows


def mac_candidates(rows):
    # For components with platform classifiers, inspect canonical directory listings
    # where available, and probe explicit macOS variants (including Google's osx AAPT2).
    groups = {}
    for g, m, v, name, hashes in rows:
        if LINUX.search(name) or MAC.search(name) or m == "aapt2":
            groups.setdefault((g, m, v), set()).add(name)
    for (g, m, v), names in sorted(groups.items()):
        candidates = set()
        listings = []
        prefix = f"{m}-{v}"
        for root in ROOTS:
            url = root + artifact_path(g, m, v, "") 
            listing = retrieve(url, "text")
            # Retain exact listing/error in the evidence; don't infer absence from a 404.
            listings.append(listing)
            for href in re.findall(r'href=["\x27]([^"\x27]+)["\x27]', listing.get("text", "")):
                name = urllib.parse.unquote(urllib.parse.urlsplit(href).path.rsplit("/", 1)[-1])
                if name.startswith(prefix) and MAC.search(name) and not re.search(
                        r"\.(?:sha1|sha256|sha512|md5|asc)$", name):
                    candidates.add(name)
        for name in names:
            if MAC.search(name):
                candidates.add(name)
            if LINUX.search(name):
                for classifier in ("osx", "osx-x86_64", "osx-aarch_64", "osx-arm64",
                                   "macos-x64", "macos-arm64", "darwin-x86_64", "darwin-aarch64"):
                    candidates.add(LINUX.sub(classifier, name))
        if m == "aapt2":
            candidates.add(prefix + "-osx.jar")
        yield (g, m, v, sorted(candidates), listings)


def mac_probe(group, module, version, name):
    attempts = []
    rel = artifact_path(group, module, version, name)
    for root in ROOTS:
        url = root + rel
        data = retrieve(url, "bytes")
        attempts.append(data)
        if "sha256" not in data or "error" in data:
            continue
        digest = retrieve(url + ".sha256", "text")
        attempts.append(digest)
        published = published_digest(digest)
        status = ("unverified" if published is None else
                  "match" if published == data["sha256"] else "mismatch")
        return {"group": group, "module": module, "version": version, "file": name,
                "published_variant": True, "status": status, "canonical_bytes": data,
                "published_sha256": published, "attempts": attempts,
                "note": "Mac canonical bytes vs published digest; no Mac execution or Gradle candidate hash."}
    return {"group": group, "module": module, "version": version, "file": name,
            "published_variant": None, "status": "unverified", "attempts": attempts,
            "note": "Not retrieved; absence is not proof of non-publication."}


def command(args, dest):
    print("COMMAND:", json.dumps(args), flush=True)
    with dest.open("w") as log:
        proc = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                text=True, errors="backslashreplace")
        for line in proc.stdout:
            log.write(line)
            log.flush()
            print(line, end="", flush=True)
        return proc.wait()


def main(out):
    out.mkdir(parents=True, exist_ok=True)
    self_test()
    home = Path(os.environ["GRADLE_USER_HOME"])
    init = [p for p in home.glob("init.gradle*")] + list((home / "init.d").glob("*"))
    distribution = Path(os.environ["RUNNER_TEMP"]) / "gradle-8.13"
    init += list((distribution / "init.d").glob("*"))
    print("Gradle init inventory:", json.dumps([str(p) for p in init]), flush=True)
    # The pinned stock distribution may have a README in init.d, but no scripts.
    scripts = [p for p in init if p.suffix in (".gradle", ".kts")]
    if scripts:
        raise RuntimeError("Unexpected Gradle init scripts: " + repr(scripts))
    for label, args in (("java", ["java", "-version"]), ("gradle", ["gradle", "--version"]),
                        ("python", ["python3", "--version"])):
        if command(args, out / f"{label}.log"):
            raise RuntimeError(f"{label} version command failed; see {label}.log")
    xml = Path("gradle/verification-metadata.xml")
    if xml.exists():
        raise RuntimeError("Active verification metadata unexpectedly exists in source checkout")
    args = ["gradle", *TASKS, "--write-verification-metadata", "sha256", "--continue",
            "--no-daemon", "--stacktrace", "--console=plain", "--info"]
    gradle_log = out / "gradle.log"
    code = command(args, gradle_log)
    task_lines = {}
    with gradle_log.open() as log:
        for line in log:
            match = re.match(r"^> Task (\S+)(?: (.*))?$", line.rstrip())
            if match:
                task_lines.setdefault(match.group(1), []).append(match.group(2) or "executed")
    tasks = {t: task_lines.get(t, ["not observed"]) for t in TASKS}
    print(json.dumps({"gradle_exit": code, "tasks": tasks,
                      "unexecuted_device_tasks": UNEXECUTED,
                      "device_gap": "UTP/runner and baseline-profile execution-time resolution not proven."}),
          flush=True)
    (out / "tasks.json").write_text(json.dumps({"gradle_exit": code, "tasks": tasks,
                                              "unexecuted_device_tasks": UNEXECUTED}, indent=2))
    if not xml.exists():
        raise RuntimeError("Gradle did not produce gradle/verification-metadata.xml; exit " + str(code))
    rows = metadata_rows(xml)
    (out / "candidate-sha256.txt").write_text(hashlib.sha256(xml.read_bytes()).hexdigest() + "\n")
    # Inventory the actual isolated cache as a second check, including descriptors.
    cache = home / "caches/modules-2/files-2.1"
    inventory = sorted(str(p.relative_to(cache)) for p in cache.glob("*/*/*/*/*") if p.is_file())
    (out / "resolved-cache-files.txt").write_text("\n".join(inventory) + "\n")
    xml_keys = {(g, m, v, name) for g, m, v, name, hashes in rows}
    missing = [p for p in inventory if tuple(p.split("/")[:3] + [p.split("/")[-1]]) not in xml_keys]
    (out / "cache-files-not-in-candidate.txt").write_text("\n".join(missing) + "\n")
    counts = {"match": 0, "mismatch": 0, "unverified": 0}
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool, (out / "provenance.jsonl").open("w") as log:
        for result in pool.map(lambda row: compare(*row), rows):
            counts[result["status"]] += 1
            log.write(json.dumps(result) + "\n")
            log.flush()
    mac_counts = {"match": 0, "mismatch": 0, "unverified": 0}
    mac_unresolved = []
    with (out / "mac-classifiers.jsonl").open("w") as log, concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        for g, m, v, candidates, listings in mac_candidates(rows):
            log.write(json.dumps({"group": g, "module": m, "version": v, "listings": listings,
                                  "candidate_names": candidates}) + "\n")
            log.flush()
            published = []
            for result in pool.map(lambda n: mac_probe(g, m, v, n), candidates):
                log.write(json.dumps(result) + "\n")
                log.flush()
                if result["published_variant"]:
                    published.append(result)
                    mac_counts[result["status"]] += 1
            if not published:
                mac_unresolved.append({"coordinate": f"{g}:{m}:{v}", "reason": "No Mac variant retrieved"})
            elif not any(re.search(r"arm64|aarch", row["file"], re.I) for row in published) or not any(
                    re.search(r"x86_64|x64|amd64", row["file"], re.I) for row in published):
                mac_unresolved.append({"coordinate": f"{g}:{m}:{v}",
                                       "reason": "Separate arm64/x64 coverage not established by classifier names",
                                       "published": [row["file"] for row in published]})
    incomplete_tasks = [t for t, states in tasks.items() if any(
        state in ("FAILED", "SKIPPED", "NO-SOURCE", "not observed") for state in states)]
    summary = {"gradle_exit": code, "incomplete_tasks": incomplete_tasks, "provenance": counts,
               "cache_files_not_in_candidate": missing, "mac_published_provenance": mac_counts,
               "mac_unresolved": mac_unresolved, "unexecuted_device_tasks": UNEXECUTED}
    (out / "summary.json").write_text(json.dumps(summary, indent=2))
    print(json.dumps(summary, indent=2), flush=True)
    return int(bool(code or incomplete_tasks or missing or counts["mismatch"] or counts["unverified"]
                    or mac_counts["mismatch"] or mac_counts["unverified"] or mac_unresolved))


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1])))
