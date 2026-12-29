import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

// SORT-UI #1797 (Lukas 2026-12-10: "drop down values instead of a list with a
// checkbox", "integrated into the general ui instead of a separate popup"):
// every screen sorts on the one shared AtlasOrderLine. This fails when a
// screen builds its own sort sheet or sort menu again.
const mainRoot = fileURLToPath(new URL("../../app/src/main/java/", import.meta.url));
function kotlinFiles(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? kotlinFiles(path) : path.endsWith(".kt") ? [path] : [];
  });
}

test("no screen builds its own sort sheet or sort menu", () => {
  const offenders = [];
  for (const file of kotlinFiles(mainRoot)) {
    const text = readFileSync(file, "utf8");
    // A composable whose name says it is a sort sheet, menu, dialog or popup.
    for (const m of text.matchAll(/fun\s+(\w*Sort\w*(?:Sheet|Menu|Dialog|Popup))\s*\(/g)) {
      offenders.push(`${file.slice(mainRoot.length)}: fun ${m[1]}`);
    }
    // A bottom sheet whose title is "Sort by" / "Sort people".
    if (/ModalBottomSheet[\s\S]{0,800}Text\(\s*"Sort (by|people)"/.test(text)) {
      offenders.push(`${file.slice(mainRoot.length)}: ModalBottomSheet titled Sort`);
    }
  }
  assert.deepEqual(offenders, [], "use featuredesign/AtlasOrderLine instead:\n" + offenders.join("\n"));
});

test("the shared line words direction by key and is used by every sorting screen", () => {
  const line = readFileSync(join(mainRoot, "nl/atlas/gallery/featuredesign/AtlasOrderLine.kt"), "utf8");
  for (const words of ["Newest first", "Oldest first", "Largest first", "Smallest first",
    "A to Z", "Z to A", "Shuffled"]) assert.match(line, new RegExp(words));
  assert.match(line, /DropdownMenu\(/);
  assert.doesNotMatch(line, /RadioButton\(|Checkbox\(/);
  for (const screen of ["nl/atlas/gallery/PhotosHeader.kt",
    "nl/atlas/gallery/featurealbums/AtlasAlbumsScreen.kt",
    "nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt"]) {
    assert.match(readFileSync(join(mainRoot, screen), "utf8"), /AtlasOrderLine\(/, screen);
  }
});
