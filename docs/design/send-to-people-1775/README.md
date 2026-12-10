# SEND-TO-PEOPLE #1775: pre-build design evidence

**Status:** synthetic design mockups for independent Review; NOT runtime screenshots or a Design: PASS. **Issue:** https://github.com/LPStruiksma/atlas-gallery/issues/1775. **Session:** chatgpt/dev pull-7041139d. **UI:** yes. **Latitude:** open.

**Design target:** https://github.com/LPStruiksma/atlas-gallery/blob/1b5eb9367890fc6d27921bab0a3422350d590eb5/docs/design/signature-ideas/07-send-to-who-is-in-them.jpg (PR #1778). **Current brand:** docs/design/EDITORIAL.md sets the look, docs/design/QUIET_FRAME.md sets selection and navigation, and docs/design/ONE_ATLAS.md sets shared patterns.

## State images: 1080 x 2340 SVG

| Evidence | Intended review question |
| --- | --- |
| [01-four-people.svg](01-four-people.svg) | Four reviewed people in one selection; primary split-share sheet |
| [02-unlinked-contact.svg](02-unlinked-contact.svg) | Unlinked person's contact-picker or continue-without prompt |
| [03-unknown-faces.svg](03-unknown-faces.svg) | No reviewed people: ordinary whole-selection Android share |
| [04-split-share-handoff.svg](04-split-share-handoff.svg) | Concept Android handoff for only Mila's 18 matching photos |
| [05-light.svg](05-light.svg) | Light scheme sheet |
| [06-dark.svg](06-dark.svg) | Dark scheme sheet, expanded treatment |
| [07-font200.svg](07-font200.svg) | Initial 200% conceptual layout (superseded for large collections by frame 09) |
| [08-editorial-corrections.svg](08-editorial-corrections.svg) | Editorial paper and rounded-square people rows with visible selected-grid context, Share entry, held-sphere pick numbers and two separate accessible footer actions (schematic synthetic evidence, not photo-realistic final frame) |
| [09-large-text-scroll.svg](09-large-text-scroll.svg) | 200% schematic scroll mechanics and independent sticky footer (superseded visually by frame 12) |
| [10-editorial-photo-light.svg](10-editorial-photo-light.svg) | Photographic light Editorial four-person selection: visible selected photo tiles, held selection spheres, portrait crops and separate actions |
| [11-editorial-photo-dark.svg](11-editorial-photo-dark.svg) | The same photo source and identity crops with dark Editorial tokens |
| [12-editorial-photo-font200.svg](12-editorial-photo-font200.svg) | Photographic long-name/many-person 200% scroll-position state with independently reachable action dock |

**Evidence limitation:** Frames 08 and 09 remain schematic structure studies. Frames 10–12 now reuse the existing embedded licence-clean photo composition from frame 01, including the same four portrait crop definitions, rather than drawn mountain/face placeholders; frame 12 repeats those source crops for the longer synthetic list. These are synthetic stills, not an actual Android/Compose render, and the same-source crops are **illustrative, not evidence that the pictured people really occur in the stated photo counts**. The design still requires independent Review and must not be called Design: PASS on this Dev receipt.

**Photo provenance:** frames 01–07 and 10–12 embed/reuse the existing licence-clean sample-photo composition from PR #1778's design target (Lorem Picsum / Unsplash-labelled source). Frame 10 takes portrait crops from the four crop transforms in frame 01, and frame 11 preserves those crops. Frame 12 reuses those portrait sources for further synthetic names. Names, people and counts are fictional, and the photo matches are illustrative. No private photos, real-person contact data or credentials. SVGs are self-contained and network-free; underlying source artwork was rendered at 1080 x 2337, adapted to the requested 1080 x 2340 viewport. The contact prompt and Android chooser are conceptual overlays, not OS screenshots or functional proof.

## Design brief and interaction model

1. From the existing selection's Share action, list only reviewed people who appear in one or more selected photos. Show the number of selected photos each appears in. A photo with several people belongs in several per-person subsets, but never in a person's subset if that person's appearance is absent.
2. A person's tile opens Android ACTION_SEND_MULTIPLE for precisely that person's photo URIs. If a previously chosen device-local contact URI is present and the receiving app supports a person-specific target, offer it; otherwise fall back to the ordinary Android chooser. Never auto-send. The person/contact link is chosen via the system ACTION_PICK ContactsContract.Contacts picker. Do not require READ_CONTACTS, store phone numbers or upload contacts.
3. If not linked: Choose contact, Continue without, Cancel. Cancel performs no handoff. A stale/removed contact link must still allow Continue without.
4. Send to all 4 walks people one at a time, showing an explicit owner-driven chooser for each and waiting for the owner to advance. Returning from a chooser does not prove a send succeeded; do not claim it was sent. Back/cancel ends the walk without automatic follow-on sends.
5. Other ways uses the existing Android chooser for the entire selected set. If there are no reviewed people in the selected photos, skip the people sheet and open that normal chooser directly.

## Visual constraints

Use Editorial paper #FBFBF8 light / #000000 dark with ink #0E1030 / #F2F3F8, rule #E3E4EC / #24263A and one active lapis fill #2639C9 / #3448E0. The selection header, real photo tiles and selected-state 2 dp white-halo lapis held spheres must remain legible above the sheet, and people portraits must be rounded-square (4 dp), without selection-outline rings. The same chosen-photo context applies to the contact and OS-handoff branches; do not stylise system-owned UI as a proven OS capture. Plain counts like 'in 18', no technical paths or model scores. Real Compose implementation must use bundled Funnel Sans, minimum 48 dp hit targets, 4.5:1 text contrast and adaptive insets. Portable SVGs use Arial fallback, not proof of actual bundled typography.

### Large text, long names and reachability contract (review finding #3)

- At 200% font, cap the sheet at the usable height between the top status inset and gesture-navigation inset. The heading wraps, and the people list (not the whole screen) scrolls vertically. A row is at least 48 dp high after scaling and can grow to fit a two-line long name and a separate plain photo count. No ellipsis removes a person's distinguishing name if it can wrap; TalkBack reads full names and counts. A larger reviewed-person set uses the same scroll region rather than a fixed four-row maximum.
- Keep an inset-aware action dock independent of list scrolling: **Send to all N** and **Other ways** remain reachable with 48 dp tap rectangles; Back dismisses. Make the selection's count and Share entry visually identifiable above the sheet; selection spheres remain on visible photo tiles. If the keyboard or contact picker returns, recompute usable height rather than covering actions.
- The 200% example is a conceptual captured scroll position of a longer list, not proof of Android layout. The full runtime journey must test many people, wrapped names, bottom gesture insets, TalkBack and both actions at the largest supported scaling. These requirements belong to the implementation and independent preflight.


## Review and follow-up evidence

Independent Review must inspect every SVG and post Type: design-preflight with its rubric; only a separate Design: PASS unlocks Android implementation. It must explicitly answer whether a top product designer would ship the sheet as-is, including actual target tap areas, accessibility, light/dark balance and the 200% font layout.

Implementation proof later: JVM synthetic split tests (multi-person photos, duplicate media, zero matches, unknown faces, revoked/stale contact, cancelled chooser, correct URI permissions and owner-driven sequencing); build-apk.yml#emulator-ui-shard screenshots, synthetic Android journey in light/dark/200% font and exact-head emulator:run. Existing person-page selection prerequisite: https://github.com/LPStruiksma/atlas-gallery/pull/1749 (open at preflight). This design-only PR deliberately has no Android code changes; no local Android or emulator test was run.
