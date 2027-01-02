#!/usr/bin/env python3
"""PRIV-5A variant reconciliation (#1308). Evidence only.

Reconciles the frozen rows whose attempts all returned HTTP 404 by binding each
candidate coordinate and logical file name to the published Gradle module
descriptor. Never installs or trusts verification metadata, never runs Gradle,
never widens the canonical hosts of priv5_provenance_probe.py.

  acquire  <out-dir>   live credential-free retrieval, writes the archive tree
  verify   <archive>   offline re-check from archived bytes, no network
  derive               print the exact row set derived from the frozen ZIP
  fixtures             offline fixture suite against this same code
"""
import hashlib
import json
import platform
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import priv5_provenance_probe as probe  # noqa: E402  (canonical(), HOSTS, artifact_path)

FROZEN = {
    "priv5-bootstrap-evidence.zip": "a2a5d54600a1ee7609767ed0429a62dca10bf8afbadc086085d5363debd22fa1",
    "priv5-candidate-verification-metadata.xml": "a454a273b9219cb26b25f0de6207053161ce7176910932ae9af44a3bc9aad281",
    "priv5_provenance_probe.py": "2c535b21fe62b083cefa9dd43057639c9c5f01a3344fa8cf0c9e584243c06126",
}
PROVENANCE_MEMBER = "_temp/priv5-evidence/provenance.jsonl"
# Existing canonical hosts only. repo1.maven.org is already in probe.HOSTS and
# serves the same Central repository as repo.maven.apache.org.
ROOTS = (
    "https://dl.google.com/dl/android/maven2/",
    "https://repo.maven.apache.org/maven2/",
    "https://repo1.maven.org/maven2/",
    "https://plugins.gradle.org/m2/",
)
HEX = re.compile(r"^[0-9a-f]{64}$")
MAX_HOPS = 5


def sha256(data):
    return hashlib.sha256(data).hexdigest()


# ---------------------------------------------------------------- frozen input
def check_frozen_hashes(directory=HERE):
    out = {}
    for name, expected in FROZEN.items():
        actual = sha256((directory / name).read_bytes())
        out[name] = {"expected": expected, "actual": actual}
        if actual != expected:
            raise ValueError(f"{name}: sha256 {actual} != preserved {expected}")
    return out


def load_rows(directory=HERE):
    """Return (rows, xml_rows). rows are provenance.jsonl records with a one-based idx."""
    check_frozen_hashes(directory)
    with zipfile.ZipFile(directory / "priv5-bootstrap-evidence.zip") as z:
        lines = z.read(PROVENANCE_MEMBER).decode("utf-8").splitlines()
    rows = []
    for i, line in enumerate(lines, 1):
        rec = json.loads(line)
        rec["idx"] = i
        rows.append(rec)
    xml_rows = probe.metadata_rows(directory / "priv5-candidate-verification-metadata.xml")
    if len(xml_rows) != len(rows):
        raise ValueError(f"{len(xml_rows)} XML rows vs {len(rows)} provenance rows")
    for rec, (g, m, v, name, hashes) in zip(rows, xml_rows):
        if (rec["group"], rec["module"], rec["version"], rec["file"], rec["candidate_sha256"]) != (g, m, v, name, hashes):
            raise ValueError(f"provenance row {rec['idx']} does not match the XML row order")
    return rows, xml_rows


def derive_row_set(rows, xml_rows):
    """Rows whose every attempt returned HTTP 404, each with its matched same-coordinate module."""
    contexts = []
    for rec in rows:
        att = rec.get("attempts") or []
        if rec["status"] != "unverified" or not att or any(a.get("http_status") != 404 for a in att):
            continue
        module_name = f"{rec['module']}-{rec['version']}.module"
        mod = [r for r in rows if (r["group"], r["module"], r["version"], r["file"]) ==
               (rec["group"], rec["module"], rec["version"], module_name) and r["status"] == "match"]
        if len(mod) != 1 or len(mod[0]["candidate_sha256"]) != 1:
            raise ValueError(f"row {rec['idx']}: no single matched module {module_name}")
        contexts.append({"idx": rec["idx"], "group": rec["group"], "module": rec["module"],
                         "version": rec["version"], "file": rec["file"],
                         "candidate": rec["candidate_sha256"], "module_file": module_name,
                         "module_sha256": mod[0]["candidate_sha256"][0], "module_row": mod[0]["idx"]})
    return contexts


