// LIFE-1 (#1793): confirmed writes must be owned by the application, not the
// screen's rememberCoroutineScope. Read-only work stays screen-scoped.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = p => readFileSync(p, 'utf8');
const person = read('app/src/main/java/nl/atlas/gallery/PersonPageRoute.kt');
const reviews = read('app/src/main/java/nl/atlas/gallery/PeopleDiscoveryHost.kt');
const dna = read('app/src/main/java/nl/atlas/gallery/PhotoDnaHost.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const app = read('app/src/main/java/nl/atlas/gallery/AtlasApplication.kt');
const runner = read('app/src/main/java/nl/atlas/gallery/UserEditScope.kt');
const root = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');

assert.match(app, /val userEdits = UserEditScope/);
assert.match(root, /LocalUserEdits provides/);
assert.match(root, /UserEditFeedbackBinding\(selectionResults\)/);
assert.match(root, /feedback.attach\(selectionResults\)/);
assert.match(person, /userEdits.submit\("People review"/);
assert.match(person, /userEdits.submit\("Person cover"/);
assert.match(person, /userEdits.submit\("Automatic person cover"/);
assert.match(reviews, /userEdits.submit\("People decision"/);
assert.match(reviews, /userEdits.submit\("People cluster review"/);
assert.match(dna, /userEdits.submit\("Declutter Keep"/);
assert.match(viewer, /userEdits.submit\("Save video frame"/);
assert.match(runner, /CoroutineScope\(SupervisorJob\(\) \+ dispatcher\)/);
assert.match(runner, /withContext\(io\) \{ write\(\) \}/);
assert.match(person, /val searchSnapshot by produceState/);
assert.match(dna, /LaunchedEffect\(shown, accessible\)/);
console.log('LIFE-1: confirmed writes use process scope; reads remain route-owned');
