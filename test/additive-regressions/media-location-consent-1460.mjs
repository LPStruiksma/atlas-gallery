import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const main = readFileSync('app/src/main/java/nl/atlas/gallery/MainActivity.kt', 'utf8');
assert.match(main, /shouldOfferMediaLocation\(mode, plan\.steps\.any \{ !it\.source\.isVideo \},\s+albumOrderStore\.getBoolean\("mediaLocationAsked", false\), granted,\s+fullPhotoAccessNow\(\)\)/);
const dialogs = readFileSync('app/src/main/java/nl/atlas/gallery/featureorganization/MediaLocationDialogs.kt', 'utf8');
assert.match(main, /albumOrderStore\.edit\(\)\.putBoolean\("mediaLocationAsked", true\)/);
assert.match(main, /ActivityResultContracts\.RequestPermission\(\)/);
assert.match(main, /mediaLocationLauncher\.launch\(Manifest\.permission\.ACCESS_MEDIA_LOCATION\)/);
assert.match(dialogs, /title = \{ Text\("Keep photo locations\?"\) \}/);
assert.match(main, /MediaLocationConsentDialog\(onAllow = \{ answerCopyLocation\(true\) \},\s+onNotNow = \{ answerCopyLocation\(false\) \}\)/);
assert.match(main, /val plan = pendingCopy\s+pendingCopy = null/);
// ALBUM-M1e (#1966): messagesOnScreen() is the open viewer's own line, else selectionResults.
assert.match(main, /if \(plan == null\) \{\s+batchOperating = false\s+messagesOnScreen\(\)\.show\("The selection changed\. Select again"\)/);
assert.match(main, /copyRequestInFlight by rememberSaveable/);
// Both request paths share one ActivityResult launcher. They must be exclusive:
// a result may never be attributed to the other request or consumed twice.
assert.match(main, /if \(retryLocationRequestInFlight \|\| copyRequestInFlight\) return/);
assert.match(main, /if \(!copyRequestInFlight && !retryLocationRequestInFlight\) \{/);
assert.match(main, /if \(copyRequestInFlight && !retryLocationRequestInFlight\) \{/);
assert.match(main, /if \(retryLocationRequestInFlight && !copyRequestInFlight\) \{/);

console.log('PASS: #1460 contextual Copy location consent wiring');

const snackbar = readFileSync('app/src/main/java/nl/atlas/gallery/featureorganization/SelectionResultSnackbar.kt', 'utf8');
assert.match(main, /retryMediaLocation = plan\.mode == AlbumTransferMode\.COPY && result\.locationUnavailable > 0/);
assert.match(main, /onRetryLocation = \{ retryLocationChoice = true \}/);
assert.match(main, /if \(retryLocationRequestInFlight && !copyRequestInFlight\) \{/);
assert.match(main, /Settings\.ACTION_APPLICATION_DETAILS_SETTINGS/);
assert.match(main, /if \(retryLocationChoice\) \{/);
assert.match(snackbar, /containsControls = message\.action != null \|\| message\.retryMediaLocation/);
assert.match(snackbar, /messages\.takeLocationRetry\(message\.generation\)/);
