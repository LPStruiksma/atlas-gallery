# AIE-MULTI-2 · pre-build visual evidence (rev 3, 2026-12-12)

Issue: https://github.com/LPStruiksma/atlas-gallery/issues/1845
Supersedes text-only design brief rev 2: https://github.com/LPStruiksma/atlas-gallery/issues/1845#issuecomment-7648730793
Answers visual-evidence findings: https://github.com/LPStruiksma/atlas-gallery/issues/1845#issuecomment-7648801757

**Stage:** annotated *synthetic wireframes*, not screenshots of a running Android app, not exact-head implementation proof. All service/model names and parameters shown are fictional design examples. No provider dispatch, price, device rendering, Node, Android or emulator test was run.

**Task:** while looking at the source photo and prompt in AI Edit, choose an exact service/model, adjust only model-supported settings, save per-model defaults reusable from Settings, then explicitly Generate. Selection never silently switches endpoints.

**Canvas:** portrait files are exactly **1080 × 2340 px** (`viewBox=360×780`, 3× design-density approximation); landscape file is exactly **2340 × 1080 px** (`viewBox=780×360`). The 24 dp top status and 24 dp bottom gesture regions are *proposed inset budgets*, not measurements. IME occupies y506–756 dp in D/E solely to illustrate layout. Device implementation must use measured safe/IME insets, dynamic type and responsive layout instead of these fixed coordinates.

## Visual frames

| Frame | Inspectable SVG | Visible proof |
| --- | --- | --- |
| A · light picker | ![A picker](A-picker-light.svg) | Source photo y80–260; prompt y260–320; model sheet y320–756. Search/filter/favourites, selected held sphere, explicit “Use this model” footer. |
| B · dark settings | ![B settings](B-settings-dark.svg) | Same photo/prompt; sheet-only settings, supported synthetic parameter (0–1 strength), default/reset, save and enforced-safety copy without a fake switch. |
| C · light Settings reuse | ![C reuse](C-settings-reuse-light.svg) | Settings → AI Edit → Models, favourite and provider grouping and entry into **the same** model settings surface as B. No competing UI implementation is requested. |
| D · dark editor + IME | ![D editor keyboard](D-editor-keyboard-dark.svg) | Source photo + editable prompt + committed model identity + reachable Generate above a simulated IME. |
| E · light picker search + IME | ![E picker keyboard](E-picker-search-keyboard-light.svg) | Source photo/prompt remain visible; model list contracts above a simulated keyboard, model commit remains reachable above IME. |
| F · light 200% type | ![F 200% type](F-large-text-200-light.svg) | Large-text wrap, tall rows, safe-area footer and vertical list scroll. Demonstration, not an accessibility audit. |
| G · dark landscape | ![G landscape](G-landscape-dark.svg) | Photo and prompt on left; searchable model sheet/actions on right within the safe viewport. |

