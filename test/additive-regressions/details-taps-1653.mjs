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
    assert.match(details, /openTag = "atlas-details-open-folder"/);
    assert.match(details, /openLabel = "Open folder"/);
    assert.match(details, /semantics \{ contentDescription = label \}/);
    assert.match(details, /minWidth = 48\.dp, minHeight = 48\.dp/);
    assert.match(viewer, /actionsEnabled = access == ViewerAccess\.LIBRARY/);
    assert.match(viewer, /onOpenFolder = if \(access == ViewerAccess\.LIBRARY\)/);
    // KEEP-1 (#2181): the live grant decides, never the bare publication number.
    assert.match(host, /readGalleryMediaGrant\(context\) == grants &&\s*detailsAccessHolds\(viewerGrantAtOpen, viewerAccessEpoch, grants,\s*active\.epoch, active\.showable\(grants\)\)/);
    assert.match(host, /if \(!detailsLayerAllowed\(\)\) \{\s*LaunchedEffect\(layers, grants\) \{\s*detailsLayers = emptyList\(\)/);
    assert.match(host, /it\.relativePath == photo\.relativePath/);
    assert.match(host, /fun popDetailsLayerNow\(\) \{[\s\S]*?val next = detailsLayers\.popDetailsLayer\(\)[\s\S]*?nestedDetailsOpen = nestedDetailsOpen\.filterKeys \{ it < next\.size \}[\s\S]*?detailsLayers = next[\s\S]*?retainDetailsNow\(\)/);
    assert.match(host, /BackHandler \{\s*popDetailsLayerNow\(\)/);
    assert.match(host, /rememberAsyncRoutedAlbumSelection\(detailsSorted, folder\)/);
    assert.match(host, /"atlas-details-folder-album"/);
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
    assert.match(details, /onLongPress = \{ onCopy\(value\) \}/);
});

test('#1653 rev 2: every Details place is one typed layer stack above the viewer', () => {
    const layers = read('app/src/main/java/nl/atlas/gallery/DetailsLayers.kt');
    assert.match(layers, /sealed interface DetailsLayer/);
    assert.match(host, /var detailsLayers by remember/);
    // The person tap no longer closes the viewer and jumps to a tab (owner report 12-10).
    assert.doesNotMatch(host, /closeViewer\(\)\s*\n\s*tab = 2/);
    assert.match(host, /openDetailsLayer\(DetailsLayer\.Person\(/);
    assert.match(details, /testTag\("atlas-details-open-day"\)|"atlas-details-open-day"/);
    assert.match(details, /"atlas-details-open-album"/);
    assert.match(viewer, /onOpenDay = if \(access == ViewerAccess\.LIBRARY\)/);
    assert.match(journey, /fun openDayAndAlbumFromDetailsThenBackReturnsToThePhoto/);
});
