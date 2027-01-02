#!/usr/bin/env bash
# #1125 staged proof: capability, terminal owner control, explicit delivery, direct denial and record-integrity controls.
set -euo pipefail
mkdir -p share-proof-evidence
# #1124 rev 5 job budget: one monotonic 24-minute envelope for this script,
# including every build, install, reboot and phase; the last two minutes are
# reserved for cleanup, receipt and full failure diagnostics. CLOCK_MONOTONIC
# is the same clock as Python's time.monotonic() below.
SHARE_PROOF_START_NS="$(python3 -c 'import time; print(time.clock_gettime_ns(time.CLOCK_MONOTONIC))')"
export SHARE_PROOF_START_NS
budget_stop() {
    # Full original command and timeout evidence; the receipt keeps completeHarness false.
    python3 - "$1" "$2" <<'PY'
import json, os, sys, time
start = int(os.environ["SHARE_PROOF_START_NS"]) / 1e9
elapsed = time.monotonic() - start
receipt = {"schemaVersion": 1, "completeHarness": False, "outcome": "failed",
           "failure": "provider-proof-budget", "head": os.environ.get("EXPECTED_HEAD"),
           "api": os.environ.get("ATLAS_EMULATOR_API"),
           "budget": {"envelopeSeconds": 1440, "reservedSeconds": 120, "failedPhase": "host-build",
                      "command": sys.argv[1], "detail": sys.argv[2],
                      "totalElapsedSeconds": round(elapsed, 3),
                      "remainingWorkSeconds": round(1320 - elapsed, 3)}}
open("share-proof-evidence/probe.json", "w").write(json.dumps(receipt, indent=2) + "\n")
print("provider-proof-budget: " + sys.argv[1] + ": " + sys.argv[2], file=sys.stderr)
PY
    exit 1
}
budget_run() {
    local left rc
    left="$(python3 -c 'import os, time; print(int(int(os.environ["SHARE_PROOF_START_NS"]) / 1e9 + 1320 - time.monotonic()))')"
    if (( left <= 0 )); then budget_stop "$*" "no work budget left before start"; fi
    set +e
    timeout --kill-after=10 "${left}s" "$@"
    rc=$?
    set -e
    if (( rc == 124 || rc == 137 )); then budget_stop "$*" "timed out after ${left}s (exit $rc)"; fi
    return "$rc"
}
python3 - <<'PY'
import pathlib, re, sys
root = pathlib.Path(".")
fixture = root / "test-fixtures/share-proof"
def value(path, pattern):
    m = re.findall(pattern, path.read_text())
    if len(m) != 1:
        sys.exit("version-drift")
    return m[0]
agp = r'id\("com.android.application"\)\s+version\s+"([^"]+)"'
sdk = r'(?m)^\s*compileSdk\s*=\s*(\d+)\s*$'
if value(root / "build.gradle.kts", agp) != value(fixture / "build.gradle.kts", agp):
    sys.exit("version-drift")
for module in ("publisher", "recipient"):
    if value(root / "app/build.gradle.kts", sdk) != value(fixture / module / "build.gradle.kts", sdk):
        sys.exit("version-drift")
PY
# Isolate the default debug signer from all ordinary or owner builds.
for var in ATLAS_STABLE_SIGNING_PATH ATLAS_STABLE_SIGNING_STORE_PASSWORD ATLAS_STABLE_SIGNING_KEY_ALIAS ATLAS_STABLE_SIGNING_KEY_PASSWORD; do
    if [[ -n "${!var:-}" ]]; then
        echo "product-signing-invalid: stable signing configuration present" >&2
        exit 1
    fi
done
SHARE_PROOF_ANDROID_HOME="$(mktemp -d)"
export SHARE_PROOF_ANDROID_HOME
trap 'rm -rf -- "$SHARE_PROOF_ANDROID_HOME"' EXIT
test ! -e "$SHARE_PROOF_ANDROID_HOME/debug.keystore"
budget_run env ANDROID_USER_HOME="$SHARE_PROOF_ANDROID_HOME" gradle -p test-fixtures/share-proof --init-script "$PWD/scripts/ci/central-mirror.init.gradle" :publisher:assembleDebug :recipient:assembleDebug --no-daemon --stacktrace
budget_run env ANDROID_USER_HOME="$SHARE_PROOF_ANDROID_HOME" gradle --init-script "$PWD/scripts/ci/central-mirror.init.gradle" :app:assembleDebug --no-daemon --stacktrace
python3 - <<'PY'
import base64, hashlib, json, os, pathlib, re, subprocess, sys, time, traceback, uuid, xml.etree.ElementTree as ET
P = "nl.atlas.shareproof.publisher"
R = "nl.atlas.shareproof.recipient"
A = P + ".proof"
URI = "content://" + A + "/probe"
PUBLIC_SETTINGS_URI = "content://settings/system"
AUTH = "nl.atlas.gallery.share"
PRODUCT = "nl.atlas.gallery"
PRODUCT_PROVIDER = PRODUCT + ".featureshare.ShareDerivativeProvider"
PRODUCT_CONTROL = PRODUCT + ".featureshare.ShareProofControlActivity"
PRODUCT_PERMISSION = PRODUCT + ".shareproof.CONTROL"
API = int(os.environ["ATLAS_EMULATOR_API"])
HEAD = os.environ["EXPECTED_HEAD"]
NS = "{http://schemas.android.com/apk/res/android}"
BASE = pathlib.Path("test-fixtures/share-proof")
EVIDENCE = pathlib.Path("share-proof-evidence/probe.json")
PAYLOAD = b"atlas-share-proof-v1\n"
NONCE = uuid.uuid4().hex
receipt = {"schemaVersion": 1, "scope": "fixture-capability-terminal-send-denials-and-record-integrity",
           "completeHarness": False, "api": API, "head": HEAD,
           "pr": int(os.environ["PR_NUMBER"]), "observations": []}
installed = []
serial = None
# #1124 rev 5: the same monotonic envelope the bash wrapper started.
BUDGET_START = int(os.environ["SHARE_PROOF_START_NS"]) / 1e9
BUDGET_WORK_SECONDS = 24 * 60 - 120
budget_state = {"cleanup": False, "phase": "python-start"}
receipt["budget"] = {"envelopeSeconds": 24 * 60, "reservedSeconds": 120, "phases": []}
def remaining_budget():
    reserve = 120 if budget_state["cleanup"] else 0
    return BUDGET_START + BUDGET_WORK_SECONDS + reserve - time.monotonic()
def budget(seconds, what):
    left = remaining_budget()
    if left <= 0:
        raise Failed("provider-proof-budget: " + what + ": no work budget left (phase "
                     + budget_state["phase"] + ")")
    return min(seconds, left)
def mark(phase):
    budget_state["phase"] = phase
    receipt["budget"]["phases"].append({"phase": phase,
        "elapsedSeconds": round(time.monotonic() - BUDGET_START, 3),
        "remainingWorkSeconds": round(remaining_budget(), 3)})
expected = {P: set(), R: set()}

class Failed(Exception):
    pass
def fail(code, reason):
    raise Failed(code + ": " + reason)
def need(condition, code, reason):
    if not condition:
        fail(code, reason)
# Failure-only journal of commands on the isolated synthetic emulator.
command_journal = []

def diagnostic_text(value):
    if value is None:
        return None
    # TimeoutExpired carries bytes even for text-mode subprocesses. Decode
    # reversibly before masking so real line breaks delimit URI identities.
    # Default JSON ensure_ascii=True preserves surrogateescaped bytes.
    value = value.decode("utf-8", errors="surrogateescape") if isinstance(value, bytes) else str(value)
    # Omit only sensitive values, preserving surrounding error/state text.
    for name in ("GH_TOKEN", "GITHUB_TOKEN", "ACTIONS_RUNTIME_TOKEN", "ACTIONS_ID_TOKEN_REQUEST_TOKEN",
                 "ATLAS_STABLE_SIGNING_STORE_PASSWORD", "ATLAS_STABLE_SIGNING_KEY_PASSWORD"):
        secret = os.environ.get(name)
        if secret:
            value = value.replace(secret, "[credential omitted]")
    # Keep the one fixed public directory transport endpoint intact. Other
    # content URI identities stay excluded. Backslash also delimits escaped
    # line breaks in exception repr/tracebacks; surrogateescaped bytes are
    # not URI characters and must survive unchanged.
    def omit_uri(match):
        if match.group(0) == PUBLIC_SETTINGS_URI:
            return match.group(0)
        return match.group(1) + "/[URI omitted]"
    value = re.sub(r"(content://[^\s/'\"<>{}\[\]?#\\\udc80-\udcff]+)[^\s'\"<>{}\[\]\\\udc80-\udcff]*",
                   omit_uri, value)
    return re.sub(r"((?:ActivityRecord|UriPermission|UriPermissionOwner)\{)[^\s{}\\\udc80-\udcff]+",
                  r"\1[identity omitted]", value)

def exception_record(error):
    return {"type": type(error).__name__, "message": diagnostic_text(error),
            "traceback": diagnostic_text("".join(traceback.format_exception(error))),
            "returncode": getattr(error, "returncode", None),
            "errno": getattr(error, "errno", None),
            "timeout": getattr(error, "timeout", None),
            "stdout": diagnostic_text(getattr(error, "stdout", None)),
            "stderr": diagnostic_text(getattr(error, "stderr", None))}

def captured(*args, timeout=30, text=True, runner=None, journal=None,
             code="provider-phase-runner-unsupported", reason="command unavailable or timed out"):
    journal = command_journal if journal is None else journal
    requested = timeout
    event = {"argv": [diagnostic_text(arg) for arg in args], "timeoutSeconds": timeout}
    journal.append(event)
    if runner is None:
        timeout = budget(timeout, "command " + diagnostic_text(" ".join(map(str, args[:4]))))
        event["timeoutSeconds"] = timeout
        event["budgetCapped"] = timeout < requested
    try:
        p = (subprocess.run if runner is None else runner)(
            args, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            text=text, timeout=timeout, check=False)
    except (OSError, subprocess.TimeoutExpired, UnicodeError) as error:
        event["exception"] = exception_record(error)
        if isinstance(error, subprocess.TimeoutExpired) and timeout < requested:
            code, reason = "provider-proof-budget", reason + " (timeout capped by remaining work budget)"
        raise Failed(code + ": " + reason + ": " + diagnostic_text(error)) from error
    event.update(returncode=p.returncode, stdout=diagnostic_text(p.stdout),
                 stderr=diagnostic_text(p.stderr))
    return p

def run(*args, timeout=30, runner=None, journal=None):
    p = captured(*args, timeout=timeout, runner=runner, journal=journal)
    if p.returncode:
        fail("provider-phase-runner-unsupported", "command failed (exit " + str(p.returncode) + ")")
    return p.stdout

def record_failure(target, error, cleanup_package=None, journal=None):
    journal = command_journal if journal is None else journal
    detail = exception_record(error)
    detail["commandJournalEntries"] = len(journal)
    reason = diagnostic_text(error) if isinstance(error, Failed) else (
        "provider-phase-runner-unsupported: " + type(error).__name__ + ": " + diagnostic_text(error))
    detail["reason"] = reason
    target["outcome"] = "failed"
    if cleanup_package is None:
        target["primaryFailure"] = detail
        target["failureBeforeCleanup"] = reason
        target["failure"] = reason
    else:
        detail["package"] = cleanup_package
        target.setdefault("cleanupFailures", []).append(detail)
        target.setdefault("failure", reason)

def diagnostic_controls():
    # Inject errors through actual capture and receipt paths; no device commands.
    journal = []
    def nonzero(args, **kwargs):
        return subprocess.CompletedProcess(args, 17, "original stdout\n", "original stderr\n")
    restricted_uri = "content://" + AUTH + "/v1/AAAAAAAAAAAAAAAAAAAAAA"
    partial_stdout = (b"partial stdout\n" + restricted_uri.encode("ascii")
                      + b"\r\nNEXT_ERROR details\ninvalid:\xff\x80\n")
    partial_stderr = (b"partial stderr\n" + PUBLIC_SETTINGS_URI.encode("ascii")
                      + b"\nfollowing diagnostic \xfe\n")
    expected_stdout = partial_stdout.replace(restricted_uri.encode("ascii"),
                                               ("content://" + AUTH + "/[URI omitted]").encode("ascii"))
    def timed_out(args, **kwargs):
        raise subprocess.TimeoutExpired(args, kwargs["timeout"],
                                        output=partial_stdout, stderr=partial_stderr)
    target = {}
    try:
        run("synthetic-nonzero", runner=nonzero, journal=journal)
    except Failed as error:
        record_failure(target, error, journal=journal)
    else:
        fail("record-control-failed", "nonzero diagnostic control accepted")
    try:
        run("synthetic-timeout", PUBLIC_SETTINGS_URI, timeout=3, runner=timed_out, journal=journal)
    except Failed as error:
        record_failure(target, error, cleanup_package=P, journal=journal)
    else:
        fail("record-control-failed", "timeout diagnostic control accepted")
    try:
        raise OSError(5, "second cleanup reason")
    except OSError as error:
        record_failure(target, error, cleanup_package=R, journal=journal)
    need(journal[0]["returncode"] == 17 and journal[0]["stdout"] == "original stdout\n"
         and journal[0]["stderr"] == "original stderr\n"
         and journal[1]["exception"]["type"] == "TimeoutExpired"
         and journal[1]["exception"]["timeout"] == 3
         and journal[1]["argv"] == ["synthetic-timeout", PUBLIC_SETTINGS_URI]
         and json.loads(json.dumps(journal[1]["exception"]["stdout"])).encode(
             "utf-8", errors="surrogateescape") == expected_stdout
         and json.loads(json.dumps(journal[1]["exception"]["stderr"])).encode(
             "utf-8", errors="surrogateescape") == partial_stderr
         and restricted_uri not in json.dumps(journal[1])
         and PUBLIC_SETTINGS_URI in target["cleanupFailures"][0]["traceback"]
         and "TimeoutExpired" in target["cleanupFailures"][0]["traceback"]
         and "second cleanup reason" in target["cleanupFailures"][1]["message"]
         and target["failure"] == target["failureBeforeCleanup"] == target["primaryFailure"]["reason"]
         and "exit 17" in target["failure"] and "synthetic-nonzero" in journal[0]["argv"],
         "record-control-failed", "primary/cleanup diagnostic loss")
    only_cleanup = {}
    try:
        raise Failed("synthetic: first cleanup")
    except Failed as error:
        record_failure(only_cleanup, error, cleanup_package=P, journal=journal)
    need(only_cleanup["failure"] == "synthetic: first cleanup" and "primaryFailure" not in only_cleanup,
         "record-control-failed", "cleanup-only diagnostic loss")
    sample = diagnostic_text("before content://" + AUTH + "/v1/AAAAAAAAAAAAAAAAAAAAAA"
                             + " after ActivityRecord{a1b2 u0 " + R + "/.RecipientActivity t7}")
    need("AAAAAAAAAAAAAAAAAAAAAA" not in sample and "a1b2" not in sample
         and "before" in sample and "after" in sample and "t7" in sample and AUTH in sample,
         "record-control-failed", "diagnostic sensitive-value exclusion")
    # Exception formatting may represent line breaks as literal escapes.
    escaped = repr(partial_stdout)
    expected_escaped = repr(expected_stdout)
    need(diagnostic_text(escaped) == expected_escaped
         and diagnostic_text(PUBLIC_SETTINGS_URI) == PUBLIC_SETTINGS_URI
         and diagnostic_text(PUBLIC_SETTINGS_URI + "/private") == "content://settings/[URI omitted]",
         "record-control-failed", "escaped timeout or public endpoint diagnostic loss")
    receipt["failureDiagnosticControls"] = "passed"
def adb(*args, timeout=30):
    return run("adb", "-s", serial, *args, timeout=timeout)
def shell(*args):
    return adb("shell", *args).strip()
def poll(fn, code, reason, seconds=30):
    capped = budget(seconds, "poll " + reason)
    end = time.monotonic() + capped
    while True:
        result = fn()
        if result is not None and result is not False:
            return result
        if time.monotonic() >= end:
            if capped < seconds:
                fail("provider-proof-budget", reason + " (poll capped by remaining work budget)")
            fail(code, reason)
        time.sleep(0.25)

def manifest(apk):
    try:
        root = ET.fromstring(run("apkanalyzer", "manifest", "print", str(apk)))
    except (ET.ParseError, Failed) as error:
        fail("provider-detection-invalid", "APK manifest unreadable: " + diagnostic_text(error))
    need(root.tag == "manifest", "provider-detection-invalid", "manifest root")
    return root

def component_name(root, node):
    name = node.get(NS + "name", "")
    pkg = root.get("package", PRODUCT)
    if name.startswith("."):
        return pkg + name
    return name if "." in name else pkg + "." + name

def registration(root, source=False):
    # Source manifests may use the documented applicationId placeholder.
    # Built manifests must contain the actual resolved authorities.
    providers = []
    for node in root.findall("./application/provider"):
        authorities = node.get(NS + "authorities", "")
        if source:
            authorities = authorities.replace("$" + "{applicationId}", PRODUCT)
        if not source:
            need(authorities and "@" not in authorities and "$" not in authorities
                 and all(a and a == a.strip() for a in authorities.split(";")),
                 "provider-detection-invalid", "unresolved manifest authority")
        matches = authorities.split(";").count(AUTH)
        need(matches <= 1, "provider-detection-invalid", "duplicate authority in provider")
        if matches:
            providers.append(node)
    need(len(providers) <= 1, "provider-detection-invalid", "ambiguous product authority")
    return providers[0] if providers else None

def registration_controls():
    # Synthetic XML only: exercise the exact detector, never a source filename heuristic.
    def sample(authorities):
        root = ET.Element("manifest", {"package": PRODUCT})
        app = ET.SubElement(root, "application")
        for authority in authorities:
            ET.SubElement(app, "provider", {NS+"authorities": authority,
                                             NS+"name": PRODUCT_PROVIDER})
        return root
    need(registration(sample([PRODUCT + ".diagnostics"])) is None
         and registration(sample([AUTH + ".other"])) is None
         and registration(sample([AUTH])) is not None
         and registration(sample([PRODUCT + ".diagnostics;" + AUTH])) is not None
         and registration(sample(["$" + "{applicationId}.share"]), source=True) is not None,
         "provider-detection-invalid", "registration positive/absence control")
    query_only = sample([])
    ET.SubElement(ET.SubElement(query_only, "queries"), "provider", {NS+"authorities": AUTH})
    need(registration(query_only) is None, "provider-detection-invalid", "query is not a registration")
    for invalid in ([AUTH, AUTH], [AUTH + ";" + AUTH], ["$" + "{applicationId}.share"], ["@string/authority"], [""]):
        try:
            registration(sample(invalid))
        except Failed as error:
            need(str(error).startswith("provider-detection-invalid:"),
                 "provider-detection-invalid", "registration negative control wrong failure")
        else:
            fail("provider-detection-invalid", "registration negative control accepted")
    receipt["registrationControls"] = "passed"

