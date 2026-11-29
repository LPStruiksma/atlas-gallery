// 2026-11-29 flake audit: launcher ANR dialog (#1110), PERF-A1A unreported frame (#1051),
// album proportions tile cut by the scroll edge (#556).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const shell = readFileSync(join(root, 'scripts/ci_android_upgrade_emulator.sh'), 'utf8');
const album = readFileSync(join(root,
  'app/src/androidTest/java/nl/atlas/gallery/featuregrid/OriginalProportionsAlbumJourneyTest.kt'), 'utf8');

test('error dialogs are off and the launcher record is printed before any install or test', () => {
  const guard = shell.indexOf('\nlauncher_anr_guard_1110\n');
  assert.ok(guard > 0, 'guard is called');
  assert.ok(guard < shell.indexOf('adb install -r "$BASE"'), 'before the first install');
  assert.ok(guard < shell.indexOf(':app:connectedDebugAndroidTest "${shard_args[@]}"'), 'before the suite');
  assert.match(shell, /settings put global hide_error_dialogs 1/);
  assert.match(shell, /logcat -b events -d[\s\S]*?am_anr/);
  assert.match(shell, /dumpsys activity exit-info com\.android\.launcher3/);
  assert.match(shell, /connected_status=\$\?\nlauncher_anr_report_1110 "after the suite"/);
});

test('the launcher guard only reports and restarts: it can never fail or skip the suite', () => {
  const start = shell.indexOf('launcher_anr_report_1110() {');
  const body = shell.slice(start, shell.indexOf('\nlauncher_anr_guard_1110\n', start));
  assert.doesNotMatch(body, /::error::|exit 1|return 1/);
  assert.match(body, /am force-stop com\.android\.launcher3/);
});

test('PERF-A1A: an unreported cached frame is unmeasured, bounded, and never a latency', () => {
  assert.match(shell, /unreported_frames=0 max_unreported_frames=2/);
  assert.match(shell, /"\$draw_seen" == "1" && "\$match_seen" == "0" \]\] &&\s+\(\( unreported_frames < max_unreported_frames \)\)/);
  assert.match(shell, /unmeasured_attempt index=\$i pid=\$pid reason=no_frame_metrics_for_cached_draw/);
  // Still five exact-match samples, each in its own process, and a third miss is red.
  assert.match(shell, /"\$\{#times\[@\]\}" == "5" && "\$\{#pids\[@\]\}" == "\$\(\( 5 \+ invalid_attempts \+ unreported_frames \)\)"/);
  assert.match(shell, /::error::PERF-A1A has no attributable completed cached grid frame/);
  assert.match(shell, /frame=completed\$ \]\]/, 'the exact completed-frame line is still the only accepted sample');
});

test('album proportions: only a tile that is whole on screen is pixel-checked', () => {
  assert.match(album, /isFullyInside\(galleryBounds\) && it\.isWholeOnScreen\(\)/);
  assert.match(album, /boundsInRoot\.width - size\.width\) <= 1f && abs\(boundsInRoot\.height - size\.height\) <= 1f/);
  assert.match(album, /throw AssertionError\("IMG_HEADER_FIXTURE_\$step is not one colour after 30 s: \$detail", timeout\)/);
  assert.match(album, /every fixture shape must have been checked/, 'a skipped tile must still be checked later');
});
