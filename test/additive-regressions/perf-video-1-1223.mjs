import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

// PERF-VIDEO-1 (#1223): viewer-lifetime lazy ExoPlayer created off composition
// and one serialized gesture-scoped MediaMetadataRetriever per seek gesture.
const source = readFileSync(new URL(
  "../../app/src/main/java/nl/atlas/gallery/GalleryViewer.kt", import.meta.url
), "utf8");
const player = readFileSync(new URL(
  "../../app/src/main/java/nl/atlas/gallery/ViewerVideoWindow.kt", import.meta.url
), "utf8");

function sliceBetween(text, startMarker, endMarker) {
  const start = text.indexOf(startMarker);
  assert.notEqual(start, -1, `missing marker: ${startMarker}`);
  const end = endMarker ? text.indexOf(endMarker, start + startMarker.length) : text.length;
  assert.notEqual(end, -1, `missing end marker: ${endMarker}`);
  return text.slice(start, end);
}

test("VideoPage never builds ExoPlayer or PlayerView inside remember() during composition (#1223)", () => {
  const videoPage = sliceBetween(source, "internal fun VideoPage(", "internal fun PlaybackKeepScreenOn(");
  assert.doesNotMatch(videoPage, /remember\s*\([^)]*\)\s*\{[^}]*ExoPlayer\.Builder/);
  assert.doesNotMatch(videoPage, /remember\s*\([^)]*\)\s*\{[^}]*PlayerView\(/);
  assert.match(videoPage, /LaunchedEffect\(/);
  assert.match(videoPage, /acquireAndLoad\(/);
});

test("GalleryViewer owns one lazy viewer-lifetime ExoPlayer host with main-looper guard and background/close release (#1223)", () => {
  assert.match(source, /internal class ViewerVideoPlayerHost</);
  assert.match(source, /Looper\.myLooper\(\)\s*==\s*Looper\.getMainLooper\(\)/);
  assert.match(source, /val videoPlayerHost = remember\(CatalogSourceKey\(items\)\)/);
  assert.match(source, /Lifecycle\.Event\.ON_STOP[\s\S]*?releaseForBackground\(\)/);
  assert.match(source, /Lifecycle\.Event\.ON_START[\s\S]*?onForeground\(\)/);
  assert.match(source, /videoPlayerHost\.release\(\)/);
  assert.match(source, /setMediaItem\(MediaItem\.fromUri\(Uri\.parse\(uri\)\)/);
  assert.match(source, /stop\(\)/);
  assert.match(source, /clearMediaItems\(\)/);
});

test("seek preview opens one serialized MediaMetadataRetriever per seek gesture and rejects stale frames (#1223)", () => {
  assert.match(source, /internal class ViewerSeekPreviewSession</);
  const videoPage = sliceBetween(source, "internal fun VideoPage(", "internal fun PlaybackKeepScreenOn(");
  assert.match(videoPage, /LaunchedEffect\(uri,\s*seeking\)/);
  assert.match(videoPage, /Dispatchers\.IO\.limitedParallelism\(1\)/);
  assert.match(videoPage, /session\.ensureOpen\(\)/);
  assert.match(videoPage, /session\.fetchFrame\(/);
  assert.match(videoPage, /withContext\(NonCancellable \+ seekDispatcher\)/);
  assert.match(videoPage, /session\.closeSession\(\)/);
  assert.match(videoPage, /seekGestureEpoch == gestureId/);
  assert.doesNotMatch(videoPage, /LaunchedEffect\(uri,\s*targetMs\)/);
});

test("trace sections wrap video landing, player creation/swap, and seek-preview open/fetch (#1223)", () => {
  for (const section of [
    "atlas_video_page_compose",
    "atlas_video_player_create",
    "atlas_video_player_swap",
    "atlas_video_seek_open",
    "atlas_video_seek_frame"
  ]) {
    assert.ok(source.includes(section), `missing Trace section ${section}`);
  }
});

test("existing audio focus, settle, poster, checkpoint, keep-screen-on, and live-position invariants stay wired (#1223)", () => {
  assert.match(source, /viewerVideoPlayer\(appContext\)/);
  assert.match(player, /setAudioAttributes\(AudioAttributes\.DEFAULT,\s*true\)/);
  assert.match(player, /setHandleAudioBecomingNoisy\(true\)/);
  assert.match(source, /delay\(180\)/);
  assert.match(source, /viewerVideoMustPause\(event\)/);
  assert.match(source, /viewerPlaybackCheckpoint\(/);
  assert.match(source, /onRenderedFirstFrame\(\)/);
  assert.match(source, /latestLivePosition\(null\)/);
  assert.match(source, /PlaybackKeepScreenOn\(/);
});

test("failed seek-preview initialization releases the partially allocated MediaMetadataRetriever and preserves cleanup failures (#1223)", () => {
  const sessionSrc = sliceBetween(source, "internal class ViewerSeekPreviewSession<", "internal fun viewerVideoMustPause(");
  const videoPage = sliceBetween(source, "internal fun VideoPage(", "internal fun PlaybackKeepScreenOn(");
  assert.doesNotMatch(source, /MediaMetadataRetriever\(\)\.apply\s*\{\s*setDataSource/);
  assert.match(sessionSrc, /private val allocate:\s*\(\)\s*->\s*R/);
  assert.match(sessionSrc, /private val initialize:\s*\(R\)\s*->\s*Unit/);
  assert.match(sessionSrc, /addSuppressed\(/);
  assert.match(videoPage, /createAndroidSeekPreviewSession\(/);
});

test("seek-preview open, decode, and close failures keep full non-private diagnostics and never report false-success release (#1223)", () => {
  const sessionSrc = sliceBetween(source, "internal class ViewerSeekPreviewSession<", "internal fun viewerVideoMustPause(");
  const videoPage = sliceBetween(source, "internal fun VideoPage(", "internal fun PlaybackKeepScreenOn(");
  assert.doesNotMatch(sessionSrc, /runCatching\s*\{\s*close\(/);
  assert.doesNotMatch(source, /runCatching\s*\{\s*retriever\.release\(\)\s*\}/);
  assert.match(sessionSrc, /enum class CloseStatus/);
  assert.match(sessionSrc, /CloseStatus\.RELEASED/);
  assert.match(sessionSrc, /CloseStatus\.FAILED/);
  assert.match(source, /internal object ViewerSeekPreviewDiagnostics/);
  assert.match(source, /internal fun stripPrivateMediaUri\(/);
  assert.match(source, /android\.util\.Log\.w\(tag,\s*msg\)/);
  assert.match(source, /logWarning\(SEEK_PREVIEW_LOG_TAG,\s*record\.formatLogMessage\(\)\)/);
  assert.match(videoPage, /CloseStatus\.RELEASED[\s\S]*?retrieverReleaseCount/);
  assert.match(videoPage, /CloseStatus\.FAILED[\s\S]*?retrieverCleanupFailureCount/);
});

