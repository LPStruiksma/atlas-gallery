# SLIDE-1 pre-build design evidence (strategy turn pull-d0303c56)

These four **synthetic, annotated SVG wireframe sheets** are pre-build design proposals, not app screenshots, not validated emulator renders and not a claim about a specific Samsung Gallery build. They illustrate the [SLIDE-1 issue](https://github.com/LPStruiksma/atlas-gallery/issues/1594) and [brief revision 2](https://github.com/LPStruiksma/atlas-gallery/issues/1594#issuecomment-7500110062). Review feedback: [second preflight](https://github.com/LPStruiksma/atlas-gallery/issues/1594#issuecomment-7500454776).

- [Entry: album/person/selection × light/dark](entry.svg) — top More, Slideshow, source grid, source return; original device reference 1080×2340, scaled for contact sheets.
- [Playback: photo/fade/video/paused/loading/reduced motion](playback.svg) — full-screen fit, hidden chrome, explicit controls, crossfade, held loading sphere.
- [Fallback: failure/revoked/empty/end](fallbacks.svg) — retry, skip, safe return. Empty is a mid-session schematic; normally no eligible media means Slideshow action is hidden.
- [Landscape: paused/video](landscape.svg) — rotated 2340×1080 frame, safe bounds and control reach.

## Geometry and behavior contract

Each source-frame SVG is drawn in a logical **1080×2340 pixel** canvas then uniformly scaled to a sheet. The landscape frames use **2340×1080 pixel** canvases scaled to their sheet. These are geometry illustrations, *not* pixel-accurate Compose prototypes; safe-area offsets are schematic. On a device, critical tappable controls have **48 dp or larger actual target boxes**, not just 48 rendered pixels. Validate after Android density and inset measurement. Tap of More then Slideshow is the two-action album path; Person and multi-selection follow the same route. A single selected item hides the action. Snapshot source IDs and sort at launch. Media fits without cropping; photos display for 3000 ms inclusive of a 350 ms crossfade; reduced motion uses cuts; videos start muted and finish on media-end; screen remains on. On pause, Close/Previous/Play-Pause/Next must remain reachable under 200% font and TalkBack; focus and position are announced. Drag-to-close must always have a Close button twin. On failure expose Retry/Next/Close, preserve non-sensitive failure diagnostics and do not claim playback success. Exiting returns to the same album/person/selection, scroll, sort, focus and selection state. Unknown Samsung version/behavior remains unverified.

## Token/identity annotations

Light source surface = `#F2F3F8`, ink = `#0E1030`, brand-fill = `#2639C9`; dark source surface = `#14152A`, ink = `#F2F3F8`, brand-fill = `#3448E0`; both use viewer-black `#000000`. Frame drawings use generic SVG system font **only as a placeholder**; implementation must use approved Funnel Display and Funnel Sans token typography. The held lapis sphere on an arc appears only in loading. No new selection sphere is introduced in playback. Source grids here are intentionally synthetic illustrative blocks, not approved app tile designs.

## Missing verification before development/pre-merge

Independent pre-build Review must judge actual drawable frame and annotation adequacy for gates #1, #3, #4, #5, #6 and #8. An SVG sheet does not prove pixel/DP mapping at runtime, 200%-font truncation safety, semantic TalkBack nodes, proper screen-on flag, real media decoder transitions or reference parity. After Design PASS, Dev must furnish synthetic album with 3 photos and 1 video, exact-head 1080×2340 light/dark and landscape emulator screenshots for entry, playing, paused, loading and unavailable/error, plus exact-head `emulator:run`. No tests were run for these drawings.

**Design baseline:** [One Atlas](../../ONE_ATLAS.md), [Quiet Frame](../../QUIET_FRAME.md), [pre-build rubric](https://github.com/LPStruiksma/autodev/blob/main/docs/design/rubric.md). **Reference:** Samsung More → Slideshow described in issue #1594 (device and version NOT VERIFIED); Atlas Stories player is the proposed reuse, not verified here.
