# Accessible states matrix — proposed, synthetic

Every linked SVG has an original paired full-size light/dark primary frame, plus **three distinct named state studies rendered in light and dark**. “Shown” means source artwork exists, not that Android produced the state or that independent visual inspection passed.

| Group / named state | State-specific visual and status | Proposed TalkBack semantics | Intended next action | Runtime boundary |
|---|---|---|---|---|
| V11 Provider chooser | [On-device selected](v11-ai-edit.svg) | “Local provider, selected” | Use on-device | Device and actual platform screen not verified |
| V11 Result selected | [One saved preview](v11-ai-edit.svg) | “Result one, selected” | Apply result | Device and actual platform screen not verified |
| V11 Provider error | [No edit was saved](v11-ai-edit.svg) | “Provider unavailable” | Try again | Device and actual platform screen not verified |
| V12 Person chooser | [Mina selected](v12-swap-person.svg) | “Mina, selected button” | Use Mina | Device and actual platform screen not verified |
| V12 Candidate studio | [Compare candidates](v12-swap-person.svg) | “Two candidates ready” | Compare | Device and actual platform screen not verified |
| V12 Compare results | [Review difference](v12-swap-person.svg) | “After version selected” | Keep result | Device and actual platform screen not verified |
| V13 Visual results | [18 example photos](v13-search-results.svg) | “Photo one, button” | Open photo | Device and actual platform screen not verified |
| V13 Face results | [92% sample similarity](v13-search-results.svg) | “First match, 92 percent” | View match | Device and actual platform screen not verified |
| V13 No matches | [Try broader terms](v13-search-results.svg) | “No matches, status” | Clear search | Device and actual platform screen not verified |
| V14 Single picker | [1 selected](v14-android-entry.svg) | “Photo one, selected” | Use photo | Device and actual platform screen not verified |
| V14 Multi picker | [2 selected, numbered](v14-android-entry.svg) | “Two photos selected” | Add 2 photos | Device and actual platform screen not verified |
| V14 Viewer / share / edit handoff | [Atlas handoff](v14-android-entry.svg) | “Share photo, button” | Share photo | Device and actual platform screen not verified |
| V15 Empty | [No photos here](v15-shared-states.svg) | “Empty album, status” | Browse photos | Device and actual platform screen not verified |
| V15 Loading | [7,140 of 12,305](v15-shared-states.svg) | “7140 of 12305, status” | Keep browsing | Device and actual platform screen not verified |
| V15 Search: no matches | [No matching photos](v15-shared-states.svg) | “No search results” | Clear search | Device and actual platform screen not verified |
| V16 Long album | [12,305 sample photos](v16-album-detail.svg) | “Album, 12305 photos” | Jump to recent | Device and actual platform screen not verified |
| V16 Album error | [Media could not load](v16-album-detail.svg) | “Album error, status” | Retry album | Device and actual platform screen not verified |
| V16 Permission grant | [No photos granted](v16-album-detail.svg) | “Allow access, button” | Choose photos | Device and actual platform screen not verified |
| V17 Notification progress | [68% sample progress](v17-model-install.svg) | “Download, 68 percent” | View status | Device and actual platform screen not verified |
| V17 Notification error | [Model not installed](v17-model-install.svg) | “Download failed, status” | Retry download | Device and actual platform screen not verified |
| V17 Retry action | [Not downloading now](v17-model-install.svg) | “Retry download, button” | Start retry | Device and actual platform screen not verified |

## Review assertions and remaining validation

- The chooser, result, failure, search, selection, empty, loading, permission and notification concepts use different geometry, text and actions. V13 no-match is **not** a 92% confidence state; V15 empty/no-match have **no** loading count; V17 failure/retry have **no** stale 68% progress.
- The proposed selected item uses filled lapis sphere with 2 dp white halo and spoken selected state. Scoped picker uses 1 for single and 2 for multi. Unknown load totals must never borrow the illustrated synthetic 7,140/12,305 known-count status.
- Primary frame annotations state proposed insets, 100%/200% specimen, action reach and 48 dp target intent. A scaled SVG study does not verify device-size touch target, Android layout/font scaling, actual safe insets, focus, TalkBack semantics, motion, physical reach or keyboard.
- Proposed focus order is heading → status/media → selection → action. Static SVG does not verify 200 ms deliberate Lift or immediate remove-animations behavior.
- V14 OS picker/share/editor chrome and V17 actual OS notification templates remain outside Atlas-owned UI and are intentionally **absent**. No runtime preflight PASS is claimed.


