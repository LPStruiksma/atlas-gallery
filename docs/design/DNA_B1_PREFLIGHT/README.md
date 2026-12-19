# DNA-B1 editorial pre-build redraw

Docs-only design evidence for [DNA-B1 #1198](https://github.com/LPStruiksma/atlas-gallery/issues/1198), responding to its [independent blocking preflight](https://github.com/LPStruiksma/atlas-gallery/issues/1198#issuecomment-7569416903) and [Strategy direction](https://github.com/LPStruiksma/atlas-gallery/issues/1198#issuecomment-7569810113). **These are synthetic proposed layouts, not implemented Android behaviour, runtime renders, an independent Design: PASS, or evidence that files were moved to Trash.**

## Committed frames

All **44** SVGs are committed in this folder: `header`, `review`, `expanded`, `empty`, `checking`, `progress`, `first-stop`, `later-stop`, `verify-stop`, `unknown`, `done`, each in light/dark at 100% and 200% text size. File names use `<state>-<light|dark>-<100|200>.svg`. A 1080 × 2340 phone is followed by a separate 880 px notes column. Open these reference examples:

| Step | 100% light | 200% dark |
|---|---|---|
| Header | [header-light-100.svg](header-light-100.svg) | [header-dark-200.svg](header-dark-200.svg) |
| One Atlas review | [review-light-100.svg](review-light-100.svg) | [review-dark-200.svg](review-dark-200.svg) |
| Inspect members | [expanded-light-100.svg](expanded-light-100.svg) | [expanded-dark-200.svg](expanded-dark-200.svg) |
| Empty/protected | [empty-light-100.svg](empty-light-100.svg) | [empty-dark-200.svg](empty-dark-200.svg) |
| Verification | [checking-light-100.svg](checking-light-100.svg) | [checking-dark-200.svg](checking-dark-200.svg) |
| Verified partial | [progress-light-100.svg](progress-light-100.svg) | [progress-dark-200.svg](progress-dark-200.svg) |
| First cancellation | [first-stop-light-100.svg](first-stop-light-100.svg) | [first-stop-dark-200.svg](first-stop-dark-200.svg) |
| Later denial | [later-stop-light-100.svg](later-stop-light-100.svg) | [later-stop-dark-200.svg](later-stop-dark-200.svg) |
| Changed before round | [verify-stop-light-100.svg](verify-stop-light-100.svg) | [verify-stop-dark-200.svg](verify-stop-dark-200.svg) |
| Unknown outcome | [unknown-light-100.svg](unknown-light-100.svg) | [unknown-dark-200.svg](unknown-dark-200.svg) |
| Complete | [done-light-100.svg](done-light-100.svg) | [done-dark-200.svg](done-dark-200.svg) |

## Reproduce / inspect

Run `node make_editorial_frames.js [output-directory]` from the repository with Node available; generated SVGs use the committed relative photos in [WORLD-START](../world-start-1777/photos/) and the existing [render.js](../world-start-1777/render.js) pipeline to capture with bundled Funnel fonts. The prior `make_editorial_frames.py` was superseded by this single source of truth. The 44 committed SVG strings were emitted by the same generator function in this Dev turn; DOM overflow, font loading, photo display and actual 200% Compose behavior still require independent browser/device visual inspection. No local Node/Playwright or Android tests ran in this ChatGPT seat; require exact-head CI and visual Review.

## Editorial design and safety

- [Atlas Editorial](../EDITORIAL.md): paper/ink typography, photo-first composition, lapis only for selected cues and primary action. Group rows use a committed licence-clean photograph, plus distinct keeper/protected/selected status. No fixture identifiers are visible in app panels.
- One header action prepares the **eligible, unprotected, non-keeper** copies, and one Atlas review freezes the manifest. The example is 248 distinct copies of 2 MB (496 MB estimated going to Trash, **not freed storage**); all keeper and protected copies remain, including in an all-protected collection. Similar/hidden items are excluded.
- Fresh full-byte, revision, all-members, keeper, protection, scope and permission checks happen before each **Android-owned consent** request. The app's 200-URI request cap stays unchanged; Android may ask again. No mock Android dialog.
- Before first consent, cancellation means no change. After verified rounds, later denial/verification change stops without undoing earlier moves; confirmed MediaStore outcomes only count as moved. Unknown stops with no guessed success, retry, rollback or automatic continuation.
- Back/Cancel and actions are presented above a 24 dp gesture inset with 48 dp target intent; 200% synthetic scaling uses an Android-14-inspired nonlinear curve, not a claim about exact Android font metrics. Any apparent clipping or overlap requires a corrected head before `Design: PASS`.

The existing older numbered SVGs and `generate.js`/manifest are historical #1259 evidence, not replacements for these 44 proposals. App implementation and exact-head Android/MediaStore tests remain future work after independent pre-build `Design: PASS` on #1198.
