# PINCH-FLOW-1 Codex task (#1912)

This draft branch is seeded for a single Codex auto-apply task against the linked issue. This file is a task note, not implementation evidence.

Implement approved MEDIUM real-shape day-row ↔ SMALL seven-column pinch continuity on the existing Pictures and album hosts. Follow the [rev-2 brief](https://github.com/LPStruiksma/atlas-gallery/issues/1912#issuecomment-7629495671), [independent design PASS](https://github.com/LPStruiksma/atlas-gallery/issues/1912#issuecomment-7629510191) and [part-2 plan](https://github.com/LPStruiksma/atlas-gallery/issues/1912#issuecomment-7637114251). Preserve focal media/anchor, a single header, exact settle and haptics, and non-pinch holds. Do not change the six zoom stops, planners, or decode during a gesture.

Verify geometry/unit tests and Android proof on the exact applied head. Full dark/light 25/50/75% both ways, edge-column and round-trip frame evidence, FEEL-1/JankStats and FrameMetrics comparison remain requirements before Review. Build-apk CI alone is insufficient.
