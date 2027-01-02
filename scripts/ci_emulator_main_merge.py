#!/usr/bin/env python3
"""Is this pull request head only a clean merge of main into a tested, reviewed head? (U6c, #2271)

The merge rule (AutoDev AGENTS.md "Merge rule", MJ-CARRY autodev#2265) lets such a head
reuse the emulator result of the head below it. The merge check accepts that only when the
emulator suite is skipped on the new head, so the `emulator-scope` job of build-apk.yml asks
this script and skips the suite shards on `main_merge=true`. Build, JVM tests, the upgrade
run and the static checks run as always.

    ci_emulator_main_merge.py --repo OWNER/NAME --pr N --head SHA --main REV

`main_merge=true` needs all of these; any doubt or error prints `main_merge=false` with the
reason, and the whole suite runs:

1. HEAD has two parents: the earlier head of this pull request, and a commit of main.
2. Git merges those two without a conflict to exactly the tree of HEAD.
3. The pull request's own added and removed lines are unchanged, or the tree is the same as
   the earlier head's (its parent pull request in a stack was just merged).
4. main changed no workflow, build, manifest or protected file since.
5. build, emulator-upgrade and emulator-ui ran on the earlier head and are green.
6. The newest Review receipt for the earlier head says CLEAN.

The merge check proves all of this again by itself; this script only decides what CI runs.
Always exits 0. Writes `main_merge=` and, when true, `reviewed_head=` lines for $GITHUB_OUTPUT.
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import traceback

SHA = re.compile(r"[0-9a-f]{40}")
REQUIRED_CHECKS = ("build", "emulator-upgrade", "emulator-ui")
TRUSTED_AUTHORS = {"OWNER", "MEMBER", "COLLABORATOR"}
# Together with the protected paths of .autodev/project.json: files that change what the
# earlier green result means. An emulator script that main changed is not one of them: like
# app code, it ran the whole suite in the pull request that brought it, and the merge check
# accepts it.
RESULT_PATHS = (
    ".github/**", "gradle/**", "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
    "app/build.gradle.kts", "app/proguard-rules.pro", "app/src/main/AndroidManifest.xml",
)


class Refused(Exception):
    """The suite runs; the message says why."""


def git(*args: str, ok: tuple[int, ...] = (0,)) -> subprocess.CompletedProcess[str]:
    # latin-1 keeps every byte of a diff, also of files that are not UTF-8.
    result = subprocess.run(["git", *args], capture_output=True, encoding="latin-1")
    if result.returncode not in ok:
        raise Refused(f"git {' '.join(args)} failed (exit {result.returncode}): {result.stderr.strip()}")
    return result


def gh(endpoint: str):
    result = subprocess.run(["gh", "api", endpoint], capture_output=True, text=True)
    if result.returncode:
        raise Refused(f"gh api {endpoint} failed (exit {result.returncode}): {result.stderr.strip()}")
    return json.loads(result.stdout)


def gh_pages(endpoint: str, key: str | None = None) -> list:
    items: list = []
    for page in range(1, 31):
        answer = gh(f"{endpoint}{'&' if '?' in endpoint else '?'}per_page=100&page={page}")
        batch = answer[key] if key else answer
        items += batch
        if len(batch) < 100:
            return items
    raise Refused(f"gh api {endpoint} has more than 30 pages")


def is_ancestor(older: str, newer: str) -> bool:
    return git("merge-base", "--is-ancestor", older, newer, ok=(0, 1)).returncode == 0


def path_matches(pattern: str, path: str) -> bool:
    regex = re.escape(pattern).replace(r"\*\*", "\0").replace(r"\*", "[^/]*").replace("\0", ".*")
    return re.fullmatch(regex, path) is not None or (
        not pattern.endswith("/**") and path.startswith(pattern + "/"))


def protected_paths(main: str) -> list[str]:
    config = json.loads(git("show", f"{main}:.autodev/project.json").stdout)
    protection = config["authority"]["protection"]
    paths = [*protection["unconditionalHumanOnlyPaths"], *protection.get("semanticAuthoritySensitivePaths", []),
             *config["authority"].get("forbiddenPaths", [])]
    return ["AGENTS.md", "CLAUDE.md", "SECURITY.md", ".claude/**", ".mcp.json", *paths]


def own_changes(base: str, head: str) -> dict[str, tuple]:
    """Per path: status, mode and the added and removed lines, without context or positions."""
    fields = git("diff-tree", "-r", "-z", "--no-renames", "--no-commit-id", base, head).stdout.split("\0")
    changes = {}
    for meta, path in zip(fields[0::2], fields[1::2]):
        _, mode, _, blob, status = meta.split(" ")
        lines, inside = [], False
        patch = git("diff", "--no-ext-diff", "--no-textconv", "--no-renames", "--no-color",
                    "--diff-algorithm=myers", "--unified=0", base, head, "--", path).stdout
        for line in patch.split("\n"):
            if line.startswith("@@ "):
                inside = True
            elif inside and line[:1] in {"+", "-", "\\"}:
                lines.append(line)
        # A binary file has no lines: compare the file itself.
        changes[path] = (status, mode, tuple(lines) if lines else blob)
    return changes


def earlier_head(head: str, main: str) -> tuple[str, str]:
    parents = git("rev-list", "--parents", "-n", "1", head).stdout.split()[1:]
    if len(parents) != 2:
        raise Refused(f"head {head} has {len(parents)} parent(s), so it is not a merge of main")
    first, second = parents
    if is_ancestor(first, main) or not is_ancestor(second, main):
        raise Refused(f"head {head} does not merge a commit of main into the pull request: parents {first} {second}")
    return first, second


def stacked_base(repo: str, pr: int, reviewed: str) -> str | None:
    """Use the stacked parent's final head until the reviewed head contains its merge commit."""
    body = gh(f"repos/{repo}/pulls/{pr}").get("body") or ""
    numbers = re.findall(r"^[ \t]*Stacked on:[ \t]*#([1-9]\d*)\b", body, re.M | re.I)
    if len(numbers) != 1:
        return None
    parent = gh(f"repos/{repo}/pulls/{numbers[0]}")
    tip = (parent.get("head") or {}).get("sha") or ""
    if not parent.get("merged_at") or not SHA.fullmatch(tip) or git("cat-file", "-e", tip, ok=(0, 1, 128)).returncode:
        return None
    merged = parent.get("merge_commit_sha")
    if (isinstance(merged, str) and SHA.fullmatch(merged)
            and git("cat-file", "-e", f"{merged}^{{commit}}", ok=(0, 1, 128)).returncode == 0
            and is_ancestor(merged, reviewed)):
        return None
    return tip if is_ancestor(tip, reviewed) else None


