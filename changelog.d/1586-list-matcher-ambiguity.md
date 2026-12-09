type: internal
- ORG-FIX-c (#1586): `ReferenceListMatcher` no longer coalesces distinct catalogue rows by case-insensitive name, size, and media kind, returning `ListedMatch.Several` in deterministic `(volumeName, id)` order when multiple candidates match without byte proof.
