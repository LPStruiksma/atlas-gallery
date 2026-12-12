# References and decisions

Reviewed 2026-11-21. “Observed” below means documented platform guidance was read; it does **not** mean an Atlas build or Samsung device was observed. Quiet Frame v3 remains the visual authority where Atlas owns the surface.

| Source-cited platform convention | Scope and decision for this pack |
|---|---|
| [Android accessibility principles](https://developer.android.com/guide/topics/ui/accessibility/principles) describe meaningful labels, actionable elements, and minimum touch target guidance. | Propose explicit control names, roles/states, non-colour selection, and 48 dp envelopes. Runtime traversal, announcements, and physical size remain unverified. |
| [Android support for different font sizes](https://developer.android.com/training/multiscreen/screendensities#TaskUseWrapContent) advises scalable text and layouts that can expand. | Include a 200% wrapping specimen in each primary frame. Actual Funnel metrics, clipping, keyboard coexistence, and device font scaling remain absent. |
| [Android window insets guidance](https://developer.android.com/develop/ui/compose/system/insets) documents system-bar and IME inset handling. | Label status, bottom-safe, and side assumptions rather than drawing controls under system regions. No claimed S24+ measurement or runtime inset observation. |
| [Android photo picker](https://developer.android.com/training/data-storage/shared/photopicker) defines a system picker contract and single/multiple selection. | V14 studies Atlas-owned request/entry feedback only. Do not recolour or recreate the system picker; exact OS picker frames are intentionally absent. |
| [Android Sharesheet](https://developer.android.com/training/sharing/send) documents launching the system chooser for outbound content. | Show the Atlas share affordance/handoff only. The sharesheet is OS-owned and no synthetic panel is evidence of its appearance. |
| [Android notifications](https://developer.android.com/develop/ui/views/notifications) explains system templates, progress, actions, and notification behavior. | V17 proposes truthful title/progress/error/action wording. Android owns template typography and chrome; actual template and permission-denial frames are absent. |
| [Material accessibility guidance](https://m3.material.io/foundations/accessible-design/overview) treats accessibility as visual, interaction, and semantic work. | Pair text, shape, and spoken state instead of relying on lapis alone. This is a proposed v3 adaptation, not a Material conformance claim. |

## V3 decisions applied

- Use only the approved light/dark ground, mist, ink, secondary, lapis fill/text, and on-brand values; no second brand accent.
- Use a filled held sphere plus 2 dp white halo for selection, a short 24 dp-radius slab for primary actions, 22 dp state surfaces, and 8 dp synthetic photo tiles.
- Use plain, truthful counts and one next step. Do not infer Android behavior, performance, progress, or visual layout from the drawings.
- Represent people and imagery with abstract synthetic scenes. Names and counts are invented examples and contain no owner data.
- The SVG fallback is Arial because no font files are embedded. Funnel verification is explicitly deferred to implementation/runtime evidence.

## Source verification and corrected state studies

GitHub [unit #809](https://github.com/LPStruiksma/atlas-gallery/issues/809) and its Done criteria were read through the connector. The earlier inability-to-read note is obsolete. Corrected V11–V17 studies have 21 distinct named states shown in both palettes; no unobserved Android OS picker, permission sheet, Sharesheet, external editor or notification template is fabricated. V14 and V17 specifically describe **Atlas-owned entry/handoff intent**, not OS chrome.

These changes correct previously shared provider, loading and progress copy in error/empty/no-match panels. Actual rendered-viewport inspection, device font metrics, OS observation and independent Design Review remain pending.


## BRAND-VE3b platform boundary decisions (source proposal)

These are documentation references for implementation/review, not fresh platform captures or a claim that the linked pages were newly inspected. The earlier reference table is retained.

| Reference | Proposed boundary |
|---|---|
| [Android common intents](https://developer.android.com/guide/components/intents-common) and [secure file sharing](https://developer.android.com/training/secure-file-sharing) | V14 external viewing and editor use supported intent resolution and existing URI grant contract. Missing grant, missing/unsupported media, absent editor, chooser cancellation and failed return show Atlas-owned recovery; never manufacture a successful result or imitate external UI. |
| [Android photo picker](https://developer.android.com/training/data-storage/shared/photopicker), [Sharesheet](https://developer.android.com/training/sharing/send) | Single/multi selection and outbound chooser remain governed by caller/OS. Atlas shows prior selection and return status only. |
| [Selected Photos Access](https://developer.android.com/about/versions/14/changes/partial-photo-video-access) | V16 partial grant is distinct from denial; show granted media only and route to system-managed access, not an invented permission dialog. |
| [Notification progress](https://developer.android.com/develop/ui/views/notifications/build-notification#progress), [notification runtime permission](https://developer.android.com/develop/ui/views/notifications/notification-permission) | V17 OS-owned standard template: initial/checking and unknown total are indeterminate, known download progress uses actual max/value, completion removes ongoing progress, failure removes stale progress and may expose retry only where supported. Permission denial is independent of model state; Atlas status remains a proposed fallback. No custom notification shade or false system chrome. |
| [Compose insets](https://developer.android.com/develop/ui/compose/system/insets), [Android accessibility](https://developer.android.com/guide/topics/ui/accessibility/principles) | V11/V12/V13/V16 keyboard footprint is schematic; reflow type and keep action reachable. TalkBack announces status/selection and explicit actions; no auto-motion or pseudo measured targets. |

One UI behavior remains an implementation parity reference, not a basis for fabricating OS frames. No new Samsung observation is claimed. Quiet Frame v3 is the Atlas-owned design authority. No device or actual font validation claimed.