def proof_class(name):
    return (name.startswith("nl.atlas.shareproof.")
            or name.startswith(PRODUCT + ".featureshare.ShareProof"))

def defined_classes(apk):
    # SDK APK Analyzer examines all classes*.dex, not source or references.
    output = run("apkanalyzer", "dex", "packages", "--defined-only", str(apk), timeout=180)
    classes = set()
    for line in output.splitlines():
        fields = line.split(maxsplit=5)
        if not fields or fields[0] != "C":
            continue
        need(len(fields) == 6 and fields[1] in ("d", "r"),
             "product-artifact-isolation-invalid", "unrecognized DEX class row")
        if fields[1] == "d":
            need(fields[5] and not any(c.isspace() for c in fields[5]),
                 "product-artifact-isolation-invalid", "unrecognized DEX class name")
            classes.add(fields[5])
    need(any(name.startswith(PRODUCT + ".") for name in classes),
         "product-artifact-isolation-invalid", "missing defined product classes")
    return classes

def ordinary_artifact(root, classes, permission=None, proof_only=()):
    code = "product-artifact-isolation-invalid"
    need(root.get("package") == PRODUCT and root.find("application") is not None,
         code, "unexpected ordinary artifact manifest")
    need(not any(proof_class(name) for name in classes)
         and not set(proof_only).intersection(classes),
         code, "proof class defined in ordinary artifact")
    for node in root.iter():
        for attribute in ("name", "targetActivity", "permission", "readPermission", "writePermission"):
            value = node.get(NS + attribute)
            if value:
                # Resolve abbreviated component names and reject proof permission
                # declarations, uses and references, including activity aliases.
                resolved = component_name(root, node) if attribute == "name" else (
                    PRODUCT + value if value.startswith(".") else value)
                need(not proof_class(resolved) and not (permission and value == permission),
                     code, "proof name or permission in ordinary manifest")
        authorities = node.get(NS + "authorities", "").split(";")
        need(not any(a.startswith("nl.atlas.shareproof.") for a in authorities),
             code, "fixture authority in ordinary manifest")

def artifact_isolation_controls():
    root = ET.Element("manifest", {"package": PRODUCT})
    app = ET.SubElement(root, "application")
    regular = {PRODUCT + ".MainActivity"}
    ordinary_artifact(root, regular)
    def rejected(check):
        try:
            check()
        except Failed as error:
            need(str(error).startswith("product-artifact-isolation-invalid:"),
                 "product-artifact-isolation-invalid", "negative control wrong failure")
        else:
            fail("product-artifact-isolation-invalid", "negative control accepted")
    rejected(lambda: ordinary_artifact(root, regular | {PRODUCT_CONTROL + "$Companion"}))
    rejected(lambda: ordinary_artifact(root, regular | {R + ".RecipientActivity"}))
    rejected(lambda: ordinary_artifact(root, regular | {PRODUCT + ".UnexpectedHelper"},
                                       proof_only={PRODUCT + ".UnexpectedHelper"}))
    alias = ET.SubElement(app, "activity-alias", {NS+"targetActivity": PRODUCT_CONTROL})
    rejected(lambda: ordinary_artifact(root, regular))
    app.remove(alias)
    permission = PRODUCT + ".CONTROL_EXAMPLE"
    use = ET.SubElement(root, "uses-permission", {NS+"name": permission})
    rejected(lambda: ordinary_artifact(root, regular, permission))
    root.remove(use)
    ordinary_artifact(root, regular, permission)
    receipt["artifactIsolationControls"] = "passed"

def require_signer(output, expected_digest):
    rows = [line.strip() for line in output.splitlines()
            if re.match(r"^\s*Signer #\d+ certificate SHA-256 digest:", line)]
    match = re.fullmatch(r"Signer #1 certificate SHA-256 digest: ([0-9a-fA-F]{64})",
                         rows[0]) if len(rows) == 1 else None
    need(match is not None and match[1].lower() == expected_digest,
         "product-signing-invalid", "APK signer count, digest or ephemeral match invalid")

def signing_controls():
    good = "Signer #1 certificate SHA-256 digest: " + "a" * 64
    require_signer(good, "a" * 64)
    for invalid in ("", good + "\nSigner #2 certificate SHA-256 digest: " + "a" * 64,
                    good[:-1], good.replace("a" * 64, "b" * 64)):
        try:
            require_signer(invalid, "a" * 64)
        except Failed as error:
            need(str(error).startswith("product-signing-invalid:"),
                 "product-signing-invalid", "signer negative control wrong failure")
        else:
            fail("product-signing-invalid", "signer negative control accepted")
    receipt["signerControls"] = "passed"

def ephemeral_certificate():
    # Gradle generates its conventional debug identity in the fresh directory.
    # Export only its public certificate using the public Android debug defaults.
    store = pathlib.Path(os.environ["SHARE_PROOF_ANDROID_HOME"]) / "debug.keystore"
    need(store.is_file() and not store.is_symlink(),
         "product-signing-invalid", "fresh debug keystore not generated")
    result = captured("keytool", "-exportcert", "-keystore", str(store),
                      "-alias", "androiddebugkey", "-storepass", "android",
                      text=False, timeout=30, code="product-signing-invalid",
                      reason="debug certificate export unavailable")
    need(result.returncode == 0 and bool(result.stdout),
         "product-signing-invalid", "debug certificate export failed (exit " + str(result.returncode) + ")")
    return hashlib.sha256(result.stdout).hexdigest()

def verify_apk_signer(apk, expected_digest):
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    need(bool(sdk), "product-signing-invalid", "Android SDK location missing")
    tool = pathlib.Path(sdk) / "build-tools/36.0.0/apksigner"
    try:
        output = run(str(tool), "verify", "--print-certs", str(apk), timeout=120)
    except Failed as error:
        fail("product-signing-invalid", "APK signature verification failed: " + diagnostic_text(error))
    require_signer(output, expected_digest)

def variant_apk(variant):
    apks = list(pathlib.Path("app/build/outputs/apk", variant).glob("*.apk"))
    need(len(apks) == 1, "provider-phases-missing", variant + " APK missing or ambiguous")
    return apks[0]

PRODUCT_STORE = PRODUCT + ".featureshare.ShareDerivativeStore"
EQUIVALENCE_ERROR = "product-provider-equivalence-invalid"

def source_equivalence(paths, manifest_paths):
    main = pathlib.Path("app/src/main/java/nl/atlas/gallery/featureshare")
    paths = list(paths)
    for name in ("ShareDerivativeProvider", "ShareDerivativeStore"):
        candidates = {path for path in paths if path.name in (name + ".kt", name + ".java")}
        need(candidates == {main / (name + ".kt")}, EQUIVALENCE_ERROR,
             "missing or alternate source for " + name)
    need(set(manifest_paths) == {pathlib.Path("app/src/main/AndroidManifest.xml")},
         EQUIVALENCE_ERROR, "missing or alternate provider registration source")

def provider_class_family(classes):
    family = set()
    for root in (PRODUCT_PROVIDER, PRODUCT_STORE):
        need(root in classes, EQUIVALENCE_ERROR, "missing defined class " + root)
        family.update(name for name in classes if name == root or name == root + "Kt"
                      or name.startswith(root + "$") or name.startswith(root + "Kt$"))
    return family

def manifest_shape(node):
    return (node.tag, tuple(sorted(node.attrib.items())), (node.text or "").strip(),
            tuple(manifest_shape(child) for child in node))

def equal_provider_manifest(normal, proof):
    left, right = registration(normal), registration(proof)
    need(left is not None and right is not None
         and manifest_shape(left) == manifest_shape(right),
         EQUIVALENCE_ERROR, "provider merged manifest declaration differs")

def class_code(output, name):
    descriptor = "L" + name.replace(".", "/") + ";"
    rows = [line.strip() for line in output.splitlines() if line.strip().startswith(".class ")]
    need(len(rows) == 1 and rows[0].split()[-1] == descriptor
         and any(line.strip().startswith(".super ") for line in output.splitlines()),
         EQUIVALENCE_ERROR, "missing or unexpected disassembly for " + name)
    return output.strip()

def compare_provider_code(normal_classes, proof_classes, read_normal, read_proof):
    family = provider_class_family(normal_classes)
    need(family == provider_class_family(proof_classes), EQUIVALENCE_ERROR,
         "provider/store defined class families differ")
    for name in sorted(family):
        need(class_code(read_normal(name), name) == class_code(read_proof(name), name),
             EQUIVALENCE_ERROR, "provider/store disassembly differs for " + name)
    return len(family)

def equivalence_controls():
    main = pathlib.Path("app/src/main/java/nl/atlas/gallery/featureshare")
    paths = {main / "ShareDerivativeProvider.kt", main / "ShareDerivativeStore.kt"}
    manifests = {pathlib.Path("app/src/main/AndroidManifest.xml")}
    classes = {PRODUCT_PROVIDER, PRODUCT_STORE, PRODUCT_STORE + "$Entry"}
    def code(name):
        return ".class public L" + name.replace(".", "/") + ";\n.super Ljava/lang/Object;\n"
    def rejected(check):
        try:
            check()
        except Failed as error:
            need(str(error).startswith(EQUIVALENCE_ERROR + ":"), EQUIVALENCE_ERROR,
                 "equivalence negative control wrong failure")
        else:
            fail(EQUIVALENCE_ERROR, "equivalence negative control accepted")
    source_equivalence(paths, manifests)
    rejected(lambda: source_equivalence(paths | {pathlib.Path("app/src/shareProof/java/ShareDerivativeStore.kt")}, manifests))
    rejected(lambda: source_equivalence(paths - {main / "ShareDerivativeProvider.kt"}, manifests))
    rejected(lambda: source_equivalence(paths, manifests | {pathlib.Path("app/src/shareProof/AndroidManifest.xml")}))
    need(compare_provider_code(classes, classes, code, code) == 3, EQUIVALENCE_ERROR, "positive code control")
    rejected(lambda: compare_provider_code(classes, classes - {PRODUCT_STORE + "$Entry"}, code, code))
    rejected(lambda: compare_provider_code(classes, classes, code, lambda name: ""))
    rejected(lambda: compare_provider_code(classes, classes, code,
                                          lambda name: code(name) + ".field public changed:I\n"))
    normal = ET.Element("manifest", {"package": PRODUCT})
    app = ET.SubElement(normal, "application")
    ET.SubElement(app, "provider", {NS+"name": PRODUCT_PROVIDER, NS+"authorities": AUTH, NS+"exported": "false"})
    proof = ET.fromstring(ET.tostring(normal))
    equal_provider_manifest(normal, proof)
    proof.find("application/provider").set(NS+"exported", "true")
    rejected(lambda: equal_provider_manifest(normal, proof))
    receipt["providerEquivalenceControls"] = "passed"

def product_recipient_permission(root):
    code = "provider-phases-missing"
    declared = [node for node in root.findall("uses-permission")
                if node.get(NS+"name") == PRODUCT_PERMISSION]
    need(root.get("package") == R and len(declared) == 1
         and declared[0].get(NS+"maxSdkVersion") is None
         and not any(node.get(NS+"name") == PRODUCT_PERMISSION for node in root.findall("permission")),
         code, "recipient fixed product control permission missing, capped or redeclared")

def product_permission_controls():
    root = ET.Element("manifest", {"package": R})
    def rejected():
        try:
            product_recipient_permission(root)
        except Failed as error:
            need(str(error).startswith("provider-phases-missing:"), "provider-phases-missing",
                 "permission control wrong failure")
        else:
            fail("provider-phases-missing", "permission negative control accepted")
    rejected()
    node = ET.SubElement(root, "uses-permission", {NS+"name": PRODUCT_PERMISSION})
    product_recipient_permission(root)
    node.set(NS+"maxSdkVersion", "29")
    rejected()
    del node.attrib[NS+"maxSdkVersion"]
    duplicate = ET.SubElement(root, "uses-permission", {NS+"name": PRODUCT_PERMISSION})
    rejected()
    root.remove(duplicate)
    definition = ET.SubElement(root, "permission", {NS+"name": PRODUCT_PERMISSION})
    rejected()
    root.remove(definition)
    product_recipient_permission(root)

def select_product_variant(normal_manifest, normal_classes, ephemeral_digest, source_product, normal_apk):
    # Only the actual debug APK registration selects product mode; the fixture
    # capability and controls have already run. No product APK is installed yet.
    mark("product-variant-build")
    init = ["--init-script", str(pathlib.Path.cwd() / "scripts/ci/central-mirror.init.gradle")]
    gradle_env = {**os.environ, "ANDROID_USER_HOME": os.environ["SHARE_PROOF_ANDROID_HOME"]}
    # The proof build type exists only with the explicit opt-in; ordinary
    # variants are built without it, exactly as every other job builds them.
    for args in (["gradle", *init, "-PatlasShareProof=true", ":app:assembleShareProof", "--no-daemon", "--stacktrace"],
                 ["gradle", *init, ":app:assembleRelease", "--no-daemon", "--stacktrace"],
                 ["gradle", *init, ":app:assembleNonMinifiedRelease", "--no-daemon", "--stacktrace"]):
        limit = budget(600, "variant build")
        try:
            # Gradle's complete output stays in the hosted CI job log.
            subprocess.run(args, check=True, timeout=limit, env=gradle_env)
        except subprocess.TimeoutExpired as error:
            fail("provider-proof-budget" if limit < 600 else "provider-phases-missing",
                 "variant build timed out: " + " ".join(args) + ": " + str(error))
        except (OSError, subprocess.SubprocessError) as error:
            fail("provider-phases-missing", "variant build failed: " + " ".join(args) + ": " + str(error))
    # Stable-owner build configuration, checked without any key: synthetic
    # non-secret placeholders only make the Gradle script take its stable path.
    stable_env = {**gradle_env, "ATLAS_STABLE_SIGNING_PATH": "/nonexistent/synthetic-placeholder.jks",
                  "ATLAS_STABLE_SIGNING_STORE_PASSWORD": "synthetic-placeholder",
                  "ATLAS_STABLE_SIGNING_KEY_ALIAS": "synthetic-placeholder",
                  "ATLAS_STABLE_SIGNING_KEY_PASSWORD": "synthetic-placeholder"}
    refused = captured("gradle", *init, "-PatlasShareProof=true", ":app:help", "--no-daemon", "-q",
                       timeout=budget(300, "stable configuration check"), runner=lambda a, **k: subprocess.run(a, env=stable_env, **k))
    need(refused.returncode != 0 and "shareProof refuses the stable development signing identity" in (refused.stdout + refused.stderr),
         "product-signing-invalid", "stable signing configuration did not refuse shareProof")
    ordinary = captured("gradle", *init, ":app:tasks", "--all", "--no-daemon", "-q",
                        timeout=budget(300, "stable configuration check"), runner=lambda a, **k: subprocess.run(a, env=stable_env, **k))
    need(ordinary.returncode == 0 and "assembleDebug" in ordinary.stdout
         and "shareproof" not in ordinary.stdout.lower(),
         "product-artifact-isolation-invalid", "stable-owner configuration exposes a shareProof task")
    receipt["stableOwnerConfiguration"] = {"proofRefusedWithStableSigning": True,
                                           "noProofTaskWithoutOptIn": True, "keyAccessed": False}
    apk = variant_apk("shareProof")
    verify_apk_signer(apk, ephemeral_digest)
    receipt["ephemeralSigning"]["shareProofMatches"] = True
    root = manifest(apk)
    provider = registration(root)
    need(root.get("package") == PRODUCT and provider is not None
         and component_name(root, provider) == PRODUCT_PROVIDER
         and provider.get(NS+"exported") == "false"
         and provider.get(NS+"grantUriPermissions") == "false"
         and provider.get(NS+"process") is None
         and root.get(NS+"sharedUserId") is None,
         "provider-phases-missing", "shareProof provider/package contract")
    app = root.find("application")
    need(app is not None and app.get(NS+"debuggable") == "true"
         and app.get(NS+"process") is None,
         "provider-phases-missing", "shareProof debug main-process contract")
    controls = [node for node in app.findall("activity")
                if component_name(root, node) == PRODUCT_CONTROL]
    need(len(controls) == 1 and controls[0].get(NS+"exported") == "true"
         and controls[0].get(NS+"process") is None,
         "provider-phases-missing", "explicit product control missing or ambiguous")
    permission = controls[0].get(NS+"permission")
    declarations = [node for node in root.findall("permission")
                    if node.get(NS+"name") == permission]
    need(permission == PRODUCT_PERMISSION and len(declarations) == 1
         # apkanalyzer prints the compiled level as hex: 0x2 is exactly "signature".
         and declarations[0].get(NS+"protectionLevel") in ("signature", "0x2"),
         "provider-phases-missing", "product control signature permission missing")
    need(not any(component_name(normal_manifest, node) == PRODUCT_CONTROL
                 for node in normal_manifest.findall(".//activity"))
         and not any(node.get(NS+"name") == permission
                     for tag in ("permission", "uses-permission")
                     for node in normal_manifest.findall(tag)),
         "provider-phases-missing", "product control leaked into normal debug manifest")
    receipt["productSelection"] = {"variant": "shareProof", "providerRegistered": True,
                                   "explicitControl": PRODUCT_CONTROL,
                                   "signaturePermissionDeclared": True,
                                   "normalDebugManifestControlAbsent": True}
    proof_classes = defined_classes(apk)
    need(PRODUCT_CONTROL in proof_classes and PRODUCT_PROVIDER in proof_classes,
         "product-artifact-isolation-invalid", "proof entry point or provider class not defined")
    # Include any additional product-namespace classes present only in the
    # proof artifact, not just classes following the fixed proof naming rule.
    proof_only = {name for name in proof_classes - normal_classes
                  if name.startswith(PRODUCT + ".")}
    ordinary_artifact(normal_manifest, normal_classes, permission, proof_only)
    counts = {"debug": len(normal_classes)}
    for variant in ("release", "nonMinifiedRelease"):
        ordinary = variant_apk(variant)
        classes = defined_classes(ordinary)
        ordinary_artifact(manifest(ordinary), classes, permission, proof_only)
        counts[variant] = len(classes)
    # Compare actual debug/proof declarations and all defined provider/store
    # class-family disassemblies, not just class names or source filenames.
    source_equivalence(pathlib.Path("app/src").rglob("*"), source_product)
    equal_provider_manifest(normal_manifest, root)
    def read_code(artifact, name):
        return run("apkanalyzer", "dex", "code", "--class", name, str(artifact), timeout=180)
    compared = compare_provider_code(normal_classes, proof_classes,
                                     lambda name: read_code(normal_apk, name),
                                     lambda name: read_code(apk, name))
    receipt["productProviderEquivalence"] = {
        "mainSourcePathsOnly": True, "mergedProviderDeclarationEqual": True,
        "debugAndProofClassFamilyCount": compared, "classDisassembliesEqual": True}
    receipt["productArtifactIsolation"] = {
        "ordinaryVariants": counts, "proofClassCount": len(proof_classes),
        "proofOnlyProductClassCount": len(proof_only),
        "controlAndProviderDefinedInProof": True,
        "ordinaryManifestAndDefinedClassesChecked": True}
    return apk