def expect_row_set(contexts):
    kinds = [c["file"].rsplit(".", 1)[-1] for c in contexts]
    if (len(contexts), kinds.count("aar"), kinds.count("jar")) != (46, 42, 4):
        raise ValueError(f"expected 46 rows = 42 aar + 4 jar, got {len(contexts)} {kinds.count('aar')} {kinds.count('jar')}")


# ------------------------------------------------------------------- transport
class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


def http_transport(url):
    """One request, redirects not followed. Returns (status, location, body, error)."""
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), _NoRedirect())
    req = urllib.request.Request(url, headers={"User-Agent": "Atlas-PRIV5A-variant/1"})
    try:
        with opener.open(req, timeout=60) as r:
            return r.status, None, r.read(), None
    except urllib.error.HTTPError as exc:
        return exc.code, exc.headers.get("Location"), b"", repr(exc)
    except (OSError, ValueError) as exc:
        return None, None, b"", repr(exc)


def fetch(url, transport=http_transport):
    """Follow redirects by hand; every hop and the final URL must be canonical."""
    chain = []
    cur = url
    res = {"url": url, "chain": chain, "final_url": url, "status": None, "error": None, "body": b""}
    for _ in range(MAX_HOPS + 1):
        if not probe.canonical(cur):
            res["error"] = "Noncanonical URL: " + cur
            break
        status, loc, body, err = transport(cur)
        chain.append({"url": cur, "status": status, "location": loc})
        res.update(final_url=cur, status=status)
        if status in (301, 302, 303, 307, 308) and loc:
            nxt = urllib.parse.urljoin(cur, loc)
            if not probe.canonical(nxt):
                res["error"] = "Noncanonical redirect: " + nxt
                break
            cur = nxt
            continue
        if status == 200 and err is None:
            res["body"] = body
        else:
            res["error"] = err or f"HTTP {status}"
        break
    else:
        res["error"] = "Too many redirects"
    return res


def attempt_record(row, kind, res):
    return {"row": row, "kind": kind, "url": res["url"], "redirect_chain": res["chain"],
            "final_url": res["final_url"], "status": res["status"], "error": res["error"],
            "sha256": sha256(res["body"]) if res["body"] else None, "bytes": len(res["body"])}


# --------------------------------------------------------------------- binding
def module_dir(root, group, module):
    return urllib.parse.urlsplit(root).path + "/".join(
        urllib.parse.quote(p, safe="") for p in [*group.split("."), module]) + "/"


def resolve_url(declared, module_url, root, group, module, version):
    """Resolve within <root>/<group path>/<module>/. Returns (url, sibling_version, error)."""
    if not isinstance(declared, str) or not declared or "\\" in declared or re.search(r"%(2e|2f|5c)", declared, re.I):
        return None, None, f"path escape: unsafe declared url {declared!r}"
    joined = urllib.parse.urljoin(module_url, declared)
    sp, mp = urllib.parse.urlsplit(joined), urllib.parse.urlsplit(module_url)
    if sp.scheme != "https" or sp.netloc != mp.netloc:
        return None, None, f"path escape: off-host {joined}"
    if sp.query or sp.fragment:
        return None, None, f"path escape: query or fragment in {joined}"
    base = module_dir(root, group, module)
    if not sp.path.startswith(base):
        return None, None, f"path escape: {joined} is outside {mp.scheme}://{mp.netloc}{base}"
    rest = sp.path[len(base):].split("/")
    if len(rest) != 2 or not all(rest) or any(p in (".", "..") for p in rest):
        return None, None, f"path escape: {joined} is not <version>/<file> inside the module directory"
    sibling = urllib.parse.unquote(rest[0])
    return joined, (sibling if sibling != version else None), None


