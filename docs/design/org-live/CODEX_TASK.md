# ORG-LIVE · Codex design-evidence assignment

Refs #1788 · Goal #1564 · UI: yes · Latitude: room
Actor: chatgpt/dev · Session: pull-683872ab · Type: codex-driver-shell

**Design-only stage. Do not change production app code.** The independent pre-build review is still `Design: BLOCKING`: https://github.com/LPStruiksma/atlas-gallery/issues/1788#issuecomment-7595530166 . The corrective brief is https://github.com/LPStruiksma/atlas-gallery/issues/1788#issuecomment-7608139191 . Follow both verbatim for scope and proof, prioritizing live `main` rules.

## Deliverable

Provide a coherent, annotated **S24+ 1080×2340** viewport family of **Collections → Albums → New album → Living album → choose/add/edit rules → preview/save → detail → pin/remove/Undo**, with Editorial C's photographic visual grammar. Use durable local design evidence under `docs/design/org-live/`; include an index linking each frame, exact tap/Back route, labels, inset and 48 dp hit target dimensions, light/dark and 100%/200% font, and a side-by-side token/typography map. Draw actual **licence-clean realistic synthetic photography**, recurring identities and internally consistent captions/counts; annotation beside, never over the viewport. No real-person photos or private data. Do not represent a source-only wireframe as a visually reviewed final design.

Cover: zero/one/three facets; zero/10k matches; pinned nonmatch; excluded match and Undo; missing/unsupported facet; limited/empty permission; updating; resolver failure/retry; long names; keyboard-open suggestions and Back stack; accessible font 200%. Make states legible and not falsely imply that each mock count is measured app behavior. First rule suggestions are transparent recents/search, no invented confidence. Explicit AND across kinds, OR within a kind and People together/either. Save requires valid supported conditions but can save zero-match rules. Rule edit preserves overrides. "N added this week" requires durable observed distinct new refs, so omit from static exemplars unless clearly labelled illustrative.

Current visual source: `docs/design/EDITORIAL.md` (direction C: Funnel Display 52/54 sp ink headline with baseline count, 1 dp rule, meaningful hero at ≥3 photos, 2 dp real-shape rows; light paper #FBFBF8 / dark #000000, ink #0E1030/#F2F3F8, brand-text #2639C9/#8C9BFF), `docs/design/ONE_ATLAS.md`, `docs/design/QUIET_FRAME.md`, `docs/product/ORGANIZATION.md`, `docs/design/signature-ideas/12-living-albums.jpg` (historic inspiration only, **not approved Editorial C output**). One Atlas vocabulary and existing shared sheet, slab, snackbar; one hero and one active lapis action. Visual changes must fit the current product, not create another hub or explanatory callout.

Include a dated, strictly attributed observed public reference comparison for Material 3 bottom sheet/search bar (https://developer.android.com/develop/ui/compose/components/bottom-sheets and https://developer.android.com/develop/ui/compose/components/search-bar) and Apple/Google Photos organization; record reference, what was actually observed, Atlas adaptation and intentional difference. No unverified benchmark screenshots or claimed current app behavior.

## Completion gates

- Every evidence index link resolves to a committed artifact, with named frame dimensions and specific interaction notes.
- Use a non-protected design-only addition (no `AGENTS.md`, `roles/**`, `.github/**`, `eval/**` or production app paths). If native binary PNG cannot travel within the patch envelope, provide renderable **regular-text** source (SVG and/or deterministic generation source) plus an honest manifest of which PNGs are not yet produced; do **not** invent finished PNGs or passing renders.
- Keep the entire living-albums technical scope intact for later implementation: ledger AST and durable rule, MediaRef identity, pins/exclusions, 150k/250k tests, export/restore, no MediaStore byte changes, shared #1757 resolver. This PR is pre-build evidence only.
- An independent reviewer, not this Dev seat, re-scores design rubric #1–#8 and Editorial craft bar K. Do not mark `Design: PASS`, claim Android/emulator execution or start production implementation.

## Codex patch envelope

Work from the exact head of this draft PR as explicitly provided in the invocation. One parent-bound commit, complete `git format-patch -1 --stdout` under ~50k chars, with `Parent:` and `Test-Result:` mail headers. One `diff` fence, no extra prose. Do not push. Text-only manual pickup unless a trusted auto-apply lane has been verified. A full multimode image state matrix may need later sequential bounded patches; do not silently truncate or downgrade evidence.