def packages():
    result = {}
    for line in shell("pm", "list", "packages", "-U").splitlines():
        m = re.fullmatch(r"package:(\S+)\s+uid:(\d+)", line.strip())
        if m:
            result.setdefault(m[1], []).append(int(m[2]))
    return result
def uid(pkg):
    values = packages().get(pkg, [])
    need(len(values) == 1, "actor-mismatch", "package UID is absent or ambiguous")
    return values[0]
def android_user(s):
    if s.isdecimal():
        return int(s)
    m = re.fullmatch(r"u(\d+)_a(\d+)", s)
    return 100000 * int(m[1]) + 10000 + int(m[2]) if m else None
def process(pkg, wanted_uid, site, expected_pid=None):
    # Fixed call sites and aggregate matching-row evidence only; never publish ps output.
    observation = {"site": site, "actor": "publisher" if pkg in (P, PRODUCT) else "recipient",
                   "stage": "package-uid", "packageUidMatch": None,
                   "matchingRowCount": None, "rowsComplete": False,
                   "mainNameCount": None, "secondaryNameCount": None,
                   "otherSameUidCount": None, "allUidMatch": None,
                   "allMainNameMatch": None, "expectedPidProvided": expected_pid is not None,
                   "anyExpectedPidMatch": None, "allExpectedPidMatch": None}
    receipt.setdefault("processObservations", []).append(observation)
    receipt["lastProcessObservation"] = observation
    if site.startswith(("post-kill-", "command-post-kill-", "command-status-")):
        receipt["lastPostKillProcessObservation"] = observation
    observation["packageUidMatch"] = uid(pkg) == wanted_uid
    need(observation["packageUidMatch"], "actor-mismatch", "package UID changed")
    observation["stage"] = "ps-command"
    lines = shell("ps", "-A", "-o", "USER,PID,NAME").splitlines()
    observation["stage"] = "ps-header"
    need(lines and lines[0].split() == ["USER", "PID", "NAME"],
         "provider-phase-runner-unsupported", "ps header")
    rows = []
    def summarize_rows(complete):
        observation.update({
            "matchingRowCount": len(rows), "rowsComplete": complete,
            "mainNameCount": sum(name == pkg for _, _, name in rows),
            "secondaryNameCount": sum(name.startswith(pkg + ":") for _, _, name in rows),
            "otherSameUidCount": sum(actor_uid == wanted_uid and name != pkg
                                     and not name.startswith(pkg + ":")
                                     for actor_uid, _, name in rows),
            "allUidMatch": all(actor_uid == wanted_uid for actor_uid, _, _ in rows) if rows else None,
            "allMainNameMatch": all(name == pkg for _, _, name in rows) if rows else None,
            "anyExpectedPidMatch": any(pid == expected_pid for _, pid, _ in rows)
                                   if rows and expected_pid is not None else None,
            "allExpectedPidMatch": all(pid == expected_pid for _, pid, _ in rows)
                                   if rows and expected_pid is not None else None,
        })
    observation["stage"] = "ps-row-parse"
    for line in lines[1:]:
        cols = line.split()
        if len(cols) != 3 or not cols[1].isdigit():
            summarize_rows(False)
            fail("provider-phase-runner-unsupported", "unparseable process row")
        user, pid, name = cols
        actor_uid = android_user(user)
        if name == pkg or name.startswith(pkg + ":") or actor_uid == wanted_uid:
            rows.append((actor_uid, int(pid), name))
    summarize_rows(True)
    observation["stage"] = "uniqueness"
    if not rows:
        observation["stage"] = "absent"
        return None
    # Only the post-kill absence poll may observe an old-PID same-UID
    # non-package teardown row as still present, never as absence.
    if ((site in ("post-kill-wait-absent", "cancel-post-kill-wait-absent") and pkg == P
            or site in ("product-post-kill-wait-absent", "product-cold-mime-wait-absent",
                        "product-cancel-wait-absent") and pkg == PRODUCT) and expected_pid is not None
            and len(rows) == 1 and rows[0][0] == wanted_uid and rows[0][1] == expected_pid
            and rows[0][2] != pkg and not rows[0][2].startswith(pkg + ":")):
        observation["stage"] = "old-pid-teardown-present"
        receipt[{"post-kill-wait-absent": "postKillTeardownSamples",
                 "cancel-post-kill-wait-absent": "cancelPostKillTeardownSamples",
                 "product-post-kill-wait-absent": "productPostKillTeardownSamples",
                 "product-cold-mime-wait-absent": "productColdMimeTeardownSamples",
                 "product-cancel-wait-absent": "productCancelTeardownSamples"}[site]] += 1
        return rows[0][1]
    need(len(rows) == 1 and rows[0][0] == wanted_uid and rows[0][2] == pkg,
         "provider-phase-runner-unsupported", "not a unique main process")
    observation["stage"] = "unique"
    return rows[0][1]
def files(pkg):
    top = shell("run-as", pkg, "ls", "-1").splitlines()
    if "files" not in top:
        return set()
    return {f for f in shell("run-as", pkg, "ls", "-1", "files").splitlines()
            if f.endswith(".json")}
def mime_records():
    raw = shell("run-as", P, "cat", "files/mime-witness")
    need(len(raw) <= 16384, "mime-witness-invalid", "witness bound")
    rows = []
    for line in raw.splitlines():
        m = re.fullmatch(r"(full|anonymous) (live|other) ([0-9]+) ([1-9][0-9]*)", line)
        need(m is not None, "mime-witness-invalid", "malformed private witness")
        rows.append((m[1], m[2], int(m[3]), int(m[4])))
    need(bool(rows), "mime-witness-invalid", "no provider MIME observations")
    return rows

def mime_delta(before):
    after = mime_records()
    need(after[:len(before)] == before and len(after) > len(before),
         "mime-witness-invalid", "private witness missing or changed")
    return after[len(before):]

def slot(pkg, inv):
    name = NONCE + "-" + inv + ".json"
    actual = files(pkg)
    need(name not in actual, "stale-result", "invocation slot already exists")
    need(actual == expected[pkg], "duplicate-extra-result", "unexpected prior records")
    return name
def pairs(items):
    result = {}
    for k, v in items:
        if k in result:
            fail("malformed-result", "duplicate key")
        result[k] = v
    return result
def record(pkg, inv, phase, schema, name, seconds=30):
    def ready():
        actual = files(pkg)
        need(actual <= expected[pkg] | {name}, "duplicate-extra-result", "unexpected record")
        need(expected[pkg] <= actual, "stale-result", "prior record disappeared")
        return name in actual
    poll(ready, "missing-result", "invocation timed out", seconds)
    data = shell("run-as", pkg, "cat", "files/" + name)
    value = parse_record(data, inv, phase, schema)
    expected[pkg].add(name)
    return value
def parse_record(data, inv, phase, schema):
    try:
        value = json.loads(data, object_pairs_hook=pairs)
    except (ValueError, TypeError) as error:
        fail("malformed-result", "JSON: " + diagnostic_text(error))
    need(isinstance(value, dict), "malformed-result", "not an object")
    common = {"schemaVersion", "caseNonce", "invocationId", "phase", "api"}
    required = ({"publisherUid", "publisherPid", "verifiedCallerPackage", "outcome", "grantIssuedCount"}
                if schema == 1 else {"uid", "pid", "taskId", "activityInstanceId", "mime", "length",
                                     "sha256", "exceptionClass", "released", "ownerFinished"})
    need(set(value) == common | required and type(value["schemaVersion"]) is int
         and value["schemaVersion"] == schema and type(value["api"]) is int and value["api"] == API
         and value["caseNonce"] == NONCE and value["invocationId"] == inv and value["phase"] == phase,
         "malformed-result", "schema or invocation/phase/API mismatch")
    # Reject type confusion independently of phase-specific success predicates.
    if schema == 1:
        need(type(value["publisherUid"]) is int and value["publisherUid"] > 0
             and type(value["publisherPid"]) is int and value["publisherPid"] > 0
             and type(value["grantIssuedCount"]) is int and value["grantIssuedCount"] >= 0
             and (value["verifiedCallerPackage"] is None or isinstance(value["verifiedCallerPackage"], str))
             and isinstance(value["outcome"], str) and bool(value["outcome"]),
             "malformed-result", "publisher field types")
    else:
        need(type(value["uid"]) is int and value["uid"] > 0
             and type(value["pid"]) is int and value["pid"] > 0
             and type(value["taskId"]) is int and value["taskId"] >= 0
             and isinstance(value["activityInstanceId"], str) and bool(value["activityInstanceId"])
             and (value["mime"] is None or isinstance(value["mime"], str))
             and (value["length"] is None or (type(value["length"]) is int and value["length"] >= 0))
             and (value["sha256"] is None or (isinstance(value["sha256"], str)
                                             and re.fullmatch(r"[a-f0-9]{64}", value["sha256"])))
             and (value["exceptionClass"] is None or isinstance(value["exceptionClass"], str))
             and type(value["released"]) is bool and type(value["ownerFinished"]) is bool,
             "malformed-result", "recipient field types")
    return value
def recipient_actor(rr, wanted_uid, site):
    need(rr["uid"] == wanted_uid and process(R, wanted_uid, site, rr["pid"]) == rr["pid"],
         "actor-mismatch", "recipient UID/PID")
def command(phase, publisher=False, initial=False):
    inv = uuid.uuid4().hex
    rn = slot(R, inv)
    pn = slot(P, inv)
    args = ("--es", "caseNonce", NONCE, "--es", "invocationId", inv, "--es", "phase", phase)
    if initial:
        s = shell("am", "start", "-n", R + "/.RecipientActivity", *args)
        need("Error" not in s, "missing-result", "recipient start failed")
    else:
        s = shell("am", "broadcast", "-a", R + ".COMMAND", "-p", R, *args)
        need("Broadcast completed" in s, "missing-result", "command delivery failed")
    rr = record(R, inv, phase, 2, rn)
    pp = record(P, inv, phase, 1, pn) if publisher else None
    need(files(P) == expected[P] and files(R) == expected[R],
         "duplicate-extra-result", "unexpected publisher or recipient action")
    need(type(rr["uid"]) is int and type(rr["pid"]) is int and type(rr["taskId"]) is int
         and isinstance(rr["activityInstanceId"], str) and rr["activityInstanceId"]
         and rr["released"] is True and rr["ownerFinished"] is (phase in ("finish-owner", "deny", "finish-holder")),
         "malformed-result", "recipient field types")
    recipient_actor(rr, recipient_uid, "command-" + phase + "-recipient-record")
    if phase.startswith("publisher-reject-"):
        need(rr["exceptionClass"] == "PublisherCommandRejected"
             and all(rr[k] is None for k in ("mime", "length", "sha256")),
             "command-rejection-failed", "publisher did not explicitly reject")
    elif phase in ("stage-uncommitted", "cancel-uncommitted", "canceled-post-kill"):
        need(rr["exceptionClass"] == "SecurityException"
             and all(rr[k] is None for k in ("mime", "length", "sha256")),
             "provider-phase-grant-lost", "uncommitted query/read did not both deny")
    elif phase == "cold-ungranted":
        need(rr["exceptionClass"] == "SecurityException" and rr["length"] is None
             and rr["sha256"] is None
             and rr["mime"] == (None if API == 35 else "application/octet-stream"),
             "mime-witness-invalid", "cold ungranted MIME or actual query/read denial")
    elif phase in ("deny", "revoked-deny"):
        need(rr["exceptionClass"] == "SecurityException" and rr["length"] is None
             and rr["sha256"] is None, "provider-phase-grant-lost", "actual terminal read did not deny")
    elif phase not in ("status", "caller-control", "holder", "finish-owner", "finish-holder", "revoke", "finish-revoked", "finish-canceled"):
        need(rr["exceptionClass"] is None and rr["mime"] == "application/octet-stream"
             and type(rr["length"]) is int and rr["length"] == len(PAYLOAD)
             and rr["sha256"] == hashlib.sha256(PAYLOAD).hexdigest(),
             "provider-phase-grant-lost", "recipient type/read/digest failed")
    else:
        need(all(rr[k] is None for k in ("mime", "length", "sha256", "exceptionClass")),
             "malformed-result", "status-only recipient read")
    if publisher:
        need(type(pp["publisherUid"]) is int and type(pp["publisherPid"]) is int
             and pp["publisherUid"] == publisher_uid and process(P, publisher_uid, "command-" + phase + "-publisher-record", pp["publisherPid"]) == pp["publisherPid"]
             and pp["verifiedCallerPackage"] == R
             and pp["outcome"] == ({"caller-control": "caller-rejected", "revoke": "revoked",
                                    "stage-uncommitted": "staged-uncommitted",
                                    "cancel-uncommitted": "canceled-uncommitted",
                                    "canceled-post-kill": "canceled-reconstructed"}.get(phase, "ok"))
             and type(pp["grantIssuedCount"]) is int and pp["grantIssuedCount"] ==
                 (0 if phase in ("stage-uncommitted", "cancel-uncommitted", "canceled-post-kill") else 1),
             "actor-mismatch", "publisher identity/status/grant count")
    receipt["observations"].append({"recipient": rr, "publisher": pp})
    return rr, pp

def product_positive_record(rr, phase):
    need(rr["released"] is True and rr["ownerFinished"] is False
         and rr["exceptionClass"] is None,
         "provider-phase-grant-lost", "product positive phase failed")
    if phase == "status":
        need(all(rr[k] is None for k in ("mime", "length", "sha256")),
             "provider-phase-grant-lost", "product status returned read data")
    else:
        need(phase in ("grant", "reread", "post-kill") and rr["mime"] == "image/png"
             and rr["length"] == 69
             and rr["sha256"] == "4258699ba0181027db1c32e7d9360339ccf87658015a24cd1424a0a5bd1b329c",
             "provider-phase-grant-lost", "product recipient type/read/digest failed")

def product_positive_controls():
    good = {"released": True, "ownerFinished": False, "exceptionClass": None,
            "mime": "image/png", "length": 69,
            "sha256": "4258699ba0181027db1c32e7d9360339ccf87658015a24cd1424a0a5bd1b329c"}
    status = dict(good, mime=None, length=None, sha256=None)
    for phase in ("grant", "reread", "post-kill"):
        product_positive_record(good, phase)
    product_positive_record(status, "status")
    for value, phase in ((dict(good, released=False), "reread"),
                         (dict(good, ownerFinished=True), "post-kill"),
                         (dict(good, length=68), "reread"),
                         (dict(good, exceptionClass="SecurityException"), "post-kill"),
                         (good, "status"), (status, "reread")):
        try:
            product_positive_record(value, phase)
        except Failed as error:
            need(str(error).startswith("provider-phase-grant-lost:"),
                 "provider-phase-grant-lost", "product positive control wrong failure")
        else:
            fail("provider-phase-grant-lost", "product positive negative control accepted")

def product_direct_denial_record(rr):
    need(rr["released"] is True and rr["ownerFinished"] is False
         and rr["exceptionClass"] == "SecurityException"
         and all(rr[k] is None for k in ("mime", "length", "sha256")),
         "provider-phase-grant-lost", "product direct denials failed")

def product_direct_denial_controls():
    good = {"released": True, "ownerFinished": False, "exceptionClass": "SecurityException",
            "mime": None, "length": None, "sha256": None}
    product_direct_denial_record(good)
    for value in (dict(good, released=False), dict(good, ownerFinished=True),
                  dict(good, exceptionClass=None), dict(good, exceptionClass="UnexpectedDirectDenialOutcome"),
                  dict(good, mime="image/png"), dict(good, length=69), dict(good, sha256="unexpected")):
        try:
            product_direct_denial_record(value)
        except Failed as error:
            need(str(error).startswith("provider-phase-grant-lost:"),
                 "provider-phase-grant-lost", "product direct denial control wrong failure")
        else:
            fail("provider-phase-grant-lost", "product direct denial negative control accepted")

def product_revoke_record(rr, phase):
    need(phase in ("revoke", "revoked-deny", "finish-revoked")
         and rr["released"] is True and rr["ownerFinished"] is False
         and all(rr[k] is None for k in ("mime", "length", "sha256"))
         and rr["exceptionClass"] == ("SecurityException" if phase == "revoked-deny" else None),
         "provider-phase-grant-lost", "product revoke phase failed")

def product_revoke_controls():
    ok = {"released": True, "ownerFinished": False, "mime": None,
          "length": None, "sha256": None, "exceptionClass": None}
    denied = dict(ok, exceptionClass="SecurityException")
    for value, phase in ((ok, "revoke"), (denied, "revoked-deny"), (ok, "finish-revoked")):
        product_revoke_record(value, phase)
    for value, phase in ((ok, "revoked-deny"), (denied, "revoke"),
                         (dict(denied, ownerFinished=True), "revoked-deny"),
                         (dict(denied, released=False), "revoked-deny"),
                         (dict(denied, mime="image/png"), "revoked-deny"),
                         (dict(denied, exceptionClass="UnexpectedReadOutcome"), "revoked-deny"),
                         (ok, "status")):
        try:
            product_revoke_record(value, phase)
        except Failed as error:
            need(str(error).startswith("provider-phase-grant-lost:"),
                 "provider-phase-grant-lost", "product revoke control wrong failure")
        else:
            fail("provider-phase-grant-lost", "product revoke negative control accepted")

def product_command_phase_controls():
    # Exercise the actual host dispatcher guard even in fixture-only mode.
    for phase in ("reread", "post-kill", "status", "holder", "finish-owner", "deny",
                  "ungranted-mime", "finish-holder", "revoke", "revoked-deny",
                  "finish-revoked", "direct-denials"):
        validate_product_command_phase(phase)
    for phase in ("grant", "product-grant", "stage-uncommitted", "unknown", "", None):
        try:
            validate_product_command_phase(phase)
        except Failed as error:
            need(str(error).startswith("provider-phases-missing:"),
                 "provider-phases-missing", "product command guard wrong failure")
        else:
            fail("provider-phases-missing", "unsupported product command accepted")