## BRAND-VE3b additional state studies

All rows are proposed synthetic source artwork, not inspected raster or Android captures. Each row has light and dark 1080 × 2340 panels (rotation companion 2340 × 1080). The numbered group files below are laid out in paired rows; inspect individual rows at native zoom.

| State ID / artwork | Visible status | Action | Proposed focus, Back and semantics |
|---|---|---|---|
| [V11-settings](v11-completion.svg) | Search providers; Regional image processing provider | Save provider | Provider name field, then selected provider, then Save; Back dismisses IME first. |
| [V11-processing](v11-completion.svg) | Processing photo; No result is ready yet | Cancel edit | Announce processing once; no estimated percentage; cancel retains original. |
| [V11-cancel](v11-completion.svg) | Discard this unfinished edit?; Your original photo stays unchanged. | Continue editing | Back returns to edit; Discard edit is explicit; never save silently. |
| [V11-absent](v11-completion.svg) | No provider available; Check provider settings. | Open settings | Status first; no fabricated availability. |
| [V12-reference](v12-completion.svg) | Select a reference; 12 reference photos | Use reference | Reference grid then selected photo then action; Back closes sheet. |
| [V12-faces](v12-completion.svg) | Select one face; 8 faces in this photo | Use face | Numbered face choices; name and selected state; no arbitrary identity assignment. |
| [V12-missing](v12-completion.svg) | No reference photos; Choose a photo to continue. | Choose photo | Empty status; restore prior selection on Back. |
| [V12-noface](v12-completion.svg) | No face found; Try a different reference photo. | Choose another | Announce no face; no fake candidate. |
| [V12-model](v12-completion.svg) | Model not ready; The model must be installed first. | View model status | Explain model state; no forced install. |
| [V12-compare](v12-completion.svg) | Before and after; Compare the two versions. | Keep result | 200% type and IME coexistence proposal; keyboard represents an active reference query behind comparison; dismiss IME first, preserve candidate. |
| [V12-failure](v12-completion.svg) | Could not create result; Your original photo is unchanged. | Try again | Status then Retry; original retained. |
| [V13-reference](v13-completion.svg) | Find a reference; Search reference photos | Search faces | Reference query field then selected photo; Back closes IME. |
| [V13-loading](v13-completion.svg) | Finding faces; Checking the face index | Cancel search | Unknown total, no number; announce phase changes only. |
| [V13-index](v13-completion.svg) | Index not available; Try again when the index is ready. | Try again | No fabricated results. |
| [V13-error](v13-completion.svg) | Could not search photos; Try the search again. | Try again | Preserve reference on retry. |
| [V13-uncertain](v13-completion.svg) | 3 possible matches; Confidence uncertain | View match | No score or ranking promise; announce uncertainty and selected match. |
| [V13-single](v13-completion.svg) | 1 result; Portrait photo | Open photo | One result; image then action. |
| [V13-large](v13-completion.svg) | 10,000 results; Photo and video matches | Open selected | Show true count; scroll to more; preserve reference and position. |
| [V14-view](v14-completion.svg) | Could not open photo; The external photo is unavailable. | Go back | Atlas error only; return to caller. |
| [V14-grant](v14-completion.svg) | Read access unavailable; Ask the sending app to share again. | Go back | No bypass or persistent grant implied. |
| [V14-media](v14-completion.svg) | Unsupported media; Choose a supported photo or video. | Choose another | Respect caller media filter. |
| [V14-missing](v14-completion.svg) | Photo no longer available; Return to the sending app. | Go back | No replacement silently returned. |
| [V14-cancel](v14-completion.svg) | Cancel selection?; No photo will be returned. | Keep choosing | Back cancels sheet only; explicit cancel returns no result. |
| [V14-share](v14-completion.svg) | Share chooser closed; Your photo is still here. | Share again | Return to Atlas viewer; no claim of sent content. |
| [V14-editor](v14-completion.svg) | No editor available; Your original photo is unchanged. | Go back | No invented editor or install behavior. |
| [V14-return](v14-completion.svg) | Could not open edited photo; Your original photo is unchanged. | Go back | Do not claim edit saved; retain original. |
| [V15-permission](v15-completion.svg) | Photo access denied; Choose which photos Atlas can read. | Manage access | Atlas-owned entry; OS owns grant UI. |
| [V15-retrieval](v15-completion.svg) | Could not load photos; Try loading your photos again. | Try again | No stale count or progress. |
| [V15-known](v15-completion.svg) | Finding photos; 7,140 of 12,305 | No extra action | Synthetic count, proportional progress; announce meaningful increments. |
| [V15-unknown](v15-completion.svg) | Finding photos; Checking your library | No extra action | No percentage or fabricated total; static sphere under reduced motion. |
| [V15-fast](v15-completion.svg) | Today; 6 photos | Open photo | Fast-load silence: content immediately, no loading indicator or announcement. |
| [V16-empty](v16-completion.svg) | No photos in this album yet; Add photos from Pictures. | Browse photos | Album header then empty status then browse. |
| [V16-missing](v16-completion.svg) | Photo unavailable; It may have moved or been deleted. | Back to album | Return preserves album scroll. |
| [V16-long](v16-completion.svg) | 150,000 photos; October 2026 | Open selected | Synthetic library; scroll and return preserve anchor. |
| [V16-rotation](v16-completion.svg) | 150,000 photos; October 2026 | Open selected | Landscape companion uses 2340 × 1080; anchor and selection unchanged. |
| [V16-search](v16-completion.svg) | Search photos; October | Open selected | Query then matches; IME closes before leaving. |
| [V16-selection](v16-completion.svg) | 2 selected; October 2026 | Review selection | Ordered spheres, selected count, Back clears selection before navigation. |
| [V16-delete](v16-completion.svg) | Move selected photos?; Review before moving. | Keep photos | Cancel default focus; explicit Move to Trash; no permanent deletion assumed. |
| [V16-partial](v16-completion.svg) | Limited photo access; Only granted photos are shown. | Manage access | Atlas-owned feedback; OS grant selection is separate. |
| [V17-initial](v17-completion.svg) | Preparing download; Checking model files | No extra action | Initial phase no numeric claim; Android owns notification template. |
| [V17-unknown](v17-completion.svg) | Downloading model; Total size not available | No extra action | Indeterminate; no percentage. |
| [V17-complete](v17-completion.svg) | Model ready; Download complete | Return to swap | Announce once; no active progress. |
| [V17-denied](v17-completion.svg) | Notifications not allowed; Check status here. | View status | Permission denial does not prove download failure; OS controls permission. |
| [V17-network](v17-completion.svg) | Download failed; Check your connection. | Retry download | No stale progress; retry is explicit. |

