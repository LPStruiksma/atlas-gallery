#!/usr/bin/env bash
# PRIV-5 (#1240): refresh gradle/verification-metadata.xml, the list of SHA-256 digests that every
# library and build tool must match before Gradle uses it. Run this by hand, in the same PR that
# changes a dependency, a plugin or the Android Gradle plugin. No ordinary build, CI job or release
# runs it. Guide: docs/RELEASE_PHONE_UPDATES.md, "Dependency verification".
#
#   bash scripts/refresh_dependency_verification.sh [--report FILE]
#
# What it does:
#   1. Copies the working tree to a temporary folder and lets Gradle write a fresh list there, from
#      nothing and with an empty cache, for every task CI and the release build run. The working tree
#      is not touched. Needs about 10 GB of free disk space for as long as it runs.
#   2. Compares that list with the trusted one, which is the file committed at HEAD:
#        same file, same digest            kept as it is
#        same file, other or extra digest  STOP. Nothing is written. A published version never
#                                          changes its bytes, so this needs an explanation first.
#        new file (a new version too)      looked up at Google Maven, Maven Central or the Gradle
#                                          Plugin Portal itself. Only an equal digest is accepted.
#        no longer requested               kept and listed
#      One kind of file may have two digests: a plugin pointer, <plugin id>.gradle.plugin-<version>.pom.
#      It only names the library that holds the plugin. The Gradle Plugin Portal writes its own text
#      for it, and Gradle takes that one when Maven Central refuses a request (429). The Portal's
#      digest is added (also-trust) when both texts name the same one library and nothing else. That
#      library has its own digest in the list.
#   3. Lists AAPT2 for Linux and for macOS, whichever of the two this runs on, so that CI and the
#      Mac fallback can both build.
#   4. Writes gradle/verification-metadata.xml, or nothing at all when one file did not pass.
# Then read `git diff gradle/verification-metadata.xml`, and commit it with the dependency change.
#
# Options:
#   --report FILE         also write the comparison as tab-separated text
#   --baseline-file FILE  trusted list to compare with, instead of the one committed at HEAD
#   --generated FILE      a list Gradle already wrote from nothing; skips step 1
#
# A mirror, a proxy repository or the Gradle cache may deliver the bytes to Gradle. None of them
# counts as a source in step 2. Needs: git, python3 (3.9 or newer), Gradle 8.13, JDK 17 or newer and
# the Android SDK. Written for macOS bash 3.2 as well.
set -euo pipefail

die() { echo "refresh-dependency-verification: STOP: $*" >&2; exit 1; }
say() { printf '\n== %s\n' "$*"; }

report='' baseline_file='' generated=''
while [[ $# -gt 0 ]]; do
  case "$1" in
    --report|--baseline-file|--generated)
      [[ $# -ge 2 && -n "$2" ]] || die "$1 needs a file name"
      case "$1" in
        --report) report="$2" ;;
        --baseline-file) baseline_file="$2" ;;
        --generated) generated="$2" ;;
      esac
      shift 2 ;;
    *) die "unknown argument: $1 (see the head of this script)" ;;
  esac
done

root="$(git -C "$(dirname "$0")" rev-parse --show-toplevel)" || die "not inside a Git checkout"
metadata='gradle/verification-metadata.xml'
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

if [[ -n "$baseline_file" ]]; then
  cp "$baseline_file" "$tmp/baseline.xml"
  echo "trusted list: $baseline_file"
else
  git -C "$root" show "HEAD:$metadata" >"$tmp/baseline.xml" \
    || die "HEAD has no $metadata to compare with"
  echo "trusted list: $metadata at $(git -C "$root" rev-parse HEAD)"
fi

