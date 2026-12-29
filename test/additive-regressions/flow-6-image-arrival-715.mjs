// FLOW-6 (#715): no-blink image arrival in the viewer. The borrowed grid
// bitmap / 800 px preview stays opaque underneath; the 2400 px base fades in
// once over it (one fade owner, Compose, AtlasMotion token), and a video's
// first live frame shows through a poster that dissolves instead of vanishing.
// Static source contract, run by autodev-ci.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const viewer = readFileSync("app/src/main/java/nl/atlas/gallery/GalleryViewer.kt", "utf8");
const motion = readFileSync("app/src/main/java/nl/atlas/gallery/featuredesign/AtlasMotion.kt", "utf8");
const arrival = readFileSync("app/src/main/java/nl/atlas/gallery/ViewerImageArrival.kt", "utf8");
const doc = readFileSync("docs/design/MOTION.md", "utf8");

function body(source, signature) {
  // From the signature to the next top-level declaration (parameter lists
  // hold default lambdas, so brace counting from the first "{" is wrong).
  const start = source.indexOf(signature);
  assert.ok(start >= 0, "missing " + signature);
  const rest = source.slice(start + signature.length);
  const next = rest.search(/\n(?:@Composable|private fun|internal fun|fun |internal val|private val|\/\*\*)/);
  return source.slice(start, next < 0 ? source.length : start + signature.length + next);
}

test("the 2400 px base has one fade owner: Coil's crossfade is off", () => {
  const base = body(viewer, "internal fun viewerBaseRequestOrNull(");
  assert.match(base, /\.crossfade\(false\)/);
  assert.doesNotMatch(base, /\.crossfade\(true\)/);
});

test("the base fades in over the preview with the arrival token, keyed to its request", () => {
  const page = body(viewer, "private fun PhotoPage(");
  assert.match(page, /rememberViewerArrivalAlpha\(/);
  assert.match(page, /AtlasMotion\.IMAGE_ARRIVAL_MS/);
  // Only the upper layer's alpha moves; the preview underneath is never faded.
  const hires = page.slice(page.indexOf('testTag("atlas-photo-hires")') - 400,
    page.indexOf('testTag("atlas-photo-hires")') + 200);
  assert.match(hires, /graphicsLayer\s*\{\s*alpha\s*=\s*hqAlpha\.value\s*\}/);
  assert.match(page, /ViewerPhotoArrivalKey/);
});

test("a video's poster dissolves over the first live frame instead of vanishing", () => {
  const page = body(viewer, "internal fun VideoPage(");
  assert.match(page, /AtlasMotion\.VIDEO_FIRST_FRAME_MS/);
  assert.match(page, /posterAlpha/);
  assert.match(page, /graphicsLayer\s*\{\s*alpha\s*=\s*posterAlpha\.value\s*\}/);
});

test("arrival tokens exist, are documented and stay inside the brief's caps", () => {
  const image = Number(motion.match(/const val IMAGE_ARRIVAL_MS = (\d+)/)?.[1]);
  const video = Number(motion.match(/const val VIDEO_FIRST_FRAME_MS = (\d+)/)?.[1]);
  assert.ok(image > 0 && image <= 120, "photo fade must be <= 120 ms, got " + image);
  assert.ok(video > 0 && video <= 350, "video first-frame fade must be <= 350 ms, got " + video);
  assert.ok(doc.includes("IMAGE_ARRIVAL_MS") && doc.includes("VIDEO_FIRST_FRAME_MS"));
  // Reduced motion cuts, but only after the destination is ready (the cut is in the helper).
  assert.match(arrival, /animationsDisabled/);
  assert.match(arrival, /ViewerArrival\.CUT -> alpha\.snapTo\(1f\)/);
});
