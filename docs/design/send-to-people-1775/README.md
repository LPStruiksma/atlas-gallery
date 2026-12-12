# SEND-TO-PEOPLE #1775 · Editorial pre-build evidence

**Status: design-only synthetic mockups. Independent Design: PASS is NOT claimed.** No Android application change, chooser capture or test result.

## Current primary evidence

| State | File |
| --- | --- |
| Light; six distinct selected photo crops and four reviewed people | [13-editorial-evidence-light.svg](13-editorial-evidence-light.svg) |
| Matching dark presentation | [14-editorial-evidence-dark.svg](14-editorial-evidence-dark.svg) |
| Large-text layout study (not a verified 200% font-scale simulation), intact photo selection and independent list scroll | [15-editorial-evidence-font200.svg](15-editorial-evidence-font200.svg) |

Both themes and the large-text study use **one photo and person source table** in [render-editorial.mjs](render-editorial.mjs). Regenerate on a Node 18+ seat: `node render-editorial.mjs` from this folder. They share the original untouched [source-editorial.jpg](source-editorial.jpg), copied from the repository's [Editorial SEND-TO-PEOPLE board](../signature-ideas/editorial/07-send-to-who-is-in-them.jpg) (1080×2337). The board is a licence-clean stock-photo composition: not a fresh set of six camera originals. Crops isolate **six visually distinct photographic regions**, avoiding the board's baked selection markers. The first four regions also provide **exactly the same four person portrait crops** in the chooser, without importing text or circular rings. The six held-sphere numbers correspond to selection order, not membership counts.

All names and photo-count memberships are synthetic design data, not assertions about recognized real people in this composition. A human reviewer must still inspect rasterized 1080×2340 frames, verify the person crop and name association and photo plausibility, and decide whether the Editorial craft bar in [EDITORIAL.md](../EDITORIAL.md) is actually met. The SVGs depend on the adjacent JPEG when rasterizing; preserve that file. Arial is a stand-in for bundled Funnel fonts. No rendered image, Node/Playwright or Android emulator result has been produced by this seat.

Historical frames **01–12 are superseded for the main light/dark/200% approval proof**. In particular 10–12 contain repeated board crops and mismatched portraits described in [independent review](https://github.com/LPStruiksma/atlas-gallery/pull/1781#issuecomment-7612190409); they must not be used to approve the design. Frames 02–04 still provide *conceptual*, not runtime, branch sketches for contact-free person, unknown-only and OS share handoff.

## Interaction contract

From the existing photo selection's Share action, list only reviewed people represented in it. A person's row passes **only their photo URIs** via the Android system `ACTION_SEND_MULTIPLE`; any recipient targeting is best effort. No automatic sending, server, contact export or stored phone numbers. Link a person via the system Contacts picker, with Continue without and Cancel options on missing/stale contact; ordinary share works without a linked person.

`Send to all 4` walks through explicit owner-controlled chooser steps one person at a time; cancelling stops without auto-follow-on. `Other ways` sends the full selection through today's Android chooser. For unknown-only selections skip the people-specific sheet.

The current 15 frame is a **large-text composition study, not a 200% font-scale acceptance frame**: the generator increases selected labels inconsistently (e.g. row names 45→56 SVG px, count 35→39 px and Share action unchanged at 51 px), so it must not be used to approve the 200% accessibility case. Its long names wrap, and a list with more people scrolls independently of a visible, inset-aware footer. A future exact 2× Android font-scale inspection must demonstrate name wrapping, row heights, scroll reachability, action labels, TalkBack and keyboard/gesture insets before this acceptance case passes. Both actions need at least 48 dp runtime hit targets, access with gesture-navigation and keyboard insets, TalkBack and contrast proof. The mockup shows a 3× design-scale action dock but cannot prove Android runtime reachability.

Only independent pre-build Design: PASS on [#1775](https://github.com/LPStruiksma/atlas-gallery/issues/1775) permits implementation. Later Android acceptance requires JVM per-person subset/cancel/URI tests and exact-head `emulator:run`, dependent on [selection PR #1749](https://github.com/LPStruiksma/atlas-gallery/pull/1749).
