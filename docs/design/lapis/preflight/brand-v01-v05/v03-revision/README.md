# BRAND-VE1-V03R — People preflight revision (checkpoint)

Work unit: [#1498](https://github.com/LPStruiksma/atlas-gallery/issues/1498). Parent: [#787](https://github.com/LPStruiksma/atlas-gallery/issues/787). [Independent receipt](https://github.com/LPStruiksma/atlas-gallery/issues/787#issuecomment-7432631596). Baseline: [#1492](https://github.com/LPStruiksma/atlas-gallery/pull/1492), pinned at 5fc1b4950789611604821ba053389d400b461fde.

**Checkpoint only:** source added; SVG/PNG generation, font and geometry validation, pixel inspection and review remain pending. No runtime proof, design PASS, or Android changes. Do not merge this checkpoint as the completed unit.

## Residual panels

- Retain all original portrait V03 panels read-only, including populated, normal search/empty, normal sort, permission, paused, scanning and attention states. Supplement j/k (browse-only) with constrained search and continuous-scroll sort snapshots. The constrained sort correction uses actual false-then-true ordering for each of the five keys; earlier portrait sort ordering is superseded by this contract, without redrawing the portrait.
- Proposed 1080 × 2340 at 200% text and 2340 × 1080 landscape, 3 px/dp assumed. Landscape cutout insets 96 px per side; assumed IME 396 px in landscape and 840 px portrait, including navigation. The source separates edit, clear, Back and scope targets; orange hit/focus annotations are not app chrome. Search filters only named groups; empty title is “No matching people”. Whole library switches to existing library search; no new action.
- Sort snapshots show one continuous vertical scroll area at whole-row offsets, not a page control. Selected radio, immediate apply/dismiss, Back or scrim cancel. Scroll brings lower options into reach; verify all ten choices in both orientations/themes with actual raster and focus order inspection. The 22 dp mist sheet and 8 dp named strips reuse baseline tokens. Reduced motion: immediate state changes; the scan sphere jumps to new progress positions.
- Named row uses the baseline synthetic shape strip. Unnamed fixture has five faces, neutral preview, “Add name” to existing review (only clickable if callback exists), no name/date/media count/full-photo strip. This is a count fixture, not device data. Unnamed eligibility comes from the grant-scoped summary (3+ faces in People, smaller groups remain in review). Actual sorting uses unnamed stats of zero/null and empty name; do not infer a separate sort key.

## Current behavior and ownership

[PeopleHomeScreen.kt](https://github.com/LPStruiksma/atlas-gallery/blob/5fc1b4950789611604821ba053389d400b461fde/app/src/main/java/nl/atlas/gallery/featurepeopleui/PeopleHomeScreen.kt) L95–150 exposes authorized single portrait callbacks, not full-photo records; L151–205 derives grant-scoped tiles and excludes unnamed groups from search; L243–254 restores quietly (no false empty or scan CTA), L267–278 dispatches distinct tile actions, L294–333 loops false then true for sort keys; L349–390 uses Add name and differentiates “No people”, “No people yet” (queued/scanning/grouping/paused/waiting), and “No people found” (finished/review available). Discover faces only with real start capability, scan now only with grant and callback, review only with capability, pause/resume under Settings > People. Existing unnamed UI shows Add name; the count line is a proposal backed by the existing faceCount field, not current UI proof.

The host-side full-photo strip contract to verify before build is MainActivity.kt Collections branch → ReviewedPeopleProjection.kt → NativePeopleCollectionsHost.kt → CollectionMemberRow.kt / CollectionPhotoStrip. The proposed named rows require those grant-fenced records, not repeated covers or invented photo references. PeopleHomeScreen does not currently receive this contract; #787 must explicitly reconcile ownership/wiring before implementation. Exact host source trace still pending in this checkpoint.

## Reproduce / finish

From repository root, with the baseline Playwright/Chromium environment available:

```sh
node docs/design/lapis/preflight/brand-v01-v05/v03-revision/render.mjs
```

This writes local index, paired SVG/PNG, and render-report.json; it loads bundled Funnel fonts and checks viewport text bounds. `--svg-only` emits source SVG and index without raster proof. Next Dev: run full rendering, correct any geometry/font issues (especially wrapping, touch-target overlap, inset/IME bounds and scroll coverage), inspect actual pixels at native size, add artifact hashes and report exact commands/results. Verify host source links and add the full source trace. Preserve baseline render directory and shared index. No Node or tests were run in the current ChatGPT seat; no exact-head CI result yet. Then independent Review and merge of this docs-only unit, followed by separate #787 design preflight and runtime proof.