if [[ -z "$generated" ]]; then
  say "1/2 Gradle writes a fresh list (three full builds from an empty cache, about 20 minutes)"
  command -v gradle >/dev/null 2>&1 || die "no gradle on PATH (CI uses Gradle 8.13)"
  mkdir "$tmp/source"
  # Tracked files and new ones that are not ignored, as they are in the working tree now.
  (cd "$root" && git ls-files -z --cached --others --exclude-standard \
    | while IFS= read -r -d '' f; do if [[ -e "$f" || -L "$f" ]]; then printf '%s\0' "$f"; fi; done \
    | tar --null -T - -cf -) | tar -xf - -C "$tmp/source"
  if [[ -f "$root/local.properties" ]]; then cp "$root/local.properties" "$tmp/source/"; fi
  rm -f "$tmp/source/$metadata"
  # An empty Gradle cache. With a used one Gradle skips parent POMs it has read before, leaves them
  # out of the list, and a build that starts empty, as the release build does, would stop on them.
  # The init scripts and properties of the real Gradle home still apply.
  gradle_home="${GRADLE_USER_HOME:-$HOME/.gradle}"
  mkdir "$tmp/gradle-home"
  for f in init.d init.gradle init.gradle.kts gradle.properties; do
    if [[ -e "$gradle_home/$f" ]]; then ln -s "$gradle_home/$f" "$tmp/gradle-home/$f"; fi
  done
  # Three calls that add to the same list: one call compiles all variants at once and runs out of
  # memory on a machine with 16 GB. Besides the files these tasks use, Gradle resolves every
  # configuration of both projects at the end of such a call. That covers the tools of
  # :app:connectedDebugAndroidTest without a device.
  write_list() {
    (cd "$tmp/source" && GRADLE_USER_HOME="$tmp/gradle-home" gradle --no-daemon --no-build-cache --write-verification-metadata sha256 \
      "$@" --stacktrace) \
      || die "the Gradle build failed; its output is above and $metadata is unchanged"
  }
  # --test-dry-run: the unit tests are compiled and listed, not run.
  write_list :app:testDebugUnitTest --test-dry-run :app:assembleDebug :app:assembleDebugAndroidTest
  write_list :app:assembleRelease
  write_list :app:assembleNonMinifiedRelease :baselineprofile:assembleNonMinifiedRelease
  generated="$tmp/source/$metadata"
fi
[[ -s "$generated" ]] || die "Gradle wrote no $metadata"

say "2/2 Compare with the trusted list and check every new file at its source"
cat >"$tmp/compare.py" <<'PY'
# BEGIN COMPARE (test/additive-regressions/dependency-verification-1240.mjs runs this block)
import concurrent.futures
import hashlib
import json
import posixpath
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from xml.sax.saxutils import quoteattr

NS = "{https://schema.gradle.org/dependency-verification}"
HEX = re.compile(r"[0-9a-f]{64}")
# The repositories settings.gradle.kts names, at their own addresses. The second address of Maven
# Central serves the same repository and is asked only when the first one gives no answer.
REPOSITORIES = (
    ("Google Maven", ("https://dl.google.com/dl/android/maven2/",)),
    ("Maven Central", ("https://repo.maven.apache.org/maven2/", "https://repo1.maven.org/maven2/")),
    ("Gradle Plugin Portal", ("https://plugins.gradle.org/m2/",)),
)
HOSTS = {"dl.google.com", "repo.maven.apache.org", "repo1.maven.org", "plugins.gradle.org",
         "plugins-artifacts.gradle.org"}
TRIES = 6


class Stop(Exception):
    pass


def read_list(path):
    """{(group, module, version, file): (digest, origin, other)}. Refuses anything but plain SHA-256.

    other is the digest of the Gradle Plugin Portal's own text of a plugin pointer, else "".
    """
    top = ET.parse(path).getroot()
    settings = {}
    for item in top.find(NS + "configuration"):
        settings[item.tag.replace(NS, "")] = (item.text or "").strip()
    if settings != {"verify-metadata": "true", "verify-signatures": "false"}:
        raise Stop(f"{path}: the settings must be exactly verify-metadata=true and "
                   f"verify-signatures=false, without trusted groups, ignored keys or key servers; "
                   f"found {settings}")
    out = {}
    for component in top.find(NS + "components"):
        for artifact in component:
            key = (component.get("group"), component.get("name"), component.get("version"),
                   artifact.get("name"))
            digests = [(d.tag.replace(NS, ""), d.get("value", "").lower()) for d in artifact.iter()
                       if d is not artifact]
            others = [d.get("value", "").lower() for d in artifact.iter(NS + "also-trust")]
            plain = ["sha256"] + ["also-trust"] * (len(others) if is_pointer(key) else 0)
            if [tag for tag, _ in digests] != plain or len(others) > 1 \
                    or not all(HEX.fullmatch(value) for _, value in digests):
                raise Stop(f"{path}: {':'.join(key)} needs exactly one SHA-256 and no alternative; "
                           f"found {digests}")
            if key in out:
                raise Stop(f"{path}: {':'.join(key)} is listed twice")
            out[key] = (digests[0][1], artifact[0].get("origin", ""), others[0] if others else "")
    if not out:
        raise Stop(f"{path}: no files listed")
    return out


