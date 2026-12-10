// DETAILS-TAPS #1653: fast source-contract guards; Android semantics and clipboard
// are verified separately by ViewerDetailsTapsTest on exact-head emulator CI.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (file) => readFileSync(file, 'utf8');
const details = read('app/src/main/java/nl/atlas/gallery/ViewerDetailsSheet.kt');
const viewer = read('app/src/main/java/nl/atlas/gallery/GalleryViewer.kt');
const host = read('app/src/main/java/nl/atlas/gallery/MainActivity.kt');
const instrumented = read('app/src/androidTest/java/nl/atlas/gallery/ViewerDetailsTapsTest.kt');
const journey = read('app/src/androidTest/java/nl/atlas/gallery/ViewerDetailsFolderJourneyTest.kt');

test('Path navigation is a dedicated accessible 48dp target with no external action', () => {
    assert.match(details, /testTag\("atlas-details-open-folder"\)/);
    assert.match(details, /contentDescription = "Open folder"/);
    assert.match(details, /minWidth = 48\.dp, minHeight = 48\.dp/);
    assert.match(viewer, /actionsEnabled = access == ViewerAccess\.LIBRARY/);
    assert.match(viewer, /onOpenFolder = if \(access == ViewerAccess\.LIBRARY\)/);
    assert.match(host, /active\.epoch == viewerAccessEpoch && active\.showable\(actual\)/);
    assert.match(host, /it\.relativePath == photo\.relativePath/);
    assert.match(host, /BackHandler\(enabled = detailsFolderRoute != null\)/);
    assert.match(host, /rememberAsyncRoutedAlbumSelection\(sorted, route\)/);
    assert.match(host, /testTag\("atlas-details-folder-album"\)/);
    assert.match(host, /AtlasFeatureGrid\(/);
    assert.match(instrumented, /fun folderActionIsAccessibleAndPassesExactMediaRecord/);
    assert.match(instrumented, /fun restrictedDetailsHaveNoFolderOrCopySemantics/);
});

test('Copy long-press writes the full value, respects Android system clipboard notice', () => {
    assert.match(details, /ClipData\.newPlainText\("Photo detail", value\)/);
    assert.match(details, /HapticFeedbackType\.LongPress/);
    assert.match(details, /Build\.VERSION\.SDK_INT < 33/);
    assert.match(details, /onLongClick\(label = "Copy"\)/);
    assert.match(details, /if \(!actionsEnabled \|\| value\.isBlank\(\)\) return/);
    assert.match(instrumented, /fun longPressCopiesFullNameAndExposesCopyAction/);
});

test('Folder route is proven in the real MainActivity, and copy is not a click', () => {
    assert.match(journey, /createAndroidComposeRule<MainActivity>\(\)/);
    assert.match(journey, /fun openFolderFromDetailsThenBackPeelsEachRouteInOrder/);
    assert.match(journey, /onBackPressedDispatcher\.onBackPressed\(\)/);
    assert.doesNotMatch(details, /combinedClickable\(\s*onClick = \{\}/);
    assert.match(details, /detectTapGestures\(onLongPress = \{ onCopy\(value\) \}\)/);
});
