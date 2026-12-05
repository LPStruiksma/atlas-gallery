# BRAND-VE1 — V01–V05 synthetic pre-build evidence

> **Proposed screens, not a design PASS.** This is an inspectable proposal for [unit #806](https://github.com/LPStruiksma/atlas-gallery/issues/806), not a measured Samsung display, app runtime capture or implementation approval. Independent visual preflight and merge are required before releasing any V01–V05 child.

Authority: [Quiet Frame v3](../../../QUIET_FRAME.md) and [Lapis coverage audit](../../../LAPIS_COVERAGE.md). All media are generated abstract shapes; no owner photos, person identities, biometric embeddings, media metadata or private places. [Reference observations and design decisions](references-decisions.md) separate documented Android conventions from proposed Lapis layouts.

## Frame index

Each link opens a distinct **1080 × 2340 SVG** portrait. Light and dark are separately inspectable. The viewer remains black in both themes. Alternative states are drawn or labelled inside each frame and specified in the matrix below.

| Child | Primary proposed task | Light | Dark | Named alternates on the frame |
| --- | --- | --- | --- | --- |
| V01 | Viewer media, actions and filmstrip | [V01 light](v01-light.svg) | [V01 dark](v01-dark.svg) | Current filmstrip sphere + 2 dp white ring; ordered picks 1, 2, 3; swipes, long-press, Lift |
| V02 | Swipe-up details sheet | [V02 light](v02-light.svg) | [V02 dark](v02-dark.svg) | Open details; date/size/dimensions; large-text sheet; swipe-down, Close and Back |
| V03 | People browse and sort | [V03 light](v03-light.svg) | [V03 dark](v03-dark.svg) | 68 people; search/sort; empty; scan/progress; interrupted scan/search + Retry/Back |
| V04 | Person page and cover | [V04 light](v04-light.svg) | [V04 dark](v04-dark.svg) | Real-shape photo strip; chosen cover; editable name; keyboard-open |
| V05 | Identity decisions | [V05 light](v05-light.svg) | [V05 dark](v05-dark.svg) | Same-person yes/no; unknown face alongside name search and candidate/skip; split, cancel, undo |

## State panels and renderer (#1488)

[Unit #1488](https://github.com/LPStruiksma/atlas-gallery/issues/1488) adds **49 synthetic states in both themes (98 panels)**, drawn from a checked-in renderer, to answer the independent child preflights on [#785](https://github.com/LPStruiksma/atlas-gallery/issues/785), [#786](https://github.com/LPStruiksma/atlas-gallery/issues/786), [#787](https://github.com/LPStruiksma/atlas-gallery/issues/787), [#788](https://github.com/LPStruiksma/atlas-gallery/issues/788) and [#789](https://github.com/LPStruiksma/atlas-gallery/issues/789). The ten frames and five contact sheets above are kept unchanged. Full index with every PNG and SVG: [states/README.md](states/README.md).

| Child | States | Overview (25%, not native) |
| --- | --- | --- |
| V01 viewer | chrome revealed (huge library), chrome hidden, More menu, video last item, filmstrip drag, can't open, loading, 200% menu + long filename, reduced motion | [overview-v01.png](states/overview-v01.png) |
| V02 details | settled full EXIF/GPS + People, partial drag, absent EXIF + Reading…, unavailable, 200% long name/path, video + AI lineage, Settings photo-details dialog, dialog at 200% | [overview-v02.png](states/overview-v02.png) |
| V03 People | 68 people, sort sheet (all ten choices), search with IME, no match, empty with Discover faces, permission required, scanning arc, paused, needs attention, 200% long names, landscape with cutout | [overview-v03.png](states/overview-v03.png) |
| V04 person | person page (4.812 photos), menu routes, unnamed + Same person? card, chooser many / one + automatic / loading, Edit name above IME, Edit name 200% long name | [overview-v04.png](states/overview-v04.png) |
| V05 identity | same-person queue, mixed mark + Undo, queue empty, unknown face with suggestions, Find a person (68), no match → Create person, duplicate name, keyboard 200%, split preview, no clear split, not ready, view only, undo after change | [overview-v05.png](states/overview-v05.png) |

**How to read a panel.** The left area is the app viewport at native size (1080 × 2340 px portrait; V03 landscape 2340 × 1080). The grey board holds every explanation, so no instructional copy sits inside app chrome. Orange dashed boxes are proposed 48 dp hit bounds (144 px at the assumed 3 px/dp); orange numbers are the proposed TalkBack focus order; a dotted orange arc marks assumed right-thumb reach. Type uses the v3 roles at 3 px/dp (title 38/44 sp = 114/132 px); 200% panels assume Android 14+ nonlinear scaling (body 2.0×, section 1.5×, title 1.3×). Keyboard panels assume a 280 dp (840 px) IME, larger than the 408 px used in the first frames. **None of these values is measured**; device insets, IME, font, TalkBack and gesture behaviour remain implementation evidence.

**Parity first.** Every panel names its source composable on `main` and draws only existing actions and copy, except the copy changes listed below. Where v3 and current code disagree, the panel follows code and records the question instead of deciding it.

Corrections to the first frames, each visible in the panels:
- V01: real top chrome (Back, Find this person, Find similar, More with AI Edit / Swap person, Details) and bottom slab (Favourites, Edit, Share, Trash); ordered selection is a grid feature (brand-fill sphere, 2 dp white halo, pick number), not a viewer badge.
- V02: the viewer details stay one continuous black surface with no Close button (existing contract); the white/black card with Close is withdrawn. The separate Settings dialog uses the mist surface; its summary drops the middle dots.
- V03: middle-dot meta lines replaced by separate count and date lines; the three-option sort caption replaced by the real ten-choice sheet; the "scan/search interrupted" card with Retry/Back is **withdrawn** because People has no capability-backed retry (recovery stays in Settings > People); Discover faces shows only when a scan can start.
- V04: person page, chooser and name dialog are separate viewports; the middle-dot count and held-sphere instruction are removed; chooser keeps tap-to-choose with conditional Use automatic and no added confirmation.
- V05: synthetic face crops replace landscapes; the light-theme torso is never white; existing No / Skip / Yes, Not one person, Show skipped, Find a person, Create person / Create another, split groups with Unsure and Cancel / Adjust / Accept are drawn; no score or ranking is shown.

Open questions for Strategy (not decided here): mist versus black for viewer details (#786 brief vs code contract); filmstrip tile corner 4 dp in code versus v3 8 dp strip radius; round People crops in the details People row versus the v3 no-circles rule; whether a person with zero photos needs a state.

**Reproduce.** From the repository root, with Node 20+ and Playwright's Chromium (Pillow optional, for 256-colour PNGs):

```
node docs/design/lapis/preflight/brand-v01-v05/render/build.mjs
node docs/design/lapis/preflight/brand-v01-v05/render/png.mjs
```

`build.mjs` writes the SVGs, `states/index.json` and `states/README.md` deterministically (identical bytes on re-run). `png.mjs` renders each SVG at device scale 1 with the bundled Funnel fonts from `app/src/main/res/font/`, writes the PNGs and overviews, records `states/render-index.json` (size and font-load result per panel) and quantises with `render/quantize.py` when Pillow is present. Render notes: [render/RENDER_REPORT.md](render/RENDER_REPORT.md).

## Viewport, scale, synthetic source and visual grammar

- Canvas: **1080 × 2340 px**, portrait reference for a Galaxy S24+; screen density is **not measured**. Annotative touch bound assumes ~3 px per dp for spatial planning only. The status inset is assumed **76 px**, bottom system navigation region ~**84 px**, and V04 demonstration IME **408 px**; actual window insets and IME sizes must be measured in Android. V02 covers part of the viewer with a proposed scrollable sheet.
- Type reference: **Funnel Display 700, 38/44 sp screen title**, and **Funnel Sans** for 18/24 section, 15/22 body and 14/20 navigation roles; SVG font fallback to Arial is an explicit *approximation*. Rendered SVG pixel sizes are composed for visual inspection and **must not** be interpreted as validated device sp-to-px mapping. V01/V02 use white-on-black viewer copy with the approved dark action slab.
- Palette: light ground `#FFFFFF`, mist `#F2F3F8`, ink `#0E1030`, muted `#5A5F7A`, lapis fill/text `#2639C9`. Dark ground `#000000`, mist `#14152A`, ink `#F2F3F8`, muted `#9AA0B8`, lapis fill `#3448E0`, lapis text `#8C9BFF`. On-brand `#FFFFFF`; viewer always `#000000`, actions `#3448E0`. No additional accent; geometric photo fields are synthetic and are not UI semantics.
- Shape / state: **8 dp** real-aspect photo strip corners, **22 dp** secondary sheet/row surfaces, **24 dp** semantic slab reference (SVG slab is visually spacious to leave targets), fully round filled held sphere; white **2 dp** halo with ordered number for selection. Filmstrip current item has a **small #8C9BFF sphere above the tile and 2 dp white ring**. No avatar circles, permanent banners or four-tab bar.
- Static frame only: selected item **Lift 200 ms** after an explicit gesture; when system **Remove animations** is on, cut immediately to the same chosen state. The progress sphere **climbs an arc** only as a proposed loading state; SVGs do not animate autonomously.

## State and accessibility matrix for rubric #1–#6 and #8

Rubric targets: visual identity, visual hierarchy, tokens/shape, navigability, accessibility, interaction feedback and inspectable variant completeness. These **are pre-build proposals**, not runtime-tested claims.

| Child / named state | Entry, interaction and visible feedback | TalkBack focus and spoken semantics | 100% / 200% text, insets and one-hand reach | Reviewer check or unresolved proof |
| --- | --- | --- | --- | --- |
| V01 current viewer | Photo opens on black; swipe left/right advances, tap filmstrip image selects; current thumbnail gets white ring and small sphere. | Back → image ("Photo 3 of 5") → ordered strip ("Current photo 3") → Edit/Share/More. Gestures have named reachable controls. | Full-screen media retains aspect ratio; at 200%, move long action labels into More. Primary slab stays in bottom thumb zone above nav inset. | Verify filmstrip ring remains visible against real imagery and editor/AI edit parity in full-size device render. |
| V01 ordered multi-select | Long press any tile → Lift and filled numbered sphere with white halo; explicit selection count updates; press same item toggles. | "Selected photo 2 of 3, selection order 2"; selected-state change announced. A selection order is never colour-only. | 48 × 48 dp minimum *hit* region even if visible sphere is smaller; 200% wraps selection count and retains actionable tiles. | Render actual selection order with TalkBack focus and remove-animations. |
| V02 details open | Swipe up or invoke Details; sheet opens with image, date, dimensions and clear Close; drag down / Back dismisses. | Back → sheet title → metadata rows → Close; state "Photo details open" announced; details available without swiping. | Long values wrap at 200% and sheet scrolls above nav/IME; close target at least 48 dp reachable near bottom. | Verify real EXIF overflow, contrast over media, full-height and TalkBack modal semantics. |
| V03 zero people | Empty: "No people yet. Start a scan in People settings"; explicit Start scan. | People title → empty message → Start scan; permission implications remain part of actual flow. | Single sentence plus action, no decorative circles; 200% may push CTA down; preserve scroll and nav inset. | Need render of permission/disabled-scanning branch if it differs on device. |
| V03 scanning | Deliberate scan begins; held sphere climbs arc; "Finding faces, 7.140 of 12.305" indicates measurable progress. | Announce phase and count politely, not every frame; stop/cancel functionality must retain parity if available. | Text not embedded in colour; 48 dp action; 200% wraps count; animation removed means static state updates. | Verify real progress phase semantics / count accuracy in runtime. |
| V03 scan/search interrupted | Alternate recovery card (both themes) says no results changed and offers **Retry scan/search** or **Back to People** without losing prior People list; neither action implies a completed scan. | Focus: interrupted status → explanation → Retry → Back. Error state announced once; both choices are named, not colour-only. | The two depicted 144 px hit heights assume 3 px/dp (=48 dp), not measured. At 200% move to a vertically stacked scrollable action area above navigation; Back remains reachable. | Render native-size recovery card and confirm actual search/scanning errors, retained results and retry eligibility with fixtures later. |
| V03 68+ people and sort | Named latest-photo strip rows with count/date; search, Sort (latest/name/most photos) accessible. | Title → count → search → sort → named row and count; sort choice announced. No arbitrary circular portrait substitute. | Real-ratio photo tiles (8 dp), 48 dp minimum row bounds; 200% rows expand rather than ellipsize. | Verify search keyboard insets and sort-sheet options on device. |
| V04 person page and cover | Latest photos in real-aspect strips; choosing cover adds filled sphere and updates selected preview. | Person name/count → photos → Choose cover → options ("Cover selected") → Rename. | 200% labels wrap / picker scrolls; no circle-only face, 48 dp hit bounds; bottom actions reachable. | Need real device crop-selection and no-name/auto-cover variant. |
| V04 keyboard-open naming | Rename enters focused field above IME and explicit Save, preserving prior name until committed. | Name edit focused → typed name → Save → changed name announcement; Back dismisses IME without implicit save. | IME assumed 408 px in drawing, **not measured**; 200% scrolls Save and text field above actual keyboard. | Independently capture IME-resized light/dark at 200% in Android. |
| V05 same-person review | Two abstract rectangular photos; explicit "Yes, same" / "No, different". | Title → description → Photo A → Photo B → each decision; confirm outcome spoken. | 48 dp buttons in bottom thumb zone; 200% stacks buttons and scrolls. | Check undecided and back-navigation parity, large font dialog. |
| V05 unknown-face name assignment | In both theme frames, the synthetic unknown-face **rectangular context** remains visible beside the **Search people / enter a name** field and actionable **Assign Avery** example candidate and **Keep unknown** alternative. Search may yield other named candidates; nothing is assigned until an explicit action. | Focus face context → name/search input → Assign Avery → Keep unknown; speak candidate and action; keep unchanged on Back. | Both decisions are drawn with 144 px high proposed hit regions (~48 dp at assumed scale); at 200% field and choices reflow below the face in a scrollable panel above IME. | Render the paired candidate field/face context; verify actual candidate list, no-match/new-name branch and save semantics later. |
| V05 split confirmation | Split asks "Move 3 selected photos to a new person?" with Confirm split / Cancel; Undo offered after confirmation. | Question → Confirm split → Cancel; Back cancels, confirm announces the result and exposes Undo. | 48 dp targets proposed; at 200% buttons stack and sheet scrolls above real nav and IME. | Verify cancel, split membership and undo data semantics in runtime. |

**Shared minimum target:** every actionable control, thumbnail choice, swipe equivalent, handle, toolbar entry and list row must expose an accessible 48 × 48 dp hit box, even if the rendered symbol is smaller. Focus reading order follows the matrix; TalkBack announcements are *proposed strings*, not tested output.

## Inspection / release gate

The SVGs are actual source text with distinct light/dark fills and inspectable named states. **They are not screenshots, independently checked contrast/render clips, or visual PASS.** The reviewer must open each SVG at full size, judge rubric #1–#6 and #8, check visible clipping/contrast and any font substitution, and file exact missing-state follow-ups before approval. After an independent CLEAN review and merge, link this evidence from V01–V05 child issues, then obtain each child’s **own** independent design preflight. Only then release the typed holds for implementation; later exact-head CI and on-device rendering are separate proof.