def is_pointer(key):
    """The small POM that tells Gradle which library holds a plugin."""
    _, module, version, file = key
    return module.endswith(".gradle.plugin") and file == f"{module}-{version}.pom"


def write_list(path, entries):
    """The layout Gradle itself writes, so that a later Gradle run gives no noise in the diff."""
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<verification-metadata xmlns="https://schema.gradle.org/dependency-verification" '
             'xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" '
             'xsi:schemaLocation="https://schema.gradle.org/dependency-verification '
             'https://schema.gradle.org/dependency-verification/dependency-verification-1.3.xsd">',
             '   <configuration>', '      <verify-metadata>true</verify-metadata>',
             '      <verify-signatures>false</verify-signatures>', '   </configuration>',
             '   <components>']
    last = None
    for key in sorted(entries):
        if key[:3] != last:
            if last:
                lines.append('      </component>')
            last = key[:3]
            lines.append('      <component group=%s name=%s version=%s>' % tuple(map(quoteattr, last)))
        digest, origin, other = entries[key]
        line = '            <sha256 value="%s" origin=%s' % (digest, quoteattr(origin))
        lines.append('         <artifact name=%s>' % quoteattr(key[3]))
        lines += [line + '>', '               <also-trust value="%s"/>' % other, '            </sha256>'] \
            if other else [line + '/>']
        lines.append('         </artifact>')
    lines += ['      </component>', '   </components>', '</verification-metadata>', '']
    with open(path, "w", encoding="utf-8", newline="\n") as out:
        out.write("\n".join(lines))


def at_source(url):
    parts = urllib.parse.urlsplit(url)
    return parts.scheme == "https" and parts.hostname in HOSTS and parts.port in (None, 443)


