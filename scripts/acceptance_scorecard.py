#!/usr/bin/env python3
"""The Atlas success criteria, each with its newest measurement (docs/acceptance/SCORECARD.md).

Reads docs/acceptance/criteria.json and answers every line from what machines already record:
the acceptance journeys in the emulator logs, the daily upload of the phone, the issue list and
the run list. It never guesses: without a measurement a line says NOT MEASURED and why.

    python3 scripts/acceptance_scorecard.py --usage ../atlas-usage/usage [--json]

Prints Markdown. Exit code 0 whenever it could print; a criterion that fails is a result, not an error.
"""
import argparse
import datetime as dt
import json
import re
import statistics
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPO = "LPStruiksma/atlas-gallery"
SHARD = "emulator-ui shard"
PASS, FAIL, UNKNOWN, LUKAS = "PASS", "FAIL", "NOT MEASURED", "LUKAS"


class Missing(Exception):
    """There is no measurement; the message says why."""


def gh(path):
    """One GitHub read. A refusal keeps its whole text."""
    run = subprocess.run(["gh", "api", "-X", "GET", path], capture_output=True)
    if run.returncode:
        raise Missing(f"gh api {path}: exit {run.returncode}: "
                      + run.stderr.decode("utf-8", "replace").strip())
    text = run.stdout.decode("utf-8", "replace")
    return text if path.endswith("/logs") else json.loads(text)


# ---- journeys -------------------------------------------------------------------------------

def parse_journeys(log):
    """{journey id: {passed, total, failed: [(step, name, first line of the reason)]}} of one log."""
    found, steps = {}, {}
    for line in log.splitlines():
        end = re.search(r"journey: (\S+) passed (\d+)/(\d+)\s*$", line)
        if end:
            name, passed, total = end[1], int(end[2]), int(end[3])
            # The log can print the last line twice; the first one has the steps before it.
            if name not in found:
                found[name] = {"passed": passed, "total": total, "failed": [
                    (n, s["name"], (s.get("reason") or "no reason given").splitlines()[0])
                    for n, s in sorted(steps.items()) if not s["pass"]]}
            steps = {}
            continue
        at = line.find('{"step":')
        if at >= 0:
            try:
                step = json.loads(line[at:])
                steps[step["step"]] = step
            except (ValueError, KeyError):
                pass  # A line cut by logcat; the passed N/M line still counts it.
    return found


def merged_runs(api, want, limit=40):
    """
    The newest merged pull requests whose last head had a full emulator run, newest first. Pushes to
    main skip the emulator, so the last head before a merge is the nearest thing to main.
    """
    pulls = api(f"repos/{REPO}/pulls?state=closed&base=main&sort=updated&direction=desc&per_page=100")
    merged = sorted((p for p in pulls if p.get("merged_at")), key=lambda p: p["merged_at"], reverse=True)
    out = []
    for pull in merged[:limit]:
        sha = pull["head"]["sha"]
        runs = api(f"repos/{REPO}/actions/workflows/build-apk.yml/runs?head_sha={sha}&status=completed&per_page=20")
        for run in runs["workflow_runs"]:
            jobs = api(f"repos/{REPO}/actions/runs/{run['id']}/jobs?per_page=100")["jobs"]
            shards = [j for j in jobs if j["name"].startswith(SHARD) and j["conclusion"] in ("success", "failure")]
            if shards:
                out.append({"pr": pull["number"], "sha": sha, "merged_at": pull["merged_at"], "branch":
                            pull["head"]["ref"], "merge_sha": pull["merge_commit_sha"], "shards": shards})
                break
        if len(out) == want:
            break
    return out


def head_note(api, run):
    """How near to main the newest head read is: a test result counts for the files it ran on."""
    try:
        def files(sha):
            tree = api(f"repos/{REPO}/git/trees/{sha}?recursive=1")
            return {(f["path"], f["sha"]) for f in tree["tree"] if f["path"].startswith("app/src/main/")
                    and f["type"] == "blob"}
        other = len({path for path, _ in files(run["sha"]) ^ files(run["merge_sha"])})
        since = api(f"repos/{REPO}/compare/{run['merge_sha']}...main")
    except Missing as e:
        return f"Newest head read: #{run['pr']} {run['sha'][:8]}; not compared with main: {e}"
    # GitHub names at most 300 changed files.
    app = sum(f["filename"].startswith("app/src/main/") for f in since.get("files", []))
    return (f"Newest head read: #{run['pr']} {run['sha'][:8]}, "
            + (f"{other} app files different from" if other else "the same app files as")
            + f" main right after its merge; since then {since['ahead_by']} commits on main, {app} app files changed.")