**Photo provenance:** sample photographic portrait `grace_hopper.jpg` distributed in the public [Matplotlib repository](https://github.com/matplotlib/matplotlib/blob/main/lib/matplotlib/mpl-data/sample_data/grace_hopper.jpg). It represents mock photo content only; no owner photo or user data appears. The mockups embed the JPEG so frames are self-contained. No fonts are bundled; SVGs name Funnel Sans with a fallback. Final implementation must use the app's approved bundled Funnel fonts and real tokens, not raw mockup hex constants.

## External notes — not on-screen UI

1. **A picker.** Header back at x18; chip shows committed service/model and opens the sheet. Photo remains 180 dp tall and prompt 60 dp; sheet starts y320. Search target is 324 × 46 dp; filters are horizontal, accessible chips; list region is vertically scrollable and lazy for 200+ models. Favourite toggle does not commit. Model row tap highlights a draft. The lapis held-sphere with white halo marks the highlighted row, and “Use this model” commits exactly provider/profile/model. The bottom actions are 50 dp high and at least 48 dp wide; row targets are at least 69 dp high. Sheet/picker Back dismisses without changing committed model. Design example names are not catalogue truth.
2. **B model settings.** Back returns to A (not to the editor); supported parameter and allowable range come **only** from the provider catalogue. An optional safety check, if schema explicitly allows disabling it, shows a labeled switch; a forced provider check uses the visible noninteractive text in B. “Save for this model” persists defaults keyed by exact provider/profile/model. “Reset to defaults” loads the catalogue's defaults for that same model. Settings subpage is shared with C; pressing Generate is not a side effect of Save.
3. **C settings.** Shared model rows, favourite state, settings subpage B and persisted defaults. A missing selected model shows “Unavailable” and a direct choice action; the exact last selected identity remains visible. Default reuse follows restart. Settings does not silently select a different profile.
4. **D editor/IME.** Generate remains reachable above the keyboard while the prompt and a recognisable part of the actual photo remain visible. Back with keyboard open first hides IME, then normal editor Back is unchanged. The photo is on black; accent applied only to primary action and active state.
5. **E picker/IME.** First Back hides search keyboard; second Back (if in B) returns to A; next dismisses sheet while preserving committed model/prompt. The sheet list scrolls above IME; footer stays reachable. A model highlighted in A/E is not committed until “Use this model”.
6. **F dynamic text.** At 200% font, rows and sheet can grow and scroll; never rely on fixed y or one-line text. Focus order: search → filters → rows → footer; full row names and selected state have TalkBack equivalents. The diagram does *not* prove actual 200% text measurement or screen reader behavior.
7. **G landscape.** Two-column treatment with photo left and controls right; surface is not a modal over the whole photo. Actual safe widths, cutouts and orientation change must be measured on emulator/device.

## State and data contract

| State | Visible contract / verification needed later |
| --- | --- |
| Loading | Retain photo, prompt and committed chip; held-sphere loading indicator beside “Loading models”. |
| Offline / refresh error | Cached list, “Couldn't refresh models” and “Try again”; no silent model change. |
| No matches | “No models match” and “Clear filters”; Back works. |
| No catalogue | “No models available” and retry; disabled Generate if no committed available model. |
| Selected unavailable | Keep full model/provider identity + “Unavailable”; explicit “Choose another model”, not an automatic fallback. |
| Price unknown | Show “Price unknown”; a selected price filter excludes unknown only with clear explanation; never claim an estimated price without source. |
| 200+ models | Lazy list with favourites first, then provider group headings, alphabetical by visible name then stable ID; no unsupported quality ranking. |
| Light / dark | Editorial C `ground`, `ink`, `rule`, `brand-text`, `brand-fill` tokens. A/C/E/F light and B/D/G dark. Full actual implementation renders needed at exact PR head. |
| Long names / TalkBack / reach | Wrap, responsive list, 48 dp controls, focus/selection labels; inspect on device at 200% text and IME. |
| IME / back / sheet dismissal | D/E illustrate keyboard and scroll contract; no prompt loss or uncommitted endpoint change. |

## Reference / identity / handoff

| Reference | Observed main pattern | Proposed adaptation |
| --- | --- | --- |
| `AiEditScreen.kt`, `ServiceChip` | Header ServiceChip → DropdownMenu service choices, immediate `onChooseService(profileId)`, editor uses safe/IME insets. | Reuse header context, extend choice into searchable 2-level sheet with explicit model commit; keep editor photo and prompt visible. Intentional departure is necessary for many models and model-specific settings. |
| [Editorial C](../../EDITORIAL.md), [Quiet Frame](../../QUIET_FRAME.md), [One Atlas](../../ONE_ATLAS.md) | Paper/ink/lapis, Funnel Display/Sans, photo-first, held sphere current/selected, sheet is choice surface. | One 32/36 sp sheet headline target, 15/22 body, one lapis selected sphere with 2dp halo; no second accent. These SVGs use font fallbacks only. |
| [Samsung parity spec](../../../product/SAMSUNG_PARITY_SPEC.md) | Behaviour reference, not a proven external picker screenshot. | No claim of Samsung placement equivalence; preserve feature parity and Atlas placement. |

**Remaining mandatory implementation proof:** source-controlled implementation at a distinct Dev PR; exact-head JVM and emulator CI; real 1080×2340 S24+ light/dark/IME/landscape screenshots; accessibility/200% font checks; fake-provider assertion that dispatch goes to selected provider/profile/model and applies only supported parameters; restart persistence and absence of silent fallback. The mockups supply pre-build visual evidence only.

**Coordination:** [AIE-MULTI-3 PR #1848](https://github.com/LPStruiksma/atlas-gallery/pull/1848) edits `AiEditScreen.kt`; Dev must inspect its exact head before writing shared screen code. This design evidence PR changes docs only and must not be mistaken for an implementation competing with #1848.