def validate_product_command_phase(phase):
    need(phase in ("reread", "post-kill", "status", "holder", "finish-owner", "deny",
                   "finish-holder", "revoke", "revoked-deny", "finish-revoked",
                   "direct-denials", "ungranted-mime"),
         "provider-phases-missing", "unsupported product command")

def product_ungranted_mime_record(rr, api):
    need(rr["released"] is True and rr["ownerFinished"] is True
         and rr["exceptionClass"] is None
         and rr["mime"] == ("image/png" if api <= 33 else None)
         and all(rr[k] is None for k in ("length", "sha256")),
         "provider-phase-grant-lost", "product ungranted MIME outcome")

def product_ungranted_mime_controls():
    legacy = {"released": True, "ownerFinished": True, "exceptionClass": None,
              "mime": "image/png", "length": None, "sha256": None}
    anonymous = dict(legacy, mime=None)
    product_ungranted_mime_record(legacy, 29)
    product_ungranted_mime_record(legacy, 33)
    product_ungranted_mime_record(anonymous, 35)
    for value, api in ((anonymous, 29), (legacy, 35),
                       (dict(anonymous, ownerFinished=False), 35),
                       (dict(legacy, released=False), 33),
                       (dict(anonymous, exceptionClass="UnexpectedMimeOutcome"), 35),
                       (dict(legacy, length=69), 29),
                       (dict(anonymous, sha256="unexpected"), 35)):
        try:
            product_ungranted_mime_record(value, api)
        except Failed as error:
            need(str(error).startswith("provider-phase-grant-lost:"),
                 "provider-phase-grant-lost", "product MIME control wrong failure")
        else:
            fail("provider-phase-grant-lost", "product MIME negative control accepted")

def product_terminal_record(rr, phase):
    need(phase in ("holder", "finish-owner", "deny", "finish-holder")
         and rr["released"] is True
         and rr["ownerFinished"] is (phase != "holder")
         and all(rr[k] is None for k in ("mime", "length", "sha256"))
         and rr["exceptionClass"] == ("SecurityException" if phase == "deny" else None),
         "provider-phase-grant-lost", "product terminal phase failed")

def product_terminal_controls():
    holder = {"released": True, "ownerFinished": False, "mime": None,
              "length": None, "sha256": None, "exceptionClass": None}
    finished = dict(holder, ownerFinished=True)
    denied = dict(finished, exceptionClass="SecurityException")
    for value, phase in ((holder, "holder"), (finished, "finish-owner"),
                         (denied, "deny"), (finished, "finish-holder")):
        product_terminal_record(value, phase)
    for value, phase in ((holder, "finish-owner"), (finished, "holder"),
                         (finished, "deny"), (denied, "finish-holder"),
                         (dict(denied, exceptionClass="UnexpectedQueryOutcome"), "deny"),
                         (dict(denied, released=False), "deny"),
                         (dict(denied, length=1), "deny"),
                         (dict(denied, mime="image/png"), "deny"),
                         (finished, "status")):
        try:
            product_terminal_record(value, phase)
        except Failed as error:
            need(str(error).startswith("provider-phase-grant-lost:"),
                 "provider-phase-grant-lost", "product terminal control wrong failure")
        else:
            fail("provider-phase-grant-lost", "product terminal negative control accepted")

def canonical_product_uri(uri):
    # Shape alone is not randomness or authorization. The future product phase
    # must join the actual returned URI and the sole framework-owned grant.
    m = re.fullmatch(r"content://nl\.atlas\.gallery\.share/v1/([A-Za-z0-9_-]{22})", uri)
    need(m is not None, "provider-phase-grant-lost", "noncanonical product grant")
    token = base64.urlsafe_b64decode(m[1] + "==")
    need(len(token) == 16 and base64.urlsafe_b64encode(token).decode("ascii").rstrip("=") == m[1],
         "provider-phase-grant-lost", "noncanonical product token encoding")
    return uri

def product_grant_entry(entry):
    # Match the entire framework entry, not a URI substring or a prefix grant.
    m = re.fullmatch(r"\s*UriPermission\{[^\s{}]+ (content://[^\s{}]+) \[user 0\]\}\s*", entry)
    need(m is not None, "provider-phase-grant-lost", "invalid product grant entry")
    return canonical_product_uri(m[1])

def product_grant_controls():
    prefix = "content://" + AUTH + "/v1/"
    # Deterministic parser control only, not a token issuance or entropy test.
    good = prefix + "AAAAAAAAAAAAAAAAAAAAAA"
    entry = lambda uri: "UriPermission{a1b2 " + uri + " [user 0]}"
    need(product_grant_entry(entry(good)) == good,
         "provider-phase-grant-lost", "canonical product grant control")
    bad = [entry(good + "?x=1"), entry(good + "#x"), entry(good + "/"),
           entry(good + "="), entry(prefix + "AAAAAAAAAAAAAAAAAAAAAB"),
           entry(prefix + "%41" + "A" * 21), entry(prefix + "A" * 21),
           entry(good.replace(AUTH, AUTH + ".other")),
           entry(good).replace("[user 0]", "[user 1]"),
           entry(good).replace("[user 0]", "[user 0] [prefix]"),
           entry(good) + " " + entry(good)]
    for value in bad:
        try:
            product_grant_entry(value)
        except Failed as error:
            need(str(error).startswith("provider-phase-grant-lost:"),
                 "provider-phase-grant-lost", "product grant negative control wrong failure")
        else:
            fail("provider-phase-grant-lost", "product grant negative control accepted")

def product_witness_matches(uri, nonce, inv, witness):
    digest = hashlib.sha256((nonce + ":" + inv + ":" + uri).encode("utf-8")).hexdigest()
    need(re.fullmatch(r"[a-f0-9]{64}", witness) is not None and witness == digest,
         "provider-phase-grant-lost", "returned product URI differs from framework grant")

def product_witness_controls():
    uri = "content://" + AUTH + "/v1/AAAAAAAAAAAAAAAAAAAAAA"
    other = "content://" + AUTH + "/v1/BAAAAAAAAAAAAAAAAAAAAA"
    n, i = "a" * 32, "b" * 32
    witness = hashlib.sha256((n + ":" + i + ":" + uri).encode("utf-8")).hexdigest()
    product_witness_matches(uri, n, i, witness)
    for args in ((other, n, i, witness), (uri, "c" * 32, i, witness),
                 (uri, n, "c" * 32, witness), (uri, n, i, "")):
        try:
            product_witness_matches(*args)
        except Failed as error:
            need(str(error).startswith("provider-phase-grant-lost:"),
                 "provider-phase-grant-lost", "witness negative control wrong failure")
        else:
            fail("provider-phase-grant-lost", "witness negative control accepted")

def fixture_revoke_scope(dump, uid):
    # Resource-wide revoke includes Activity owners and descendant grants.
    # This job-owned fixture authority must have exactly the one expected grant.
    need("ACTIVITY MANAGER URI PERMISSIONS" in dump, "provider-phase-runner-unsupported",
         "permissions header missing")
    current_uid = None
    scoped = []
    for line in dump.splitlines():
        stripped = line.strip()
        if stripped.startswith("* UID"):
            m = re.fullmatch(r"\* UID (\d+) holds:", stripped)
            need(m is not None, "provider-phase-runner-unsupported", "malformed grant UID header")
            current_uid = int(m[1])
        elif stripped.startswith("UriPermission") or "UriPermission{" in stripped:
            m = re.fullmatch(r"UriPermission\{[^\s{}]+ (content://[^\s{}]+) \[user (\d+)\]( \[prefix\])?\}", stripped)
            need(m is not None and current_uid is not None,
                 "provider-phase-runner-unsupported", "malformed or unscoped URI grant entry")
            authority = re.split(r"[/ ?#]", m[1][len("content://"):], maxsplit=1)[0]
            if authority == A:
                scoped.append((current_uid, m[1], int(m[2]), m[3] is not None))
        elif "content://" + A in stripped:
            fail("provider-phase-runner-unsupported", "unrecognized fixture authority grant row")
    need(scoped == [(uid, URI, 0, False)], "provider-phase-grant-lost",
         "fixture revoke authority not isolated: expected one exact non-prefix recipient grant; "
         + "observed authority entries=" + str(len(scoped))
         + ", expected exact recipient entries=" + str(scoped.count((uid, URI, 0, False))))
    # Return only the neutral witness; raw grant entries stay in host memory.
    return {"authorityEntryCount": len(scoped), "soleExactRecipientGrant": True}

def fixture_revoke_scope_controls():
    header = "ACTIVITY MANAGER URI PERMISSIONS\n"
    block = lambda uid, *rows: "  * UID " + str(uid) + " holds:\n" + "\n".join(rows) + "\n"
    entry = lambda uri, suffix="": "    UriPermission{a1b2 " + uri + " [user 0]" + suffix + "}"
    good = block(10123, entry(URI))
    unrelated = block(10124, entry("content://other.example/probe"))
    need(fixture_revoke_scope(header + unrelated + good, 10123)
         == {"authorityEntryCount": 1, "soleExactRecipientGrant": True},
         "record-control-failed", "fixture revoke isolation positive control")
    for dump, expected_code in (
            (header + block(10124, entry(URI)), "provider-phase-grant-lost"),
            (header + good + block(10124, entry(URI)), "provider-phase-grant-lost"),
            (header + good + block(10124, entry(URI + "/child")), "provider-phase-grant-lost"),
            (header + good + block(10124, entry(URI, " [prefix]")), "provider-phase-grant-lost"),
            (header + block(10123, entry(URI).replace("[user 0]", "[user 1]")), "provider-phase-grant-lost"),
            (header + good + block(10123, entry(URI).replace("[user 0]", "[user ?]")), "provider-phase-runner-unsupported"),
            (header + entry(URI) + "\n", "provider-phase-runner-unsupported"),
            (header + good + "  * UID invalid holds:\n" + entry(URI), "provider-phase-runner-unsupported"),
            (header + good + "    unknown " + URI, "provider-phase-runner-unsupported")):
        try:
            fixture_revoke_scope(dump, 10123)
        except Failed as error:
            need(str(error).startswith(expected_code + ":"), "record-control-failed",
                 "fixture revoke isolation control wrong failure: " + str(error))
        else:
            fail("record-control-failed", "fixture revoke isolation negative control accepted")

def grant(rr, publisher=P, product_mode=False, fixture_revoke_isolation=False):
    dump = shell("dumpsys", "activity", "permissions")
    if fixture_revoke_isolation:
        need(not product_mode and publisher == P, "provider-phase-runner-unsupported", "fixture revoke scope used outside fixture")
        receipt["fixtureRevokeScope"] = fixture_revoke_scope(dump, recipient_uid)
    need("ACTIVITY MANAGER URI PERMISSIONS" in dump, "provider-phase-runner-unsupported",
         "permissions header missing")
    blocks = re.split(r"(?m)^\s*\* UID (\d+) holds:\s*$", dump)
    matching = [blocks[i+1] for i in range(1, len(blocks), 2) if int(blocks[i]) == recipient_uid]
    need(len(matching) == 1, "provider-phase-grant-lost", "recipient grant absent or ambiguous")
    block = matching[0]
    entries = re.findall(r"(?m)^\s*UriPermission\{[^\n]+\}\s*$", block)
    need(len(entries) == 1, "provider-phase-grant-lost", "not one exact URI grant")
    if product_mode:
        product_grant_entry(entries[0])
    else:
        need(URI + " [user 0]" in entries[0] and "[prefix]" not in entries[0],
             "provider-phase-grant-lost", "not one exact URI grant")
    modes = re.findall(r"mode=0x([0-9a-f]+) owned=0x([0-9a-f]+) global=0x([0-9a-f]+) persistable=0x([0-9a-f]+) persisted=0x([0-9a-f]+)", block)
    need(modes == [("1", "1", "0", "0", "0")] and "writeOwners:" not in block
         and "sourcePkg=" + publisher + " targetPkg=" + R in block,
         "provider-phase-runner-unsupported", "grant mode or source/target")
    owners = re.findall(r"(?m)^\s*\* (ActivityRecord\{[^\n]+\})\s*$", block)
    need(len(owners) == 1 and R + "/.RecipientActivity" in owners[0]
         and re.search(r"\bt" + str(rr["taskId"]) + r"\b", owners[0]),
         "recipient-grant-owner-lost", "grant owner missing or ambiguous")
    activity_dump = shell("dumpsys", "activity", "activities")
    need(owners[0] in activity_dump, "recipient-grant-owner-lost", "owner ActivityRecord missing")
    # Raw URI, grant and owner identity remain in process memory; never serialize them.
    return (entries[0].strip(), owners[0])
def holder_state(first, owner, require_removed=False):
    need(process(R, recipient_uid, "terminal-holder-after-finish" if require_removed else
                 "terminal-holder-before-finish", first["pid"]) == first["pid"],
         "recipient-died-with-provider", "terminal PID changed")
    dump = shell("dumpsys", "activity", "activities")
    # Match the resumed ActivityRecord, not just a history row or a window title.
    resumed = set(re.findall(r"(?m)^\s*(?:mResumedActivity|topResumedActivity|ResumedActivity):?\s*[=:]?\s*(ActivityRecord\{[^\n]+\})\s*$", dump))
    records = {x for x in resumed if R + "/.RecipientActivity$HolderActivity" in x
               and re.search(r"\bt" + str(first["taskId"]) + r"\b", x)}
    if not records:
        return None
    need(len(records) == 1, "provider-phase-runner-unsupported", "ambiguous resumed holder")
    record = next(iter(records))
    need(record != owner, "recipient-grant-owner-lost", "holder equals grant owner")
    if require_removed and owner in dump:
        return None
    state = shell("am", "get-uid-state", str(recipient_uid))
    # AOSP prints the numeric process state, sometimes with a symbolic suffix.
    m = re.fullmatch(r"(\d+)(?:\s*\([^)]*\))?", state)
    if state in ("TOP", "PROCESS_STATE_TOP"):
        top = True
    else:
        need(m is not None, "provider-phase-runner-unsupported", "unparseable recipient UID state")
        top = int(m[1]) == 2
    return record if top else None

def no_grant():
    dump = shell("dumpsys", "activity", "permissions")
    need("ACTIVITY MANAGER URI PERMISSIONS" in dump, "provider-phase-runner-unsupported",
         "permissions header missing")
    blocks = re.split(r"(?m)^\s*\* UID (\d+) holds:\s*$", dump)
    matching = [blocks[i+1] for i in range(1, len(blocks), 2) if int(blocks[i]) == recipient_uid]
    need(len(matching) <= 1, "provider-phase-runner-unsupported", "ambiguous recipient grant dump")
    return not matching

def revoke_activity_observation(dump, owner):
    lines = re.findall(r"(?m)^\s*(?:mResumedActivity|topResumedActivity|ResumedActivity):?\s*[=:]?\s*(ActivityRecord\{[^\n]+\})\s*$", dump)
    return {"ownerPresent": owner in dump, "ownerResumed": owner in set(lines),
            "resumedLineCount": len(lines), "distinctResumedCount": len(set(lines))}

def revoke_uid_observation(state):
    m = re.fullmatch(r"(\d+)(?:\s*\([^)]*\))?", state)
    need(state in ("TOP", "PROCESS_STATE_TOP") or m is not None,
         "provider-phase-runner-unsupported", "unparseable revoke UID state")
    return {"uidTop": state in ("TOP", "PROCESS_STATE_TOP") or int(m[1]) == 2,
            "uidState": state if m is None else int(m[1])}

def revoke_predicate(sample):
    return sample["ownerResumed"] and sample["uidTop"] and sample["noRecipientGrant"]

def revoke_observation_controls():
    owner = "ActivityRecord{synthetic-original t7}"
    other = "ActivityRecord{synthetic-other t8}"
    present = "history " + owner + "\n"
    for resumed, top, absent in ((True, True, True), (False, True, True),
                                 (True, False, True), (True, True, False),
                                 (False, False, False)):
        record = owner if resumed else other
        sample = revoke_activity_observation(present + "mResumedActivity: " + record + "\n"
                                             + "topResumedActivity=" + record + "\n", owner)
        sample.update(revoke_uid_observation("2 (TOP)" if top else "5"))
        sample["noRecipientGrant"] = absent
        need(sample == {"ownerPresent": True, "ownerResumed": resumed,
                        "resumedLineCount": 2, "distinctResumedCount": 1,
                        "uidTop": top, "uidState": 2 if top else 5,
                        "noRecipientGrant": absent}
             and revoke_predicate(sample) == (resumed and top and absent),
             "record-control-failed", "revoke observation predicate control")
    missing = revoke_activity_observation("history " + other, owner)
    need(not missing["ownerPresent"] and not missing["ownerResumed"]
         and missing["resumedLineCount"] == 0
         and revoke_uid_observation("TOP")["uidTop"]
         and revoke_uid_observation("PROCESS_STATE_TOP")["uidTop"],
         "record-control-failed", "revoke missing-owner or symbolic TOP control")
    try:
        revoke_uid_observation("invalid")
    except Failed as error:
        need(str(error) == "provider-phase-runner-unsupported: unparseable revoke UID state",
             "record-control-failed", "revoke UID parse failure changed")
    else:
        fail("record-control-failed", "invalid revoke UID state accepted")

def same_owner(first, later):
    need(all(first[k] == later[k] for k in ("uid", "pid", "taskId", "activityInstanceId")),
         "recipient-grant-owner-lost", "recipient owner changed")
def readiness(pid, pkg=P, actor_uid=None, provider_class=None):
    actor_uid = publisher_uid if actor_uid is None else actor_uid
    provider_class = P + ".FixtureProvider" if provider_class is None else provider_class
    need(provider_class.startswith(pkg + "."), "provider-phase-runner-unsupported", "provider class/package mismatch")
    component = re.escape(pkg) + r"/(?:" + re.escape(provider_class[len(pkg):]) + "|" + re.escape(provider_class) + ")"
    dump = shell("dumpsys", "activity", "providers")
    need("ACTIVITY MANAGER CONTENT PROVIDERS" in dump,
         "provider-phase-runner-unsupported", "provider dump header")
    matches = re.findall(r"(?m)^  \* ContentProviderRecord\{[^\n]*" + component +
                         r"[^\n]*\}\s*\n((?:    [^\n]*\n?)*)", dump)
    # A provider may be displayed in more than one map; require consistent unique block.
    matches = list(set(matches))
    need(len(matches) == 1 and re.search(r"\bproc=ProcessRecord\{[^}]*\b" + str(pid)
         + ":" + re.escape(pkg) + r"/", matches[0]),
         "provider-phase-runner-unsupported", "provider record/identity unsupported")
    block = matches[0]
    connections = [l.strip() for l in block.splitlines() if l.strip().startswith("->")]
    if "Connections:" in block and not connections:
        fail("provider-phase-runner-unsupported", "unparseable provider connection list")
    no_connection = not any(R in line for line in connections)
    dump = shell("dumpsys", "activity", "processes")
    pattern = (r"(?m)^  \*APP\* UID " + str(actor_uid) + r" ProcessRecord\{[^}]*\b"
               + str(pid) + ":" + re.escape(pkg) + r"/[^}]*\}\s*\n((?:    [^\n]*\n?)*)")
    blocks = re.findall(pattern, dump)
    need(len(blocks) == 1, "provider-phase-runner-unsupported", "process block unsupported")
    adjs = re.findall(r"(?m)^\s*oom(?: adj)?: max=-?\d+ curRaw=-?\d+ setRaw=-?\d+ cur=-?\d+ set=(-?\d+)\s*$", blocks[0])
    need(len(adjs) == 1, "provider-phase-runner-unsupported", "OOM adjustment unsupported")
    adj = int(adjs[0])
    return {"noRecipientConnection": no_connection, "publisherSetAdj": adj,
            "killEligible": no_connection and adj >= 500}

