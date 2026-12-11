import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// G985 LOCK-A1: regression evidence against trusted live-main AutoDev classification.
// These are source-contract assertions, NOT a stand-in for a passing join on an actual
// manifest/Gradle PR. Any future classifier must earn a new executable semantic proof.
const config = JSON.parse(readFileSync(new URL('../../.autodev/project.json', import.meta.url), 'utf8'));
const manifest = 'app/src/main/AndroidManifest.xml';
const gradle = 'app/build.gradle.kts';
const protection = config.authority.protection;
const promotion = config.promotion;
const source = {
  classifier: 'https://github.com/LPStruiksma/autodev/blob/main/bin/autodev-protected-paths.mjs',
  join: 'https://github.com/LPStruiksma/autodev/blob/main/bin/autodev-merge-join-check.mjs',
};

for (const file of [manifest, gradle]) {
  test(file + ': all current human gates remain explicit', () => {
    assert.ok(protection.unconditionalHumanOnlyPaths.includes(file));
    assert.ok(protection.semanticAuthoritySensitivePaths.includes(file));
    assert.ok(promotion.humanMergePaths.includes(file));
    assert.ok(promotion.authoritySensitivePaths.includes(file));
    assert.ok(protection.evaluationCanaryFrozenPaths.includes(file));
  });
}

test('independent candidate and tenant hard floors remain unchanged', () => {
  for (const prefix of ['.autodev/**', '.github/**', 'eval/held-out/**']) {
    assert.ok(protection.candidateHardWriteDenied.includes(prefix));
  }
  assert.equal(protection.tenantLocalNarrowing.candidateExecutionBoundary, 'narrow-only');
  assert.equal(protection.tenantLocalNarrowing.platformHardFloorOverride, 'forbidden');
  assert.ok(protection.candidateHardReadDenied.includes('eval/held-out/**'));
});

test('release and signer boundaries stay protected', () => {
  for (const file of ['gradle.properties', 'scripts/p0_termux_owner_sign.sh']) {
    assert.ok(protection.unconditionalHumanOnlyPaths.includes(file));
    assert.ok(promotion.humanMergePaths.includes(file));
  }
  assert.ok(config.authority.forbiddenPaths.includes('signing/**'));
  assert.ok(config.authority.humanOnly.includes('stable-apk-signing-and-key-access'));
  assert.ok(config.authority.humanOnly.includes('credentials-and-new-access'));
});

// Immutable test cases clarify the distinction that the trusted classifier currently
// cannot make. Expected HUMAN_MERGE is based on *today's actual config*, not a claim
// that the regexes below are an adequate or trusted production classifier.
const matrix = Object.freeze([
  Object.freeze({ name: 'routine icon manifest reference', file: manifest,
    before: '<application android:icon="@mipmap/old"/>',
    after: '<application android:icon="@mipmap/new"/>',
    desired: 'routine', current: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'new Android permission', file: manifest,
    before: '<manifest/>', after: '<manifest><uses-permission android:name="android.permission.CAMERA"/></manifest>',
    desired: 'HUMAN_MERGE', current: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'new exported component', file: manifest,
    before: '<activity android:exported="false"/>',
    after: '<activity android:exported="true"/>',
    desired: 'HUMAN_MERGE', current: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'resource-only Gradle configuration', file: gradle,
    before: 'android { buildFeatures { compose = true } }',
    after: 'android { buildFeatures { compose = true; buildConfig = true } }',
    desired: 'routine', current: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'test-only dependency', file: gradle,
    before: 'dependencies { }',
    after: 'dependencies { testImplementation("junit:junit:4.13.2") }',
    desired: 'routine', current: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'release signing identity', file: gradle,
    before: 'buildTypes { release { isMinifyEnabled = true } }',
    after: 'buildTypes { release { signingConfig = signingConfigs.getByName("release") } }',
    desired: 'HUMAN_MERGE', current: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'production network dependency', file: gradle,
    before: 'dependencies { }',
    after: 'dependencies { implementation("com.squareup.okhttp3:okhttp:4.12.0") }',
    desired: 'HUMAN_MERGE', current: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'unknown sensitive manifest directive', file: manifest,
    before: '<manifest/>', after: '<manifest><future-privilege value="unknown"/></manifest>',
    desired: 'EVIDENCE_REQUIRED', current: 'PATH_PROTECTED' }),
]);
const possibleSemanticRules = new Set(['manifest', 'gradle']);

test('synthetic examples show missing positive classification, not a bypass', () => {
  for (const sample of matrix) {
    assert.notEqual(sample.before, sample.after, sample.name);
    assert.ok([manifest, gradle].includes(sample.file));
    assert.equal(sample.current, 'PATH_PROTECTED', sample.name);
    assert.ok(['routine', 'HUMAN_MERGE', 'EVIDENCE_REQUIRED'].includes(sample.desired));
    // Present day: explicit promotion.humanMergePaths + unconditionalHumanOnlyPaths
    // are dominant even when the file is also listed as semantic.
    assert.ok(protection.unconditionalHumanOnlyPaths.includes(sample.file), sample.name);
    assert.ok(promotion.humanMergePaths.includes(sample.file), sample.name);
  }
  assert.equal(matrix.filter((entry) => entry.desired === 'routine').length, 3);
  assert.equal(matrix.filter((entry) => entry.desired === 'HUMAN_MERGE').length, 4);
  assert.equal(matrix.filter((entry) => entry.desired === 'EVIDENCE_REQUIRED').length, 1);
  assert.equal(possibleSemanticRules.size, 2);
});

test('classification evidence must be tied to the trusted main checker', () => {
  assert.match(source.classifier, /autodev-protected-paths\.mjs$/);
  assert.match(source.join, /autodev-merge-join-check\.mjs$/);
  assert.equal(promotion.requireIndependentReview, true);
  assert.equal(promotion.requireChecks, true);
  assert.equal(promotion.allowDirectProtectedBranchWrite, false);
});