def bind(module_bytes, ctx, module_url, root):
    """Bind candidate coordinate + XML name to variant attributes, files[].name and files[].url."""
    try:
        doc = json.loads(module_bytes.decode("utf-8"))
        comp = doc["component"]
        variants = doc["variants"]
        if not isinstance(variants, list) or not isinstance(comp, dict):
            raise TypeError("component must be an object and variants a list")
        hits = []
        for var in variants:
            files = var.get("files", [])
            if not isinstance(files, list):
                raise TypeError("files must be a list")
            for f in files:
                if f.get("name") == ctx["file"]:
                    sha = f.get("sha256")
                    if sha is not None and not (isinstance(sha, str) and HEX.fullmatch(sha.lower())):
                        raise ValueError(f"files[].sha256 {sha!r} is not a SHA-256")
                    hits.append({"variant": var.get("name"), "attributes": var.get("attributes"),
                                 "name": f["name"], "url": f["url"],
                                 "sha256": sha.lower() if sha else None})
    except (ValueError, KeyError, TypeError, AttributeError) as exc:
        return {"ok": False, "reason": f"malformed descriptor: {exc!r}", "variants": []}
    comp_note = None
    if (comp.get("group"), comp.get("module"), comp.get("version")) != (ctx["group"], ctx["module"], ctx["version"]):
        # Gradle's published-at redirect: a platform module (e.g. foo-android) is published with the
        # root component's identity and a component.url that names the root module descriptor.
        cm, cv = comp.get("module"), comp.get("version")
        expect_url = f"../../{cm}/{cv}/{cm}-{cv}.module"
        if (comp.get("group"), cv) == (ctx["group"], ctx["version"]) and comp.get("url") == expect_url:
            comp_note = f"published-at redirect to root component {comp.get('group')}:{cm}:{cv}"
        else:
            return {"ok": False, "reason": f"descriptor component {comp!r} is not the candidate coordinate", "variants": hits}
    if not hits:
        return {"ok": False, "reason": f"absent selection evidence: no variant names {ctx['file']}", "variants": []}
    pairs = {(h["url"], h["sha256"]) for h in hits}
    if len(pairs) > 1:
        return {"ok": False, "reason": "ambiguous: variants bind %s to differing url/sha256 %s" % (
            ctx["file"], sorted(pairs, key=repr)), "variants": hits}
    url, digest = next(iter(pairs))
    resolved, sibling, err = resolve_url(url, module_url, root, ctx["group"], ctx["module"], ctx["version"])
    out = {"ok": err is None, "variants": hits, "declared_url": url, "resolved_url": resolved,
           "sibling_version": sibling, "sha256": digest, "component_note": comp_note}
    if err:
        out["reason"] = err
    return out


def parse_sidecar(text, filename):
    parts = (text or "").strip().split(maxsplit=1)
    if parts and HEX.fullmatch(parts[0].lower()) and (len(parts) == 1 or parts[1].lstrip("*") == filename):
        return parts[0].lower()
    return None


def decide(binding, candidate, binary_sha, sidecar_sha):
    """Pure digest-source order: module files[].sha256, canonical bytes, sidecar as extra."""
    sources = {}
    if binding.get("sha256"):
        sources["module"] = binding["sha256"]
    if binary_sha:
        sources["canonical-bytes"] = binary_sha
    order = [s for s in ("module", "canonical-bytes") if s in sources]
    if not order:
        return "unresolved", None, "no digest source: module carries no sha256 and canonical bytes were not retrieved"
    decider = order[0]
    extra = dict(sources)
    if sidecar_sha:
        extra["sidecar"] = sidecar_sha
    for name, val in extra.items():
        if val != sources[decider]:
            return "unresolved", decider, f"digest sources disagree: {decider}={sources[decider]} vs {name}={val}"
    if len(candidate) != 1:
        return "unresolved", decider, f"candidate carries {len(candidate)} hashes"
    if sources[decider] == candidate[0]:
        return "match", decider, f"{decider} sha256 equals frozen candidate"
    return "mismatch", decider, f"{decider} sha256 {sources[decider]} != frozen candidate {candidate[0]}"


# ----------------------------------------------------------------- live driver
def report_row(ctx, **kw):
    row = {"row": ctx["idx"], "coordinate": f"{ctx['group']}:{ctx['module']}:{ctx['version']}",
           "xml_name": ctx["file"], "variants": [], "declared_url": None, "resolved_url": None,
           "redirect_chain": [], "module_hash_check": None, "digest_source": None,
           "result": "unresolved", "reason": None, "sibling_version": None, "component_note": None,
           "candidate_sha256": ctx["candidate"], "module_archive": None, "binary_archive": None,
           "sidecar_archive": None}
    row.update(kw)
    return row