def check_merge(repo: str, pr: int, head: str, reviewed: str, merged_main: str) -> None:
    bases = git("merge-base", "--all", reviewed, merged_main).stdout.split()
    if len(bases) != 1:
        raise Refused(f"{len(bases)} merge bases between {reviewed} and {merged_main}; one is needed")
    moved = [p for p in git("diff", "--name-only", "--no-renames", "-z", bases[0], merged_main).stdout.split("\0") if p]
    patterns = [*protected_paths(merged_main), *RESULT_PATHS]
    sensitive = [p for p in moved if any(path_matches(pattern, p) for pattern in patterns)]
    if sensitive:
        raise Refused(f"main changed workflow, build or protected files since: {', '.join(sensitive)}")
    merge = git("merge-tree", "--write-tree", "--no-messages", merged_main, reviewed, ok=(0, 1))
    if merge.returncode:
        raise Refused(f"merging main {merged_main} into {reviewed} conflicts, so this merge was resolved by hand")
    tree = git("rev-parse", "--verify", f"{head}^{{tree}}").stdout.strip()
    if merge.stdout.split("\n")[0].strip() != tree:
        raise Refused("the head holds more than the clean merge: its tree differs from what Git makes by itself")
    if tree == git("rev-parse", "--verify", f"{reviewed}^{{tree}}").stdout.strip():
        return
    before = own_changes(stacked_base(repo, pr, reviewed) or bases[0], reviewed)
    after = own_changes(merged_main, head)
    differing = sorted(p for p in before.keys() | after.keys() if before.get(p) != after.get(p))
    if differing:
        raise Refused(f"the pull request's own changes differ from the reviewed head at: {', '.join(differing)}")


def check_green(repo: str, reviewed: str) -> None:
    runs = gh_pages(f"repos/{repo}/commits/{reviewed}/check-runs?filter=latest", "check_runs")
    for name in REQUIRED_CHECKS:
        named = [r for r in runs if r["name"] == name and (r.get("app") or {}).get("slug") == "github-actions"]
        if not named:
            raise Refused(f"check {name} never ran on the earlier head {reviewed}")
        latest = max(named, key=lambda r: r["id"])
        if latest.get("conclusion") != "success":
            raise Refused(f"check {name} on the earlier head {reviewed} is {latest.get('conclusion') or latest.get('status')}: "
                          f"{latest.get('html_url')}")


def check_reviewed(repo: str, pr: int, reviewed: str) -> None:
    verdict = None
    for comment in gh_pages(f"repos/{repo}/issues/{pr}/comments"):
        body = comment.get("body") or ""
        header = body.lstrip().split("\n", 1)[0]
        if comment.get("author_association") not in TRUSTED_AUTHORS or "receipt" not in header or "Type:" not in header:
            continue
        found = re.search(r"^\**Verdict:?\**:?\s*\**\s*([A-Z]+)\b.*?([0-9a-f]{40})", body, re.M)
        if found and found[2] == reviewed:
            verdict = (found[1], comment.get("html_url"))
    if verdict is None:
        raise Refused(f"no Review receipt names the earlier head {reviewed}")
    if verdict[0] != "CLEAN":
        raise Refused(f"the newest Review receipt for {reviewed} says {verdict[0]}: {verdict[1]}")


def decide(repo: str, pr: int, head: str, main: str) -> str:
    reviewed, merged_main = earlier_head(head, main)
    check_merge(repo, pr, head, reviewed, merged_main)
    check_green(repo, reviewed)
    check_reviewed(repo, pr, reviewed)
    return reviewed


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo", required=True)
    parser.add_argument("--pr", required=True, type=int)
    parser.add_argument("--head", required=True)
    parser.add_argument("--main", required=True, help="a revision that names the tip of main")
    args = parser.parse_args()
    try:
        reviewed = decide(args.repo, args.pr, args.head, args.main)
    except Refused as why:
        print(f"ATLAS_MAIN_MERGE the suite runs: {why}", file=sys.stderr)
        print("main_merge=false")
        return 0
    except Exception:
        traceback.print_exc(file=sys.stderr)
        print("ATLAS_MAIN_MERGE the suite runs: the check itself failed, see the trace above", file=sys.stderr)
        print("main_merge=false")
        return 0
    print(f"ATLAS_MAIN_MERGE suite skipped: clean merge of main into {reviewed}, which is green and reviewed CLEAN",
          file=sys.stderr)
    print("main_merge=true")
    print(f"reviewed_head={reviewed}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
