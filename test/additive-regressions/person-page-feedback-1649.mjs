import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(new URL('../../app/src/main/java/nl/atlas/gallery/' + path,
    import.meta.url), 'utf8');
const route = read('PersonPageRoute.kt');
const screen = read('PersonPageScreen.kt');
const top = read('PersonPageTop.kt');
const main = read('MainActivity.kt');

test('#1649 person-page writes use typed outcomes and never fail silently', () => {
  assert.match(route, /host\.reviewWithResult\(PeopleClusterReviewCommand\(live, action\)\)/);
  assert.doesNotMatch(route, /host\.review\(PeopleClusterReviewCommand/);
  assert.match(route, /PeopleReviewOutcome\.Refused\("NOT_LOADED"/);
  assert.match(route, /PeopleReviewOutcome\.Refused\("NO_ACTION"/);
  // The full reason goes to the log with its throwable.
  assert.match(route, /Log\.w\(PERSON_FEEDBACK_LOG, "refused \$\{line\.code\}: \$\{line\.detail\}", line\.error\)/);
});

test('#1649 Undo is the exact durable token, run outside the page scope', () => {
  assert.match(route, /host\.undoReview\(plan\.token\)/);
  assert.match(route, /personFeedbackScope\.launch/);
  assert.match(route, /SelectionResultAction\("Undo", "atlas-person-undo"\)/);
  assert.match(main, /messages = selectionResults/);
  // A Details-layer person page closes on Hide: its line lives above the layers.
  assert.match(main, /messages = detailsPersonResults/);
  assert.match(main, /SelectionResultSnackbarHost\(detailsPersonResults,/);
});

test('#1649 the pencil on the picture opens Cover photo, only when a chooser exists', () => {
  assert.match(screen, /onPortrait = if \(selecting\) null else onChangePortrait/);
  assert.match(top, /onClickLabel = "Cover photo"/);
  assert.match(top, /if \(photo != null && onCover != null\) Box\(/);
  assert.match(top, /preview, onPicture, onPortrait\)/);
  assert.match(top, /if \(onPortrait != null\) PersonPictureEdit\(/);
  assert.match(top, /testTag\("atlas-person-portrait-edit"\)/);
});