def reconcile_row(ctx, transport=http_transport):
    """Returns (report_row, transcript, files{archive path: bytes})."""
    tr, files, checks = [], {}, []
    rel = probe.artifact_path(ctx["group"], ctx["module"], ctx["version"], ctx["module_file"])

    def F(url, kind):
        res = fetch(url, transport)
        tr.append(attempt_record(ctx["idx"], kind, res))
        return res

    mod_bytes = mod_root = None
    for root in ROOTS:
        res = F(root + rel, "module")
        if res["error"]:
            checks.append({"url": root + rel, "error": res["error"]})
            continue
        got = sha256(res["body"])
        checks.append({"url": root + rel, "sha256": got, "expected": ctx["module_sha256"], "match": got == ctx["module_sha256"]})
        if got == ctx["module_sha256"]:
            mod_bytes, mod_root = res["body"], root
            break
    check = {"expected": ctx["module_sha256"], "checks": checks, "authenticated": mod_bytes is not None}
    if mod_bytes is None:
        return report_row(ctx, module_hash_check=check, reason="module not authenticated against frozen hash: "
                          + json.dumps(checks)), tr, files
    mod_url = mod_root + rel
    arch = f"modules/{ctx['idx']:04d}-{ctx['module_file']}"
    files[arch] = mod_bytes
    binding = bind(mod_bytes, ctx, mod_url, mod_root)
    row = report_row(ctx, module_hash_check=check, module_archive=arch, variants=binding["variants"],
                     declared_url=binding.get("declared_url"), resolved_url=binding.get("resolved_url"),
                     sibling_version=binding.get("sibling_version"),
                     component_note=binding.get("component_note"))
    if not binding["ok"]:
        row["reason"] = binding["reason"]
        return row, tr, files
    resolved = binding["resolved_url"]
    name = urllib.parse.unquote(resolved.rsplit("/", 1)[-1])
    # (c) sidecar: same origin as the module, recorded as an extra only.
    side = F(resolved + ".sha256", "sidecar")
    side_sha = None
    if not side["error"]:
        side_sha = parse_sidecar(side["body"].decode("utf-8", "replace"), name)
        files[f"sidecars/{ctx['idx']:04d}-{name}.sha256"] = side["body"]
        row["sidecar_archive"] = f"sidecars/{ctx['idx']:04d}-{name}.sha256"
    bin_sha = None
    if not binding["sha256"]:  # (b) independently retrieved canonical bytes
        path = resolved[len(mod_root):]
        for root in (mod_root, *[r for r in ROOTS if r != mod_root]):
            res = F(root + path, "binary")
            if not res["error"]:
                bin_sha = sha256(res["body"])
                row["binary_archive"] = f"binaries/{ctx['idx']:04d}-{name}"
                files[row["binary_archive"]] = res["body"]
                row["redirect_chain"] = res["chain"]
                break
    result, source, reason = decide(binding, ctx["candidate"], bin_sha, side_sha)
    if source == "canonical-bytes" and not bin_sha:
        reason = "canonical bytes unavailable"
    row.update(result=result, digest_source=source, reason=reason)
    if not bin_sha and not binding["sha256"]:
        row["reason"] += "; attempts: " + json.dumps([a["error"] for a in tr if a["kind"] == "binary"])
    return row, tr, files


def verify_offline(report, archive_files, contexts, xml_hashes_ok=True):
    """Re-derive every binding from archived bytes. Returns a list of discrepancies."""
    bad = []
    by_idx = {c["idx"]: c for c in contexts}
    for row in report:
        ctx = by_idx.get(row["row"])
        if ctx is None:
            bad.append((row["row"], "row not in derived set"))
            continue
        if row["module_archive"] is None:
            if row["result"] != "unresolved":
                bad.append((row["row"], "no archived module but result " + row["result"]))
            continue
        mb = archive_files.get(row["module_archive"])
        if mb is None or sha256(mb) != ctx["module_sha256"]:
            bad.append((row["row"], "archived module does not match frozen hash"))
            continue
        # Resolution needs the real root: take it from the recorded module_hash_check URL.
        murl = next(c["url"] for c in row["module_hash_check"]["checks"] if c.get("match"))
        root = next(r for r in ROOTS if murl.startswith(r))
        b = bind(mb, ctx, murl, root)
        if not b["ok"]:
            res = ("unresolved", None, b["reason"])
        else:
            bin_sha = sha256(archive_files[row["binary_archive"]]) if row["binary_archive"] else None
            side = None
            if row["sidecar_archive"]:
                name = urllib.parse.unquote(b["resolved_url"].rsplit("/", 1)[-1])
                side = parse_sidecar(archive_files[row["sidecar_archive"]].decode("utf-8", "replace"), name)
            res = decide(b, ctx["candidate"], bin_sha, side)
            if res[1] == "canonical-bytes" and not bin_sha:
                res = (res[0], res[1], "canonical bytes unavailable")
        if (res[0], res[1]) != (row["result"], row["digest_source"]) or b.get("resolved_url") != row["resolved_url"]:
            bad.append((row["row"], f"recomputed {res} resolved {b.get('resolved_url')} != recorded "
                                    f"{row['result']} {row['digest_source']} {row['resolved_url']}"))
    return bad


