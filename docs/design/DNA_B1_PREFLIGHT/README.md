# DNA-B1 synthetic preflight (#1259, parent #1198)

Docs-only correction of [the four review findings](https://github.com/LPStruiksma/atlas-gallery/pull/1265#issuecomment-7268446833). These are proposed static screen viewports, not Android execution or real media. No actual Trash requests.

## Rendered frames (1080 × 2340)
| State | Actual SVG | What to inspect |
|---|---|---|
| Header, light and dark | [01](01-header-light-100.svg), [02](02-header-dark-100.svg) | 248 eligible copies, 496 MB to Trash, keeper/protected/selected cues |
| No eligible copies | [03](03-all-protected-empty.svg) | Disabled action; only kept and protected members |
| Frozen Atlas review | [04](04-review-light-100.svg), [05](05-review-scroll-end.svg) | Start/end scroll positions of one review list, stable identities and photo cues; bottom Cancel and Move to Trash |
| Checking | [06](06-checking.svg) | Held sphere, no moves yet, cancel |
| Between rounds | [07](07-progress.svg) | 200 verified moved; 48 to move |
| First stop | [08](08-first-stop.svg) | Nothing moved; Done |
| Later denial | [09](09-later-denial.svg) | Round 2 request launched and declined; 200 moved, 48 verified remaining |
| Later verification stop | [10](10-verification-stop.svg) | Round 2 not launched; 200 moved, 48 verified remaining in this scenario |
| Unknown outcome | [11](11-unknown.svg) | 200 verified moved, 48 unknown, no automatic continuation |
| Completion | [12](12-completion-100.svg) | 248 verified moved; kept/protected stay |
| 200% populated and review | [13](13-header-200.svg), [14](14-review-200.svg), [16](16-review-scroll-end-200.svg) | Wrapped title/body, start/end of frozen review, both actions in view |
| 200% completion | [15](15-completion-200.svg) | Doubled title/body/button fonts, Done |

[Generator](generate.js) writes the SVGs and [synthetic frozen manifest](manifest.json). Run with `node generate.js` from any working directory; output is next to the generator. No runtime tests were run by this seat. Rendered locally with CairoSVG and visually inspected at reduced viewport scale; system sans-serif fallback used, not the bundled Funnel fonts. SVG files specify their actual 1080 × 2340 dimensions and logical 384 × 832 viewBox. This is static design evidence, not proof of actual Compose text layout or scrolling.

## Reference decision and manifest
- [Quiet Frame v3](../QUIET_FRAME.md) and [One Atlas](../ONE_ATLAS.md) on main: lapis, sentence case, photos carry content, selected sphere with 2dp white halo, one review, no extra confirmation. Existing Photo DNA review/selection and IO verification pattern as documented by [parent #1198 rev 2](https://github.com/LPStruiksma/atlas-gallery/issues/1198); Samsung's exact layout is unknown, not asserted. [Android MediaStore](https://developer.android.com/reference/android/provider/MediaStore) owns the actual consent UI, not Atlas. No mock Android dialog.
- Synthetic group A has 250 identical 2 MB copies: A001 kept, A002 protected, A003–A250 selected (248 unique copies). Group B contains two identical 2.4 MB copies, one kept and one protected, neither selected. 248 × 2 MB = 496 MB estimated going to Trash, **not freed storage**. Atlas's conservative per-request limit is 200 unique URIs (not Android's limit), so 200 then 48, even across a single large group. Similar/hidden items are excluded. Frame 03 is a different fixture containing only B.
- The selected sphere and labels are repeated for every reviewed identity in the proposed scrollable list; the rendered beginning/end viewports illustrate the frozen list, not a second confirmation. The manifest file enumerates the middle identities so the fixture is inspectable. A real manifest also freezes exact URI, digest, revision, members, keeper, protection and permission/scope snapshot; the synthetic IDs are only display evidence.
- The sole Atlas review precedes IO; only after fresh full-byte/member/keeper/protection/scope checks may Atlas hand one round to the system-owned consent boundary. No app content pretends to be that OS dialog. OS deny/Back in the first round has zero changes. Later deny occurs after the second request launches; later failed verification stops before launch. The examples distinguish known remaining from unknown; no success or rollback inferred from a result code. Exit/restart/stale callback stops the flow; parent implements binding and verification.

## Annotated dimensions and interaction matrix
Annotations here are outside app content. Logical dp units use 2.8125 px/dp. Top status inset 36dp, bottom gesture inset 24dp (content ends at y808), side content/back zone 24dp. Back has proposed 48 × 48dp target around arrow; review buttons at 100% are 130 × 56 and 194 × 56dp (y738); at 200% stacked 336 × 68 and 336 × 58dp (y656,734). Completion Done is 336 × 56dp / 336 × 80dp. Header action 336 × 72 / 104dp. Rows 64 × 58dp thumbnails within full-width row targets of at least 58dp. Insets and hit boxes are design annotations, not tested Android touch regions. App text uses the same base sizes at both scales (38 title, 18 section, 15 body/action, 14 secondary); 200% multiplies all by 2, wraps manually, and stacks the review actions. Status bar is system-owned, not scaled here.

| Step | Taps | Scroll | Back / Cancel |
|---|---:|---|---|
| Header to review | 1 | 0 required; optional group inspection | Back returns to Collections |
| Inspect frozen manifest | 0 | Scroll as needed; start/end viewports at both sizes | Cancel/Back exits with zero changes |
| Move to Trash | 1 | 0 to reach sticky bottom action at both sizes | Cancel before consent stops |
| Android consent | 1 each round | OS-controlled | Deny first: zero changes; later: stop and show verified outcome |
| Result Done | 1 | 0 | Return to updated Exact copies; unknown explicitly advises checking Trash |

For 248 eligible copies: two Atlas taps and two OS consent taps, optional list scrolling, then Done. At 200%, review controls stay within lower 166dp; title and list occupy the scroll region. Parent must independently verify real 100/200% font, light/dark, target semantics, reach, runtime screenshots, state transitions and actual MediaStore results on exact-head emulator. The static proof does not grant parent design PASS or runtime acceptance.
