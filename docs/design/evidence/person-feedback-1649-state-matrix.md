# PERSON-FEEDBACK · independent pre-build frames and interaction states

Issue: [#1649](https://github.com/LPStruiksma/atlas-gallery/issues/1649). Owner words and Not this remain in the issue. [Visual board](person-feedback-1649-preflight.svg) is a **synthetic design proposal**, not an emulator screenshot or measured screen. Current base at preparation: `1410d2138e0409f45c505ea91276f91d0f1b8189`. Latitude: room; UI: yes; Fit: either; Size: S; Needs: run:android; Docs impact: None. No protected files in this evidence PR. Task: make person-page edits visibly acknowledged, safely reversible, and face-picture editing discoverable.

## Frame manifest and annotations

The SVG shows four visual frames. A and B have drawn 1080 × 2340-pixel viewport coordinates, scaled to 45% on the board; C is a schematic short landscape state and D is a keyboard-open crop **not claimed to be a full 1080 × 2340 viewport**. Actual status/navigation insets, font metrics and screen density are unknown until emulator capture; values below are *proposed constraints*, not observations of ATLAS.

| Frame | Readable evidence | Reviewer focus |
| --- | --- | --- |
| A · light portrait, 100% font | Status inset y0–72, header y72–208, 132dp face + bottom-end edit target, grid, one message region y1875–2029, slab y2095–2237, nav inset y2265–2340 (proposal) | Face remains primary; pencil does not obscure eye region; confirmation and Undo are above slab, not over grid selection/Back. |
| B · dark portrait, 200% font | Large text wraps across two lines; same single host above slab; Undo stacks below copy. | Message remains legible; top face/name and bottom slab still reachable; avoid fixed y in actual Compose sizing. |
| C · short landscape / selection | Two marked thumbnails, bottom Remove action and refusal feedback shown together. | Refusal does not clear selection; hide face edit control while selecting; scroll grid rather than covering confirm. |
| D · keyboard open | Face remains visible above rename dialog; Cancel/Save remain above keyboard inset. | No action under IME, long-name input can scroll; Back dismisses IME/dialog with edits preserved. |

## State transition matrix (executable design contract)

All names/photos in this design are synthetic. Initial membership has 134 photos.

| State and trigger | Visible outcome | Action / focus | Non-success behavior |
| --- | --- | --- | --- |
| Before removal | 134 photos; two selected in grid | Remove selected available | No transient success yet. |
| Commit two removals | 132 photos; selection exits only after acceptance | “Removed 2 photos from Ada” in same host with Undo bound to this exact operation | On refusal, still 134 and two selected; show actual reason. |
| Tap Undo once | Count restored to 134 and two photos visible again | Clear consumed action; avoid a second inverse | If inverse denied, show reason; do not claim restored. |
| Hide from person page | Return to People; Ada absent from active People list | “Ada is hidden” with Undo persists across navigation, using exact hide mutation token | Refusal stays on person page with reason. |
| Undo hide | Ada visible in People list | One inverse only | If visibility changed concurrently, revalidate write generation and report conflict. |
| Show | “Ada is shown” where accepted | Undo exact show mutation | No pretend success on rejected write. |
| First name / Rename | “Named Ada” from unnamed / “Renamed to Ada” from previous name | Undo to genuinely unnamed record / previous exact string, not an empty named entity | Retain dialog text and explain failure. |
| Tap suggestion | Name only what the accepted proposal actually changed | Provide Undo only if committed write supports reliable inverse; otherwise offer a real correction path | Never falsely imply an unapproved merge. |
| Tap face with eligible portrait | Existing Change profile picture chooser opens | Whole portrait is at least 48dp target with label “Change profile picture” | No “saved” message before chooser commits. |
| Empty/no selectable portrait | No edit pencil or dead tap | Screen still identifies person and has an actionable menu/back path | No visual promise of unsupported callback. |
| Message expired | Message and Undo removed according to accessibility-aware timeout | Do not keep stale closure; no delayed inverse | User can continue through existing page actions. |
| New accepted write replaces previous message | Exactly one currently visible message with its action | Prior token invalidated, Undo applies only to newest accepted mutation | Never undo unrelated earlier write. |
| Double-tap Undo / repository generation changed | First accepted inverse applied once; second ignored or explained | Revalidate operation ID and repo/permission epoch before executing | Do not corrupt new selected person or stale write. |
| TalkBack / reduced motion | Announce accepted/refused message politely once; Undo exposed as focusable action ≥48dp; extend time using platform API; no autonomous animation | Preserve keyboard focus while editing; host remains reachable before expiry | If timeout control unavailable, offer a persistent recovery affordance rather than inaccessible transient-only Undo. |
| Loading / indexing / many photos | Existing grid and face context remain; spinner uses existing held-sphere loading vocabulary if work pending | Queue feedback only for a completed mutation; allow user to stay/scroll | Do not claim a commit before it returns. |

## Layout and brand contracts

Follow [Quiet Frame v3](../QUIET_FRAME.md) and [r2 brief](https://github.com/LPStruiksma/atlas-gallery/issues/1649#issuecomment-7541140067). Ground white/black, surface mist, ink, brand-text, lapis slab, Funnel Sans 15/22 body, 22dp secondary radius, 24dp slab and ≥48dp actions. Schematic SVG uses system fallback typeface to keep text readable without distributing font files; **this is not evidence that the actual Funnel fonts render correctly**. Render actual light/dark before merge. The pencil is a supplementary affordance, not a held-sphere selection token. The single message overlay must use the existing shared message host, not create another permanent row. No extra instructional banner.

The exact pixel safe area cannot be assumed from device name. At implementation, collect status/navigation/IME insets, inspect 100% and 200% font captures and adjust the responsive layout if the host overlaps slab, face or selection action. Large font text must wrap or stack Undo without truncation. For one-handed reach, place transient Undo immediately above the reachable slab and ensure the accessible action hit box stays ≥48dp even on short landscape.

## Reference adaptation

[Material 3 Snackbar](https://developer.android.com/develop/ui/compose/components/snackbar): one message and optional action, adapted to ATLAS's existing message host. [Immich facial recognition](https://docs.immich.app/features/facial-recognition/): representative person face and feature photo editing are documented; the pencil badge geometry is our proposal, not claimed observed Immich behavior. [Google Photos faces help](https://support.google.com/photos/answer/6128838?hl=en): familiar naming and correction context, no claim of universal Undo. We have **not** inspected the private Samsung behavior. No rank/order change is in scope.

## Pre-build versus implementation proof

This board resolves the earlier absence of any inspectable layout proposal, but it does not demonstrate app code or real device behavior. A reviewer must independently score #1–#8 and may still flag missing full-size landscape and keyboard screenshots or untested long-text dimensions. Only after a CLEAN pre-build decision should Dev implement `PersonPageRoute.kt`, `PersonPageScreen.kt`, shared message presenter as actually integrated, JVM inverse-plan tests, and an exact-head emulator journey: select two → remove → Undo → restored count. Real light/dark, 200% font, keyboard, short landscape, accessibility and refusal renders remain implementation acceptance evidence. Failure to acquire real runtime renders blocks merge.
