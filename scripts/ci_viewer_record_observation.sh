#!/usr/bin/env bash
# atlas-gallery #1162 (spec rev 3): isolated ActivityRecord finish observation.
# Diagnostic only; never merged. Modes:
#   --self-test   host-side admission/receipt parser regressions (no network)
#   --admission   live one-matrix admission inside the dedicated workflow
#   --preflight   Dev's live read-only check before labelling (needs gh)
#   --observe     one measured launch/finish on a fresh disposable emulator
set -euo pipefail
mode="${1:-}"
export OBS_PINNED=9bfa42519a722da04ad9d9ad86402982d0179092

if [[ "$mode" == --self-test || "$mode" == --admission || "$mode" == --preflight ]]; then
python3 - "$mode" <<'ADMISSION'
import json, os, re, subprocess, sys, pathlib

REPO = "LPStruiksma/atlas-gallery"
OWNER = "LPStruiksma"
ISSUE = 1162
PATH = ".github/workflows/viewer-record-observation.yml"
LABEL = "share-proof:run"
GAP_PASS = "https://github.com/LPStruiksma/atlas-gallery/issues/1162#issuecomment-7248575352"
GAP_ANSWERS = "https://github.com/LPStruiksma/atlas-gallery/issues/1162#issuecomment-7248621195"
TOUCHES = {
    "test-fixtures/viewer-record-observation/settings.gradle.kts",
    "test-fixtures/viewer-record-observation/build.gradle.kts",
    "test-fixtures/viewer-record-observation/recipient/build.gradle.kts",
    "test-fixtures/viewer-record-observation/recipient/src/main/AndroidManifest.xml",
    "test-fixtures/viewer-record-observation/recipient/src/main/java/nl/atlas/viewerproof/recipient/RecipientActivity.java",
    "app/src/androidTest/java/nl/atlas/gallery/ViewerRecordObservationTest.kt",
    "scripts/ci_viewer_record_observation.sh",
    PATH,
}
CLOSING = re.compile(r"(?i)\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\s*:?\s+(?:LPStruiksma/atlas-gallery)?#1162\b")
HEX40 = re.compile(r"[a-f0-9]{40}")

class Deny(Exception):
    pass

def require(ok, reason):
    if not ok:
        raise Deny(reason)

def family(actor):
    return "chatgpt" if actor.startswith(("chatgpt/", "codex/")) else "claude" if actor.startswith("claude/") else "unknown"

def fields(body):
    """Key: value segments, one line or ' · '-joined; every key collected."""
    out = {}
    for line in (body or "").splitlines():
        for seg in line.split(" · "):
            m = re.fullmatch(r"\s*([A-Za-z][A-Za-z -]{0,30}): (.+?)\s*", seg)
            if m:
                out.setdefault(m.group(1), []).append(m.group(2))
    return out

def one(f, key):
    vals = f.get(key, [])
    require(len(vals) == 1, "missing or ambiguous " + key)
    return vals[0]

def owner(item):
    return (item.get("user") or {}).get("login") == OWNER and item.get("author_association") == "OWNER"

def counted(get, path, key, limit=40):
    """Every page of a counted listing; total_count and unique ids must reconcile."""
    rows, total = [], None
    for page in range(1, limit + 1):
        d = get(path + ("&" if "?" in path else "?") + "per_page=100&page=" + str(page))
        require(isinstance(d, dict) and type(d.get("total_count")) is int and isinstance(d.get(key), list),
                "invalid counted page")
        require(total is None or d["total_count"] == total, "listing changed while paging")
        total = d["total_count"]
        rows += d[key]
        if len(d[key]) < 100:
            break
    else:
        raise Deny("pagination not conclusively complete")
    require(len(rows) == total, "incomplete listing")
    require(all(isinstance(x, dict) and type(x.get("id")) is int for x in rows)
            and len({x["id"] for x in rows}) == len(rows), "missing or duplicate identity")
    return rows

def plain(get, path, limit=40):
    rows = []
    for page in range(1, limit + 1):
        d = get(path + ("&" if "?" in path else "?") + "per_page=100&page=" + str(page))
        require(isinstance(d, list), "invalid page")
        rows += d
        if len(d) < 100:
            return rows
    raise Deny("pagination not conclusively complete")

def wpath(run):
    # Only the documented "@ref" suffix is normalised.
    return str(run.get("path", "")).split("@", 1)[0]

