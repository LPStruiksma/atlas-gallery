// COLLECT-1 (#576): what the types in Collections never do. What they do is in the MediaTypes*JvmTest classes.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const code = (path) => readFileSync('app/src/main/java/nl/atlas/gallery/' + path, 'utf8')
  .replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');

// Nothing is guessed from a name or a picture's shape.
assert.doesNotMatch(code('featuresearch/MediaTypeClassifier.kt'),
  /record\.(name|widthPixels|heightPixels|relativePath)/);
// Photos are only read.
assert.doesNotMatch(code('featuremedia/FileMarkStore.kt'),
  /contentResolver\.(insert|update|delete)|openOutputStream|"rw"|"w"/);
console.log('COLLECT-1 media types contract passed');
