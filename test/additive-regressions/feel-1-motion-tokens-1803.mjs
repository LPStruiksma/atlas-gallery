// FEEL-1 (#1803): one motion language. Every spring/tween spec comes from
// AtlasMotion, so each movement is Rigid, Elastic or Quick with the values in
// docs/design/MOTION.md. Static source contract, run by autodev-ci.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

const root = "app/src/main/java";
const motionPath = join(root, "nl/atlas/gallery/featuredesign/AtlasMotion.kt");
const motionDoc = "docs/design/MOTION.md";

function kotlinFiles(dir) {
  return readdirSync(dir, { withFileTypes: true }).flatMap(entry => {
    const path = join(dir, entry.name);
    return entry.isDirectory() ? kotlinFiles(path) : entry.isFile() && path.endsWith(".kt") ? [path] : [];
  });
}

export function rawSpecs(source) {
  // Drop comments and strings first: prose may name spring( or tween(.
  const code = source
    .replace(/"""[\s\S]*?"""/g, " ")
    .replace(/"(?:\\.|[^"\\])*"/g, " ")
    .replace(/\/\*[\s\S]*?\*\//g, " ")
    .replace(/\/\/[^\n]*/g, " ");
  // A bare or qualified call (androidx.compose.animation.core.tween(...)),
  // but not a word that merely ends in it (between(), springBack()).
  return [...code.matchAll(/(?<![A-Za-z0-9_])(?:[A-Za-z0-9_]+\.)*(spring|tween)\s*(?:<[^>]*>)?\s*\(/g)]
    .map(match => match[0].trim());
}

test("rawSpecs finds bare, qualified and generic calls and ignores look-alikes", () => {
  assert.deepEqual(rawSpecs("val a = tween(200)"), ["tween("]);
  assert.deepEqual(rawSpecs("x = androidx.compose.animation.core.spring(dampingRatio = 1f)"),
    ["androidx.compose.animation.core.spring("]);
  assert.deepEqual(rawSpecs("tween<Float>(10)"), ["tween<Float>("]);
  assert.deepEqual(rawSpecs("between(a, b); springBack(); AtlasMotion.rigid()"), []);
  assert.deepEqual(rawSpecs("// spring(1f)\n/* tween(2) */ val s = \"tween(3)\""), []);
});

test("spring( and tween( appear only in AtlasMotion.kt", () => {
  const files = kotlinFiles(root);
  assert.ok(files.includes(motionPath), "AtlasMotion.kt must exist");
  const violations = files.filter(file => file !== motionPath).flatMap(file =>
    rawSpecs(readFileSync(file, "utf8")).map(call => file + ": " + call));
  assert.deepEqual(violations, [],
    "use AtlasMotion.rigid/layout/elastic/elasticSnap/quickIn/quickOut/loop instead of a raw spec");
});

test("AtlasMotion names the three kinds and MOTION.md documents every token", () => {
  const motion = readFileSync(motionPath, "utf8");
  const doc = readFileSync(motionDoc, "utf8");
  for (const kind of ["Rigid", "Elastic", "Quick"]) {
    assert.ok(motion.includes(`**${kind}**`), "AtlasMotion.kt must describe " + kind);
    assert.ok(doc.includes(kind), "MOTION.md must describe " + kind);
  }
  const constants = [...motion.matchAll(/const val ([A-Z_]+) = /g)].map(m => m[1]);
  assert.ok(constants.length >= 10, "expected the motion constants, found " + constants.join(","));
  const missing = constants.filter(name => !doc.includes(name));
  assert.deepEqual(missing, [], "MOTION.md must list every AtlasMotion constant");
});
