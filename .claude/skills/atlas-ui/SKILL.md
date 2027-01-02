---
name: atlas-ui
description: Use for ATLAS Jetpack Compose UI, screen, theme, navigation, or gesture changes; check approved design, feature coverage, and rendered evidence.
---
# ATLAS UI
1. Read `docs/OWNER_INTENT.md`, `docs/product/SAMSUNG_PARITY_SPEC.md`, the current owner-approved design brief, and later owner decisions before changing Compose UI; live [Dev rules](https://github.com/LPStruiksma/autodev/blob/main/roles/dev.md) take priority.
2. Samsung Gallery is a **feature coverage reference**, not a mandate for ATLAS layout, internal structure, visual styling, control placement, or gestures. Preserve feature outcomes; let the approved design determine presentation ([review evidence](https://github.com/LPStruiksma/atlas-gallery/pull/651#issuecomment-7028308819)).
3. Never hard-code a paused or unapproved brand concept. Follow current approved colour, type, spacing, components, and interaction decisions; if repository docs conflict with newer owner decisions, route to Strategy to reconcile them.
4. For `UI: yes`, use the current `Design brief:` in Strategy’s bound `Type: design-brief` comment on the unit issue. Return missing, stale, unbound or body-only briefs to Strategy. A current `Design: BLOCKING` always stops work and goes back to Strategy.
   - **[Post-build](https://github.com/LPStruiksma/autodev/blob/main/docs/agents/fast-lane.md)** applies only to S/M changes within existing screens and patterns when that comment contains the exact plain line `Design preflight: post-build (R-ROUTE-07)` outside code fences. Only a missing preflight may wait. Build from the brief without pre-build frames or a prior PASS. Independent Review checks the PR’s exact-head renders and must record PASS before merge.
   - **Pre-build** applies otherwise, including every new screen or pattern. Require [annotated S24+ 1080 × 2340 frames](https://github.com/LPStruiksma/autodev/blob/main/docs/design/rubric.md) with navigation, copy and required states, and independent PASS before building. Return a missing or stale PASS to Strategy.
5. In both cases, independent [Review](https://github.com/LPStruiksma/autodev/blob/main/roles/review.md) first claims the unit issue. A PR claim alone is insufficient. Review then posts `Actor: <actor> · Session: <session> · Type: design-preflight` there with the same actor and session, `Brief revision: <current brief #issuecomment-… URL>` and an explicit `Design: PASS` for approval.
6. At PR, name affected feature-parity sections, explain deliberate design deviations, and link actual exact-head S24+ 1080 × 2340 light **and** dark renders plus the required state matrix. A wireframe alone cannot prove the result.
7. Cover empty, loading, error, huge-library, one-handed, keyboard, and inset states where relevant; missing evidence is not a pass.
8. Use only synthetic or licensed media for public evidence; do not expose private photos, faces, or personal records.
9. This helper does not bypass independent Review, exact-head CI, or owner-gated paths.
