import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

// Collections must use the exact grant + refresh ticket, not Pictures' deliberately
// permissive cached display snapshot. JVM tests exercise the real predicate.
const host = readFileSync("app/src/main/java/nl/atlas/gallery/MainActivity.kt", "utf8");
const landing = host.slice(host.indexOf("tab == 1 && collectionsLandingOpen -> {"),
    host.indexOf("tab == 1 -> Column", host.indexOf("tab == 1 && collectionsLandingOpen -> {")));
assert.ok(landing.length > 0, "missing Collections host route");
assert.match(landing, /val albumMembers = if \(collectionsGrant == null\) emptyList\(\)/);
assert.match(landing, /currentCollectionsGrant\(currentPublication, actual, awaitingScopedRefresh\)/);
assert.match(landing, /media, renderedPeople,\s*collectionsGrant, renderedHidden/);
assert.match(landing, /nativeProjection, media, roster, collectionsGrant, renderedHidden/);
assert.match(landing, /collectionsGrant == null -> CollectionLoad\.LOADING/);