# -------------------------------------------------------------------- fixtures
def _fixture_suite():
    GOOD = "a" * 64
    OTHER = "b" * 64
    ctx = {"idx": 1, "group": "g.x", "module": "lib", "version": "1.0", "file": "lib.aar",
           "candidate": [GOOD], "module_file": "lib-1.0.module", "module_sha256": None}
    R = ROOTS[0]
    base = R + "g/x/lib/1.0/"

    def module(files_by_variant, comp=None):
        return json.dumps({"component": comp or {"group": "g.x", "module": "lib", "version": "1.0"},
                           "variants": [{"name": n, "attributes": {"org.gradle.usage": n}, "files": f}
                                        for n, f in files_by_variant]}).encode()

    def f(name="lib.aar", url="lib-1.0.aar", sha=GOOD):
        d = {"name": name, "url": url}
        if sha:
            d["sha256"] = sha
        return d

    def run(mod_bytes, repo=None, frozen=None, c=None):
        """repo: url -> bytes | int status | ('redirect', url). Module is served at every root unless overridden."""
        cc = dict(ctx, **(c or {}))
        cc["module_sha256"] = frozen or (sha256(mod_bytes) if mod_bytes is not None else "0" * 64)
        store = dict(repo or {})
        if mod_bytes is not None:
            store.setdefault(base + "lib-1.0.module", mod_bytes)

        def transport(url):
            v = store.get(url, 404)
            if isinstance(v, bytes):
                return 200, None, v, None
            if isinstance(v, tuple):
                return 302, v[1], b"", "HTTPError 302"
            return v, None, b"", f"HTTPError {v}"
        row, tr, files = reconcile_row(cc, transport)
        return row, tr, files

    out = []

    def case(name, got, expect_result, expect_in_reason="", extra=None):
        row = got[0]
        ok = row["result"] == expect_result and expect_in_reason in (row["reason"] or "")
        if extra:
            ok = ok and extra(*got)
        out.append({"case": name, "ok": bool(ok), "result": row["result"], "reason": row["reason"]})

    two = [("androidApiElements", [f()]), ("androidRuntimeElements", [f()])]
    case("valid alias, identical binding across variants is one binding", run(module(two)), "match", "module sha256",
         lambda r, t, fl: r["digest_source"] == "module" and len(r["variants"]) == 2 and r["resolved_url"] == base + "lib-1.0.aar")
    # Guava-style sibling: no module digest, bytes decide, sibling version recorded.
    sib = module([("jreApiElements", [f(url="../1.0-jre/lib-1.0-jre.jar", sha=None)])])
    bytes_ = b"jar-bytes"
    good_c = {"candidate": [sha256(bytes_)]}
    case("explicit sibling-version binding settles by canonical bytes",
         run(sib, {R + "g/x/lib/1.0-jre/lib-1.0-jre.jar": bytes_}, c=good_c), "match", "canonical-bytes",
         lambda r, t, fl: r["sibling_version"] == "1.0-jre" and r["digest_source"] == "canonical-bytes"
         and fl[r["binary_archive"]] == bytes_)
    case("sibling bytes differ from candidate -> mismatch",
         run(sib, {R + "g/x/lib/1.0-jre/lib-1.0-jre.jar": b"other"}, c=good_c), "mismatch", "canonical-bytes")
    case("sibling bytes unavailable -> unresolved with attempts",
         run(sib, c=good_c), "unresolved", "no digest source")
    case("ambiguous: url differs between variants",
         run(module([("a", [f()]), ("b", [f(url="other.aar")])])), "unresolved", "ambiguous")
    case("ambiguous: digest differs between variants",
         run(module([("a", [f()]), ("b", [f(sha=OTHER)])])), "unresolved", "ambiguous")
    case("absent: no variant names the file", run(module([("a", [f(name="nope.aar")])])), "unresolved", "absent selection")
    case("absent: variant without files", run(module([("a", [])])), "unresolved", "absent selection")
    case("descriptor bytes mismatch the frozen hash",
         run(module(two), frozen=OTHER), "unresolved", "module not authenticated",
         lambda r, t, fl: not fl and r["module_hash_check"]["authenticated"] is False)
    case("binary digest mismatch (module sha256 vs candidate)",
         run(module([("a", [f(sha=OTHER)])])), "mismatch", "module sha256")
    case("malformed descriptor: not json", run(b"{not json"), "unresolved", "malformed descriptor")
    case("malformed descriptor: files is not a list", run(json.dumps({"component": {"group": "g.x", "module": "lib", "version": "1.0"}, "variants": [{"files": 3}]}).encode()), "unresolved", "malformed descriptor")
    case("malformed descriptor: bad sha256", run(module([("a", [f(sha="xyz")])])), "unresolved", "malformed descriptor")
    case("published-at redirect to the root component is accepted",
         run(module(two, comp={"group": "g.x", "module": "root", "version": "1.0", "url": "../../root/1.0/root-1.0.module"})),
         "match", "module sha256", lambda r, t, fl: "published-at redirect" in r["component_note"])
    case("component with a forged redirect url is refused",
         run(module(two, comp={"group": "g.x", "module": "root", "version": "1.0", "url": "../../elsewhere/1.0/x.module"})),
         "unresolved", "not the candidate coordinate")
    case("component mismatch", run(module(two, comp={"group": "g.x", "module": "lib", "version": "2.0"})), "unresolved", "not the candidate coordinate")
    case("missing canonical evidence: module 404 everywhere", run(None), "unresolved", "module not authenticated")
    case("path escape: above the module directory",
         run(module([("a", [f(url="../../other/1.0/lib-1.0.aar")])])), "unresolved", "path escape")
    case("path escape: far above the repository root",
         run(module([("a", [f(url="../../../../../../../etc/x.aar")])])), "unresolved", "path escape")
    case("path escape: off-host absolute url",
         run(module([("a", [f(url="https://repo.maven.apache.org/maven2/g/x/lib/1.0/lib-1.0.aar")])])), "unresolved", "off-host")
    case("path escape: encoded traversal",
         run(module([("a", [f(url="..%2f..%2fother/1.0/x.aar")])])), "unresolved", "unsafe declared url")
    case("path escape: nested below the version", run(module([("a", [f(url="sub/dir/lib.aar")])])), "unresolved", "path escape")
    # Redirects.
    ok_mod = module([("a", [f(url="../1.0-jre/lib-1.0-jre.jar", sha=None)])])
    case("noncanonical redirect on the binary",
         run(ok_mod, {R + "g/x/lib/1.0-jre/lib-1.0-jre.jar": ("redirect", "https://github.com/x/lib.jar")}, c=good_c),
         "unresolved", "no digest source",
         lambda r, t, fl: any("Noncanonical redirect" in (a["error"] or "") for a in t))
    case("canonical redirect hop is followed and recorded",
         run(ok_mod, {R + "g/x/lib/1.0-jre/lib-1.0-jre.jar": ("redirect", ROOTS[1] + "g/x/lib/1.0-jre/lib-1.0-jre.jar"),
                      ROOTS[1] + "g/x/lib/1.0-jre/lib-1.0-jre.jar": bytes_}, c=good_c), "match", "canonical-bytes",
         lambda r, t, fl: len(r["redirect_chain"]) == 2)
    # 429 on the first host, same module from the next canonical host.
    other = ROOTS[1] + "g/x/lib/1.0/lib-1.0.module"
    mb = module(two)
    got = run(mb, {base + "lib-1.0.module": 429, other: mb, ROOTS[1] + "g/x/lib/1.0/lib-1.0.aar.sha256": 404})
    case("raw 429 recorded, other canonical host used", got, "match", "module sha256",
         lambda r, t, fl: any(a["status"] == 429 for a in t) and r["module_hash_check"]["checks"][0].get("error"))
    # Sidecar is an extra: disagreement is unresolved with both values, agreement changes nothing.
    side = {base + "lib-1.0.aar.sha256": OTHER.encode()}
    case("sidecar disagreeing with module is unresolved with both values", run(module(two), side), "unresolved", f"module={GOOD} vs sidecar={OTHER}")
    case("sidecar agreeing is only an extra", run(module(two), {base + "lib-1.0.aar.sha256": (GOOD + "  lib-1.0.aar\n").encode()}), "match", "module sha256")
    case("malformed sidecar is not evidence", run(module(two), {base + "lib-1.0.aar.sha256": b"junk"}), "match", "module sha256")
    # Offline re-check from archived bytes only.
    row, tr, files = run(sib, {R + "g/x/lib/1.0-jre/lib-1.0-jre.jar": bytes_}, c=good_c)
    c2 = dict(ctx, candidate=good_c["candidate"], module_sha256=sha256(sib))
    out.append({"case": "offline re-check agrees with the live result", "ok": verify_offline([row], files, [c2]) == [], "result": row["result"], "reason": ""})
    files[row["binary_archive"]] = b"tampered"
    out.append({"case": "offline re-check catches a tampered archived binary", "ok": len(verify_offline([row], files, [c2])) == 1, "result": "n/a", "reason": ""})
    return out