### Cross-state design assumptions (all seven children)

- Logical 432 × 936 dp proxy at 2.5× for the 1080 × 2340 portrait, or 936 × 432 landscape; 24 dp side margins, 48 dp top and 72 dp bottom reserve intended. 52 dp action slabs and 48 dp minimum interactive envelopes are proposed, not physically measured. Some actions in landscape and IME studies use the lower reachable region above the safe area. Selected spheres are visual marks within the tile target, not separate tiny targets.
- 100% Arial fallback in most studies; V12 comparison is a larger-font/IME coexistence specimen, not actual Funnel 200% layout. For each group, 200% text must wrap/reflow into a scrollable content area with persistent action above IME or bottom inset. Actual font scale and touch envelopes deferred to child runtime evidence. IME drawings indicate footprint only, not Android chrome. V16 rotation companion preserves anchor and selection.
- Focus order: Back, heading, status, content/reference controls, explicit secondary choice then primary action; no focus capture by decorative imagery or motion. Announce real state changes, not repeated animation ticks. Back closes IME then transient sheet before returning to the prior surface; explicit destructive choices and caller cancellation keep existing semantics.
- Selection Lift is deliberate 200 ms; remove-animations cuts immediately. Known progress uses a sphere on an arc and truthful count; unknown totals use phase only, reduced motion uses static sphere and status; fast load shows content without progress chrome. Static artwork cannot prove actual motion, gestures, announcements or app behavior.
- V14/V16/V17 OS picker, share/editor, permission and notification templates are **documented boundaries**, not invented OS visuals. See references decisions. Independent raster inspection remains pending.
