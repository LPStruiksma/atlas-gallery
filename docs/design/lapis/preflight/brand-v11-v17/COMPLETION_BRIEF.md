# BRAND-VE3b · completion of the synthetic preflight

[Unit #1393](https://github.com/LPStruiksma/atlas-gallery/issues/1393), [goal #628](https://github.com/LPStruiksma/atlas-gallery/issues/628), [merged pack #821](https://github.com/LPStruiksma/atlas-gallery/pull/821), [review](https://github.com/LPStruiksma/atlas-gallery/pull/821#issuecomment-7301764634). This is an acceptance brief, not a verdict or evidence of completion. Keep the existing seven paired primary frames, 21 named states and reference decisions; extend rather than replace. Scope is this directory only. No implementation, device proof, owner media or spec changes.

## Missing studies and child briefs

| Child | Material additional states to illustrate |
|---|---|
| [V11 #795](https://github.com/LPStruiksma/atlas-gallery/issues/795) | Provider settings with IME and long names, processing with honest status, cancel/back, reduced motion. Existing before/after and provider failure remain. |
| [V12 #796](https://github.com/LPStruiksma/atlas-gallery/issues/796) | Reference photo and face choice sheets, many people, missing references/no face/model not ready, warning/error, comparison at proposed 200% and IME. |
| [V13 #799](https://github.com/LPStruiksma/atlas-gallery/issues/799) | Face-reference IME, loading/index unavailable/error, honest uncertain confidence and ordering (no fabricated scores), 1/10000 results, portrait/video. |
| [V14 #800](https://github.com/LPStruiksma/atlas-gallery/issues/800) | Atlas-owned external view failure, missing read grant/disallowed media/missing photo, cancel/share chooser exit/editor unavailable or return failure. OS Picker/Sharesheet/editor are separate documented conventions, not Atlas chrome. |
| [V15 #801](https://github.com/LPStruiksma/atlas-gallery/issues/801) | Permission denied and generic retrieval failure; determinate/indeterminate status, fast-load silence, reduced motion and progress announcements. |
| [V16 #802](https://github.com/LPStruiksma/atlas-gallery/issues/802) | Empty album/missing media, long album/rotation, search/selection/return/keyboard, destructive confirmation, partial grant (OS convention separately); large synthetic library. |
| [V17 #803](https://github.com/LPStruiksma/atlas-gallery/issues/803) | Initial/checking/indeterminate/complete, notification permission denied, Android notification template progress/failure boundaries and retry. |

Correct the warning glyph internal contrast (2.55:1 in #821 review) in V11/V16/V17 to at least 3:1 and measure the corrected colors. All art is synthetic. Apply Quiet Frame v3 and the existing pack's palette, geometry, typography fallback and state vocabulary. Provide distinct light/dark inspectable panels with useful actions and truthful copy; named state IDs in README and matrix. For each child show/annotate proposed 100%/200% type, 1080×2340 viewport and inset assumptions, target intent ≥48 dp, lower reach, IME where applicable, focus/TalkBack labels and order, back/gesture behavior, deliberate 200 ms Lift versus immediate cut under remove-animations. Use cited Android/One UI/Material reference decisions (documented vs proposed); no invented OS chrome. Actual Funnel metrics, physical targets, OS behavior, device/Android verification remain implementation evidence rather than pre-build runtime gates.

Render and open all added/changed light/dark artwork at readable zoom. Report actual renderer commands/versions, image dimensions, contrast/clipping observations and exact revision (or precise limitation). Independent visual Review at the applied exact head and hosted docs CI remain required. Do not grant child Design PASS; children remain held until completion and independent pre-build review.
