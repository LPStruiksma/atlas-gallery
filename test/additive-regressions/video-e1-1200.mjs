import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const source = readFileSync(new URL("../../app/src/main/java/nl/atlas/gallery/GalleryViewer.kt", import.meta.url), "utf8");
const page = source.slice(source.indexOf("internal fun VideoPage("), source.indexOf("internal fun PlaybackKeepScreenOn("));

test("playback errors are handled by a listener installed before prepare and scoped to the owner and attempt", () => {
  assert.match(page, /fun isCurrent\(\) = activeHost\.isOwner\(token\) && attempt == currentAttempt/);
  assert.match(page, /override fun onPlayerError\([^)]*\) \{\s*if \(!isCurrent\(\)\) return/);
  assert.match(page, /beforePrepare = \{ player, token ->\s*installAttemptListener\(player, token\)/);
  assert.match(page, /stripPrivateMediaUri\(error\.stackTraceToString\(\), uri\)/);
});

test("retry uses the current player, cannot stack, and only actual playback clears the error", () => {
  assert.match(page, /if \(!activeHost\.isOwner\(token\) \|\| playbackFailure == null \|\| retrying\) return/);
  assert.match(page, /installAttemptListener\(player, token\)\s*player\.prepare\(\)/);
  assert.match(page, /if \(isPlaying && retrying\) \{\s*playbackFailure = null/);
  assert.match(page, /if \(playbackFailure != null \|\| retrying\)/);
  assert.match(page, /AnimatedVisibility\(chromeVisible && playbackFailure == null && !retrying/);
});