def execution_decisions(comments, head, dev_actor, dev_session):
    """Current-head-scoped execution receipts. Receipts explicitly bound to another
    head are ignored; any unbound, malformed, edited or ambiguous candidate denies."""
    decisions = []
    for c in comments:
        if not owner(c):
            continue
        body = c.get("body") or ""
        f = fields(body)
        if "diagnostic-execution-approval" not in body and "Execution" not in f:
            continue
        verified = f.get("Verified", [])
        bound = [v for v in verified if re.fullmatch(r"head [a-f0-9]{40}", v)]
        if len(verified) == 1 and len(bound) == 1 and bound[0] != "head " + head:
            continue  # well-formed and explicitly another head: neither grants nor vetoes
        require(c.get("created_at") and c.get("created_at") == c.get("updated_at"), "edited execution evidence")
        require(one(f, "Type") == "diagnostic-execution-approval", "execution evidence type")
        require(one(f, "Verified") == "head " + head, "unbound or ambiguous execution evidence")
        require(one(f, "Spec rev") == "3", "execution evidence spec rev")
        require(one(f, "Gap pass") == GAP_PASS and one(f, "Gap answers") == GAP_ANSWERS, "execution evidence gap links")
        require(one(f, "Scope") == "execution only, not a merge receipt", "execution evidence scope")
        actor, session = one(f, "Actor"), one(f, "Session")
        require(actor in ("chatgpt/review", "codex/review", "claude/review")
                and family(actor) != family(dev_actor) and family(actor) != "unknown", "reviewer not other-family")
        require(re.fullmatch(r"[A-Za-z0-9_-]{3,80}", session) and session != dev_session, "reviewer session")
        decision = one(f, "Execution")
        require(decision in ("APPROVED", "DENIED"), "execution decision malformed")
        decisions.append(decision)
    require(decisions, "missing current-head execution approval")
    require("DENIED" not in decisions, "current-head execution denied")
    return decisions

def check_pr(get, pr, head, files_get=True):
    live = get("pulls/" + str(pr))
    require(live.get("state") == "open" and not live.get("draft") and live["base"]["ref"] == "main"
            and live["base"]["repo"]["full_name"] == REPO and live["head"]["repo"]["full_name"] == REPO
            and live["head"]["sha"] == head and owner(live), "live PR mismatch")
    require(live["title"].startswith("[DO NOT MERGE]"), "title")
    body = live.get("body") or ""
    require("Refs #1162" in body and "No merge or auto-merge." in body and not CLOSING.search(body),
            "diagnostic PR binding")
    files = plain(get, "pulls/" + str(pr) + "/files")
    require(live.get("changed_files") == len(TOUCHES) and {x["filename"] for x in files} == TOUCHES
            and len(files) == len(TOUCHES) and all(x.get("status") == "added" for x in files), "scope is not the exact eight Touches")
    f = fields(body)
    actor, session = one(f, "Actor"), one(f, "Session")
    require(actor in ("claude/dev", "chatgpt/dev", "codex/dev") and re.fullmatch(r"[A-Za-z0-9_-]{3,80}", session),
            "Dev identity malformed")
    return live, actor, session

def registered(get):
    flows = counted(get, "actions/workflows", "workflows")
    mine = [w for w in flows if w.get("path") == PATH]
    require(len(mine) <= 1, "ambiguous workflow path/ID")
    return mine[0]["id"] if mine else None

def prior_runs_clear(get, wid, current_id):
    history = counted(get, "actions/workflows/" + str(wid) + "/runs", "workflow_runs")
    require(current_id is None or sum(r["id"] == current_id for r in history) == 1, "current run not in workflow history")
    for r in history:
        if r["id"] == current_id:
            continue
        require(r.get("workflow_id") == wid and wpath(r) == PATH, "wrong workflow ID/path in history")
        require(r.get("event") == "pull_request" and HEX40.fullmatch(str(r.get("head_sha", ""))), "history association")
        require(r.get("status") == "completed" and r.get("conclusion") == "skipped"
                and type(r.get("run_attempt")) is int and r["run_attempt"] >= 1, "prior potentially admitted run")
        for attempt in range(1, r["run_attempt"] + 1):
            jobs = counted(get, "actions/runs/" + str(r["id"]) + "/attempts/" + str(attempt) + "/jobs", "jobs")
            require(jobs and all(j.get("status") == "completed" and j.get("conclusion") == "skipped" for j in jobs),
                    "prior potentially admitted job")
    return len(history)

