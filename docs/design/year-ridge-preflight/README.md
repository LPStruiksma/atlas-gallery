# YEAR-RIDGE — design preflight evidence for #1772

**Phase: design only.** This is a set of *proposed*, annotated 1080 × 2340 SVG screens, **not Android screenshots, verified motion, 200%-scale emulator output or a PASS**. Colorful geometric mock photo compositions are generated placeholders, not actual photographic tiles. Realistic, license-clean photo evidence must still be substituted to assess craft and contrast. The design review can therefore return BLOCKING if it needs better evidence.

[Design brief](https://github.com/LPStruiksma/atlas-gallery/issues/1772#issuecomment-7567610613) · [Prior review](https://github.com/LPStruiksma/atlas-gallery/issues/1772#issuecomment-7567957182) · [Quiet Frame v3](https://github.com/LPStruiksma/atlas-gallery/blob/main/docs/design/QUIET_FRAME.md).

## Matrix

| State | File | Testable intention |
|---|---|---|
| 1 · Idle thumb | [SVG](01-idle.svg) | Original sphere tap still enters atlas; no passive ridge. |
| 2 · Ridge open | [SVG](02-open-light.svg) | Press and drag opens a transient ridge from January to December. |
| 3 · Crowded named peaks | [SVG](03-crowded-peaks.svg) | Dense candidates collide: show top ranked and month-only fallback instead of overlapping labels. |
| 4 · Drag and grid match | [SVG](04-drag-week28.svg) | Contour active week and highlighted grid band both refer to the same date bin. |
| 5 · Release into grid | [SVG](05-release.svg) | Release closes scrim but keeps selected week in grid. |
| 6 · Year selection | [SVG](06-switch-2024.svg) | Year selection recomputes calendar bin while preserving normalized position. |
| 7 · Empty year | [SVG](07-empty.svg) | Flat counts are shown as empty; picker remains usable. |
| 8 · Dark mode | [SVG](08-open-dark.svg) | Dark tokens; no secondary accent. |
| 9 · 200 percent type | [SVG](09-large-type.svg) | Long label wraps and active marker stays visible; screen is a design sketch, not a font-scale screenshot. |
| 10 · TalkBack alternative | [SVG](10-talkback.svg) | Selected example peak is a single visual and accessibility row combining name, target week/date and count. |
| 11 · TalkBack large-type proposal | [SVG](11-talkback-large.svg) | Selected example peak combines name, week/date and count in a single tall row; **not a measured 200% Funnel render**. |
| 12 · Remove animations | [SVG](12-motion-off.svg) | All changes happen instantly, without motion. |

## Exact geometry and proposed identity

1080 × 2340 physical-pixel drawings, logically mapped to **390 × 844 dp** for layout illustration (not a measured Galaxy S24 density). Status and navigation inset strips are *reserved* by design, actual Android WindowInsets still require emulator verification. Navigation slab is above gesture inset; bottom year picker has its own 48 dp+ hit area. Quiet Frame v3: light ground #FFFFFF, ink #0E1030, surface #F2F3F8, brand fill #2639C9; dark ground #000000, ink #F2F3F8, surface #14152A, brand fill #3448E0 and dark brand text #8C9BFF. On-brand text is white; no second accent. Real typography shall use Funnel Display 700 for titles, Funnel Sans 400/600 for body/nav; these SVGs use sans-serif fallback and cannot prove font metrics. 46 dp held sphere; at least 48×48 dp hit target, 2 dp photo gaps, 24 dp slab radius and 22 dp surfaces. Scrim is temporary and uses the familiar Pictures grid.

## Gesture statechart

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Atlas: short sphere tap / pointer up
    Atlas --> Idle: close existing atlas
    Idle --> Ridge: thumb grab + drag threshold or hold
    Ridge --> Scrub: sample initial calendar bin
    Scrub --> Scrub: pointer move / update grid and callout together
    Scrub --> Settled: pointer up / commit chosen bin
    Settled --> Idle: remove scrim and ridge
    Ridge --> Idle: cancel / back without commit
    Scrub --> YearPicker: select year control
    YearPicker --> Scrub: choose year and remap bin
    YearPicker --> Scrub: back / no change
```

The existing thumb **tap opens the existing pull-down atlas**, not the ridge. Starting a qualified drag/hold within the 48dp thumb hit target opens the transient ridge. Idle grid swipes and pinch are never swallowed; fling clamps to a year endpoint, does not jump to another year. Cancel reverts to pre-grab grid anchor; release commits the same week and returns keyboard/TalkBack focus to the thumb. Exact drag threshold needs Android confirmation.

## Calendar and naming contract

Make **weekly Monday–Sunday date-intersection bins** for the selected calendar year, January at top. Because boundary weeks can intersect two calendar years, bin count may be 53 or **54** in some calendars; never assume that ISO week 1 belongs wholly to January. Week labels should include dates at runtime. Active normalized drag fraction `f=clamp((y-top)/(bottom-top),0,1)`; bin `min(n-1,floor(f*n))`, using the **selected year's** own bin count. Switching years preserves f, then remaps to the new year's date-range bin and grid anchor. In incomplete current years, future weeks show zero/unoccurred, not invented missing data. Count unique cached photo inventory items by local calendar date; do not rescan or make network requests on opening.

Peak candidate: count greater than immediate populated neighbor counts; for ties/plateaus choose earliest date; rank by descending count, ascending date, then stable source ID. Name only with existing credible Story/place/event evidence. Conflicted/unavailable/overlong name falls back to **month only**. Prioritize active-week label; next select ranked candidates at >=48dp spacing, leaving lower-priority peaks as unlabelled contour still listed in TalkBack. Zero counts yield flat relief with “No photos in this year. Choose another year.”, year switch still works. Week selection and underlying grid must never disagree.

## Accessibility and reduced motion

Offer the held sphere accessible actions **Open Atlas** and **Explore year**. Explore year enters the semantic, scrollable chronological month/peak list with chosen year, date ranges, cache-backed count, and reliable name if known. D-pad/keyboard follow same actions. Activating a list item moves grid to that bin and restores focus to month thumb; Close/back without activation restores previous grid anchor. At 200% font, rows wrap (at least two lines), scroll and remain >=48dp high; picker and Close remain reachable. No ridge drag or contour color is required for navigation. System “remove animations” gives immediate scrim and contour state, no animated interpolations; same data and focus outcomes.

## Independent preflight decision

Judge primary task, ranked/collision labels, visual hierarchy over *realistic* photo tiles, plain copy, Android gesture conventions, empty/large/TalkBack/dark/motion states and Quiet Frame identity under [rubric](https://github.com/LPStruiksma/autodev/blob/main/docs/design/rubric.md). These SVGs are **proposals**, not validated emulator screenshots, and a material missing visual detail remains BLOCKING. Runtime, JVM synthetic 150k checks, frame budget and exact-head `emulator-ui-shard` + `atlas-emulator-evidence` are explicitly deferred until Design: PASS.

## Follow-up evidence corrections (design-only)

The selected example peak in states 10 and 11 is now **one** visible row, with the semantic label “July, Santorini, 13 to 19 July, 682 photos, opens week 29.” Name, week/date, count and action are presented together rather than as independently selectable rows. Example dates/counts are synthetic. At large type, the selected row has three stacked text lines and adjacent entries may scroll below the viewport; it is not proof of correct Android TalkBack semantics, 200% Funnel metrics or actual viewport scrolling.

**Outstanding design gate (do not mark PASS):** states 1–9 and 12 still use geometric placeholders rather than realistic licence-clean photographic scenes. No photographic contrast/hierarchy verdict is claimed. None of the SVGs is rendered with measured Funnel Display/Sans glyph metrics at 200%; independent Review must still see measured 200% wrapping, safe insets and reachable picker. The next design-evidence contributor should substitute documented licence-clean photographic compositions and record font family/version, actual glyph/layout measurements and rendering procedure before requesting another preflight verdict. This correction intentionally does not invent a photographic license, measured metrics, CI pass or emulator acceptance.