def journey_history(api, runs):
    """{journey id: [result, newest first]}, each with the pull request and the job it was read from."""
    history, problems = {}, []
    for run in runs:
        for job in run["shards"]:
            try:
                log = api(f"repos/{REPO}/actions/jobs/{job['id']}/logs")
            except Missing as e:
                problems.append(str(e))
                continue
            for name, result in parse_journeys(log).items():
                history.setdefault(name, []).append(
                    dict(result, pr=run["pr"], sha=run["sha"], at=run["merged_at"][:10], url=job["html_url"]))
    return history, problems


def journey_verdict(history, name):
    results = history.get(name)
    if not results:
        raise Missing(f"no run read has a line for {name}")
    last = results[0]
    value = f"{last['passed']}/{last['total']}"
    if len(results) > 1:
        value += " (before: " + ", ".join(f"{r['passed']}/{r['total']}" for r in results[1:]) + ")"
    for step, title, reason in last["failed"]:
        value += f"; step {step} {title}: {reason}"
    # A journey that ran no step proved nothing.
    good = last["total"] > 0 and last["passed"] == last["total"]
    return (PASS if good else FAIL), value, f"[#{last['pr']}, {last['at']}]({last['url']})"


# ---- the phone ------------------------------------------------------------------------------

def to_ms(text):
    number, unit = re.match(r"([\d.]+) (ms|s)\b", text).groups()
    return float(number) * (1000 if unit == "s" else 1)


class Phone:
    """The uploads of atlas-usage: usage/<day>/{usage,speed-test,diagnostics}-<time>.*"""

    def __init__(self, root):
        self.root = Path(root) if root else None
        if self.root and not self.root.is_dir():
            raise SystemExit(f"--usage {root} is not a folder")

    def files(self, kind):
        if not self.root:
            raise Missing("run without --usage, so the phone's uploads were not read")
        found = sorted(self.root.glob(f"*/{kind}-*"), reverse=True)
        if not found:
            raise Missing(f"no {kind} file in the uploads")
        return found

    def usage(self, action, field):
        """The newest day on which the action was timed, from the newest upload that holds it."""
        days = {}
        for file in self.files("usage"):
            for day in json.loads(file.read_text())["days"]:
                days.setdefault(day["day"], day)
        for name in sorted(days, reverse=True):
            value = days[name].get("performance", {}).get(action, {}).get(field)
            if value is not None:
                return value, f"phone, normal use on {name}"
        raise Missing(f"the phone has not timed {action} yet")

    def speed(self, wanted):
        """(line of the newest report, report, where from)"""
        file = self.files("speed-test")[0]
        text = file.read_text()
        version = re.search(r"^App: (\S+)", text, re.M)
        where = f"phone, speed test of {version[1] if version else '?'}, sent {file.parent.name}"
        line = next((l for l in text.splitlines() if l.startswith(wanted)), None)
        return line, text, where

    def speed_field(self, step, field):
        line, _, where = self.speed(step + (":" if field == "heap_percent" else " · "))
        if line is None:
            raise Missing(f"the newest report has no {step} ({where})")
        skipped = re.search(r": skipped \((.*)\)", line)
        if skipped:
            raise Missing(f"skipped: {skipped[1]} ({where})")
        pattern = {"janky_percent": r"· ([\d.]+) % janky", "heap_percent": r": ([\d.]+) % of maximum",
                   "median_ms": r": median ([\d.]+ m?s)", "p99_ms": r"· p99 ([\d.]+ m?s)",
                   "shown_ms": r"shown after ([\d.]+ m?s)"}[field]
        match = re.search(pattern, line)
        if not match:
            raise Missing(f"the line of {step} has no {field} ({where}): {line[:200]}")
        return (to_ms(match[1]) if field.endswith("_ms") else float(match[1])), where

    def coverage(self):
        _, text, where = self.speed("ATLAS")
        numbers = [re.search(rf"^Visual {k}: (\d+)$", text, re.M) for k in ("done", "total")]
        if not all(numbers) or int(numbers[1][1]) == 0:
            raise Missing(f"the report does not say how much is indexed ({where})")
        return 100 * int(numbers[0][1]) / int(numbers[1][1]), where

    def last_crash(self):
        file = self.files("diagnostics")[0]
        text = file.read_text()
        recorded = re.search(r"^Last crash recorded: (\w+)$", text, re.M)
        if not recorded:
            raise Missing(f"the diagnostics of {file.parent.name} do not say")
        at = re.search(r"^Crash time: (\S+)$", text, re.M)
        if recorded[1] != "yes":
            return None, file.parent.name
        if not at:
            raise Missing(f"a crash is recorded without a time ({file.parent.name})")
        return dt.date.fromisoformat(at[1][:10]), file.parent.name

    def journeys(self, name):
        _, text, where = self.speed("ATLAS")
        found = parse_journeys(text).get(name)
        if not found:
            raise Missing(f"the phone does not check these steps yet ({where})")
        value = f"{found['passed']}/{found['total']}"
        for step, title, reason in found["failed"]:
            value += f"; step {step} {title}: {reason}"
        return (PASS if 0 < found["total"] == found["passed"] else FAIL), value, where