def admission(get, env, event, checkout_head):
    head = env.get("EXPECTED_HEAD", "")
    pr = int(env.get("PR_NUMBER", "0"))
    run_id = int(env.get("GITHUB_RUN_ID", "0"))
    require(env.get("GITHUB_REPOSITORY") == REPO and env.get("GITHUB_EVENT_NAME") == "pull_request"
            and env.get("GITHUB_RUN_ATTEMPT") == "1" and HEX40.fullmatch(head) and run_id > 0,
            "repository/event/attempt/head mismatch (no rerun)")
    require(event.get("action") == "labeled" and (event.get("label") or {}).get("name") == LABEL
            and event["pull_request"]["number"] == pr and event["pull_request"]["head"]["sha"] == head
            and event["pull_request"]["head"]["repo"]["full_name"] == REPO and not event["pull_request"].get("draft"),
            "event mismatch")
    require(checkout_head == head, "checkout head mismatch")
    live, actor, session = check_pr(get, pr, head)
    issue = get("issues/" + str(ISSUE))
    require(issue.get("state") == "open" and re.search(r"(?m)^Spec rev: 3\s*$", issue.get("body") or ""), "spec drift")
    claim = "Claim: dev " + actor + " " + session
    require(sum(owner(c) and (c.get("body") or "").splitlines()[:1] == [claim]
                for c in plain(get, "issues/" + str(ISSUE) + "/comments")) == 1, "Dev claim missing or ambiguous")
    execution_decisions(plain(get, "issues/" + str(pr) + "/comments"), head, actor, session)
    wid = registered(get)
    require(wid is not None, "workflow not registered")
    current = get("actions/runs/" + str(run_id))
    require(current.get("id") == run_id and current.get("workflow_id") == wid and wpath(current) == PATH
            and current.get("run_attempt") == 1 and current.get("event") == "pull_request"
            and current.get("head_sha") == head and current.get("head_branch") == live["head"]["ref"],
            "current run identity")
    definition = get("actions/workflows/" + str(wid))
    require(definition.get("id") == wid and definition.get("path") == PATH, "workflow definition identity")
    n = prior_runs_clear(get, wid, run_id)
    final = get("pulls/" + str(pr))
    require(final.get("state") == "open" and not final.get("draft") and final["head"]["sha"] == head, "head changed during admission")
    return "ADMITTED pr %d head %s run %d workflow %d history %d" % (pr, head, run_id, wid, n)

def preflight(get, pr):
    """Dev, before the single label: same checks except the not-yet-existing run."""
    live = get("pulls/" + str(pr))
    head = live["head"]["sha"]
    _, actor, session = check_pr(get, pr, head)
    execution_decisions(plain(get, "issues/" + str(pr) + "/comments"), head, actor, session)
    wid = registered(get)
    require(wid is not None, "workflow not registered: no-run history cannot be positively established")
    n = prior_runs_clear(get, wid, None)
    return "PREFLIGHT clear pr %d head %s workflow %d history %d (all skipped)" % (pr, head, wid, n)

def live_get(path):
    p = subprocess.run(["gh", "api", "-X", "GET", "repos/" + REPO + "/" + path], capture_output=True, timeout=120)
    require(p.returncode == 0, "read-only API unavailable")
    return json.loads(p.stdout)

