# ONE-1 first package: People status vocabulary (#1208)

This is the bounded work input and before/after copy ledger for the first disjoint package, not completion of the app-wide unit.

- Issue: https://github.com/LPStruiksma/atlas-gallery/issues/1208
- Approved brief: https://github.com/LPStruiksma/atlas-gallery/issues/1208#issuecomment-7322667681
- Independent copy-only design PASS: https://github.com/LPStruiksma/atlas-gallery/issues/1208#issuecomment-7323271329
- Vocabulary: live main docs/design/ONE_ATLAS.md sections 3 and 5, Quiet Frame Tone, OWNER_INTENT.
- Intent: consistent user-visible People worker/status wording, same phases, counts, controls, actions, permission and hold semantics. No layout or behavior change.
- Reserved production files: app/src/main/java/nl/atlas/gallery/PeopleStatusCopy.kt and app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleExperience.kt. Reserved test: app/src/test/java/nl/atlas/gallery/PeopleStatusCopyTest.kt. Check all old-text assertions; report any required additional files rather than editing unreserved paths. This ledger may be completed in the patch. No protected files, test tags, callbacks, algorithms, IDs, internal diagnostics or dependencies.
- Candidate copy: Finding people -> Finding faces; Finding people · Pause -> Finding faces. Pause; Paused · Resume -> Paused. Resume; replace decorative middle dot before counts with plain punctuation while preserving counts. Face discovery states -> plain wording with accurate queued, paused, finished, failure, unavailable, battery/charger/storage distinctions; never imply active detection while queued, grouping or held. Visual search indexing is separate; remove jargon only where meaning stays correct. Remove redundant no-change reassurance only if next step and material consequences remain truthful. Do not suppress raw diagnostics.
- Update existing assertions to match new text, never skip tests. Complete this ledger with every actual changed user-facing before/after pair and callsite, and any remaining old-text test/semantic exception.
- Check commands: use scripts/dev/seat-android-setup.sh if supported, then the tenant's Gradle build/unit/androidTest compile. Report actual results or exact blocker. Hosted exact-head emulator proof remains mandatory: People and settings statuses in both themes at 100%/200% font, including unavailable, held, active, grouping, finished and failed; independent Review must inspect rendered evidence. No local emulator claim.
- Other packages remain open: MainActivity (e.g. #1257, #1235, #1389), Search (#1154), Unknown faces (#1002), Declutter (#952), Settings and other remaining app strings. No overlap with these paths. No Closes #1208 until app-wide acceptance.
