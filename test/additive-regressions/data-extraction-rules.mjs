import assert from "node:assert/strict";
import { readFileSync, existsSync } from "node:fs";

// PRIV-4 #1239: keep ATLAS's app data out of cloud Auto Backup and Android 12+
// device-to-device transfer. allowBackup="false" stays; the packaged rules
// exclude "." in every documented domain, in both sections, with no includes.
const manifest = readFileSync("app/src/main/AndroidManifest.xml", "utf8");
const app = manifest.slice(manifest.indexOf("<application"), manifest.indexOf(">", manifest.indexOf("<application")));
assert.match(app, /android:allowBackup="false"/, "allowBackup must stay false");
assert.match(app, /android:dataExtractionRules="@xml\/atlas_data_extraction_rules"/, "manifest must reference the rules");
assert.doesNotMatch(app, /android:fullBackupContent=/, "no legacy include/exclude list: allowBackup=false covers Android 11 and lower");
assert.doesNotMatch(manifest, /android:backupAgent=/, "no backup agent");

const rulesPath = "app/src/main/res/xml/atlas_data_extraction_rules.xml";
assert.ok(existsSync(rulesPath), "rules XML must be packaged under res/xml");
const rules = readFileSync(rulesPath, "utf8").replace(/<!--[\s\S]*?-->/g, "");
assert.match(rules, /^\s*<\?xml[^>]*\?>\s*<data-extraction-rules>/, "root element is data-extraction-rules");
assert.doesNotMatch(rules, /<include\b/, "no <include>: nothing is opted back in");
assert.doesNotMatch(rules, /cross-platform-transfer/, "no claim about cross-platform transfer");
const domains = ["root", "file", "database", "sharedpref", "external",
    "device_root", "device_file", "device_database", "device_sharedpref"];
for (const section of ["cloud-backup", "device-transfer"]) {
    const re = new RegExp(`<${section}(\\s[^>]*)?>([\\s\\S]*?)</${section}>`, "g");
    const blocks = [...rules.matchAll(re)];
    assert.equal(blocks.length, 1, `exactly one <${section}>`);
    assert.equal(blocks[0][1] ?? "", "", `<${section}> takes no attributes`);
    const excludes = [...blocks[0][2].matchAll(/<exclude\s+domain="([^"]+)"\s+path="([^"]*)"\s*\/>/g)]
        .map((m) => `${m[1]}:${m[2]}`).sort();
    assert.deepEqual(excludes, domains.map((d) => `${d}:.`).sort(), `${section} excludes "." in all nine domains`);
    const tags = blocks[0][2].match(/<[a-z-]+/g) ?? [];
    assert.deepEqual([...new Set(tags)], ["<exclude"], `${section} holds only excludes`);
}

// The #573 comment describes the current checks and no longer claims a live grant.
const note = manifest.slice(manifest.indexOf("<!-- #573 Phase B"), manifest.indexOf("-->", manifest.indexOf("<!-- #573 Phase B")));
assert.ok(note.length > 0, "#573 comment present");
assert.doesNotMatch(note, /live grant/);
assert.match(note, /content:\/\/ only/);
assert.match(note, /provider MIME type/);
assert.match(note, /item must open for ATLAS \(a caller grant\s+or ATLAS's own media permission\)/);
assert.match(note, /secure review alone shows over the\s+lock screen/);

// The D2D probe is its own script, called once from the upgrade phase only,
// before the People upgrade proof installs the baseline.
const harness = readFileSync("scripts/ci_android_upgrade_emulator.sh", "utf8");
const calls = harness.match(/bash scripts\/ci_d2d_transfer_probe\.sh/g) ?? [];
assert.equal(calls.length, 1, "one probe call");
const call = harness.indexOf("bash scripts/ci_d2d_transfer_probe.sh");
const upgradeStart = harness.indexOf('if [[ "$run_upgrade" == "1" ]]; then');
assert.ok(upgradeStart >= 0 && call > upgradeStart, "probe runs inside the upgrade phase");
assert.ok(call < harness.indexOf('adb install -r "$BASE"'), "probe runs before the People upgrade proof");
const probe = readFileSync("scripts/ci_d2d_transfer_probe.sh", "utf8");
assert.match(probe, /backup_enable_d2d_test_mode/);
assert.match(probe, /com\.google\.android\.gms\/\.backup\.migrate\.service\.D2dTransport/);
assert.match(probe, /ro\.kernel\.qemu/, "probe guards a disposable emulator");
assert.match(probe, /restore_settings/, "probe restores prior transport and settings");

const doc = readFileSync("docs/NATIVE_PEOPLE_BACKUP_VALIDATION.md", "utf8");
assert.match(doc, /PRIV-4/);
assert.match(doc, /device-to-device/i);
console.log("PASS: PRIV-4 data extraction rules, #573 comment, D2D probe hook");
