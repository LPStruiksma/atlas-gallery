# PROMPT-1D · optional media-management permission design preflight

**Status:** proposal for independent design preflight; NOT production UI or actual phone render. [Eight-panel original synthetic SVG](prompt1-preflight/wireframes.svg). Unit [#1718](https://github.com/LPStruiksma/atlas-gallery/issues/1718), parent [#1648](https://github.com/LPStruiksma/atlas-gallery/issues/1648), [brief revision](https://github.com/LPStruiksma/atlas-gallery/issues/1648#issuecomment-7540162804), [blocking rubric receipt](https://github.com/LPStruiksma/atlas-gallery/issues/1648#issuecomment-7548997236). Owner approval recorded in parent; no code or manifest modification here.

## Reviewable states and composition

The first seven panels each use **1080 × 2340 px S24+ illustrative portrait (360 × 780 dp at 3×)** and the eighth is a schematic orientation placement study, *not* an actual 2340×1080 landscape rendering. Top system area and bottom gesture bar are indicative, not measured system insets. Do not copy their hard-coded coordinates into Compose; use window-inset-aware placement and existing Scaffold message host.

| Panel | Visible foreground and path | Purpose |
| --- | --- | --- |
| 1 — Settings Off | Collections header **gear → Settings**. Back returns to Collections. One row, exact approved name and explanation, state Off. | Primary settings action is visible without digging into a permission category. |
| 2 — Settings On (dark) | The **same** row, Android grant queried anew after return, state On. | A system-managed grant, not a local toggle masquerading as authority. |
| 3 — Offer | Pictures photo/selected actions remain recognizable; dismissible, anchored contextual message and **Turn on**. | The offer never blocks the delete result or covers the entire image. Only one opportunity after a system-mediated delete; no repeated nag. |
| 4 — Delete result (dark) | Photo/selection context and **3 photos moved to Trash · Undo** above bottom actions. | Grant-enabled delete gives one actionable result with Undo; no second extra toast. Actual message timing, count, and host slot need runtime verification. |
| 5 — Android handoff | System-owned “Media management apps” *reference schematic*, with Atlas's media-management switch; Android Back returns to Settings. | The OS owns wording, switch, navigation, and consent. Android version and OEM can differ. This is **not** a captured Samsung screenshot. |
| 6 — Return without grant | The Settings row is still Off. | Cancel/denial/back must not be interpreted as success; user can still delete normally. |
| 7 — 200% type | Larger, wrapping Settings title and row copy; scroll to reveal controls rather than ellipsize. | Verify reading order, no overlap, 48dp minimum targets, focus and scroll at large font. |
| 8 — Landscape concept | One contextual offer over recognizable photo grid and available action controls. | Composition intent; **landscape geometric proof remains for the implementation render**. |

**Interaction sequence.** Collections → gear → Settings (Off) → tap row → Android-owned special access screen → grant or Back → Atlas `onResume` checks platform state, shows On or Off, and restores Settings scroll/focus. Alternative: a successful delete with legacy Android system confirmation qualifies for a *single* dismissible offer → Turn on → Android-owned screen → on return restore the photo context. On grant, future supported operations may proceed without the repeated prompt; on denial, original system confirmations remain. Do not assert that Favourites runs silently: parent probe [#1717](https://github.com/LPStruiksma/atlas-gallery/issues/1717) must establish support first.

The offer is **not** a modal, notification permission, or autonomous system permission dialog. Dismiss via close, swipe of message if host supports it, Back (without suppressing navigation unexpectedly), or timeout. Once shown (even if dismissed), mark the invitation consumed; do not make a new offer after every delete, after rotation, on returning from settings or after process restart. The Settings row remains a permanent manual way in. If the underlying operation fails/cancels, do not claim a successful delete and do not show the post-delete prompt as a success result.

## State matrix and accessibility

| Condition | Settings row | Delete/move and feedback | Offer eligibility / return |
| --- | --- | --- | --- |
| API 31+ and grant not enabled | Off | Keep existing Android system confirmation and same outcome/error handling. | Once-only opportunity after a successful qualifying delete that used system confirmation, if no previous offer. |
| API 31+ with grant | On | Supported actions can avoid repeat OS prompts as demonstrated by probe; Trash still exposes Undo; permanent delete retains existing in-app confirmation. | No offer; return reflects granted state. |
| Android special access screen declined, dismissed or Back | Off on re-query | Existing Android confirmation remains. | Never treat visiting Settings as a grant; do not automatically re-prompt. |
| One-time invitation dismissed, ignored, or rotation | Actual On/Off | Ongoing action must complete and remain accessible. | Mark opportunity used; do not repeat; Settings remains accessible. |
| Grant later revoked in Android Settings | Off when app resumes | Fall back to existing system request behavior. | No repeat once-only offer; user can manually request from Settings again. |
| API 29–30 / unsupported request intent | Off or “Unavailable” with accessible explanation, **not** an active-looking On. | Existing system requests still work. | No dead-end system intent; hide or disable the launch action with reason. No invitation. |
| No matching media / no permission to operate | Real grant state | Preserve original failure details, no false success Undo. | Do not offer after failed/cancelled operation. |
| Font scale 200%, TalkBack, one-handed use | Long label and explanation wrap in scrolling row; On/Off appended to accessible label. | Snackbar/message reflows into stacked action at 200%; Undo remains accessible. | Turn on and close are separate ≥48dp tap targets; focus returns to meaningful invoking control. |
| Landscape/small viewport | Same row scrolls with system insets. | Photo visible where feasible; contextual message may stack, not cover Undo or sole action. | The action remains in reach above nav/system bar, no forced orientation. |

**Once-only semantics:** use a persisted invitation-seen flag independent of grant state. A successful qualifying operation plus ungranted supported device and invitation-unseen yields a single transient invitation; displaying it consumes eligibility. Exact “after third system dialog” history in the parent and “after a delete” in the [brief](https://github.com/LPStruiksma/atlas-gallery/issues/1648#issuecomment-7540162804) differ: implementation should count qualifying prompts if the original three-dialog threshold is still intended, **then** place the offer after the qualifying delete, never before destructive confirmation. Strategy/Review should explicitly reconcile this timing before app implementation; it does not change the visual treatment.

**Accessibility contract:** row role button, label “Delete and move without asking each time, Off/On”, helper text read once; on state change announce true observed system state. Turn on is a button; close has “Dismiss permission suggestion”. Undo is a button attached to one result announcement. Restore focus after the system activity; honor reduced motion. At 200% all copy wraps, row grows naturally, scroll and TalkBack focus remain continuous, no horizontal clipping.

## Quiet Frame v3 adaptation

Source: [Quiet Frame v3](QUIET_FRAME.md). This is an adaptation of existing UI, not a new navigation place or full-screen onboarding pattern.

| Element | Approved Quiet Frame role / placement | Design treatment |
| --- | --- | --- |
| Settings entry | Collections header **gear** | No extra navigation tab; Settings Back returns to Collections. |
| Title | Funnel Display 700, 38/44sp, brand-text | “Settings”; layout grows / wraps with font scale. |
| Row title and body | Funnel Sans 600 section 18/24sp; body 15/22sp | Exact brief copy; secondary body uses ink-secondary. |
| Light/dark surfaces | ground #FFFFFF/#000000; mist #F2F3F8/#14152A; ink #0E1030/#F2F3F8 | One elevated mist row, no tinted gray or new accent. |
| Accent and action | brand-fill #2639C9/#3448E0; brand-text #2639C9/#8C9BFF; on-brand white | Primary Turn on field, On state; no thin lapis outline. |
| Contextual offer + result | Inset-aware transient host above existing viewer/selection bottom slab | Photo remains dominant; one message at a time; Undo never occluded. |
| Geometry and targets | Secondary surfaces 22dp radius; slab 24dp radius; minimum 48dp | Each tappable row, close and action has ≥48dp hit area even if icon is smaller. |
| Navigation | Two-place Pictures / Collections plus search sphere; viewer lapis-lit slab | Do not invent extra tabs, system chrome, or a duplicate app permission page. |

### External-reference comparison

| Reference | What platform owns | Atlas choice / deviation |
| --- | --- | --- |
| [Android Manage Media documentation](https://developer.android.com/training/data-storage/shared/media#manage-media) and `ACTION_REQUEST_MANAGE_MEDIA` special-access intent | Actual “Media management apps” / app grant list, OS permission toggle, Back and OEM variations | Only *launch* the platform screen from an understandable Settings row or one-time invitation; never reproduce the system switch within Atlas or promise that Android granted it on return without re-querying. |
| [Android transient feedback / Snackbar pattern](https://developer.android.com/develop/ui/compose/components/snackbar) | Actionable, ephemeral feedback semantics | Reuse existing message host above app navigation; stack text and action at 200% rather than dropping Undo. |
| Existing Atlas Quiet Frame | Photo-first context, single brand accent, text/token hierarchy | Invite only in the action context after user completes a delete; avoid intrusive banners or a new tutorial screen. |

The platform panel in the SVG is a **schematic reference row**; neither Samsung system UI nor actual API/OEM implementation has been inspected here. An actual OS capture belongs in a controlled emulator/synthetic-media evidence pass, and should replace uncertain names/placement rather than treating this sketch as observation.

## Boundaries and acceptance

No app code, manifest, Android permission mutation, emulator claim, synthetic exact-head app screenshot, or claim that favourites become silent. This document and SVG address rubric visibility; **independent Review must issue the new `Type: design-preflight` / `Design: PASS` on [#1648](https://github.com/LPStruiksma/atlas-gallery/issues/1648)** against the unchanged [brief](https://github.com/LPStruiksma/atlas-gallery/issues/1648#issuecomment-7540162804). The code PR later supplies actual exact-head light/dark, font-scale and emulator screenshots plus state behavior; #1717 supplies API 31/33/35/36 probe evidence before scoping supported call sites. Manifest-only PR is protected and merged by Lukas.
