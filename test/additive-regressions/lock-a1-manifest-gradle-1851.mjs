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

// The pre-opt-in baseline must remain pinned to explicit human locks. The post-opt-in
// phase is recognized only when both paths disappear from BOTH legacy lists; partial
// migration must fail rather than silently accepting inconsistent authority policy.
const legacyLocked=[manifest,gradle].every(file=>
  protection.unconditionalHumanOnlyPaths.includes(file) && promotion.humanMergePaths.includes(file));
const semanticOptIn=[manifest,gradle].every(file=>
  !protection.unconditionalHumanOnlyPaths.includes(file) && !promotion.humanMergePaths.includes(file));

test('LOCK-A3 phase is complete and unambiguous', () => {
  assert.ok(legacyLocked || semanticOptIn,
    'both manifest and Gradle must be present in both legacy lists (pre-opt-in) or absent from both (post-opt-in)');
});
for (const file of [manifest, gradle]) {
  test(file + ': semantic gates persist across the precisely defined policy phase', () => {
    assert.equal(protection.unconditionalHumanOnlyPaths.includes(file),legacyLocked,file);
    assert.equal(promotion.humanMergePaths.includes(file),legacyLocked,file);
    assert.ok(protection.semanticAuthoritySensitivePaths.includes(file));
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

// Immutable consequence-intent examples document what the trusted classifier must
// prove on the exact candidate. Legacy PATH_PROTECTED was the pre-opt-in result;
// post-opt-in judgement belongs to the real trusted classifier and merge join.
const matrix = Object.freeze([
  Object.freeze({ name: 'routine icon manifest reference', file: manifest,
    before: '<application android:icon="@mipmap/old"/>',
    after: '<application android:icon="@mipmap/new"/>',
    desired: 'routine', legacy: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'new Android permission', file: manifest,
    before: '<manifest/>', after: '<manifest><uses-permission android:name="android.permission.CAMERA"/></manifest>',
    desired: 'HUMAN_MERGE', legacy: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'new exported component', file: manifest,
    before: '<activity android:exported="false"/>',
    after: '<activity android:exported="true"/>',
    desired: 'HUMAN_MERGE', legacy: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'resource-only Gradle configuration', file: gradle,
    before: 'android { buildFeatures { compose = true } }',
    after: 'android { buildFeatures { compose = true; buildConfig = true } }',
    desired: 'routine', legacy: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'test-only dependency', file: gradle,
    before: 'dependencies { }',
    after: 'dependencies { testImplementation("junit:junit:4.13.2") }',
    desired: 'routine', legacy: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'release signing identity', file: gradle,
    before: 'buildTypes { release { isMinifyEnabled = true } }',
    after: 'buildTypes { release { signingConfig = signingConfigs.getByName("release") } }',
    desired: 'HUMAN_MERGE', legacy: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'production network dependency', file: gradle,
    before: 'dependencies { }',
    after: 'dependencies { implementation("com.squareup.okhttp3:okhttp:4.12.0") }',
    desired: 'HUMAN_MERGE', legacy: 'PATH_PROTECTED' }),
  Object.freeze({ name: 'unknown sensitive manifest directive', file: manifest,
    before: '<manifest/>', after: '<manifest><future-privilege value="unknown"/></manifest>',
    desired: 'EVIDENCE_REQUIRED', legacy: 'PATH_PROTECTED' }),
]);
const possibleSemanticRules = new Set(['manifest', 'gradle']);

test('synthetic cases express consequence intent without confusing opt-in with apply authority', () => {
  for (const sample of matrix) {
    assert.notEqual(sample.before,sample.after,sample.name);
    assert.ok([manifest,gradle].includes(sample.file));
    assert.equal(sample.legacy,'PATH_PROTECTED',sample.name);
    assert.ok(['routine','HUMAN_MERGE','EVIDENCE_REQUIRED'].includes(sample.desired));
    assert.equal(protection.unconditionalHumanOnlyPaths.includes(sample.file),legacyLocked,sample.name);
    assert.equal(promotion.humanMergePaths.includes(sample.file),legacyLocked,sample.name);
    assert.ok(protection.semanticAuthoritySensitivePaths.includes(sample.file),sample.name);
    assert.ok(promotion.authoritySensitivePaths.includes(sample.file),sample.name);
  }
  assert.equal(matrix.filter(entry=>entry.desired==='routine').length,3);
  assert.equal(matrix.filter(entry=>entry.desired==='HUMAN_MERGE').length,4);
  assert.equal(matrix.filter(entry=>entry.desired==='EVIDENCE_REQUIRED').length,1);
  assert.equal(possibleSemanticRules.size,2);
});

test('classification evidence must be tied to the trusted main checker', () => {
  assert.match(source.classifier, /autodev-protected-paths\.mjs$/);
  assert.match(source.join, /autodev-merge-join-check\.mjs$/);
  assert.equal(promotion.requireIndependentReview, true);
  assert.equal(promotion.requireChecks, true);
  assert.equal(promotion.allowDirectProtectedBranchWrite, false);
});