try:
    diagnostic_controls()
    devices = [l.split() for l in run("adb", "devices").splitlines()[1:] if l.strip()]
    need(len(devices) == 1 and len(devices[0]) == 2 and devices[0][0].startswith("emulator-")
         and devices[0][1] == "device", "provider-phase-runner-unsupported", "not one live emulator")
    serial = devices[0][0]
    need(shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == str(API),
         "provider-phase-runner-unsupported", "image/API mismatch")
    receipt["image"] = shell("getprop", "ro.build.fingerprint")
    mark("fixture-prerequisite")
    receipt["bootId"] = shell("cat", "/proc/sys/kernel/random/boot_id")
    normal_apk = pathlib.Path("app/build/outputs/apk/debug/app-debug.apk")
    signing_controls()
    ephemeral_digest = ephemeral_certificate()
    verify_apk_signer(normal_apk, ephemeral_digest)
    for module in ("publisher", "recipient"):
        verify_apk_signer(BASE / module / "build/outputs/apk/debug" / (module + "-debug.apk"),
                          ephemeral_digest)
    receipt["ephemeralSigning"] = {"freshDebugStore": True, "normalDebugMatches": True,
                                   "publisherMatches": True, "recipientMatches": True}
    app_manifest = manifest(normal_apk)
    registration_controls()
    artifact_isolation_controls()
    equivalence_controls()
    product_grant_controls()
    revoke_observation_controls()
    fixture_revoke_scope_controls()
    receipt["fixtureRevokeScopeControls"] = "passed"
    receipt["revokeObservationControls"] = "passed"
    product_witness_controls()
    product_positive_controls()
    product_terminal_controls()
    product_revoke_controls()
    product_direct_denial_controls()
    product_ungranted_mime_controls()
    product_command_phase_controls()
    receipt["productCommandPhaseControls"] = "passed"
    receipt["productDirectDenialRecordControls"] = "passed"
    receipt["productPositiveRecordControls"] = "passed"
    receipt["productTerminalRecordControls"] = "passed"
    receipt["productGrantParserControls"] = {"canonicalAccepted": True, "noncanonicalRejected": True, "invocationWitnessControlsPassed": True}
    normal_classes = defined_classes(normal_apk)
    product_permission_controls()
    product_recipient_permission(manifest(BASE / "recipient/build/outputs/apk/debug/recipient-debug.apk"))
    receipt["productRecipientPermission"] = {"fixedPermissionRequested": True, "manifestControlsPassed": True}
    ordinary_artifact(app_manifest, normal_classes, PRODUCT_PERMISSION)
    receipt["normalDebugArtifactIsolation"] = {"definedClassCount": len(normal_classes),
                                                "fixedProofClassesAndManifestAbsent": True}
    need(app_manifest.get("package") == PRODUCT, "provider-detection-invalid", "unexpected debug APK package")
    product = registration(app_manifest)
    source_product = []
    for path in pathlib.Path("app/src").rglob("AndroidManifest.xml"):
        try:
            source = ET.parse(path).getroot()
        except (OSError, ET.ParseError) as error:
            fail("provider-detection-invalid", "source manifest unreadable: " + str(error))
        if registration(source, source=True) is not None:
            source_product.append(path)
    need(bool(source_product) == (product is not None),
         "provider-detection-invalid", "source authority inconsistent with debug APK")
    if product is not None:
        need(component_name(app_manifest, product) == PRODUCT_PROVIDER,
             "provider-detection-invalid", "unexpected registered product provider")
    need(not any(component_name(app_manifest, node) == PRODUCT_CONTROL
                 for node in app_manifest.findall(".//activity")),
         "provider-phases-missing", "product control present in normal debug manifest")
    receipt["providerRegistration"] = "verified-present" if product is not None else "verified-absent"
    receipt["scope"] = "fixture-only" if product is None else "fixture-prerequisite-and-product-required"
    need(not any(pkg in packages() for pkg in (P, R)),
         "provider-phase-runner-unsupported", "fixture package already installed")
    for module, pkg in (("publisher", P), ("recipient", R)):
        apk = BASE / module / "build/outputs/apk/debug" / (module + "-debug.apk")
        root = manifest(apk)
        need(root.get("package") == pkg and root.get(NS+"sharedUserId") is None
             and all(node.get(NS+"process") is None for node in root.iter()),
             "provider-phase-runner-unsupported", "manifest process/package isolation")
        need("Success" in adb("install", str(apk), timeout=120),
             "provider-phase-runner-unsupported", "fixture install")
        installed.append(pkg)
    publisher_uid, recipient_uid = uid(P), uid(R)
    need(publisher_uid != recipient_uid, "actor-mismatch", "publisher and recipient same UID")
    first, pub = command("grant", publisher=True, initial=True)
    old = pub["publisherPid"]
    snapshot = grant(first)
    reread, _ = command("reread")
    same_owner(first, reread)
    need(grant(reread) == snapshot, "provider-phase-grant-lost", "grant changed after reread")
    # Real ordered broadcast rejection, not a timeout or absence-only assertion.
    rejection = {}
    def rejected_command(label, nonce, inv, phase, extra=()):
        before = {pkg: files(pkg) for pkg in (P, R)}
        need(before == expected, "duplicate-extra-result", "pre-command ledger")
        reply = shell("am", "broadcast", "-a", R + ".COMMAND", "-p", R,
                      "--es", "caseNonce", nonce, "--es", "invocationId", inv,
                      "--es", "phase", phase, *extra)
        need(re.findall(r"(?m)^Broadcast completed: result=(-?\d+)\s*$", reply) == ["41"],
             "command-rejection-failed", label + " no explicit recipient rejection")
        need(all(files(pkg) == before[pkg] for pkg in (P, R)),
             "command-rejection-failed", label + " record side effect")
        recipient_actor(reread, recipient_uid, "recipient-rejected-command")
        need(grant(reread) == snapshot, "provider-phase-grant-lost", label + " grant changed")
        rejection[label] = "recipient-command-rejected"
    rejected_command("unknownPhase", NONCE, uuid.uuid4().hex, "invalid")
    rejected_command("wrongCase", uuid.uuid4().hex, uuid.uuid4().hex, "reread")
    rejected_command("malformedInvocation", NONCE, "invalid", "reread")
    rejected_command("extraArgument", NONCE, uuid.uuid4().hex, "reread",
                     ("--es", "unexpected", "fixed"))
    rejected_command("replayedInvocation", NONCE, reread["invocationId"], "reread")
    after_rejection, _ = command("reread")
    same_owner(first, after_rejection)
    need(grant(after_rejection) == snapshot, "provider-phase-grant-lost", "post-rejection grant changed")
    receipt["recipientCommandRejection"] = rejection
    # The real authorized recipient invokes the publisher with intentionally invalid
    # fixed commands; each must return an explicit rejection without new records/grants.
    publisher_rejections = {}
    for phase in ("publisher-reject-phase", "publisher-reject-extra",
                  "publisher-reject-invocation", "publisher-reject-replay",
                  "publisher-reject-second-grant"):
        rejected, _ = command(phase)
        same_owner(first, rejected)
        need(grant(rejected) == snapshot, "provider-phase-grant-lost", "publisher rejection changed grant")
        need(process(P, publisher_uid, "publisher-rejection-live", old) == old,
             "actor-mismatch", "publisher process changed during rejection")
        publisher_rejections[phase] = "publisher-command-rejected"
    # A status-only join rechecks the persisted count after attempted replay/regrant.
    checked, count = command("status", publisher=True)
    same_owner(first, checked)
    need(count["grantIssuedCount"] == 1 and count["publisherPid"] == old
         and grant(checked) == snapshot, "provider-phase-grant-lost", "publisher rejection changed count or grant")
    confirmed, _ = command("reread")
    same_owner(first, confirmed)
    need(grant(confirmed) == snapshot, "provider-phase-grant-lost", "publisher rejection changed positive read")
    receipt["publisherCommandRejection"] = publisher_rejections
    # The authorized recipient requests a fixed nested self-call. The same-signed
    # publisher is not the authorized calling package. The outer joined record
    # is allowed only after explicit caller rejection; any inner record fails the ledger.
    caller_check, caller_pub = command("caller-control", publisher=True)
    same_owner(first, caller_check)
    need(caller_pub["publisherPid"] == old and grant(caller_check) == snapshot,
         "command-rejection-failed", "wrong caller changed publisher or grant")
    caller_status, caller_count = command("status", publisher=True)
    same_owner(first, caller_status)
    need(caller_count["publisherPid"] == old and caller_count["grantIssuedCount"] == 1
         and grant(caller_status) == snapshot, "command-rejection-failed", "wrong caller changed count or grant")
    caller_read, _ = command("reread")
    same_owner(first, caller_read)
    need(grant(caller_read) == snapshot, "command-rejection-failed", "wrong caller changed positive read")
    receipt["publisherCallerRejection"] = {"sameSignatureWrongPackage": "caller-rejected",
                                           "grantUnchanged": True, "grantCount": 1}
    # Shell is a distinct actor; require the framework's signature-permission
    # denial, not merely an Activity cancellation or a missing output record.
    need(shell("id", "-u") == "2000" and 2000 not in (publisher_uid, recipient_uid),
         "actor-mismatch", "shell UID is not distinct")
    shell_inv = uuid.uuid4().hex
    slot(P, shell_inv)
    slot(R, shell_inv)
    attempt = captured("adb", "-s", serial, "shell", "am", "start", "-W", "-n", P + "/.FixtureActivity",
                       "--es", "caseNonce", NONCE, "--es", "invocationId", shell_inv,
                       "--es", "phase", "status", reason="shell permission control unavailable")
    # am can report an Android exception with or without a nonzero exit status.
    # Require the actual denial to name the component, UID and signature permission.
    denial = attempt.stdout + "\n" + attempt.stderr
    need(any("Permission Denial" in line and "uid=2000" in line
             and (P + "/.FixtureActivity" in line or P + "/" + P + ".FixtureActivity" in line) and "requires " + P + ".CONTROL" in line
             for line in denial.splitlines()),
         "command-rejection-failed", "missing framework shell signature permission denial")
    need(files(P) == expected[P] and files(R) == expected[R],
         "command-rejection-failed", "shell attempt changed record ledger")
    recipient_actor(caller_read, recipient_uid, "shell-rejection-recipient")
    need(process(P, publisher_uid, "shell-rejection-publisher", old) == old
         and grant(caller_read) == snapshot,
         "command-rejection-failed", "shell attempt changed publisher or grant")
    # Positive transport control: the same shell can issue the authorized
    # recipient command; only the distinct recipient starts publisher for result.
    shell_status, shell_count = command("status", publisher=True)
    same_owner(first, shell_status)
    need(shell_count["publisherPid"] == old and shell_count["grantIssuedCount"] == 1
         and grant(shell_status) == snapshot,
         "command-rejection-failed", "post-shell status changed count or grant")
    shell_read, _ = command("reread")
    same_owner(first, shell_read)
    need(grant(shell_read) == snapshot,
         "command-rejection-failed", "post-shell recipient read changed grant")
    receipt["shellActivityPermission"] = {"shellUid": 2000, "directStart": "signature-permission-denied",
                                          "recipientCommand": "passed", "grantUnchanged": True,
                                          "grantCount": 1}
    def eligible(site):
        need(process(P, publisher_uid, site + "-publisher", old) == old
             and process(R, recipient_uid, site + "-recipient", first["pid"]) == first["pid"],
             "provider-phase-runner-unsupported", "process continuity before kill")
        state = readiness(old)
        return state if state["killEligible"] else None
    poll(lambda: eligible("pre-kill-readiness"), "publisher-not-background", "connection or OOM state did not become eligible", 20)
    need(grant(reread) == snapshot, "provider-phase-grant-lost", "prekill grant changed")
    witness = eligible("pre-kill-immediate-readiness")
    need(witness is not None, "publisher-not-background", "immediate readiness recheck")
    need(process(P, publisher_uid, "pre-kill-final-publisher", old) == old
         and process(R, recipient_uid, "pre-kill-final-recipient", first["pid"]) == first["pid"],
         "provider-phase-runner-unsupported", "identity changed immediately before kill")
    receipt["preKill"] = {**witness, "publisherPid": old, "grantCount": 1,
                          "grantSame": True, "readOnly": True, "ownerSame": True}
    receipt["postKillTeardownSamples"] = 0
    receipt["postKillAbsenceObserved"] = False
    shell("am", "kill", P)  # exactly one external kill, on a verified single-process synthetic package
    poll(lambda: process(P, publisher_uid, "post-kill-wait-absent", old) is None,
         "provider-phase-runner-unsupported", "old publisher PID did not disappear", 15)
    receipt["postKillAbsenceObserved"] = True
    need(process(R, recipient_uid, "post-kill-recipient-continuity", first["pid"]) == first["pid"],
         "recipient-died-with-provider", "recipient PID changed")
    # No publisher process survived the external kill; reading its private
    # neutral witness does not start a provider or read provider payload bytes.
    before_mime = mime_records()
    later, _ = command("post-kill")
    same_owner(first, later)
    new = process(P, publisher_uid, "post-kill-new-publisher", old)
    need(new is not None and new != old, "provider-phase-runner-unsupported", "new publisher PID missing")
    need(grant(later) == snapshot, "provider-phase-grant-lost", "post-kill grant changed")
    mime_calls = mime_delta(before_mime)
    need(all(row[3] == new for row in mime_calls),
         "mime-witness-invalid", "MIME call did not occur in reconstructed publisher")
    need(("full", "live", recipient_uid, new) in mime_calls,
         "mime-witness-invalid", "direct grant-bearing recipient Binder UID absent")
    if API in (29, 33):
        need(mime_calls[0] == ("full", "live", 1000, new),
             "mime-witness-invalid", "cold legacy SYSTEM_UID mediation not observed")
    receipt["mimeGrant"] = {"coldPublisher": True, "publisherPid": new,
                             "firstMethod": mime_calls[0][0], "firstBinderUid": mime_calls[0][2],
                             "directRecipientBinderUid": recipient_uid,
                             "legacySystemMediation": API in (29, 33)}
    status, post = command("status", publisher=True)
    same_owner(first, status)
    need(post["publisherPid"] == new and post["grantIssuedCount"] == 1 and grant(status) == snapshot,
         "provider-phase-grant-lost", "reconstruction or count/grant changed")
    need(shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
         "provider-phase-runner-unsupported", "boot changed")
    receipt["postKill"] = {"oldPublisherPid": old, "newPublisherPid": new, "grantSame": True,
                           "ownerSame": True, "grantCount": 1, "recipientPid": later["pid"]}
    receipt["capabilityProbe"] = "probe-pass"
    holder, _ = command("holder")
    same_owner(first, holder)
    holder_record = poll(lambda: holder_state(first, snapshot[1]), "recipient-cached",
                         "holder did not become top in original task", 15)
    need(grant(holder) == snapshot, "provider-phase-grant-lost", "holder added or changed grant")
    finished, _ = command("finish-owner")
    same_owner(first, finished)
    def terminal_ready():
        current = holder_state(first, snapshot[1], require_removed=True)
        if current is None or not no_grant():
            return None
        need(current == holder_record, "recipient-grant-owner-lost", "holder changed")
        return current
    poll(terminal_ready, "recipient-cached", "owner removal/grant removal/top holder not observed", 15)
    need(terminal_ready() == holder_record, "recipient-cached", "immediate terminal readiness recheck")
    before_anonymous = mime_records() if API == 35 else None
    denied, _ = command("deny")
    same_owner(first, denied)
    need(terminal_ready() == holder_record, "recipient-grant-owner-lost", "holder/grant changed after denial")
    if API == 35:
        anonymous = mime_delta(before_anonymous)
        need(len(anonymous) == 2 and [row[:2] for row in anonymous] ==
             [("anonymous", "live"), ("anonymous", "other")]
             and all(row[3] == new for row in anonymous)
             and denied["mime"] is None,
             "mime-witness-invalid", "anonymous live/unknown type paths not equivalent")
        # Anonymous dispatch may clear the original caller identity. Record the
        # actual observed UID, not a purported original recipient/shell UID.
        receipt["anonymousMime"] = {"liveAndUnknownNull": True,
                                    "observedBinderUids": [row[2] for row in anonymous],
                                    "publisherPid": new, "recipientUid": recipient_uid,
                                    "grantAbsent": True}
    receipt["terminal"] = {"ownerFinished": True, "holderSameTask": True, "holderTop": True,
                           "holderIdentitySha256": hashlib.sha256(holder_record.encode()).hexdigest(),
                           "grantRemoved": True, "recipientPid": denied["pid"],
                           "actualReadDenied": True, "actualQueryDenied": True, "grantCountAtLastStatus": 1}
    # The command writes its receipt before finishing the holder; cleanup below verifies removal.
    cleaned, _ = command("finish-holder")
    same_owner(first, cleaned)
    receipt["terminalProbe"] = "terminal-probe-pass"
    # End the previous case before a fresh nonce and a distinct explicit delivery.
    poll(lambda: no_grant() and holder_record not in shell("dumpsys", "activity", "activities"),
         "recipient-grant-owner-lost", "terminal holder or grant remained before send case", 15)
    # Fresh uncommitted case: stage real fixed bytes without creating a committed
    # file or granting any URI; then cancel through the same recipient Activity.
    NONCE = uuid.uuid4().hex
    staged, stage_pub = command("stage-uncommitted", publisher=True, initial=True)
    need(staged["activityInstanceId"] != first["activityInstanceId"] and no_grant(),
         "provider-phase-grant-lost", "uncommitted stage granted access or reused owner")
    def canceled_owner():
        dump = shell("dumpsys", "activity", "activities")
        resumed = set(re.findall(r"(?m)^\s*(?:mResumedActivity|topResumedActivity|ResumedActivity):?\s*[=:]?\s*(ActivityRecord\{[^\n]+\})\s*$", dump))
        owners = {x for x in resumed if R + "/.RecipientActivity" in x
                  and re.search(r"\bt" + str(staged["taskId"]) + r"\b", x)}
        need(len(owners) <= 1, "provider-phase-runner-unsupported", "ambiguous uncommitted owner")
        return next(iter(owners)) if owners and no_grant() else None
    stage_owner = poll(canceled_owner, "recipient-grant-owner-lost", "stage owner not resumed without grant", 15)
    canceled, cancel_pub = command("cancel-uncommitted", publisher=True)
    same_owner(staged, canceled)
    need(stage_pub["publisherPid"] == cancel_pub["publisherPid"] and no_grant(),
         "provider-phase-grant-lost", "cancel changed publisher or granted access")
    need(poll(canceled_owner, "recipient-grant-owner-lost", "cancel owner not resumed without grant", 15)
         == stage_owner, "recipient-grant-owner-lost", "cancel changed ActivityRecord")
    # Reconstruct the canceled state only after actual background process death.
    cancel_old = cancel_pub["publisherPid"]
    def cancel_eligible():
        need(process(P, publisher_uid, "cancel-pre-kill-publisher", cancel_old) == cancel_old
             and process(R, recipient_uid, "cancel-pre-kill-recipient", staged["pid"]) == staged["pid"],
             "provider-phase-runner-unsupported", "canceled case identity changed before kill")
        state = readiness(cancel_old)
        return state if state["killEligible"] and canceled_owner() == stage_owner else None
    poll(cancel_eligible, "publisher-not-background", "canceled publisher not eligible", 20)
    cancel_witness = cancel_eligible()
    need(cancel_witness is not None and
         process(P, publisher_uid, "cancel-pre-kill-final-publisher", cancel_old) == cancel_old
         and process(R, recipient_uid, "cancel-pre-kill-final-recipient", staged["pid"]) == staged["pid"],
         "provider-phase-runner-unsupported", "canceled kill readiness changed")
    receipt["cancelPostKillTeardownSamples"] = 0
    receipt["cancelPostKillAbsenceObserved"] = False
    shell("am", "kill", P)  # one external kill for this independent zero-grant case
    poll(lambda: process(P, publisher_uid, "cancel-post-kill-wait-absent", cancel_old) is None,
         "provider-phase-runner-unsupported", "canceled publisher PID did not disappear", 15)
    receipt["cancelPostKillAbsenceObserved"] = True
    need(process(R, recipient_uid, "cancel-post-kill-recipient", staged["pid"]) == staged["pid"]
         and canceled_owner() == stage_owner,
         "recipient-grant-owner-lost", "canceled recipient changed after publisher death")
    reconstructed, reconstructed_pub = command("canceled-post-kill", publisher=True)
    same_owner(staged, reconstructed)
    need(reconstructed_pub["publisherPid"] != cancel_old and no_grant()
         and shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
         "provider-phase-runner-unsupported", "canceled state not reconstructed in new same-boot publisher")
    need(poll(canceled_owner, "recipient-grant-owner-lost", "reconstructed owner not resumed", 15)
         == stage_owner, "recipient-grant-owner-lost", "reconstructed case changed ActivityRecord")
    receipt["canceledReconstruction"] = {**cancel_witness, "oldPublisherPid": cancel_old,
        "newPublisherPid": reconstructed_pub["publisherPid"], "grantCount": 0,
        "queryReadDenied": True, "sameOwner": True, "sameBoot": True}
    cancel_finished, _ = command("finish-canceled")
    same_owner(staged, cancel_finished)
    poll(lambda: no_grant() and stage_owner not in shell("dumpsys", "activity", "activities"),
         "recipient-grant-owner-lost", "canceled owner or grant remained", 15)
    receipt["uncommittedCancel"] = {"stagedQueryReadDenied": True, "canceledQueryReadDenied": True,
                                     "grantCount": 0, "sameOwner": True, "ownerRemoved": True,
                                     "publisherPid": cancel_pub["publisherPid"], "recipientPid": canceled["pid"]}
    # Separate revoke case: the original Activity must remain alive while
    # the publisher explicitly revokes its exact recipient grant.
    NONCE = uuid.uuid4().hex
    rev_first, rev_publisher = command("revoke-grant", publisher=True, initial=True)
    rev_snapshot = grant(rev_first)
    need(rev_first["activityInstanceId"] != first["activityInstanceId"],
         "recipient-grant-owner-lost", "revoke reused terminal owner")
    rev_pid = rev_publisher["publisherPid"]
    # One sequential snapshot per attempt; the three shell observations are
    # not atomic. Preserve every attempt, including partial/failed observations.
    revoke_samples = receipt["revokeReadinessSamples"] = []
    revoke_started = time.monotonic()
    def revoke_ready(stage, actor_record):
        sample = {"stage": stage, "sample": len(revoke_samples) + 1,
                  "invocationId": actor_record["invocationId"],
                  "recipientUid": recipient_uid, "recipientPid": rev_first["pid"],
                  "publisherPid": rev_pid, "taskId": rev_first["taskId"],
                  "activityInstanceId": rev_first["activityInstanceId"],
                  "startedMs": round((time.monotonic() - revoke_started) * 1000)}
        revoke_samples.append(sample)
        try:
            need(process(R, recipient_uid, "revoke-recipient", rev_first["pid"]) == rev_first["pid"]
                 and process(P, publisher_uid, "revoke-publisher", rev_pid) == rev_pid,
                 "actor-mismatch", "revoke process continuity")
            sample["processContinuity"] = True
            sample.update(revoke_activity_observation(shell("dumpsys", "activity", "activities"), rev_snapshot[1]))
            sample["activitiesMs"] = round((time.monotonic() - revoke_started) * 1000)
            need(sample["ownerPresent"], "recipient-grant-owner-lost", "revoke owner removed")
            sample.update(revoke_uid_observation(shell("am", "get-uid-state", str(recipient_uid))))
            sample["uidStateMs"] = round((time.monotonic() - revoke_started) * 1000)
            try:
                sample["noRecipientGrant"] = no_grant()
            except Failed as error:
                sample["grantObservationFailure"] = str(error)
                # Previously no_grant was short-circuited if either earlier
                # conjunct was false; preserve that acceptance/failure behavior.
                if sample["ownerResumed"] and sample["uidTop"]:
                    raise
                return False
            finally:
                sample["grantObservationMs"] = round((time.monotonic() - revoke_started) * 1000)
            sample["ready"] = revoke_predicate(sample)
            return sample["ready"]
        except Failed as error:
            sample["failure"] = str(error)
            raise
        finally:
            sample["finishedMs"] = round((time.monotonic() - revoke_started) * 1000)
    # Verify the sole exact grant and original owner in the same permissions
    # snapshot immediately before the resource-wide revoke command.
    need(grant(rev_first, fixture_revoke_isolation=True) == rev_snapshot,
         "recipient-grant-owner-lost", "fixture revoke grant or owner changed before command")
    revoked, rev_action = command("revoke", publisher=True)
    same_owner(rev_first, revoked)
    need(rev_action["publisherPid"] == rev_pid,
         "actor-mismatch", "revoke action changed publisher PID")
    poll(lambda: revoke_ready("after-revoke", revoked), "provider-phase-grant-lost", "explicit revoke not observed on live owner", 15)
    need(revoke_ready("before-denial", revoked), "provider-phase-grant-lost", "revoke readiness changed")
    rev_denied, _ = command("revoked-deny")
    same_owner(rev_first, rev_denied)
    need(revoke_ready("after-denial", rev_denied), "provider-phase-grant-lost", "grant or owner changed after revoke denial")
    rev_status, rev_count = command("status", publisher=True)
    same_owner(rev_first, rev_status)
    need(rev_count["publisherPid"] == rev_pid and rev_count["grantIssuedCount"] == 1,
         "provider-phase-grant-lost", "revoke status changed publisher or count")
    poll(lambda: revoke_ready("after-status", rev_status), "provider-phase-grant-lost", "post-revoke status changed grant or owner", 15)
    receipt["explicitRevoke"] = {"actualReadDenied": True, "actualQueryDenied": True,
                                 "ownerStillTop": True, "grantRemoved": True,
                                 "grantCount": 1, "publisherPid": rev_pid,
                                 "recipientPid": rev_denied["pid"]}
    rev_finished, _ = command("finish-revoked")
    same_owner(rev_first, rev_finished)
    poll(lambda: no_grant() and rev_snapshot[1] not in shell("dumpsys", "activity", "activities"),
         "recipient-grant-owner-lost", "revoked owner or grant remained before send case", 15)
    NONCE = uuid.uuid4().hex
    sent, sender = command("send", publisher=True, initial=True)
    need(sent["activityInstanceId"] != first["activityInstanceId"],
         "recipient-grant-owner-lost", "explicit send reused original owner")
    grant(sent)
    receipt["explicitSend"] = {"outcome": "explicit-send-pass", "newCase": True,
                               "readOnlyOwnedGrant": True, "distinctActivityInstance": True,
                               "grantCount": sender["grantIssuedCount"]}
    # The send result cannot be successful unless every fixed negative attempt
    # returned SecurityException in the actual grant-owning recipient.
    receipt["directDenials"] = {"ungrantedQuery": True, "ungrantedRead": True,
                                "otherTokenQueryRead": True, "unknownQueryRead": True,
                                "traversalQueryRead": True, "malformedPathQueryRead": True,
                                "exactGrantWrite": True}
    # Exercise the actual record collector against private files from the completed
    # case. Do not write, delete, or forge device records; perturb only host expectations.
    receipt["directDenialsProbe"] = "direct-denials-probe-pass"
    integrity = {}
    def reject_control(label, code, action):
        try:
            action()
        except Failed as error:
            need(str(error).split(":", 1)[0] == code,
                 "record-control-failed", label + " wrong failure code")
        else:
            fail("record-control-failed", label + " unexpectedly accepted")
        integrity[label] = code

    inv = sent["invocationId"]
    name = NONCE + "-" + inv + ".json"
    reject_control("staleExistingSlot", "stale-result", lambda: slot(R, inv))
    absent_inv = uuid.uuid4().hex
    absent_name = slot(R, absent_inv)
    reject_control("missingWithoutLaunch", "missing-result",
                   lambda: record(R, absent_inv, "send", 2, absent_name, seconds=1))
    # A real existing file made unexpected in the collector's host ledger.
    # No record is removed from the device and the ledger is restored even on failure.
    expected[R].remove(name)
    try:
        reject_control("unexpectedExtraFile", "duplicate-extra-result",
                       lambda: record(R, absent_inv, "send", 2, absent_name, seconds=1))
    finally:
        expected[R].add(name)
    raw = shell("run-as", R, "cat", "files/" + name)
    reject_control("wrongPhase", "malformed-result", lambda: parse_record(raw, inv, "status", 2))
    reject_control("wrongInvocation", "malformed-result",
                   lambda: parse_record(raw, absent_inv, "send", 2))
    reject_control("malformedJson", "malformed-result", lambda: parse_record("{", inv, "send", 2))
    reject_control("duplicateJsonKey", "malformed-result",
                   lambda: parse_record('{"api":1,"api":2}', inv, "send", 2))
    bad = dict(sent, released=1)
    reject_control("wrongFieldType", "malformed-result",
                   lambda: parse_record(json.dumps(bad), inv, "send", 2))
    reject_control("wrongActorUid", "actor-mismatch",
                   lambda: recipient_actor(sent, publisher_uid, "record-control-actor"))
    # Same actual record must still be valid for the correct identity after controls.
    need(parse_record(raw, inv, "send", 2) == sent,
         "record-control-failed", "positive record changed")
    recipient_actor(sent, recipient_uid, "record-control-positive")
    need(files(P) == expected[P] and files(R) == expected[R],
         "duplicate-extra-result", "record ledger changed during controls")
    receipt["recordIntegrity"] = integrity

    # API35 shell uses content's external provider acquisition, not the
    # recipient's ContentResolver-mediated MIME path. Test it while a real
    # committed resource and recipient-only grant still exist.
    if API == 35:
        need(shell("id", "-u") == "2000" and 2000 not in (publisher_uid, recipient_uid),
             "actor-mismatch", "shell MIME UID is not distinct")
        shell_snapshot = grant(sent)
        shell_pid = process(P, publisher_uid, "shell-mime-publisher")
        need(shell_pid is not None, "actor-mismatch", "shell MIME publisher missing")
        shell_witness = mime_records()

        def no_shell_fixture_grant():
            dump = shell("dumpsys", "activity", "permissions")
            need("ACTIVITY MANAGER URI PERMISSIONS" in dump,
                 "provider-phase-runner-unsupported", "permissions header missing")
            blocks = re.split(r"(?m)^\s*\* UID (\d+) holds:\s*$", dump)
            matching = [blocks[i+1] for i in range(1, len(blocks), 2) if int(blocks[i]) == 2000]
            need(len(matching) <= 1, "provider-phase-runner-unsupported", "ambiguous shell grant dump")
            return not any(A in block or "sourcePkg=" + P in block for block in matching)

        def shell_mime(uri):
            return captured("adb", "-s", serial, "shell", "content", "gettype", "--uri", uri, "--user", "0",
                            reason="shell MIME command unavailable")

        def positive_shell_mime():
            # Fixed public Settings directory MIME only; no setting value is read.
            result = shell_mime(PUBLIC_SETTINGS_URI)
            need(result.returncode == 0 and result.stdout.strip() == "Result: vnd.android.cursor.dir/system"
                 and not result.stderr.strip(),
                 "mime-witness-invalid", "shell positive MIME transport control failed")

        need(no_shell_fixture_grant(), "provider-phase-grant-lost", "shell has fixture grant")
        positive_shell_mime()
        for resource in (URI, "content://" + A + "/unknown"):
            result = shell_mime(resource)
            # content catches exceptions and may exit zero. Require a real AMS
            # SecurityException naming this provider, shell UID and non-exported UID.
            denial = (r"java\.lang\.SecurityException: Permission Denial: opening provider "
                      + re.escape(P + ".FixtureProvider")
                      + r" from [^\n]+ \(pid=[1-9][0-9]*, uid=2000\)"
                      + r" that is not exported from UID " + str(publisher_uid) + r"\b")
            need(not result.stdout.strip() and
                 "Error while accessing provider:" + A in result.stderr and
                 re.search(denial, result.stderr) is not None,
                 "mime-witness-invalid", "shell fixture MIME acquisition was not denied")
            need(mime_records() == shell_witness and no_shell_fixture_grant()
                 and grant(sent) == shell_snapshot
                 and files(P) == expected[P] and files(R) == expected[R],
                 "mime-witness-invalid", "shell MIME changed witness, grant or record ledger")
            recipient_actor(sent, recipient_uid, "shell-mime-recipient")
            need(process(P, publisher_uid, "shell-mime-publisher-after", shell_pid) == shell_pid,
                 "actor-mismatch", "shell MIME publisher changed")
        positive_shell_mime()
        need(shell("id", "-u") == "2000" and no_shell_fixture_grant()
             and grant(sent) == shell_snapshot and mime_records() == shell_witness
             and shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
             "mime-witness-invalid", "shell MIME control continuity")
        receipt["shellMime"] = {"shellUid": 2000, "positiveDirectoryMime": True,
                                "liveAndUnknownAcquisitionDenied": True, "providerCallsUnchanged": True,
                                "shellFixtureGrantAbsent": True, "recipientGrantUnchanged": True,
                                "publisherPid": shell_pid, "recipientPid": sent["pid"], "sameBoot": True}
    # Fresh fixture installation only AFTER the capability and other lifecycle
    # controls. Reset the host ledgers only after both synthetic packages are gone.
    # This is not a lifecycle kill or a substitute for the earlier grant/death proof.
    while installed:
        pkg = installed[-1]
        need("Success" in adb("uninstall", pkg, timeout=60),
             "provider-phase-runner-unsupported", "cold control fixture cleanup")
        installed.pop()
    need(not any(pkg in packages() for pkg in (P, R)),
         "provider-phase-runner-unsupported", "cold control fixtures remained installed")
    expected = {P: set(), R: set()}
    for module, pkg in (("publisher", P), ("recipient", R)):
        apk = BASE / module / "build/outputs/apk/debug" / (module + "-debug.apk")
        need("Success" in adb("install", str(apk), timeout=120),
             "provider-phase-runner-unsupported", "cold control fixture reinstall")
        installed.append(pkg)
    publisher_uid, recipient_uid = uid(P), uid(R)
    need(publisher_uid != recipient_uid, "actor-mismatch", "cold control same UID")
    need(files(P) == set() and files(R) == set() and no_grant(),
         "mime-witness-invalid", "cold control retained records or grants")
    # run-as accesses private neutral evidence only and does not start either app.
    need("files" not in shell("run-as", P, "ls", "-1").splitlines()
         or "mime-witness" not in shell("run-as", P, "ls", "-1", "files").splitlines(),
         "mime-witness-invalid", "cold control prior MIME witness")
    need(process(P, publisher_uid, "cold-mime-before-publisher") is None
         and process(R, recipient_uid, "cold-mime-before-recipient") is None,
         "mime-witness-invalid", "cold control process already live")
    NONCE = uuid.uuid4().hex
    cold, _ = command("cold-ungranted", initial=True)
    cold_pid = process(P, publisher_uid, "cold-mime-after-publisher")
    need(cold_pid is not None and no_grant() and not expected[P],
         "mime-witness-invalid", "cold control publisher missing or grant/action present")
    calls = mime_records()
    if API in (29, 33):
        need(calls == [("full", "live", 1000, cold_pid)],
             "mime-witness-invalid", "cold ungranted legacy SYSTEM_UID mediation absent")
    else:
        need(API == 35 and [row[:2] for row in calls] ==
             [("anonymous", "live"), ("anonymous", "other")]
             and all(row[3] == cold_pid for row in calls),
             "mime-witness-invalid", "cold anonymous live/unknown mediation absent")
    need(shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
         "provider-phase-runner-unsupported", "boot changed in cold control")
    receipt["coldUngrantedMime"] = {
        "freshFixtureInstall": True, "bothProcessesAbsentBeforeLaunch": True,
        "recipientUid": recipient_uid, "recipientPid": cold["pid"],
        "publisherUid": publisher_uid, "publisherPid": cold_pid,
        "grantAbsentBeforeAndAfter": True, "publisherActionAbsent": True,
        "queryReadDenied": True, "observedMethods": [row[0] for row in calls],
        "observedBinderUids": [row[2] for row in calls], "mime": cold["mime"],
        "sameBoot": True}
    if product is not None:
        product_apk = select_product_variant(app_manifest, normal_classes, ephemeral_digest, source_product, normal_apk)
        mark("product-preflight")
        # Fixture prerequisite finished. Use a fresh recipient installation so
        # fixture grants, records, owners and package identity cannot carry over.
        # Never uninstall an existing product package: only job-owned installs.
        need(PRODUCT not in packages(), "provider-phases-missing", "product package already installed")
        while installed:
            pkg = installed[-1]
            need(pkg in (P, R), "provider-phase-runner-unsupported", "unexpected fixture cleanup package")
            need("Success" in adb("uninstall", pkg, timeout=60),
                 "provider-phase-runner-unsupported", "product preflight fixture cleanup")
            installed.pop()
        need(not any(pkg in packages() for pkg in (P, R, PRODUCT)),
             "provider-phase-runner-unsupported", "product preflight packages not absent")
        recipient_apk = BASE / "recipient/build/outputs/apk/debug/recipient-debug.apk"
        for pkg, apk in ((R, recipient_apk), (PRODUCT, product_apk)):
            need("Success" in adb("install", str(apk), timeout=120),
                 "provider-phase-runner-unsupported", "product preflight install")
            installed.append(pkg)
        product_uid, recipient_uid = uid(PRODUCT), uid(R)
        need(product_uid != recipient_uid and P not in packages(),
             "actor-mismatch", "product preflight distinct UIDs or fixture publisher absence")
        need(files(PRODUCT) == set() and files(R) == set() and no_grant()
             and process(PRODUCT, product_uid, "product-preflight-publisher") is None
             and process(R, recipient_uid, "product-preflight-recipient") is None,
             "provider-phases-missing", "product preflight not cold and grant-free")
        need(shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
             "provider-phase-runner-unsupported", "boot changed in product preflight")
        receipt["productRuntimePreflight"] = {
            "fixturePublisherAbsent": True, "freshRecipientAndProofInstall": True,
            "productUid": product_uid, "recipientUid": recipient_uid,
            "bothProcessesAbsent": True, "grantAndRecordsAbsent": True, "sameBoot": True}
        # A fresh case/ledger; the earlier fixture records remain in the receipt.
        NONCE = uuid.uuid4().hex
        expected = {PRODUCT: set(), R: set()}
        def witness_files():
            return {f for f in shell("run-as", R, "ls", "-1", "files").splitlines()
                    if f.endswith(".grant-witness")}
        case_keys = {}
        def product_expiry_witness(nonce, inv, uri):
            # Witness (b): genuine elapsedRealtime samples bracketing the normal
            # production publication and the committed persisted record read back
            # by the production store. Kept out of the receipt: the case key.
            name = nonce + "-" + inv + ".expiry"
            listing = shell("run-as", PRODUCT, "ls", "-1", "files").splitlines()
            need([f for f in listing if f.endswith(".expiry")] == [name],
                 "provider-expiry-witness-invalid", "expiry witness missing or extra")
            try:
                value = json.loads(shell("run-as", PRODUCT, "cat", "files/" + name), object_pairs_hook=pairs)
            except (ValueError, TypeError) as error:
                fail("provider-expiry-witness-invalid", "JSON: " + diagnostic_text(error))
            shell("run-as", PRODUCT, "rm", "files/" + name)
            fields = {"elapsedBefore", "elapsedAfter", "published", "deadline", "bootCount", "caseKeySha256"}
            need(isinstance(value, dict) and set(value) == fields
                 and all(type(value[k]) is int for k in fields - {"caseKeySha256"}),
                 "provider-expiry-witness-invalid", "expiry witness schema")
            device_boot = shell("settings", "get", "global", "boot_count")
            token = uri.rsplit("/", 1)[1]
            key = hashlib.sha256(token.encode("ascii")).hexdigest()
            need(0 <= value["elapsedBefore"] <= value["published"] <= value["elapsedAfter"],
                 "provider-expiry-witness-invalid", "publication outside the monotonic elapsedRealtime bracket")
            need(value["deadline"] - value["published"] == 86400000,
                 "provider-expiry-witness-invalid", "persisted deadline is not publication + 86,400,000 ms")
            need(device_boot.isdecimal() and int(device_boot) == value["bootCount"],
                 "provider-expiry-witness-invalid", "persisted boot identity differs from device BOOT_COUNT "
                 + repr(device_boot) + " vs " + repr(value["bootCount"]))
            need(value["caseKeySha256"] == key,
                 "provider-expiry-witness-invalid", "expiry witness belongs to another entry")
            return {"caseKey": key, "evidence": {
                "elapsedBracketMs": value["elapsedAfter"] - value["elapsedBefore"],
                "publicationWithinBracket": True, "deadlineMinusPublicationMs": 86400000,
                "persistedBootEqualsDeviceBootCount": True, "bootCount": value["bootCount"],
                "publicationElapsedMs": value["published"]}}
        def start_product_grant(selector, receipt_key):
            inv = uuid.uuid4().hex
            rn, pn = slot(R, inv), slot(PRODUCT, inv)
            witness_name = NONCE + "-" + inv + ".grant-witness"
            reply = shell("am", "start", "-n", R + "/.RecipientActivity",
                          "--es", "caseNonce", NONCE, "--es", "invocationId", inv,
                          "--es", "phase", selector)
            need("Error" not in reply, "missing-result", "product recipient start failed")
            rr = record(R, inv, "grant", 2, rn)
            pp = record(PRODUCT, inv, "grant", 1, pn)
            recipient_actor(rr, recipient_uid, "product-grant-recipient")
            product_positive_record(rr, "grant")
            need(pp["publisherUid"] == product_uid
                 and process(PRODUCT, product_uid, "product-grant-publisher", pp["publisherPid"]) == pp["publisherPid"]
                 and pp["verifiedCallerPackage"] == R and pp["outcome"] == "ok" and pp["grantIssuedCount"] == 1,
                 "actor-mismatch", "product publisher identity/status/grant count")
            need(files(PRODUCT) == expected[PRODUCT] and files(R) == expected[R]
                 and witness_files() == {witness_name},
                 "duplicate-extra-result", "product grant record or witness ledger")
            snapshot = grant(rr, publisher=PRODUCT, product_mode=True)
            witness = shell("run-as", R, "cat", "files/" + witness_name)
            product_witness_matches(product_grant_entry(snapshot[0]), NONCE, inv, witness)
            del witness
            shell("run-as", R, "rm", "files/" + witness_name)
            need(not witness_files(), "duplicate-extra-result", "product witness cleanup")
            expiry = product_expiry_witness(NONCE, inv, product_grant_entry(snapshot[0]))
            need(shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
                 "provider-phase-runner-unsupported", "boot changed in product grant")
            receipt[receipt_key] = {"recipient": rr, "publisher": pp,
                "exactReturnedUriMatchesFramework": True, "soleReadOnlyActivityOwner": True,
                "privateWitnessRemoved": True, "sameBoot": True,
                "productionExpiryWiring": expiry["evidence"]}
            case_keys[receipt_key] = expiry["caseKey"]
            return rr, pp, snapshot
        rr, pp, snapshot = start_product_grant("product-grant", "productInitialGrant")
        first_product = rr
        old_product_pid = pp["publisherPid"]
        def product_command(phase, grant_required=True):
            validate_product_command_phase(phase)
            inv = uuid.uuid4().hex
            rn, pn = slot(R, inv), slot(PRODUCT, inv)
            reply = shell("am", "broadcast", "-a", R + ".COMMAND", "-p", R,
                          "--es", "caseNonce", NONCE, "--es", "invocationId", inv,
                          "--es", "phase", phase)
            need("Broadcast completed" in reply, "missing-result", "product command delivery failed")
            result = record(R, inv, phase, 2, rn)
            status = record(PRODUCT, inv, phase, 1, pn) if phase in ("status", "revoke") else None
            recipient_actor(result, recipient_uid, "product-" + phase + "-recipient")
            same_owner(first_product, result)
            if phase in ("holder", "finish-owner", "deny", "finish-holder"):
                product_terminal_record(result, phase)
            elif phase == "ungranted-mime":
                product_ungranted_mime_record(result, API)
            elif phase == "direct-denials":
                product_direct_denial_record(result)
            elif phase in ("revoke", "revoked-deny", "finish-revoked"):
                product_revoke_record(result, phase)
            else:
                product_positive_record(result, phase)
            if status is not None:
                need(status["publisherUid"] == product_uid
                     and process(PRODUCT, product_uid, "product-status-publisher", status["publisherPid"]) == status["publisherPid"]
                     and status["verifiedCallerPackage"] == R
                     and status["outcome"] == ("revoked" if phase == "revoke" else "ok")
                     and status["grantIssuedCount"] == 1,
                     "actor-mismatch", "product status identity or grant count")
            need(files(PRODUCT) == expected[PRODUCT] and files(R) == expected[R] and not witness_files(),
                 "duplicate-extra-result", "unexpected product record or witness")
            # Finishing the owner is asynchronous; only the explicit bounded
            # terminal predicate may accept grant removal. All earlier phases
            # still require the identical sole owner and exact URI grant.
            if grant_required and phase not in ("finish-owner", "deny", "finish-holder"):
                need(grant(result, publisher=PRODUCT, product_mode=True) == snapshot,
                     "provider-phase-grant-lost", "product grant or owner changed")
            return result, status

        # Direct denials while the original exact read grant is still held.
        need(grant(first_product, publisher=PRODUCT, product_mode=True) == snapshot,
             "provider-phase-grant-lost", "product pre-denial grant changed")
        denied_product, _ = product_command("direct-denials")
        read_again, _ = product_command("reread")
        _, before_status = product_command("status")
        need(before_status["publisherPid"] == old_product_pid,
             "actor-mismatch", "product publisher changed before kill")
        receipt["productDirectDenials"] = {
            "otherCanonicalTokenQueryReadDenied": True, "malformedAndTraversalQueryReadDenied": True,
            "exactWritableDescriptorDenied": True, "sameExactReadGrant": True,
            "positiveRereadAfterDenials": True, "grantCount": 1,
            "recipientPid": denied_product["pid"], "publisherPid": old_product_pid}
        def product_eligible():
            need(process(PRODUCT, product_uid, "product-pre-kill-publisher", old_product_pid) == old_product_pid
                 and process(R, recipient_uid, "product-pre-kill-recipient", first_product["pid"]) == first_product["pid"],
                 "provider-phase-runner-unsupported", "product actor continuity before kill")
            state = readiness(old_product_pid, PRODUCT, product_uid, PRODUCT_PROVIDER)
            return state if state["killEligible"] else None
        poll(product_eligible, "publisher-not-background", "product publisher not eligible", 20)
        need(grant(read_again, publisher=PRODUCT, product_mode=True) == snapshot,
             "provider-phase-grant-lost", "product prekill grant changed")
        product_ready = product_eligible()
        need(product_ready is not None
             and process(PRODUCT, product_uid, "product-pre-kill-final-publisher", old_product_pid) == old_product_pid
             and process(R, recipient_uid, "product-pre-kill-final-recipient", first_product["pid"]) == first_product["pid"],
             "provider-phase-runner-unsupported", "product immediate kill readiness changed")
        receipt["productPreKill"] = {**product_ready, "publisherPid": old_product_pid,
                                     "grantCount": 1, "sameOwner": True, "sameGrant": True}
        receipt["productPostKillTeardownSamples"] = 0
        receipt["productPostKillAbsenceObserved"] = False
        shell("am", "kill", PRODUCT)  # verified job-owned synthetic proof APK only
        poll(lambda: process(PRODUCT, product_uid, "product-post-kill-wait-absent", old_product_pid) is None,
             "provider-phase-runner-unsupported", "old product publisher PID did not disappear", 15)
        receipt["productPostKillAbsenceObserved"] = True
        need(process(R, recipient_uid, "product-post-kill-recipient", first_product["pid"]) == first_product["pid"],
             "recipient-died-with-provider", "product recipient PID changed")
        need(grant(first_product, publisher=PRODUCT, product_mode=True) == snapshot,
             "provider-phase-grant-lost", "product grant changed during publisher absence")
        reopened, _ = product_command("post-kill")
        new_product_pid = process(PRODUCT, product_uid, "product-post-kill-new-publisher", old_product_pid)
        need(new_product_pid is not None and new_product_pid != old_product_pid,
             "provider-phase-runner-unsupported", "new product publisher PID missing")
        _, after_status = product_command("status")
        need(after_status["publisherPid"] == new_product_pid
             and shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
             "provider-phase-runner-unsupported", "product reconstruction or boot continuity")
        receipt["productPostKill"] = {"oldPublisherPid": old_product_pid,
            "newPublisherPid": new_product_pid, "recipientPid": reopened["pid"],
            "sameOwner": True, "sameGrant": True, "sameBoot": True,
            "grantCount": 1, "positiveRereadAndDigest": True}
        product_holder, _ = product_command("holder")
        product_holder_record = poll(lambda: holder_state(first_product, snapshot[1]),
                                     "recipient-cached", "product holder not top in original task", 15)
        need(grant(product_holder, publisher=PRODUCT, product_mode=True) == snapshot,
             "provider-phase-grant-lost", "product holder added or changed grant")
        product_command("finish-owner")

        def product_terminal_ready():
            current = holder_state(first_product, snapshot[1], require_removed=True)
            if current is None or not no_grant():
                return None
            need(current == product_holder_record,
                 "recipient-grant-owner-lost", "product holder changed")
            return current

        poll(product_terminal_ready, "recipient-cached",
             "product owner/grant removal and top holder not observed", 15)
        need(product_terminal_ready() == product_holder_record,
             "recipient-cached", "product immediate terminal readiness recheck")
        denied_product, _ = product_command("deny")
        need(product_terminal_ready() == product_holder_record,
             "recipient-grant-owner-lost", "product holder or grant changed after denial")
        need(process(PRODUCT, product_uid, "product-terminal-publisher", new_product_pid) == new_product_pid
             and shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
             "provider-phase-runner-unsupported", "product terminal publisher or boot changed")
        receipt["productTerminal"] = {"ownerFinished": True, "holderSameTask": True,
            "holderTop": True, "holderIdentitySha256": hashlib.sha256(product_holder_record.encode()).hexdigest(),
            "grantRemoved": True, "recipientPid": denied_product["pid"],
            "actualReadDenied": True, "actualQueryDenied": True,
            "grantCountAtLastStatus": after_status["grantIssuedCount"], "sameBoot": True}
        # No grant and the same foreground holder before and after the MIME calls.
        need(product_terminal_ready() == product_holder_record,
             "recipient-cached", "product pre-MIME terminal readiness changed")
        # Cold provider for the ungranted MIME calls: one external kill of the
        # background product process, so the first recipient getType reaches a
        # freshly started provider (API29/33 framework mediation as SYSTEM_UID).
        mark("product-cold-mime")
        def product_mime_eligible():
            need(process(PRODUCT, product_uid, "product-cold-mime-pre-kill", new_product_pid) == new_product_pid,
                 "provider-phase-runner-unsupported", "product publisher changed before cold MIME kill")
            state = readiness(new_product_pid, PRODUCT, product_uid, PRODUCT_PROVIDER)
            return state if state["killEligible"] else None
        poll(product_mime_eligible, "publisher-not-background", "product publisher not eligible for cold MIME", 20)
        need(product_mime_eligible() is not None and product_terminal_ready() == product_holder_record,
             "provider-phase-runner-unsupported", "product cold MIME kill readiness changed")
        receipt["productColdMimeTeardownSamples"] = 0
        shell("am", "kill", PRODUCT)  # verified job-owned synthetic proof APK only
        poll(lambda: process(PRODUCT, product_uid, "product-cold-mime-wait-absent", new_product_pid) is None,
             "provider-phase-runner-unsupported", "product publisher PID did not disappear before cold MIME", 15)
        need(product_terminal_ready() == product_holder_record,
             "recipient-cached", "product holder changed during cold MIME kill")
        mime_result, _ = product_command("ungranted-mime", grant_required=False)
        cold_product_pid = process(PRODUCT, product_uid, "product-cold-mime-new-publisher")
        need(cold_product_pid is not None and cold_product_pid != new_product_pid,
             "provider-phase-runner-unsupported", "ungranted MIME did not start a fresh provider process")
        new_product_pid = cold_product_pid
        need(product_terminal_ready() == product_holder_record
             and process(PRODUCT, product_uid, "product-mime-publisher", new_product_pid) == new_product_pid
             and shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
             "provider-phase-runner-unsupported", "product MIME actor/grant/boot continuity")
        receipt["productUngrantedMime"] = {
            "legacyLiveType": mime_result["mime"] if API <= 33 else None,
            "anonymousLiveNull": API >= 34, "alternativeAndMalformedNull": True,
            "sameHolderAndNoGrant": True, "recipientPid": mime_result["pid"],
            "publisherPid": new_product_pid, "sameBoot": True, "coldProviderProcess": True,
            "providerBinderUidWitness": False}
        product_command("finish-holder")
        poll(lambda: no_grant() and product_holder_record not in shell("dumpsys", "activity", "activities"),
             "recipient-grant-owner-lost", "product terminal holder or grant remained", 15)
        receipt["productTerminal"]["holderRemoved"] = True
        # A separate grant owner and case, retaining the immutable record ledger.
        NONCE = uuid.uuid4().hex
        prior_owner = first_product
        first_product, revoke_publisher, snapshot = start_product_grant(
            "product-revoke-grant", "productRevokeInitialGrant")
        need(first_product["activityInstanceId"] != prior_owner["activityInstanceId"],
             "recipient-grant-owner-lost", "product revoke reused prior owner")
        revoke_pid = revoke_publisher["publisherPid"]

        def product_revoke_ready():
            need(process(R, recipient_uid, "product-revoke-recipient", first_product["pid"]) == first_product["pid"]
                 and process(PRODUCT, product_uid, "product-revoke-publisher", revoke_pid) == revoke_pid,
                 "actor-mismatch", "product revoke actor changed")
            dump = shell("dumpsys", "activity", "activities")
            resumed = set(re.findall(r"(?m)^\s*(?:mResumedActivity|topResumedActivity|ResumedActivity):?\s*[=:]?\s*(ActivityRecord\{[^\n]+\})\s*$", dump))
            need(snapshot[1] in dump, "recipient-grant-owner-lost", "product revoke owner removed")
            state = shell("am", "get-uid-state", str(recipient_uid))
            match = re.fullmatch(r"(\d+)(?:\s*\([^)]*\))?", state)
            need(state in ("TOP", "PROCESS_STATE_TOP") or match is not None,
                 "provider-phase-runner-unsupported", "unparseable product revoke UID state")
            top = state in ("TOP", "PROCESS_STATE_TOP") or int(match[1]) == 2
            return snapshot[1] in resumed and top and no_grant()

        need(grant(first_product, publisher=PRODUCT, product_mode=True) == snapshot,
             "provider-phase-grant-lost", "product pre-revoke grant changed")
        _, revoke_action = product_command("revoke", grant_required=False)
        need(revoke_action["publisherPid"] == revoke_pid,
             "actor-mismatch", "product revoke action changed publisher PID")
        poll(product_revoke_ready, "provider-phase-grant-lost", "product live-owner revoke not observed", 15)
        need(product_revoke_ready(), "provider-phase-grant-lost", "product immediate revoke readiness changed")
        revoke_denied, _ = product_command("revoked-deny", grant_required=False)
        need(product_revoke_ready(), "provider-phase-grant-lost", "product owner or grant changed after denial")
        _, revoke_count = product_command("status", grant_required=False)
        need(revoke_count["publisherPid"] == revoke_pid and revoke_count["grantIssuedCount"] == 1,
             "provider-phase-grant-lost", "product post-revoke status changed publisher or count")
        poll(product_revoke_ready, "provider-phase-grant-lost", "product post-revoke owner/grant changed", 15)
        need(shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
             "provider-phase-runner-unsupported", "product revoke boot changed")
        product_command("finish-revoked", grant_required=False)
        poll(lambda: no_grant() and snapshot[1] not in shell("dumpsys", "activity", "activities"),
             "recipient-grant-owner-lost", "product revoked owner or grant remained", 15)
        receipt["productExplicitRevoke"] = {"actualReadDenied": True, "actualQueryDenied": True,
            "ownerStillTopAtDenial": True, "grantRemoved": True, "ownerRemovedAfterDenial": True,
            "grantCount": 1, "publisherPid": revoke_pid, "recipientPid": revoke_denied["pid"],
            "sameBoot": True}
        # Explicit revoke is not expiry or MIME mediation proof.

        # Canceled and abandoned product stages: stage A and B (fixed synthetic
        # bytes, never committed, never granted), cancel A, leave B abandoned in
        # the process, external kill, then the recreated production store must
        # have removed both with the committed set unchanged.
        mark("product-canceled")
        NONCE = uuid.uuid4().hex
        def product_cancel_command(phase, selector=None):
            inv = uuid.uuid4().hex
            rn, pn = slot(R, inv), slot(PRODUCT, inv)
            args = ("--es", "caseNonce", NONCE, "--es", "invocationId", inv, "--es", "phase", selector or phase)
            if selector:
                need("Error" not in shell("am", "start", "-n", R + "/.RecipientActivity", *args),
                     "missing-result", "product cancel recipient start failed")
            else:
                need("Broadcast completed" in shell("am", "broadcast", "-a", R + ".COMMAND", "-p", R, *args),
                     "missing-result", "product cancel command delivery failed")
            rr = record(R, inv, phase, 2, rn)
            pp = record(PRODUCT, inv, phase, 1, pn) if phase != "finish-canceled" else None
            recipient_actor(rr, recipient_uid, "product-" + phase + "-recipient")
            need(rr["released"] is True and rr["ownerFinished"] is False
                 and all(rr[k] is None for k in ("mime", "length", "sha256"))
                 and rr["exceptionClass"] == (None if phase == "finish-canceled" else "SecurityException"),
                 "provider-phase-grant-lost", "product uncommitted query/read did not both deny")
            if pp is not None:
                need(pp["publisherUid"] == product_uid
                     and process(PRODUCT, product_uid, "product-" + phase + "-publisher", pp["publisherPid"]) == pp["publisherPid"]
                     and pp["verifiedCallerPackage"] == R and pp["grantIssuedCount"] == 0
                     and pp["outcome"] == {"stage-uncommitted": "staged-uncommitted",
                                           "cancel-uncommitted": "canceled-uncommitted",
                                           "canceled-post-kill": "canceled-reconstructed"}[phase],
                     "actor-mismatch", "product cancel publisher identity, outcome or count")
            need(files(PRODUCT) == expected[PRODUCT] and files(R) == expected[R] and no_grant(),
                 "duplicate-extra-result", "unexpected product cancel record or grant")
            return rr, pp
        staged, stage_pub = product_cancel_command("stage-uncommitted", "product-stage-uncommitted")
        canceled, cancel_pub = product_cancel_command("cancel-uncommitted")
        same_owner(staged, canceled)
        cancel_pid = cancel_pub["publisherPid"]
        need(stage_pub["publisherPid"] == cancel_pid, "actor-mismatch", "product cancel changed publisher")
        def product_cancel_eligible():
            need(process(PRODUCT, product_uid, "product-cancel-pre-kill", cancel_pid) == cancel_pid
                 and process(R, recipient_uid, "product-cancel-pre-kill-recipient", staged["pid"]) == staged["pid"],
                 "provider-phase-runner-unsupported", "product cancel identity changed before kill")
            state = readiness(cancel_pid, PRODUCT, product_uid, PRODUCT_PROVIDER)
            return state if state["killEligible"] else None
        poll(product_cancel_eligible, "publisher-not-background", "product cancel publisher not eligible", 20)
        cancel_ready = product_cancel_eligible()
        need(cancel_ready is not None, "provider-phase-runner-unsupported", "product cancel kill readiness changed")
        receipt["productCancelTeardownSamples"] = 0
        shell("am", "kill", PRODUCT)  # verified job-owned synthetic proof APK only
        poll(lambda: process(PRODUCT, product_uid, "product-cancel-wait-absent", cancel_pid) is None,
             "provider-phase-runner-unsupported", "product cancel publisher PID did not disappear", 15)
        need(process(R, recipient_uid, "product-cancel-post-kill-recipient", staged["pid"]) == staged["pid"],
             "recipient-died-with-provider", "product cancel recipient changed")
        rebuilt, rebuilt_pub = product_cancel_command("canceled-post-kill")
        same_owner(staged, rebuilt)
        need(rebuilt_pub["publisherPid"] != cancel_pid
             and shell("cat", "/proc/sys/kernel/random/boot_id") == receipt["bootId"],
             "provider-phase-runner-unsupported", "product cancel not reconstructed in a new same-boot process")
        finished, _ = product_cancel_command("finish-canceled")
        same_owner(staged, finished)
        poll(lambda: no_grant() and not re.search(re.escape(R + "/.RecipientActivity") + r"[^\n]*\bt"
                                                  + str(staged["taskId"]) + r"\b",
                                                  shell("dumpsys", "activity", "activities")) or None,
             "recipient-grant-owner-lost", "product canceled owner or grant remained", 15)
        receipt["productCanceledAndAbandoned"] = {**cancel_ready, "stagesNeverResolvable": True,
            "canceledStageRemoved": True, "abandonedStageRemovedAfterRecreation": True,
            "committedSetUnchanged": True, "grantCount": 0, "queryReadDenied": True,
            "oldPublisherPid": cancel_pid, "newPublisherPid": rebuilt_pub["publisherPid"], "sameBoot": True}

        # Witness (c): real reboot invalidation of a granted entry. The same
        # installed recipient keeps only this case's received URI privately.
        mark("product-reboot-grant")
        NONCE = uuid.uuid4().hex
        reboot_owner, reboot_pub, snapshot = start_product_grant("product-reboot-grant", "productRebootInitialGrant")
        case_key = case_keys["productRebootInitialGrant"]
        committed_dir = "cache/atlas-share-v1/committed"
        def committed_names():
            return set(shell("run-as", PRODUCT, "ls", "-1", committed_dir).split())
        need({case_key + ".rec", case_key + ".bin", case_key + ".tok"} <= committed_names(),
             "provider-reboot-invalid", "reboot case entry not committed before reboot")
        need(shell("run-as", R, "ls", "-1", "files").split().count("reboot-" + NONCE + ".retained") == 1,
             "provider-reboot-invalid", "recipient reboot retention missing")
        def package_identity(pkg):
            dump = shell("dumpsys", "package", pkg)
            # PackageSignatures{<object id> ...} carries a per-boot Java object
            # identity (observed on API29); compare the signer digests, not it.
            lines = [re.sub(r"PackageSignatures\{[0-9a-f]+ ", "PackageSignatures{", l.strip())
                     for l in dump.splitlines()
                     if re.match(r"\s*(codePath|firstInstallTime|lastUpdateTime|signatures|versionCode|userId|appId)=", l)]
            need(len(lines) >= 4, "provider-reboot-invalid", "package identity unreadable for " + pkg)
            return (uid(pkg), shell("pm", "path", pkg), tuple(lines))
        identities = {pkg: package_identity(pkg) for pkg in (R, PRODUCT)}
        boot_count = shell("settings", "get", "global", "boot_count")
        need(boot_count.isdecimal(), "provider-reboot-invalid", "boot_count unreadable: " + repr(boot_count))
        receipt["productRebootGrantPositive"] = {"grantedQueryReadMime": True, "oneRealGrant": True,
                                                 "entryCommitted": True, "bootCount": int(boot_count)}
        mark("product-reboot")
        adb("reboot", timeout=60)
        run("adb", "-s", serial, "wait-for-device", timeout=240)
        poll(lambda: shell("getprop", "sys.boot_completed") == "1" or None,
             "provider-reboot-invalid", "sys.boot_completed not observed after reboot", 300)
        poll(lambda: "package:" + R in shell("pm", "list", "packages") or None,
             "provider-reboot-invalid", "package manager not ready after reboot", 60)
        # API 35 after a cold reboot accepted `am start` before the credential-
        # encrypted user storage and the launcher were up, and the probe activity
        # never ran (run 47475830902). Wait for the unlocked user and a resumed
        # top activity before starting the probe.
        poll(lambda: shell("getprop", "sys.user.0.ce_available") == "true" or None,
             "provider-reboot-invalid", "user 0 credential storage not available after reboot", 120)
        shell("wm", "dismiss-keyguard")
        shell("input", "keyevent", "82")
        poll(lambda: re.search(r"(?m)^\s*(topResumedActivity|mResumedActivity|ResumedActivity):?\s*[=:]?\s*ActivityRecord",
                               shell("dumpsys", "activity", "activities")) or None,
             "provider-reboot-invalid", "no resumed activity after reboot", 120)
        # API 35 run 47494916229: SystemUI applied its theme overlay ~5 s after the
        # probe started (ThemeOverlayController ready -> global config change
        # 0x80000000, assets paths), which relaunched every activity, so the
        # recipient lost its probe state and wrote no record. Wait for that
        # one-time post-boot overlay before starting the probe (API 31+).
        # A readiness wait, not a check: if the line never appears (other
        # images log differently) the probe proceeds and the wait is recorded.
        if API >= 31:
            waited_until = time.monotonic() + budget(90, "post-boot theme overlay")
            theme_ready = False
            while time.monotonic() < waited_until:
                if "ready with user 0" in shell("logcat", "-d", "-b", "main,system", "-s", "ThemeOverlayController:D"):
                    theme_ready = True
                    break
                time.sleep(2)
            receipt["postBootThemeOverlayReady"] = theme_ready
            if theme_ready:
                time.sleep(3)
        devices = [l.split()[0] for l in run("adb", "devices").splitlines()[1:] if l.strip().endswith("device")]
        need(devices == [serial], "provider-reboot-invalid", "not the same single emulator after reboot: " + repr(devices))
        new_boot_id = shell("cat", "/proc/sys/kernel/random/boot_id")
        new_boot_count = shell("settings", "get", "global", "boot_count")
        need(new_boot_id != receipt["bootId"] and new_boot_count.isdecimal() and int(new_boot_count) > int(boot_count),
             "provider-reboot-invalid", "boot identity did not change: count " + repr(boot_count) + " -> " + repr(new_boot_count))
        need({pkg: package_identity(pkg) for pkg in (R, PRODUCT)} == identities,
             "provider-reboot-invalid", "package installation, signature or UID changed across reboot")
        # Any process now is necessarily new (boot identity changed). The recipient
        # has no boot receiver and must be absent; ATLAS may legitimately be
        # started by its own boot-time components, which runs provider cleanup.
        need(process(R, recipient_uid, "product-reboot-recipient-absent") is None,
             "provider-reboot-invalid", "recipient process present before probe")
        product_started_at_boot = process(PRODUCT, product_uid, "product-reboot-publisher-before-probe") is not None
        need(no_grant(), "provider-reboot-invalid", "grant present after reboot before probe")
        entry_before_probe = {case_key + ".rec", case_key + ".bin"} <= committed_names()
        mark("product-reboot-probe")
        inv = uuid.uuid4().hex
        rn, pn = slot(R, inv), slot(PRODUCT, inv)
        started = shell("am", "start", "-W", "-n", R + "/.RecipientActivity", "--es", "caseNonce", NONCE,
                        "--es", "invocationId", inv, "--es", "phase", "product-reboot-probe")
        need("Error" not in started, "missing-result", "reboot probe recipient start failed: " + started)
        try:
            probe = record(R, inv, "reboot-probe", 2, rn, seconds=60)
            probe_pub = record(PRODUCT, inv, "reboot-probe", 1, pn, seconds=60)
        except Failed:
            # Raw post-reboot state into the command journal (failure-diagnostics.json).
            for diag in (("dumpsys", "activity", "activities"), ("dumpsys", "window", "windows"),
                         ("dumpsys", "window", "policy"), ("ps", "-A", "-o", "USER,PID,NAME"),
                         ("logcat", "-d", "-v", "threadtime", "-t", "3000")):
                try:
                    shell(*diag)
                except Failed:
                    pass
            raise
        recipient_actor(probe, recipient_uid, "product-reboot-probe-recipient")
        need(probe["exceptionClass"] == "SecurityException"
             and all(probe[k] is None for k in ("mime", "length", "sha256")),
             "provider-reboot-invalid", "post-reboot grant, MIME, query or read not denied: "
             + repr(probe["exceptionClass"]))
        need(probe_pub["publisherUid"] == product_uid and probe_pub["verifiedCallerPackage"] == R
             and probe_pub["outcome"] == "reboot-invalidated" and probe_pub["grantIssuedCount"] == 1,
             "provider-reboot-invalid", "provider cleanup witness: " + repr(probe_pub["outcome"]))
        need(no_grant(), "provider-reboot-invalid", "grant present after reboot probe")
        need(not ({case_key + ".rec", case_key + ".bin", case_key + ".tok"} & committed_names()),
             "provider-reboot-invalid", "invalidated derivative or record remained")
        poll(lambda: not any(f.endswith(".retained") for f in shell("run-as", R, "ls", "-1", "files").split()) or None,
             "provider-reboot-invalid", "recipient reboot retention not deleted", 15)
        need(files(PRODUCT) == expected[PRODUCT] and files(R) == expected[R],
             "duplicate-extra-result", "unexpected reboot probe record")
        receipt["productRebootInvalidation"] = {"realReboot": True, "sameEmulator": True,
            "bootIdChanged": True, "bootCountBefore": int(boot_count), "bootCountAfter": int(new_boot_count),
            "samePackagesSignaturesUids": True, "newProcesses": True, "noReinstallRevokeOrRegrant": True,
            "grantAbsentBeforeAndAfterProbe": True, "queryReadDenied": True, "mimeNull": True,
            "legacyMediation": API <= 33, "providerCleanupRemovedCaseEntry": True,
            "recipientRetentionDeleted": True, "recipientPid": probe["pid"],
            "productProcessStartedAtBoot": product_started_at_boot,
            "entryPresentAfterBootBeforeProbe": entry_before_probe,
            "publisherPid": probe_pub["publisherPid"]}
        receipt["bootIdAfterReboot"] = new_boot_id
        mark("product-complete")
        receipt["expiryProofBoundary"] = ("JVM boundary tests of ShareDerivativeStore plus on-device production "
            "clock/record wiring (deadline = publication + 86,400,000 ms, boot = BOOT_COUNT) plus real reboot "
            "invalidation. Real on-device passage of 24 hours is not exercised.")
        receipt["completeHarness"] = True
        receipt["outcome"] = "product-provider-proof-pass"
    else:
        receipt["outcome"] = "record-integrity-probe-pass"
