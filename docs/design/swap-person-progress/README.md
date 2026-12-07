# SWAP-L1 annotated synthetic design frames

Issue: https://github.com/LPStruiksma/atlas-gallery/issues/1531  
Brief: https://github.com/LPStruiksma/atlas-gallery/issues/1531#issuecomment-7466170372  
Spec: https://github.com/LPStruiksma/atlas-gallery/issues/1531#issuecomment-7467523002  
Previous Review: https://github.com/LPStruiksma/atlas-gallery/issues/1531#issuecomment-7467199375

These nine **1080 × 2340 SVG frames** are *synthetic static wireframes*, not Android screenshots, proof of Compose geometry or verified Samsung behavior. They use deliberately abstract face circles, never owner photos. Use them for independent visual design preflight, not production UI verification. A separate exact-head emulator UI journey will be required after implementation.

| Frame | Expected state and review task |
|---|---|
| [A](A-busy-references.svg) | On tap of Alex, selected tile retains face + white-halo lapis held-sphere; inline “Getting Alex’s photos…” + loading arc appear immediately, × and other tiles remain. |
| [B](B-busy-target.svg) | Same selected tile and geometry while copy changes to “Finding the face…”; no reset / full-screen spinner. |
| [C](C-people-not-ready.svg) | When People is unservable, retain selection, show explicit explanation with Try again and Choose photos, × remains. |
| [D](D-too-few.svg) | Only actual reference shortage says “Add a few more photos of Alex”; Add photos action uses existing recovery. |
| [E](E-switch-person.svg) | After tapping Morgan during A/B, Morgan becomes selected and Alex is no longer marked busy. Cancel old epoch; ignore late Alex result. |
| [F busy](F-dark-references.svg) and [F unavailable](F-dark-unavailable.svg) | Dark tokens, identical behavior and explicit recovery. |
| [G busy](G-font-200-references.svg) and [G unavailable](G-font-200-unavailable.svg) | Enlarged copy and Alexandria-Catherine long-name wrap; sheet expands; overflow must be scrollable and actions accessible. |

## Pre-build layout correction (independent Review round 2)

[Design-preflight finding](https://github.com/LPStruiksma/atlas-gallery/issues/1531#issuecomment-7468000056): the People heading and selected face tiles overlapped the Choose photos action in C and F unavailable. Corrected coordinates in **both** frames: Try again y=1720–1818, Choose photos y=1840–1938, People heading baseline y=2040, face crop circles center y=2150 (visual extent y=2069–2231), and labels baseline y=2268. Selected Alex marker center y=2081. The bottom gesture bar remains y=2303–2315. Recovery actions and face visuals now have a clear vertical separation in the SVG source; inspect the rendered files for glyph extents, hit targets and 200% behavior before granting PASS. This is static layout evidence, not an emulator measurement.

## Annotations / hit targets

The full viewport is 1080 × 2340; top black status and bottom gesture bar are kept. Viewer remains visible behind an approximate 60%-height modal sheet, or a taller sheet for 200% font. Each circular crop represents a 64dp photo **visual**; the independently tappable person tile must provide a ≥48dp hit target. The selected tile shows the lapis held-sphere with a white halo; a small lapis sphere climbs the inline arc beside the stage copy. The top-right × and both recovery actions need ≥48dp hit targets. For long names and 200% font, content **scrolls** rather than clipping, and insets must not cover the × or active buttons. This static mockup intentionally illustrates screen composition and target placements; touch bounds, IME/search keyboard geometry, motion and TalkBack semantics remain implementation obligations.

**Search / IME rule:** S1 search appears only for more than 12 people (not shown here); opening the keyboard must expand the sheet with at least two rows visible. A separate keyboard render may be requested by independent Review.

**Design convention:** Quiet Frame v3; light ground #FFFFFF / sheet #F2F3F8 / ink #0E1030 / lapis #2639C9; dark ground #000000 / sheet #14152A / ink #F2F3F8 / lapis fill #3448E0 / text #8C9BFF. Prototype uses renderer-system sans glyphs as a stand-in; implementation must use Funnel Sans / Funnel Display. There is no new palette or full-screen loading chrome. Reduced-motion mode skips lift animation while preserving the instantly visible stage and selection. Switching people or dismissing should cancel the pending reference/target work, with stale completion never navigating.

Review limitations: static mockup is not an Android layout measurement and cannot establish actual accessibility bounds, clipping, cancellation or UI runtime. Independent Review must compare these SVGs with the unchanged design brief and post `Type: design-preflight`, `Design: PASS|BLOCKING` on issue #1531. **Production edits are still gated.**
