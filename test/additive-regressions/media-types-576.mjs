// COLLECT-1 (#576): what the rows "By type" in Collections are made of. Source contract only.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const base = 'app/src/main/java/nl/atlas/gallery/';
const read = (path) => readFileSync(base + path, 'utf8');
const code = (path) => read(path).replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
const classifier = code('featuresearch/MediaTypeClassifier.kt');
const collection = read('featurealbums/MediaTypeCollections.kt');
const store = code('featuremedia/FileMarkStore.kt');
const main = read('MainActivity.kt');

// Nothing is guessed from a name or a picture's shape.
assert.doesNotMatch(classifier, /record\.(name|widthPixels|heightPixels|relativePath)/);
// Row and page use the one rule, off the main thread, on the list Pictures shows.
assert.equal(collection.split('MediaTypeClassifier.isOfType(').length - 1, 2);
assert.match(collection, /withContext\(Dispatchers\.Default\) \{ count\(\) \}/);
assert.match(collection, /withContext\(Dispatchers\.IO\) \{ ask\(/);
assert.match(main, /val filled = rememberFilledCollections\(curationSource, publishedGallery\.epoch,/);
// Photos are only read: the store writes its own file and nothing else.
assert.match(read('featuremedia/FileMarkStore.kt'), /noBackupFilesDir/);
assert.doesNotMatch(store, /contentResolver\.(insert|update|delete)|openOutputStream|"rw"|"w"/);
// A route no folder can have.
assert.match(collection, /private const val TYPE_ROUTE = "\\u0000media-type"/);
console.log('COLLECT-1 media types contract passed');