# ------------------------------------------------------------------------ main
def acquire(out_dir):
    rows, xml_rows = load_rows()
    contexts = derive_row_set(rows, xml_rows)
    expect_row_set(contexts)
    out = Path(out_dir)
    report, transcript = [], []
    import concurrent.futures
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        for row, tr, files in pool.map(reconcile_row, contexts):
            report.append(row)
            transcript.extend(tr)
            for name, data in files.items():
                p = out / name
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_bytes(data)
            print(json.dumps({"row": row["row"], "result": row["result"], "reason": row["reason"]}), flush=True)
    (out / "report.jsonl").write_text("".join(json.dumps(r, sort_keys=True) + "\n" for r in report))
    (out / "transcript.jsonl").write_text("".join(json.dumps(t, sort_keys=True) + "\n" for t in transcript))
    counts = {}
    for r in report:
        counts[r["result"]] = counts.get(r["result"], 0) + 1
    sha = subprocess.run(["git", "-C", str(HERE), "rev-parse", "HEAD"], capture_output=True, text=True).stdout.strip()
    meta = {"source_sha": sha, "python": platform.python_version(), "platform": platform.platform(),
            "command": ["python3", "-I", "docs/testing/priv5_variant_reconciliation.py", "acquire", "<out-dir>"],
            "roots": ROOTS, "frozen_hashes": check_frozen_hashes(), "rows": len(contexts), "results": counts}
    (out / "run.json").write_text(json.dumps(meta, indent=2, sort_keys=True) + "\n")
    print(json.dumps(meta, indent=2, sort_keys=True))
    return 0