# ----------------------------------------------------------------- self-tests
def self_test():
    H = "a" * 40
    H2 = "b" * 40
    WID, RUN = 900, 5000
    def comment(body, cid=1, edited=False, who=OWNER):
        return {"id": cid, "user": {"login": who}, "author_association": "OWNER" if who == OWNER else "NONE",
                "created_at": "t1", "updated_at": "t2" if edited else "t1", "body": body}
    def approval(head=H, decision="APPROVED", actor="chatgpt/review", session="pull-rev1", **kw):
        lines = ["Actor: %s · Session: %s · Type: diagnostic-execution-approval" % (actor, session),
                 "Verified: head " + head, "Spec rev: 3", "Gap pass: " + GAP_PASS, "Gap answers: " + GAP_ANSWERS,
                 "Scope: execution only, not a merge receipt", "Execution: " + decision]
        return comment("\n".join(lines), **kw)
    def world(pr_comments=None, flows=None, runs=None, jobs=None, current=None, fail=None):
        pr = {"state": "open", "draft": False, "title": "[DO NOT MERGE] diag", "changed_files": 8,
              "user": {"login": OWNER}, "author_association": "OWNER",
              "body": "Refs #1162\nNo merge or auto-merge.\nActor: claude/dev\nSession: session_dev1",
              "base": {"ref": "main", "repo": {"full_name": REPO}},
              "head": {"sha": H, "ref": "claude/x", "repo": {"full_name": REPO}}}
        data = {
            "pulls/7": pr,
            "pulls/7/files": [{"filename": t, "status": "added"} for t in sorted(TOUCHES)],
            "issues/1162": {"state": "open", "body": "x\nSpec rev: 3\ny"},
            "issues/1162/comments": [comment("Claim: dev claude/dev session_dev1\nmore")],
            "issues/7/comments": [approval()] if pr_comments is None else pr_comments,
            "actions/workflows": {"total_count": 0, "workflows": []},
            "actions/runs/%d" % RUN: current or {"id": RUN, "workflow_id": WID, "path": PATH + "@refs/pull/7/merge",
                                                 "run_attempt": 1, "event": "pull_request", "head_sha": H, "head_branch": "claude/x"},
            "actions/workflows/%d" % WID: {"id": WID, "path": PATH},
        }
        fl = flows if flows is not None else [{"id": 1, "path": ".github/workflows/build-apk.yml"},
                                               {"id": WID, "path": PATH}]
        data["actions/workflows"] = {"total_count": len(fl), "workflows": fl}
        rs = runs if runs is not None else [data["actions/runs/%d" % RUN]]
        data["actions/workflows/%d/runs" % WID] = {"total_count": len(rs), "workflow_runs": rs}
        for r in rs:
            for a in range(1, (r.get("run_attempt") or 1) + 1):
                js = (jobs or {}).get(r["id"], [{"id": r["id"] * 10 + a, "status": "completed", "conclusion": "skipped"}])
                data["actions/runs/%d/attempts/%d/jobs" % (r["id"], a)] = {"total_count": len(js), "jobs": js}
        def get(path):
            base = path.split("?", 1)[0]
            if fail and fail(base):
                raise Deny("read-only API unavailable")
            d = data[base]
            if int((re.search(r"[?&]page=(\d+)", path) or [0, "1"])[1]) > 1:
                return {**d, d_key(d): []} if isinstance(d, dict) else []
            return d
        return get
    def d_key(d):
        return [k for k, v in d.items() if isinstance(v, list)][0]
    env = {"EXPECTED_HEAD": H, "PR_NUMBER": "7", "GITHUB_RUN_ID": str(RUN), "GITHUB_REPOSITORY": REPO,
           "GITHUB_EVENT_NAME": "pull_request", "GITHUB_RUN_ATTEMPT": "1"}
    event = {"action": "labeled", "label": {"name": LABEL},
             "pull_request": {"number": 7, "draft": False, "head": {"sha": H, "repo": {"full_name": REPO}}}}
    def skipped(i, attempt=1):
        return {"id": i, "workflow_id": WID, "path": PATH, "event": "pull_request", "head_sha": H,
                "status": "completed", "conclusion": "skipped", "run_attempt": attempt}
    cur = None
    def runs_with(*extra):
        return [world()("actions/runs/%d" % RUN)] + list(extra)
    cases = [
        ("admit: empty pre-label history", True, world(), env, event),
        ("admit: skipped-only history", True, world(runs=runs_with(skipped(1), skipped(2))), env, event),
        ("admit: unrelated workflows registered", True,
         world(flows=[{"id": i, "path": ".github/workflows/w%d.yml" % i} for i in range(1, 30)] + [{"id": WID, "path": PATH}]), env, event),
        ("admit: older-head denial does not veto", True,
         world(pr_comments=[approval(head=H2, decision="DENIED", cid=1), approval(cid=2)]), env, event),
        ("admit: older-head edited receipt ignored", True,
         world(pr_comments=[approval(head=H2, edited=True, cid=1), approval(cid=2)]), env, event),
        ("deny: prior admitted run", False, world(runs=runs_with({**skipped(1), "conclusion": "success"})), env, event),
        ("deny: prior failed run", False, world(runs=runs_with({**skipped(1), "conclusion": "failure"})), env, event),
        ("deny: prior in-progress run", False, world(runs=runs_with({**skipped(1), "status": "in_progress", "conclusion": None})), env, event),
        ("deny: skipped run with a job that ran", False,
         world(runs=runs_with(skipped(1)), jobs={1: [{"id": 9, "status": "completed", "conclusion": "failure"}]}), env, event),
        ("deny: skipped run with no job evidence", False, world(runs=runs_with(skipped(1)), jobs={1: []}), env, event),
        ("deny: rerun attempt of a prior run", False, world(runs=runs_with(skipped(1, attempt=2)),
         jobs={1: [{"id": 9, "status": "completed", "conclusion": "skipped"}, {"id": 10, "status": "completed", "conclusion": "success"}]}), env, event),
        ("deny: attempted rerun of this run", False, world(), {**env, "GITHUB_RUN_ATTEMPT": "2"}, event),
        ("deny: ambiguous workflow path", False, world(flows=[{"id": WID, "path": PATH}, {"id": 901, "path": PATH}]), env, event),
        ("deny: workflow not registered", False, world(flows=[{"id": 1, "path": ".github/workflows/build-apk.yml"}]), env, event),
        ("deny: wrong current workflow ID", False,
         world(current={"id": RUN, "workflow_id": 1, "path": PATH, "run_attempt": 1, "event": "pull_request", "head_sha": H, "head_branch": "claude/x"}), env, event),
        ("deny: wrong current workflow path", False,
         world(current={"id": RUN, "workflow_id": WID, "path": ".github/workflows/other.yml", "run_attempt": 1, "event": "pull_request", "head_sha": H, "head_branch": "claude/x"}), env, event),
        ("deny: wrong workflow ID in history", False, world(runs=runs_with({**skipped(1), "workflow_id": 1})), env, event),
        ("deny: wrong history association", False, world(runs=runs_with({**skipped(1), "event": "push"})), env, event),
        ("deny: duplicate run ids", False, world(runs=runs_with(skipped(1), skipped(1))), env, event),
        ("deny: missing history (count mismatch)", False, None, env, event),
        ("deny: API failure", False, world(fail=lambda p: p.startswith("actions/workflows/")), env, event),
        ("deny: missing approval", False, world(pr_comments=[]), env, event),
        ("deny: approval bound to another head only", False, world(pr_comments=[approval(head=H2)]), env, event),
        ("deny: current-head denial after approval", False,
         world(pr_comments=[approval(cid=1), approval(decision="DENIED", cid=2)]), env, event),
        ("deny: edited current-head approval", False, world(pr_comments=[approval(edited=True)]), env, event),
        ("deny: same-family reviewer", False, world(pr_comments=[approval(actor="claude/review")]), env, event),
        ("deny: reviewer session equals Dev", False, world(pr_comments=[approval(session="session_dev1")]), env, event),
        ("deny: unbound execution evidence", False,
         world(pr_comments=[comment("Type: diagnostic-execution-approval\nExecution: APPROVED")]), env, event),
        ("deny: non-owner approval ignored -> missing", False,
         world(pr_comments=[approval(who="someone")]), env, event),
        ("deny: wrong event label", False, world(), env, {**event, "label": {"name": "emulator:run"}}),
    ]
    # Count mismatch: a listing that reports more runs than it returns.
    g = world(runs=runs_with(skipped(1)))
    def short(path, g=g):
        d = g(path)
        if path.startswith("actions/workflows/%d/runs" % WID):
            return {**d, "total_count": d["total_count"] + 1}
        return d
    failures = 0
    for name, expect, get, e, ev in cases:
        get = get or short
        try:
            admission(get, e, ev, H)
            got = True
        except Deny as d:
            got, why = False, str(d)
        if got != expect:
            failures += 1
            print("FAIL", name)
        else:
            print("ok  ", name, "" if got else "(" + why + ")")
    # Preflight: unregistered path cannot be treated as empty history.
    try:
        preflight(world(flows=[]), 7); print("FAIL preflight unregistered"); failures += 1
    except Deny:
        print("ok   preflight: unregistered path stops before labelling")
    try:
        preflight(world(runs=[skipped(1)]), 7); print("ok   preflight: registered skipped-only history clear")
    except Deny as d:
        print("FAIL preflight skipped-only", d); failures += 1
    if failures:
        sys.exit("self-test failures: %d" % failures)
    print("SELF-TEST PASS", len(cases) + 2)