# ---- CI, lists and tables ---------------------------------------------------------------------

def ci_numbers(api, runs):
    """Time, red share and runs per pull request over the full emulator runs of [runs]' branches."""
    minutes, red, total = [], 0, 0
    for run in runs:
        listed = api(f"repos/{REPO}/actions/workflows/build-apk.yml/runs?branch={run['branch']}"
                     "&event=pull_request&per_page=50")["workflow_runs"]
        for r in listed:
            if r["conclusion"] not in ("success", "failure"):
                continue
            jobs = api(f"repos/{REPO}/actions/runs/{r['id']}/jobs?per_page=100")["jobs"]
            if not any(j["name"].startswith(SHARD) and j["conclusion"] in ("success", "failure") for j in jobs):
                continue
            total += 1
            red += r["conclusion"] == "failure"
            if r["conclusion"] == "success":
                start, end = (dt.datetime.fromisoformat(r[k].replace("Z", "+00:00"))
                              for k in ("run_started_at", "updated_at"))
                minutes.append((end - start).total_seconds() / 60)
    if not total or not minutes:
        raise Missing("no full emulator run among the merged pull requests read")
    return {"minutes": statistics.median(minutes), "red_percent": 100 * red / total,
            "runs_per_pr": total / len(runs)}, f"{total} full runs of the last {len(runs)} merged pull requests"


def table_rows(text, columns, good):
    """
    (rows with [good] in each of [columns], rows nobody has looked at, all rows) of the first Markdown
    table with these columns. The tables write ? and unverified for not looked at; that is not a fail.
    """
    wanted, at = columns.split(","), None
    passed = unseen = total = 0
    for line in text.splitlines():
        cells = [c.strip().strip("*") for c in line.strip().strip("|").split("|")]
        if at is None:
            if line.startswith("|") and all(w in cells for w in wanted):
                at = [cells.index(w) for w in wanted]
        elif not line.startswith("|"):
            break
        elif not set(line) <= set("|-: "):
            total += 1
            # A dash is a check that does not apply to that screen; its row says why.
            words = [re.split(r"[\s*(;,.]", cells[i])[0] if i < len(cells) else "" for i in at]
            passed += all(w in (good, "—") for w in words)
            unseen += any(w in ("?", "unverified") for w in words)
    if not total:
        raise Missing(f"no table with the columns {columns}")
    return passed, unseen, total


def limit(m):
    """(test, how it reads)"""
    if "below" in m:
        return (lambda v: v < m["below"]), f"below {m['below']:g}"
    if "max" in m:
        return (lambda v: v <= m["max"]), f"at most {m['max']:g}"
    return (lambda v: v >= m["min"]), f"at least {m['min']:g}"


def unit(m):
    field = m.get("field", "")
    if field.endswith("_ms"):
        return " ms"
    return " %" if field.endswith("percent") or m["kind"] in ("coverage", "record") else ""


