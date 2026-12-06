# L5 Places pre-build wireframe sheet — revision 1

**Only a graphical pre-build proposal. Not current Android UI, design approval, or evidence of actual route/permission behavior.** All place names, counts and landscape thumbnail shapes are synthetic fixtures. See [unit #1517](https://github.com/LPStruiksma/atlas-gallery/issues/1517), [parent #1293](https://github.com/LPStruiksma/atlas-gallery/issues/1293), [V2 semantics](https://github.com/LPStruiksma/atlas-gallery/issues/1293#issuecomment-7450838606), [independent preflight finding](https://github.com/LPStruiksma/atlas-gallery/issues/1293#issuecomment-7450914374) and [L5 route audit](L5-ROUTE-AUDIT.md) C6/C7 (no live destination).

## Full graphical panels

All portrait graphics have an explicit **1080 × 2340 px** viewBox; rotated landscape is **2340 × 1080 px**. These pixel canvases are approximate S24+-sized mockups; insets are *design reserves*, not measured Android values. Original typeface intention is Funnel Display/Funnel Sans; SVGs specify Funnel Sans and an Arial fallback, so final bundled-font metrics require hosted verification. 48 dp touch targets, system-IME resizing and TalkBack labels require actual instrumented measurement.

| Revisioned SVG | Visual evidence |
|---|---|
| [P01-COLLECTIONS-LIGHT](L5-PLACES-WIREFRAMES-P01-COLLECTIONS-LIGHT.svg) | landing, light |
| [P02-PLACES-LIGHT](L5-PLACES-WIREFRAMES-P02-PLACES-LIGHT.svg) | named, light |
| [P03-MEMBER-ONE-LIGHT](L5-PLACES-WIREFRAMES-P03-MEMBER-ONE-LIGHT.svg) | one, light |
| [P04-MEMBER-FOUR-DARK](L5-PLACES-WIREFRAMES-P04-MEMBER-FOUR-DARK.svg) | four, dark |
| [P05-SEARCH-IME-LIGHT](L5-PLACES-WIREFRAMES-P05-SEARCH-IME-LIGHT.svg) | ime, light |
| [P06-PLACES-DARK](L5-PLACES-WIREFRAMES-P06-PLACES-DARK.svg) | named, dark |
| [P07-LONG-LABEL-200](L5-PLACES-WIREFRAMES-P07-LONG-LABEL-200.svg) | long, light, long label / 200% |
| [P08-LANDSCAPE-INSETS](L5-PLACES-WIREFRAMES-P08-LANDSCAPE-INSETS.svg) | landscape, light, rotated with inset reserve |
| [P09-EMPTY-NO-GPS](L5-PLACES-WIREFRAMES-P09-EMPTY-NO-GPS.svg) | empty, light |
| [P10-LOADING-RETRY](L5-PLACES-WIREFRAMES-P10-LOADING-RETRY.svg) | loading, dark |
| [P11-ERROR-RETRY](L5-PLACES-WIREFRAMES-P11-ERROR-RETRY.svg) | error, light |
| [P12-AMBIGUOUS-BORDER](L5-PLACES-WIREFRAMES-P12-AMBIGUOUS-BORDER.svg) | border, light |
| [P13-ACCESS-DENIED](L5-PLACES-WIREFRAMES-P13-ACCESS-DENIED.svg) | denied, dark |
| [P14-PARTIAL-GRANT](L5-PLACES-WIREFRAMES-P14-PARTIAL-GRANT.svg) | partial, light |
| [P15-MIDSCREEN-REVOKED](L5-PLACES-WIREFRAMES-P15-MIDSCREEN-REVOKED.svg) | revoked, dark |
| [P16-HUGE-LIBRARY](L5-PLACES-WIREFRAMES-P16-HUGE-LIBRARY.svg) | huge, light |
| [P17-NO-MATCH-SEARCH](L5-PLACES-WIREFRAMES-P17-NO-MATCH-SEARCH.svg) | nomatch, dark |
| [P18-TALKBACK-BACK](L5-PLACES-WIREFRAMES-P18-TALKBACK-BACK.svg) | talkback, light |
| [P19-GENUINE-ORIGINAL-ZERO](L5-PLACES-WIREFRAMES-P19-GENUINE-ORIGINAL-ZERO.svg) | Genuine authorized original (0,0), still not a verified locality |
| [P20-REDACTED-ZERO](L5-PLACES-WIREFRAMES-P20-REDACTED-ZERO.svg) | Redacted/unavailable (0,0), no location inference or stale preview |

## Journey and Back

Proposed route: **Collections → Places category → eligible named member → distinct member detail → Viewer**. Direct recent-member shortcut is conditional on a genuinely eligible named member. **Places → scoped search → same member detail** is an alternative; search is under the sphere, not a third top-level tab. Back from Viewer restores member; Back from member restores Places with exact query and scroll; Back with IME open dismisses IME first; Back from Places returns to Collections at its prior offset. These are **requirements to implement**, not observed runtime routes. C6/C7 in the existing L5 route audit explicitly lack a working destination.

**Ranking/count contract:** list members by latest currently visible capture date, tie-break by stable member ID; intersect all media membership with current authorized distinct IDs before counting, finding results, or displaying latest 1–4 *uncropped, mixed-aspect* authorized photo strips. Search result counts and detail counts must match that same intersection. No invented recent members, count, locality rank or trip name. “Sample Cove”, “Demo Ridge” and 12,305 are fixture-only, not real library claims. At 200% long labels wrap into taller rows with scroll access to every item above the centred slab. The landscape sheet preserves selected Collections and reachable search within inset reserves.

## State and provenance contract

| Actual data/access state | Required behavior shown in panels |
|---|---|
| Verified **original** coordinate, including genuine (0,0) | Valid coordinate but **named locality only with verified administrative containment** and supported place-name source |
| Android-redacted **(0,0)** without original media-location privilege | Unavailable/redacted, never inferred Gulf of Guinea, missing GPS, or original (0,0). Source-access issue [#1460](https://github.com/LPStruiksma/atlas-gallery/issues/1460) is still unresolved |
| GPS absent / unreadable | Unknown/unavailable; no fake locality or trip member (P09) |
| Border / near-tie / lack of polygon containment | “Place not confirmed”, no nearest-city promotion (P12). Production nearest-point containment is not established |
| No grant | “Photo access is off”; no retained stale thumbnails (P13) |
| Partial grant | Grant-scoped eligible IDs only; real subset count, not entire library zero or total (P14) |
| Grant revoked in member detail | Immediately discard stale member references and thumbs; access-changed recovery or surviving list (P15) |
| Loading/error/no match | Held sphere, no made-up progress count, retry preserving state, honest empty match response (P10/P11/P17) |
| Huge synthetic library | Scroll and stable-ID tie-break proposed, not benchmark evidence (P16) |

Evidence boundary: [Quiet Frame](../../QUIET_FRAME.md) and [One Atlas](../../ONE_ATLAS.md) specify Lapis light/dark ground (#FFFFFF/#000000), mist (#F2F3F8/#14152A), brand fill (#2639C9/#3448E0), brand text (#2639C9/#8C9BFF), Funnel screen title 38/44sp, body 15/22sp, naturally shaped thumbnails with 8dp corners, centred 24dp radius lapis slab, white active pill and a held sphere. A sample SVG composition is not proof of contrast, font metrics or layout bounds at runtime. [PLACES-0](../../../product/PLACES_0_FEASIBILITY.md) independently documents Android-redacted zero and failed nearest-point containment; genuine localities, original-read permission and global/Android scale remain separate work. The original source documents are unmodified.

**Proposed TalkBack focus sequence:** title → location source confidence/access cue → eligible count/date → search → sort → each complete label, kind, count and latest date → photo strip → Back → slab. In the 200% case visually wrapped labels have complete spoken text. P18 marks illustrative order and Back restoration. No color-only confidence, fake decorative face circles, or invented status banners.

## Verification record

Generated assets are text-only SVGs with explicit XML namespace, dimensions, viewBox, title and description; no embedded external files, private imagery or network calls. Every linked SVG carries the proposed/fixture notice. Structural generation checks were done against expected dimensions, closing tags and complete links, but **a genuine XML parser + raster visual inspection has not been run here**; that remains a Review evidence check. No Node or Android tests were run. The parent still requires an independent fresh design-preflight decision on the merged revision and exact-head hosted Android journey and permission/provenance proof; do not promote these mockups to that evidence.