except Exception as e:
    record_failure(receipt, e)
    # Raw app-side records into the command journal: proof-control failures and
    # the provider/store failure log (tag AtlasShare), plus recent logcat.
    if serial is not None:
        for diag in (("run-as", PRODUCT, "cat", "files/proof-control-failures.log"),
                     ("logcat", "-d", "-v", "threadtime", "-s", "AtlasShare:V", "AtlasShareProof:V"),
                     ("logcat", "-d", "-v", "threadtime", "-t", "3000")):
            try:
                shell(*diag)
            except Exception:
                pass
finally:
    if receipt["outcome"] == "failed":
        receipt["budget"]["failedPhase"] = budget_state["phase"]
    mark("cleanup")
    budget_state["cleanup"] = True
    for pkg in reversed(installed):
        try:
            need("Success" in adb("uninstall", pkg, timeout=60),
                 "provider-phase-runner-unsupported", "cleanup")
        except Exception as e:
            record_failure(receipt, e, cleanup_package=pkg)
    if receipt["outcome"] == "failed":
        diagnostic_path = EVIDENCE.with_name("failure-diagnostics.json")
        receipt["failureDiagnostics"] = diagnostic_path.name
        diagnostic_path.write_text(json.dumps({"head": HEAD, "pr": receipt["pr"], "api": API,
                                               "commandJournal": command_journal,
                                               "primaryFailure": receipt.get("primaryFailure"),
                                               "cleanupFailures": receipt.get("cleanupFailures", [])},
                                              indent=2) + "\n")
    receipt["budget"]["totalElapsedSeconds"] = round(time.monotonic() - BUDGET_START, 3)
    receipt["budget"]["remainingWorkSeconds"] = round(BUDGET_START + BUDGET_WORK_SECONDS - time.monotonic(), 3)
    EVIDENCE.write_text(json.dumps(receipt, indent=2) + "\n")
print("share-provider capability probe:", receipt["outcome"])
if receipt["outcome"] not in ("record-integrity-probe-pass", "product-provider-proof-pass"):
    print("share-provider process diagnostics:", json.dumps({
        key: receipt.get(key) for key in ("lastProcessObservation", "lastPostKillProcessObservation",
                                          "postKillTeardownSamples", "postKillAbsenceObserved")
    }, separators=(",", ":")))
    if "revokeReadinessSamples" in receipt:
        print("share-provider revoke diagnostics:", json.dumps({
            "samples": receipt["revokeReadinessSamples"],
            "failureBeforeCleanup": receipt.get("failureBeforeCleanup"),
            "failure": receipt["failure"]}, separators=(",", ":")))
    print("Full failure record: share-proof-api-" + str(API) + "/"
          + receipt["failureDiagnostics"] + " (same workflow run artifact)")
    sys.exit(receipt["failure"])
PY