mode = sys.argv[1]
try:
    if mode == "--self-test":
        self_test()
    elif mode == "--admission":
        event = json.loads(pathlib.Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
        head = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
        print(admission(live_get, dict(os.environ), event, head))
    else:
        print(preflight(live_get, int(os.environ["PR_NUMBER"])))
except Deny as d:
    print("ADMISSION DENIED:", d)
    sys.exit(1)
except Exception as e:
    # Controlled reasons only, never API contents or stderr.
    print("ADMISSION DENIED:", type(e).__name__)
    sys.exit(1)
ADMISSION
exit
fi

[[ "$mode" == --observe ]] || { echo "usage: $0 --self-test|--admission|--preflight|--observe"; exit 2; }

# ------------------------------------------------------------------- observe
# Fresh disposable CI emulator only, exact labelled head, attempt 1.
[[ -n "${OBS_HEAD:-}" && "$OBS_HEAD" == "$(git rev-parse HEAD)" ]]
[[ "${OBS_API:-}" =~ ^(29|33|35)$ ]]
[[ "${GITHUB_ACTIONS:-}" == true && -n "${RUNNER_TEMP:-}" && "${GITHUB_RUN_ATTEMPT:-}" == 1 ]]
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == "$OBS_API" ]]
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(adb devices | awk '$2 == "device" {print $1}')" =~ ^emulator-[0-9]+$ ]]
[[ "$(git -C pinned-1161 rev-parse HEAD)" == "$OBS_PINNED" ]]
evidence="$PWD/viewer-record-evidence"
out="$evidence/api-$OBS_API.txt"
mkdir -p "$evidence"
: > "$out"
work="$(mktemp -d "$RUNNER_TEMP/atlas1162.XXXXXXXX")"
atlas=nl.atlas.gallery
fixture=nl.atlas.viewerproof.recipient
testpkg=nl.atlas.gallery.test
host_phase=setup
host_step=fresh-check
record() { printf '%s\n' "$1" >> "$out"; }
host_stop() {
  # Host-side stop record when instrumentation never reported its own.
  record "STOP|host|$host_phase|$host_step|host-exit-$1|-|unavailable|unavailable"
}
trap 'rc=$?; if [[ $rc -ne 0 ]] && ! grep -q "^STOP|" "$out"; then host_stop "$rc"; fi; rm -rf "$work"' EXIT
for pkg in "$atlas" "$fixture" "$testpkg"; do
  if adb shell pm path "$pkg" | grep -q '^package:'; then
    echo "::error::Not a fresh observation emulator"; exit 1
  fi