def evaluate(criteria, api, phone, today, count=5):
    """Every criterion with its status, value and source."""
    kinds = {c["measure"]["kind"] for c in criteria}
    runs, history, problems, ci = [], {}, [], None
    failure = None
    try:
        if kinds & {"journey", "ci"}:
            runs = merged_runs(api, count)
        if "journey" in kinds:
            history, problems = journey_history(api, runs)
    except Missing as e:
        failure = e
    out = []
    for c in criteria:
        m, kind = c["measure"], c["measure"]["kind"]
        try:
            if kind in ("journey", "ci") and failure:
                raise failure
            if kind == "journey":
                status, value, source = journey_verdict(history, m["id"])
            elif kind == "phone-journey":
                status, value, source = phone.journeys(m["id"])
            elif kind == "lukas":
                status, value, source = LUKAS, "only he can judge this", ""
            elif kind == "none":
                raise Missing(m["reason"])
            elif kind == "crash-free":
                crash, sent = phone.last_crash()
                days = (today - crash).days if crash else None
                fresh = (today - dt.date.fromisoformat(sent)).days
                if fresh > m["days"]:
                    raise Missing(f"the last upload is {fresh} days old")
                status = PASS if days is None or days >= m["days"] else FAIL
                value = f"last crash {crash}, {days} days ago" if crash else "no crash recorded"
                source = f"phone, diagnostics sent {sent}"
            elif kind == "table":
                passed, unseen, total = table_rows((ROOT / m["file"]).read_text(), m["column"], m["pass"])
                if unseen == total:
                    raise Missing(f"nobody has scored any of the {total} rows of {m['file']}")
                status, source = (PASS if passed == total else FAIL), m["file"]
                value = f"{passed} of {total} rows" + (f", {unseen} not looked at" if unseen else "")
            else:
                if kind == "usage":
                    number, source = phone.usage(m["action"], m["field"])
                elif kind == "speed":
                    number, source = phone.speed_field(m["step"], m["field"])
                elif kind == "coverage":
                    number, source = phone.coverage()
                elif kind == "issues":
                    found = [i for i in api(f"repos/{REPO}/issues?state=open&per_page=100&labels={m['labels']}")
                             if "pull_request" not in i]
                    number, source = len(found), " ".join(f"#{i['number']}" for i in found)
                elif kind == "record":
                    age = (today - dt.date.fromisoformat(m["on"])).days
                    if age > m["days"]:
                        raise Missing(f"measured {m['on']}, more than {m['days']} days ago ({m['source']})")
                    number, source = m["value"], f"{m['source']}, measured {m['on']}"
                elif kind == "ci":
                    ci = ci or ci_numbers(api, runs)
                    number, source = ci[0][m["field"]], ci[1]
                else:
                    raise ValueError(f"{c['id']}: unknown kind {kind}")
                test, words = limit(m)
                status, value = (PASS if test(number) else FAIL), f"{number:.4g}{unit(m)}, should be {words}"
        except Missing as e:
            status, value, source = UNKNOWN, str(e), ""
        out.append(dict(c, status=status, value=value, source=source))
    note = head_note(api, runs[0]) if history else ""
    return out, problems, note


def markdown(results, problems, main_note, today):
    counts = {s: sum(r["status"] == s for r in results) for s in (PASS, FAIL, UNKNOWN, LUKAS)}
    measurable = len(results) - counts[LUKAS]
    lines = [f"Scorecard: {today} · {counts[PASS]} pass · {counts[FAIL]} fail · {counts[UNKNOWN]} not measured · "
             f"{counts[LUKAS]} only Lukas can judge",
             "", f"{counts[PASS] + counts[FAIL]} of the {measurable} criteria a machine can judge have a "
             f"measurement. {main_note}".rstrip(), ""]
    for status, title in ((FAIL, "Fails"), (UNKNOWN, "Not measured"), (PASS, "Passes"), (LUKAS, "Only Lukas")):
        rows = [r for r in results if r["status"] == status]
        if not rows:
            continue
        lines += [f"**{title}**", "", "| Goal | Criterion | Result | From |", "|---|---|---|---|"]
        lines += ["| #{goal} | {text} | {value} | {source} |".format(
            **{k: " ".join(str(r[k]).replace("|", "\\|").split()) for k in ("goal", "text", "value", "source")})
            for r in rows]
        lines.append("")
    if problems:
        lines += ["Could not be read:", ""] + [f"- {p}" for p in problems] + [""]
    return "\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--usage", help="the usage folder of a checkout of the private repository atlas-usage")
    parser.add_argument("--goal", type=int, help="only this goal's criteria")
    parser.add_argument("--runs", type=int, default=5, help="how many merged pull requests to read (5)")
    parser.add_argument("--json", action="store_true")
    args = parser.parse_args()
    criteria = json.loads((ROOT / "docs/acceptance/criteria.json").read_text())
    if args.goal:
        criteria = [c for c in criteria if c["goal"] == args.goal]
        if not criteria:
            sys.exit(f"no criteria for goal {args.goal}")
    today = dt.datetime.now(dt.timezone.utc).date()
    results, problems, note = evaluate(criteria, gh, Phone(args.usage), today, args.runs)
    if args.json:
        print(json.dumps({"date": str(today), "head": note, "results": results, "problems": problems}, ensure_ascii=False))
    else:
        print(markdown(results, problems, f"Emulator results come from invented photos and a debug build. {note}", today))


if __name__ == "__main__":
    main()
