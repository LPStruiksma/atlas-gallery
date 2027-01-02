import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const codec = readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/featurepersistence/NativePeopleNamesBackup.kt', import.meta.url), 'utf8');
const source = (start, end) => {
  const a = codec.indexOf(start);
  assert.ok(a >= 0, `Missing codec section: ${start}`);
  const b = end ? codec.indexOf(end, a + start.length) : codec.length;
  assert.ok(b > a, `Missing codec section boundary: ${end}`);
  return codec.slice(a, b);
};
const schema = source('data class NativePeopleNamesSnapshot(', '\n)');
const encode = source('fun encode(snapshot:', 'fun decode(document:');
const decode = source('fun decode(document:', 'private fun validate(');
const validate = source('private fun validate(');

// Inventory only: these are invented opaque tokens, not owner People data.
const syntheticFace = 'a'.repeat(32);
const syntheticPerson = 'person_test_01';
assert.match(syntheticFace, /^[0-9a-f]{32}$/);
assert.match(syntheticPerson, /^[a-zA-Z0-9_-]{1,128}$/);

test('v5 header (#2343), v4 (YEARS-1 #586), v3 (HUB-1A #210), v2 (COVER-3 #167) and legacy v1 decoder remain explicitly supported', () => {
  assert.match(codec, /private const val VERSION\s*=\s*5\b/, 'v5 declaration changed: inventory the version migration');
  assert.match(codec, /private const val VERSION_COVERS\s*=\s*2\b/, 'v2 (covers) declaration missing');
  assert.match(codec, /private const val VERSION_MIXED\s*=\s*3\b/, 'v3 (mixed groups) declaration missing');
  assert.match(codec, /private const val VERSION_IGNORED\s*=\s*4\b/, 'v4 (ignored people, birth dates) declaration missing');
  assert.match(codec, /ATLAS-NATIVE-PEOPLE-NAMES\\n/, 'magic header changed');
  assert.match(encode, /val version = when \{\s*snapshot\.ignoredFaces\.isNotEmpty\(\) -> VERSION\s*snapshot\.ignored\.isNotEmpty\(\) \|\| snapshot\.birthDates\.isNotEmpty\(\) -> VERSION_IGNORED\s*snapshot\.mixedGroups\.isNotEmpty\(\) -> VERSION_MIXED\s*else -> VERSION_COVERS\s*\}/,
    'a backup without ignored faces must stay v4, without ignored people or birth dates v3, and without mixed groups v2, so older builds import it');
  assert.match(encode, /writer\.writeInt\(version\)/, 'encoder must write the chosen version');
  assert.match(encode, /if \(version >= VERSION_MIXED\) pairs\(snapshot\.mixedGroups\)/, 'v3 mixed-group section missing');
  assert.match(encode, /if \(version >= VERSION_IGNORED\) \{\s*set\(snapshot\.ignored\)\s*map\(snapshot\.birthDates\.mapValues/, 'v4 ignored and birth date sections missing');
  assert.match(encode, /if \(version >= VERSION\) set\(snapshot\.ignoredFaces\)/, 'v5 ignored face section missing');
  assert.match(decode, /require\(version in 1\.\.VERSION\)/, 'v1..v5 decoder/version rejection missing');
  assert.match(decode, /Unsupported names backup version/, 'unsupported version needs an actionable error');
  assert.match(decode, /NativePeopleNamesSnapshot\(map\(\), set\(\), map\(\), pairs\(\), pairs\(\),\s*pairs\(\), map\(\), if \(version >= 2\) map\(\) else emptyMap\(\),\s*if \(version >= VERSION_MIXED\) pairs\(\) else emptySet\(\),\s*if \(version >= VERSION_IGNORED\) set\("Duplicate ignored key"\) else emptySet\(\),\s*if \(version >= VERSION_IGNORED\) map\(\)\.mapValues \{ LocalDate\.parse\(it\.value\) \}\s*else emptyMap\(\),\s*if \(version >= VERSION\) set\("Duplicate ignored face"\) else emptySet\(\)\)/,
    'seven legacy sections must decode in order; the cover section only from v2, mixed groups only from v3, ignored people and birth dates only from v4, ignored faces only from v5');
});

test('baseline checksum is verified before parsing and import preview exposes it', () => {
  assert.match(codec, /fun checksum\(document: ByteArray\)/);
  assert.match(codec, /MessageDigest\.getInstance\("SHA-256"\)/);
  assert.match(encode, /digest\(body\)/, 'encoder must append body digest');
  assert.match(decode, /MessageDigest\.isEqual\(actual, document\.copyOfRange\(end, document\.size\)\)/, 'constant-time digest comparison missing');
  assert.match(decode, /Names backup checksum mismatch/);
  assert.match(codec, /fun preview\(document: ByteArray\)[\s\S]*?val decoded = decode\(document\)/);
});

test('baseline size and cumulative seven-section entry bounds remain enforced', () => {
  assert.match(codec, /MAX_BYTES\s*=\s*32 \* 1024 \* 1024/);
  assert.match(codec, /MAX_ENTRIES\s*=\s*250_000/);
  assert.match(encode, /body\.size <= MAX_BYTES - DIGEST/);
  assert.match(decode, /document\.size in \(magic\.size \+ 7 \* 4 \+ 4 \+ DIGEST\)\.\.MAX_BYTES/);
  assert.match(decode, /n in 0\.\.MAX_ENTRIES && total <= MAX_ENTRIES - n/, 'cumulative section count guard missing');
  assert.match(validate, /s\.names\.size \+ s\.hidden\.size \+ s\.ignored\.size \+ s\.birthDates\.size \+\s*decisionCount\(s\) <= MAX_ENTRIES/);
});

test('baseline rejects duplicate, malformed, identifying and trailing rows', () => {
  for (const pattern of [
    /Duplicate names backup key/, /Duplicate hidden key/, /Duplicate ignored key/, /Duplicate ignored face/, /Duplicate review pair/,
    /Trailing names backup payload/, /Invalid names backup document/, /Invalid birth date in names backup/,
  ]) assert.match(decode, pattern);
  for (const pattern of [
    /person\.matches\(key\)/, /face\.matches\(key\)/,
    /PeopleReviewRecords\.validName\(name\)/, /Hidden person has no name/,
    /Ignored person has no name/, /Birth date without a name/, /Invalid birth date/,
    /Unordered cannot-link pair/, /Unordered same-person pair/,
    /Invalid native review decision/, /fingerprint\.matches\(print\)/,
    /Invalid mixed-group fingerprint/,
  ]) assert.match(validate, pattern);
  assert.match(codec, /Regex\("\[0-9a-f\]\{32\}"\)/);
  assert.match(codec, /Regex\("\[0-9a-f\]\{64\}"\)/, 'mixed-group fingerprints must be fixed-size lowercase hex');
  assert.match(codec, /Regex\("\[a-zA-Z0-9_-\]\{1,128\}"\)/);
});

test('baseline serialized schema is human metadata, not media or biometric payload', () => {
  for (const field of ['names', 'hidden', 'confirmed', 'cannotLink', 'rejected', 'sameUnknown', 'faceDecisions', 'coverOverrides', 'mixedGroups', 'ignored', 'birthDates', 'ignoredFaces']) {
    assert.match(schema, new RegExp('val ' + field + ':'));
    assert.match(encode, new RegExp('snapshot\\.' + field + '\\b'));
  }
  assert.doesNotMatch(schema + encode, /\b(?:uri|path|image|embedding|vector|mediaKey|fileName|photoBytes|crop)\b/i,
    'backup schema/serialization unexpectedly includes media or biometric fields');
  assert.match(codec, /private val person = Regex/);
  assert.match(codec, /private val face = Regex/);
});

test('HUB-1A MixedGroup contract (#210) ships as v3 with behavioral proof', () => {
  // The behavior is proven by JVM NativePeopleNamesBackupTest (legacy v1/v2
  // fixtures, v3 round trip, malformed/duplicate/newer rejection) and the
  // Android FaceIndexStoreIdentityReviewTest mixed-group tests.
  assert.match(schema, /val mixedGroups: Set<Pair<String, String>> = emptySet\(\)/,
    'mixed groups must be an optional trailing field so old call sites and v1/v2 decode stay valid');
  assert.match(codec, /s\.mixedGroups\.size/, 'mixed groups must count toward the entry bound');
  const jvm = readFileSync(new URL('../../app/src/test/java/nl/atlas/gallery/featurepersistence/NativePeopleNamesBackupTest.kt', import.meta.url), 'utf8');
  for (const name of ['legacyVersion1And2BackupsStillImport', 'mixedGroupsRoundTripAsVersion3',
    'malformedDuplicateOrNewerMixedGroupBackupsFailClosed', 'ignoredPeopleAndBirthDatesRoundTripAsVersion4',
    'malformedBirthDatesAndNotesWithoutANameFailClosed',
    'ignoredFacesRoundTripAndAskForANewerVersionOnlyWhenThereAre']) {
    assert.match(jvm, new RegExp('fun ' + name + '\\('), `missing proof test ${name}`);
  }
});