class SourceOnly(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if not at_source(newurl):
            raise Stop(f"{req.full_url} answers HTTP {code} to {newurl}, which is not one of the "
                       "repositories")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def fetch(url, whole=False):
    """None when the repository does not have it, else (SHA-256 of the bytes, bytes if whole)."""
    try:
        request = urllib.request.Request(url, headers={"User-Agent": "dependency-verification/1"})
        with urllib.request.build_opener(SourceOnly()).open(request, timeout=60) as answer:
            digest, kept = hashlib.sha256(), []
            while True:
                chunk = answer.read(1 << 20)
                if not chunk:
                    return digest.hexdigest(), b"".join(kept)
                digest.update(chunk)
                if whole:
                    kept.append(chunk)
    except urllib.error.HTTPError as error:
        if error.code in (404, 410):
            return None
        raise


def ask(roots, path, whole=False):
    """Fetch from the first address that answers. Waits and tries again on 429 and broken lines."""
    errors = {}
    for attempt in range(TRIES):
        for base in roots:
            try:
                return fetch(base + path, whole), base + path
            except (OSError, Stop) as error:  # HTTPError, timeouts and resets are all OSError
                error = f"{base + path}: {error!r}"
                errors[error] = errors.get(error, 0) + 1
        if attempt + 1 < TRIES:
            time.sleep(min(60, 3 * 2 ** attempt))
    raise Stop(f"no usable answer after {TRIES} tries: "
               + "; ".join(f"{error} ({count}x)" for error, count in errors.items()))


def published(path):
    """(digest, repository, how, url) from the first repository that has the file, else None."""
    for name, roots in REPOSITORIES:
        answer, url = ask(roots, path + ".sha256", whole=True)
        if answer:
            words = answer[1].decode("ascii", "replace").split()
            if not words or not HEX.fullmatch(words[0].lower()):
                raise Stop(f"{url} holds no SHA-256: {answer[1][:200]!r}")
            return words[0].lower(), name, "published SHA-256", url
        answer, url = ask(roots, path)
        if answer:
            return answer[0], name, "SHA-256 of its bytes", url
    return None


def location(group, module, version, file):
    return "/".join(urllib.parse.quote(p, safe="") for p in group.split(".") + [module, version, file])


def check_source(key, digest, generated):
    """The origin text for a new file whose digest equals the one at its repository, else Stop."""
    group, module, version, file = key
    found = published(location(*key))
    alias = ""
    if not found:
        # Gradle lists some files under the name in the module descriptor, not the name in the
        # repository. The descriptor, itself checked at the source, then says where the file is.
        descriptor = f"{module}-{version}.module"
        listed = generated.get((group, module, version, descriptor))
        if not listed:
            raise Stop("not in any repository, and it has no module descriptor that says where it is")
        text = None
        for _, roots in REPOSITORIES:
            answer, url = ask(roots, location(group, module, version, descriptor), whole=True)
            if answer:
                text = answer
                break
        if not text or text[0] != listed[0]:
            raise Stop(f"its descriptor {descriptor} has digest {listed[0]} here and "
                       f"{text[0] if text else 'is missing'} at its source")
        places = {(f.get("url"), f.get("sha256")) for variant in json.loads(text[1])["variants"]
                  for f in variant.get("files", []) if f.get("name") == file}
        if len(places) != 1:
            raise Stop(f"{descriptor} names {len(places)} places for it: {sorted(map(str, places))}")
        where, stated = places.pop()
        home = location(group, module, version, "")
        path = posixpath.normpath(home + where)
        if not path.startswith(posixpath.dirname(home.rstrip("/")) + "/") or "%" in where \
                or "\\" in where or ":" in where:
            raise Stop(f"{descriptor} points outside its own module: {where}")
        if stated and stated.lower() != digest:
            raise Stop(f"{descriptor} states digest {stated}, Gradle used {digest}")
        found = published(path)
        if not found:
            raise Stop(f"{descriptor} names {where}, which no repository has")
        alias = f", file {where}"
    if found[0] != digest:
        raise Stop(f"{found[1]} has digest {found[0]} ({found[3]}), Gradle used {digest}")
    return f"{found[1]}, {found[2]}{alias}", found[3]


def pointed_at(key, text):
    """The one library a plugin pointer names. Stop when the text says anything else of effect."""
    group, module, version, _ = key
    top = ET.fromstring(text)
    parts = {}
    for item in top:
        parts.setdefault(item.tag.split("}")[-1], []).append(item)
    no_effect = {"modelVersion", "packaging", "name", "description", "url", "licenses", "developers", "scm"}
    strange = sorted(set(parts) - no_effect - {"groupId", "artifactId", "version", "dependencies"})
    own = [[(item.text or "").strip() for item in parts.get(tag, [])] for tag in ("groupId", "artifactId", "version")]
    if strange or own != [[group], [module], [version]] or len(parts.get("dependencies", [])) != 1:
        raise Stop(f"this plugin pointer is more than a pointer: {own}, also holds {strange}")
    libraries = [sorted((part.tag.split("}")[-1], (part.text or "").strip()) for part in library)
                 for library in parts["dependencies"][0]]
    if len(libraries) != 1 or [tag for tag, _ in libraries[0]] != ["artifactId", "groupId", "version"]:
        raise Stop(f"this plugin pointer must name one library by group, name and version: {libraries}")
    return libraries[0]


def portal_text(key, digest):
    """The digest of the Plugin Portal's own text of a pointer, "" when it has no other text."""
    path = location(*key)
    portal, url = ask(REPOSITORIES[2][1], path, whole=True)
    if not portal or portal[0] == digest:
        return ""
    for name, roots in REPOSITORIES[:2]:
        trusted, trusted_url = ask(roots, path, whole=True)
        if trusted:
            break
    if not trusted or trusted[0] != digest:
        raise Stop(f"the Gradle Plugin Portal has digest {portal[0]}, and {trusted_url} does not have "
                   f"the trusted {digest} to compare it with")
    if pointed_at(key, trusted[1]) != pointed_at(key, portal[1]):
        raise Stop(f"{trusted_url} names {pointed_at(key, trusted[1])}, {url} names "
                   f"{pointed_at(key, portal[1])}")
    return portal[0]


def both_systems(generated, baseline):
    """AAPT2 is the one tool with a file per system. The Linux and macOS files come as a pair."""
    extra = {}
    for group, module, version, file in generated:
        if (group, module) != ("com.android.tools.build", "aapt2"):
            continue
        for system in ("linux", "osx"):
            key = (group, module, version, f"aapt2-{version}-{system}.jar")
            if file.endswith(".jar") and key not in generated and key not in baseline:
                found = published(location(*key))
                if not found:
                    raise Stop(f"{':'.join(key)} is in no repository, so that system cannot build")
                extra[key] = (found[0], "", "")
    return extra


def main(baseline_path, generated_path, out_path, report_path):
    baseline, generated = read_list(baseline_path), read_list(generated_path)
    rows, stops = [], []
    # Gradle lists one text of a pointer, whichever repository answered. Go on with the trusted one.
    for key in filter(is_pointer, generated):
        got, known = generated[key][0], baseline.get(key)
        trusted = known or published(location(*key))
        if trusted and trusted[0] != got:
            other = known[2] if known and known[2] else portal_text(key, trusted[0])
            if got == other:
                generated[key] = (trusted[0], "", "")
    for key in sorted(set(baseline) & set(generated)):
        if baseline[key][0] != generated[key][0]:
            stops.append((key, f"trusted digest {baseline[key][0]}, Gradle now got {generated[key][0]}. "
                               "The same version must keep the same bytes: find out why first"))
    generated.update(both_systems(generated, baseline))
    new = sorted(set(generated) - set(baseline))
    gone = sorted(set(baseline) - set(generated))

    def one(key):
        try:
            return key, check_source(key, generated[key][0], generated), None
        except Stop as error:
            return key, None, str(error)

    result = dict(baseline)
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        for key, good, problem in pool.map(one, new):
            if problem:
                stops.append((key, problem))
                rows.append(("STOP", key, generated[key][0], problem))
            else:
                result[key] = (generated[key][0], good[0], "")
                rows.append(("new", key, generated[key][0], good[0] + "\t" + good[1]))
    for key in sorted(k for k in generated if is_pointer(k) and k in result and not result[k][2]):
        digest, origin, _ = result[key]
        try:
            other = portal_text(key, digest)
        except Stop as error:
            stops.append((key, str(error)))
            rows.append(("STOP", key, digest, str(error)))
            continue
        if other:
            result[key] = (digest, origin + "; also-trust is the Gradle Plugin Portal's own text, same library", other)
            rows.append(("pointer", key, other, "the Gradle Plugin Portal's own text, names the same library"))
    rows += [("no longer requested", key, baseline[key][0], baseline[key][1]) for key in gone]
    told = {row[1] for row in rows if row[0] == "STOP"}
    rows += [("STOP", key, generated[key][0], why) for key, why in stops if key not in told]
    if report_path:
        with open(report_path, "w", encoding="utf-8") as out:
            for what, key, digest, note in rows:
                out.write("\t".join((what, *key, digest, note)) + "\n")
    for what, key, digest, note in rows:
        print(f"{what}: {':'.join(key)} {digest} {note}")
    print(f"trusted before: {len(baseline)}, requested now: {len(generated)}, unchanged: "
          f"{sum(baseline[k][0] == generated[k][0] for k in set(baseline) & set(generated))}, "
          f"new and checked: {len(new) - sum(k not in baseline for k, _ in stops)}, "
          f"no longer requested: {len(gone)}, stopped: {len(stops)}")
    if stops:
        for key, why in stops:
            print(f"STOP {':'.join(key)}: {why}", file=sys.stderr)
        raise Stop(f"{len(stops)} file(s) did not pass. Nothing was written")
    write_list(out_path, result)
    if read_list(out_path) != result:
        raise Stop("the written list does not read back the same")


if __name__ == "__main__":
    try:
        main(*sys.argv[1:5])
    except Stop as error:
        sys.exit(f"refresh-dependency-verification: STOP: {error}")
# END COMPARE
PY
python3 -I "$tmp/compare.py" "$tmp/baseline.xml" "$generated" "$tmp/result.xml" "$report" \
  || die "$metadata is unchanged"
mkdir -p "$root/gradle"
cp "$tmp/result.xml" "$root/$metadata"
echo "wrote $metadata. Next: git diff $metadata, then commit it with the dependency change."