done
record "RUN|$OBS_HEAD|$OBS_API|${GITHUB_RUN_ID:-}|pinned=$OBS_PINNED"
record "IMAGE|api=$OBS_API|fingerprint-sha256=$(adb shell getprop ro.build.fingerprint | tr -d '\r' | sha256sum | cut -c1-16)|abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"

host_step=equivalence
# Pinned-to-new lifecycle equivalence (manifest/activity attributes and the
# Finish -> finish() path). Material divergence stops before any launch.
python3 - "pinned-1161/test-fixtures/viewer-image-recipient" "test-fixtures/viewer-record-observation" "$out" <<'EQUIV'
import re, sys, pathlib, xml.etree.ElementTree as ET
old, new, out = map(pathlib.Path, sys.argv[1:])
NS = "{http://schemas.android.com/apk/res/android}"
def act(root):
    m = ET.parse(root / "recipient/src/main/AndroidManifest.xml").getroot()
    app = m.find("application")
    acts = app.findall("activity")
    assert len(acts) == 1, "activity count"
    a = acts[0]
    return {"component": a.get(NS + "name"), "exported": a.get(NS + "exported"), "launchMode": a.get(NS + "launchMode"),
            "taskAffinity": a.get(NS + "taskAffinity"), "documentLaunchMode": a.get(NS + "documentLaunchMode"),
            "theme": a.get(NS + "theme") or app.get(NS + "theme"), "queries": [q.get(NS + "name") for q in m.iter("package")],
            "providers": len(app.findall("provider")) + len(app.findall("service")) + len(app.findall("receiver")),
            "permissions": len(m.findall("uses-permission")), "sharedUserId": m.get(NS + "sharedUserId")}
def gradle(root):
    t = (root / "recipient/build.gradle.kts").read_text()
    return {k: re.findall(k + r'\s*=\s*"?([A-Za-z0-9_.]+)"?', t) for k in ("applicationId", "namespace", "minSdk", "targetSdk", "compileSdk")}
def java(root):
    t = (root / "recipient/src/main/java/nl/atlas/viewerproof/recipient/RecipientActivity.java").read_text()
    return {"finish-button": "done.setOnClickListener(v -> finish());" in t and 'done.setText("Finish proof");' in t,
            "ondestroy-marker": "isFinishing()" in t and "protected void onDestroy()" in t,
            "focus-once": "if (!focused || handled) return;" in t,
            "control-caller-check": "ATLAS.equals(getCallingPackage())" in t}
o, n = act(old), act(new)
rows = []
for k in ("component", "exported", "launchMode", "taskAffinity", "documentLaunchMode", "theme", "queries", "sharedUserId"):
    rows.append((k, o[k] == n[k]))
rows.append(("no-provider-service-receiver", n["providers"] == 0 and o["providers"] == 0))
rows.append(("no-permissions", n["permissions"] == 0 and o["permissions"] == 0))
go, gn = gradle(old), gradle(new)
for k in go:
    rows.append(("gradle-" + k, go[k] == gn[k] and len(gn[k]) == 1))
jo, jn = java(old), java(new)
for k in jo:
    rows.append(("java-" + k, jo[k] and jn[k]))
