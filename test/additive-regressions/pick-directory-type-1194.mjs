import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const source = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/featureintents/ExternalIntentContract.kt', import.meta.url), 'utf8');
const factory = source.slice(source.indexOf('fun of(requested:'), source.indexOf('private fun normaliseMime'));
assert.match(factory, /"vnd\.android\.cursor\.dir\/image"\s*->\s*"image\/\*"/, 'legacy image directory requests must map to image wildcard');
assert.match(factory, /"vnd\.android\.cursor\.dir\/video"\s*->\s*"video\/\*"/, 'legacy video directory requests must map to video wildcard');
const resultCheck = source.slice(source.indexOf('fun accepts('), source.indexOf('override fun equals'));
assert.doesNotMatch(resultCheck, /vnd\.android\.cursor\.dir/, 'provider result MIME must not be widened');
