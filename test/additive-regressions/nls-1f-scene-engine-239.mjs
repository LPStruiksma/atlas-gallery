import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';

const base = 'app/src/main/java/nl/atlas/gallery/featurevisual/';
const engine = readFileSync(base + 'search/VisualQueryEngine.kt', 'utf8');
const encoder = readFileSync(base + 'nls/SceneTextEncoder.kt', 'utf8');
assert.match(engine, /fun searchScene\(/);
assert.match(engine, /SceneQueryNormalizer\.normalize/);
assert.match(engine, /SceneCandidateRanking\.rank/);
assert.match(encoder, /verifiedModel\(\)/);
assert.match(encoder, /SiglipModelFile\.materialize/);
assert.match(encoder, /LongBuffer\.wrap/);
assert.doesNotMatch(encoder, /\.setUp\(|\.fetch\(/);