with open(out, "a") as f:
    for k, ok in rows:
        f.write("EQUIV|%s|%s\n" % (k, "same" if ok else "DIVERGENT"))
    f.write("EQUIV|intent-filter-attach-data|omitted-intentionally-explicit-control-only\n")
if not all(ok for _, ok in rows):
    sys.exit("::error::material lifecycle divergence from pinned fixture")
EQUIV

host_step=build
central="$PWD/scripts/ci/central-mirror.init.gradle"
[[ -f "$central" ]]
gradle() {
  command gradle --init-script "$central" \
    -Dorg.gradle.internal.network.retry.max.attempts=6 \
    -Dorg.gradle.internal.network.retry.initial.backOff=5000 "$@"
}
for key in ATLAS_STABLE_SIGNING_PATH ATLAS_STABLE_SIGNING_STORE_PASSWORD ATLAS_STABLE_SIGNING_KEY_ALIAS ATLAS_STABLE_SIGNING_KEY_PASSWORD GH_TOKEN GITHUB_TOKEN; do
  [[ -z "${!key:-}" ]] || { echo "::error::Unexpected credential environment"; exit 1; }
done
gradle :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon -q >"$work/build-app.log" 2>&1 || { echo "app build failed"; exit 1; }
gradle -p test-fixtures/viewer-record-observation :recipient:assembleDebug --no-daemon -q >"$work/build-fixture.log" 2>&1 || { echo "fixture build failed"; exit 1; }
atlas_apk=app/build/outputs/apk/debug/app-debug.apk
test_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
unsigned=test-fixtures/viewer-record-observation/recipient/build/outputs/apk/debug/recipient-debug.apk
signer="$ANDROID_HOME/build-tools/36.0.0/apksigner"
aapt="$ANDROID_HOME/build-tools/36.0.0/aapt"
# Throwaway key, independent from the runner's ATLAS debug key; deleted after signing.
export OBS_EPHEMERAL_PASSWORD="$(openssl rand -hex 24)"
keytool -genkeypair -keystore "$work/r.jks" -storetype PKCS12 \
  -storepass:env OBS_EPHEMERAL_PASSWORD -keypass:env OBS_EPHEMERAL_PASSWORD \
  -alias recipient -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=ATLAS synthetic observation fixture' >/dev/null 2>&1
"$signer" sign --ks "$work/r.jks" --ks-key-alias recipient \
  --ks-pass env:OBS_EPHEMERAL_PASSWORD --key-pass env:OBS_EPHEMERAL_PASSWORD --out "$work/recipient.apk" "$unsigned"
