# NLS-3C: scene search in Search (#248)

What ships, as built (not a quality claim).

## Behaviour

- **Where:** the existing Search tab. No new screen, tab or chip system. A scene line or card sits under the chips, above the results grid ([design brief](https://github.com/LPStruiksma/atlas-gallery/issues/248#issuecomment-7825836796), pre-build frames in `docs/design/scene-search-248/`).
- **When:** on the Search key (IME action), and again when the chips or the grant change under the same words. New words clear scene results; leaving Search clears them.
- **What runs:** `SceneQueryNormalizer` → Gemma tokenizer (verified local file) → SigLIP 2 text tower (`OfflineSceneTextEncoder`) → cosine top 100 over the existing visual index → count/negation rerank (#247). Code: `featuresearch/scene/SceneSearchSession.kt`.
- **Inside the chips:** the query ranks only rows whose media is in the chip-filtered, Hidden-free catalogue (`searchAuthorizedSnapshot` with the words removed), via `VisualQueryEngine.searchScene(allowedMediaKeys = …)`. The top K is taken inside that set, never cut down afterwards.
- **Order:** lexical matches first (today's file, album, date and name words), then scene matches best first; each item once (`mergeSceneResults`). A video takes one tile at its best moment; the viewer starts it there (`SceneSearchState.Results.startPositions`).
- **Lexical fallback:** scene off, declined ("Not now"), failing or not ready → the grid is exactly the lexical result.

## States

Typed in `SceneSearchState` / `SceneSearchProblem`: language file needed, downloading, download failed (raw exception shown), index off, index still building (done/total), model mismatch, searching, results, no match, stopped (`REVOKED`, `STALE`, `CANCELLED` verbatim), failed (original throwable). None is an open-ended spinner.

## Network and privacy

- The only network call is the explicit **Download** tap: `GemmaTokenizerSetup.setUp()` fetches the pinned 4.2 MB tokenizer (#1263). Showing the card never downloads (`SceneSearchSetupJvmTest`). No query, photo or vector leaves the phone.
- Feedback ("Not right?") is opt-in: `SceneFeedbackLedger` keeps keyed digests of the query and, for "doesn't fit", the MediaStore id, on the phone (no backup), 30 days, fenced to the photo grant; "Clear my notes" and "Stop keeping notes" erase them.

## Evidence

- JVM: `SceneSearchSessionTest` (ranking, reversed relation, chip set, video moment, typed problems, revoke, raw failure), `SceneSearchSetupJvmTest`, `SceneSearchFramesJvmTest` (renders).
- Emulator: `SceneSearchJourneyTest` (synthetic index and encoder axes: card without download, Download, person chip + description, reversed relation, video moment, feedback consent/mark/missing/clear, revoke, lexical fallback; evidence PNGs).
- Still open: the live installed-cache EN/NL run on a real library (#239 `verify:live`); quality numbers stay with #247.