def pack(out_dir, zip_path):
    out = Path(out_dir)
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
        for p in sorted(out.rglob("*")):
            if p.is_file():
                zi = zipfile.ZipInfo(str(p.relative_to(out)), (2026, 1, 1, 0, 0, 0))
                zi.compress_type = zipfile.ZIP_DEFLATED
                z.writestr(zi, p.read_bytes())
    print(sha256(Path(zip_path).read_bytes()), zip_path)
    return 0


def verify(zip_path):
    rows, xml_rows = load_rows()
    contexts = derive_row_set(rows, xml_rows)
    expect_row_set(contexts)
    with zipfile.ZipFile(zip_path) as z:
        files = {n: z.read(n) for n in z.namelist()}
    report = [json.loads(l) for l in files["report.jsonl"].decode().splitlines()]
    if sorted(r["row"] for r in report) != sorted(c["idx"] for c in contexts):
        print("report rows differ from the derived row set")
        return 1
    bad = verify_offline(report, files, contexts)
    for b in bad:
        print("DISCREPANCY", b)
    print(json.dumps({"rows": len(report), "discrepancies": len(bad)}))
    return int(bool(bad))


def main(argv):
    cmd = argv[1] if len(argv) > 1 else ""
    if cmd == "fixtures":
        res = _fixture_suite()
        for r in res:
            print(json.dumps(r), flush=True)
        return int(not all(r["ok"] for r in res))
    if cmd == "derive":
        rows, xml_rows = load_rows()
        ctxs = derive_row_set(rows, xml_rows)
        expect_row_set(ctxs)
        print(json.dumps({"rows": [c["idx"] for c in ctxs], "count": len(ctxs)}))
        return 0
    if cmd == "acquire":
        return acquire(argv[2])
    if cmd == "pack":
        return pack(argv[2], argv[3])
    if cmd == "verify":
        return verify(argv[2])
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