unset OBS_EPHEMERAL_PASSWORD
rm -f "$work/r.jks"
cert() { "$signer" verify --print-certs "$1" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'; }
atlas_cert="$(cert "$atlas_apk")"
recipient_cert="$(cert "$work/recipient.apk")"
[[ "$atlas_cert" =~ ^[a-f0-9]{64}$ && "$recipient_cert" =~ ^[a-f0-9]{64}$ && "$atlas_cert" != "$recipient_cert" ]]
"$aapt" dump permissions "$work/recipient.apk" > "$work/perm"
if grep -Eq 'uses-permission|permission:' "$work/perm"; then echo "::error::Fixture declares permissions"; exit 1; fi
"$aapt" dump xmltree "$work/recipient.apk" AndroidManifest.xml > "$work/manifest"
if grep -Eq 'sharedUserId|E: provider|E: service|E: receiver|E: uses-permission|E: intent-filter' "$work/manifest"; then
  echo "::error::Unexpected fixture component"; exit 1
fi
verify_installed() {
  local package="$1" built="$2" expected="$3" path installed
  path="$(adb shell pm path "$package" | tr -d '\r')"
  [[ "$path" =~ ^package:/[^[:space:]]+\.apk$ ]]
  installed="$work/installed.apk"
  adb pull "${path#package:}" "$installed" >/dev/null
  [[ "$(sha256sum "$built" | cut -d' ' -f1)" == "$(sha256sum "$installed" | cut -d' ' -f1)" ]]
  [[ "$(cert "$installed")" == "$expected" ]]
  record "APK|$package|$(sha256sum "$built" | cut -c1-64)|$expected"
  rm -f "$installed"
}
host_step=install
adb install "$atlas_apk" >/dev/null
adb install "$test_apk" >/dev/null
adb install "$work/recipient.apk" >/dev/null
verify_installed "$atlas" "$atlas_apk" "$atlas_cert"
verify_installed "$testpkg" "$test_apk" "$(cert "$test_apk")"
verify_installed "$fixture" "$work/recipient.apk" "$recipient_cert"

host_phase=instrumentation
host_step=running
run="$(openssl rand -hex 16)"
raw="$work/instrument.raw"
status=0
# Raw instrumentation output stays in the temp dir and is deleted; only the
# strictly matched bounded obs* statuses below are kept.
adb shell am instrument -w -r -e atlasRecordObservation true \
    -e obsRun "$run" -e obsHead "$OBS_HEAD" -e obsApi "$OBS_API" -e obsRunId "${GITHUB_RUN_ID:-}" \
    -e obsPinned "$OBS_PINNED" -e recipientCert "$recipient_cert" \
    -e class nl.atlas.gallery.ViewerRecordObservationTest#recordFinishObservation \
    "$testpkg/androidx.test.runner.AndroidJUnitRunner" >"$raw" 2>&1 || status=$?
python3 - "$raw" "$out" "$status" <<'PARSE'
import re, sys
raw, out, status = sys.argv[1:]
lines = open(raw, errors="replace").read().splitlines()
P = "INSTRUMENTATION_STATUS: "
B = r"(?:true|false)"
pat = {
    "obsStep": r"[a-z-]{1,24}\|[a-z-]{1,32}\|-?\d{1,2}\|\d{1,7}",
    "obsBaseline": r"complete\|\d{1,2}\|" + B,
    "obsSections": r"(?:[a-z-]{1,16}=\d{1,3}\|){8}[a-z-]{1,16}=\d{1,3}",
    "obsIdentity": r"R1\|uid-match\|pid-match\|distinct-from-atlas\|(?:same-task-as-atlas|different-task|task-unknown)\|focused-fixture",
    "obsSample": r"\d{1,2}\|\d{1,6}\|(?:complete|incomplete)\|\d{1,2}\|" + B + r"(?:\|\d{1,3}){10}\|state-[a-z_]{1,24}\|finishing-[a-z]{1,9}\|(?:same-task|other-task|task-absent)(?:\|" + B + r"){3}\|(?:gone|same-pid)\|" + B + r"\|" + B + r"\|[a-z-]{1,40}",
    "obsResult": r"[a-z-]{1,60}\|[a-z0-9=|-]{1,120}",
    "obsMarker": r"present-bound-to-measured-instance|missing",
    "obsCounts": r"[01]\|[01]\|[01]\|[01]",
    "obsStop": r"[a-z-]{1,24}\|[a-z-]{1,32}\|[A-Za-z0-9_]{1,64}\|[a-z0-9-]{1,48}\|-?\d{1,2}\|\d{1,7}",
}
kept, steps = [], []
for x in lines:
    if not x.startswith(P + "obs"):
        continue
    key, _, val = x[len(P):].partition("=")
    if key in pat and re.fullmatch(pat[key], val):
        if key == "obsStep":
            steps.append(val)
        else:
            kept.append((key, val))
    else:
        kept.append(("obsMalformed", key if re.fullmatch(r"obs[A-Za-z]{1,20}", key) else "unknown"))
with open(out, "a") as f:
    for k, v in kept:
        f.write("%s|%s\n" % (k.removeprefix("obs").upper(), v))
    stops = [v for k, v in kept if k == "obsStop"]
    if len(stops) == 1:
        f.write("STOP|instrumentation|" + stops[0] + "\n")
    else:
        last = steps[-1].split("|") if steps else ["unavailable", "unavailable", "-", "unavailable"]
        f.write("STOP|host|%s|%s|host-process-exit-%s|-|%s|%s\n" % (last[0], last[1], status, last[2], last[3]))
    counts = [v for k, v in kept if k == "obsCounts"]
    stop_ok = len(stops) == 1 and stops[0].split("|")[2] == "none"
    valid = (stop_ok and counts == ["1|1|1|1"] and sum(k == "obsResult" for k, _ in kept) == 1
             and sum(k == "obsMarker" for k, _ in kept) == 1 and not any(k == "obsMalformed" for k, _ in kept)
             and status == "0")
    f.write("RECEIPT|%s\n" % ("diagnostic-complete" if valid else "stopped-without-valid-receipt"))
PARSE
rm -f "$raw"
host_phase=report
host_step=print
echo "---- sanitized #1162 receipt API $OBS_API ----"
cat "$out"
adb uninstall "$fixture" >/dev/null 2>&1 || true
adb uninstall "$testpkg" >/dev/null 2>&1 || true
adb uninstall "$atlas" >/dev/null 2>&1 || true
grep -q '^RECEIPT|diagnostic-complete$' "$out"
