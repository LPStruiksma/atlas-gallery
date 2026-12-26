# Editor model provenance

Issue [#876](https://github.com/LPStruiksma/atlas-gallery/issues/876) (EDIT-11a), on the scaffold from [#1071](https://github.com/LPStruiksma/atlas-gallery/issues/1071).

**EDIT-11a inventory:** 12 recorded and one explicitly pruned across all 13 catalogue entries. Strict validation passes.

Following the [Dev handoff](https://github.com/LPStruiksma/atlas-gallery/issues/876#issuecomment-8039966453), ERRNet leaves active feasibility work because OneDrive refused acquisition and IBCLN covers reflection removal. The refusal establishes neither permanent unavailability nor a legal prohibition. IBCLN’s archive receipt establishes neither licence clearance nor quality.

**Recorded is not cleared.** It means the exact file, the published terms and the hash of the downloaded bytes are on record. Whether Atlas may ship a model is decided in EDIT-11f. No model was loaded, run or measured.

Points for that decision:

- **Non-commercial only:** CodeFormer and DC-ShadowNet by their own terms. GFPGAN is treated the same because its licence excludes non-commercial parts without saying where the weights fall. This matches tier B of the [Identity Studio licence register](../identity-studio/LICENCES.md): private, unpaid use fits, a paid product does not.
- **Explicit licence for the weights:** Depth Anything V2 Small, SAM 2 Tiny and MediaPipe MagicTouch (all Apache-2.0). MobileSAM's file sits inside its Apache-2.0 repository.
- **Project licence only:** Real-ESRGAN, SwinIR, MiDaS, ShadowFormer and IBCLN publish the file themselves but state no separate terms for it.
- **Training data:** several sets are limited to research or non-commercial use. The manifest names the ones read and says where terms were not found or not read.

| Candidate | Status | Bytes | Result |
| --- | --- | ---: | --- |
| realesrgan_x4plus | recorded | 67040989 | Bytes recorded. Grant rests on the project licence; DIV2K research-only terms are open for EDIT-11f. |
| swinir_sr | recorded | 67129861 | Bytes recorded for the real-photo x4 variant only; the classical x2/x4 files are not recorded. Grant rests on the project licence; DIV2K research-only terms are open for EDIT-11f. |
| gfpgan_14 | recorded | 348632874 | Bytes recorded for benchmarking. Not cleared for a paid product: non-commercial third-party parts and training data. |
| codeformer | recorded | 376637898 | Bytes recorded. Non-commercial use only; not usable in a paid product without a separate licence. |
| depth_anything_v2_small | recorded | 99218434 | Bytes recorded; SHA-256 equals the one Hugging Face lists for this file. Checkpoint grant is explicit; restricted training sources are open for EDIT-11f. |
| midas_35 | recorded | 172162911 | Bytes recorded for the MiDaS 3.1 variant upstream recommends for embedded devices. Backbone terms and restricted training sources are open for EDIT-11f. |
| shadowformer | recorded | 137241869 | Bytes recorded for the ISTD variant (ISTD+ not recorded). Drive files can be replaced by their owner, so the SHA-256 is the identity. Non-commercial training data is open for EDIT-11f. |
| dc_shadownet | recorded | 536889315 | Bytes recorded for the SRD variant, the README's first demo model. Non-commercial use only. The full public link, with its rlkey, is in the pinned README. |
| errnet | pruned | - | Licence found, file not retrieved: the README's OneDrive link answered HTTP 403 "The request is blocked." (Ref A: 1559C587C47D4B21B8BE3D67C6CD37BB Ref B: CH1EDGE2311 Ref C: 2026-12-24T15:56:59Z). This does not show whether the file still exists. |
| ibcln | recorded | 80257840 | Bytes recorded for the whole archive, not the two files inside. Drive files can be replaced by their owner, so the SHA-256 is the identity. Training-data terms are unpublished and open for EDIT-11f. |
| mobile_sam | recorded | 40728226 | Bytes recorded at an immutable commit. SA-1B research terms are open for EDIT-11f. |
| sam2_tiny | recorded | 155906050 | Bytes from the receipt in docs/editor/AI_MODEL_ACQUISITION_MIME_PROBE.md, not downloaded again. Checkpoint grant is explicit; SA-1B research terms are open for EDIT-11f. |
| mediapipe_interactive | recorded | 6227884 | Bytes recorded for version 1, the version the model card describes. Google's guide now links a newer 30.5 MB version 2 bundle, which is not recorded here. |

The machine-readable [manifest](../../tools/editor_models/provenance/manifest.json) separates repository revision, licence note, checkpoint grant, training-data restrictions, artifact identity and retrieved-byte evidence. Redirects to signed download addresses are recorded without their query; for Google Drive and Dropbox the file id is in the original URL. Dropbox's one-time redirect address is left out. No model binaries belong in this public repository.

## Collection and validation

1. Inspect the pinned upstream licence, exact checkpoint grant and training-data terms. A project licence alone does not clear a checkpoint. Mark an evidenced prohibition as blocked; leave unresolved candidates missing.
2. Identify the exact artifact/revision (including variant); resolve the original direct download URL. Never substitute a different checkpoint or a repository commit for artifact evidence.
3. Only for a legally usable checkpoint, download outside the checkout; record original and actual final HTTPS URLs (no credentials or signed/private query strings), UTC retrieval time, and compute actual bytes and SHA-256 with the existing `benchmark.py artifact --candidate ID --model /path/outside/repo/model` command. Do not copy its local path into the manifest.
4. Run from repository root:

```sh
python3 tools/editor_models/provenance/validate.py
python3 tools/editor_models/provenance/validate.py --require-complete
python3 -m unittest discover -s tools/editor_models/tests -p 'test_*.py' -v
```

The first command checks structure and one-to-one catalogue coverage. Strict mode also rejects every `missing` row. It accepts valid `recorded`, `blocked` and `pruned` outcomes. The Editor model Python CI tests both modes offline against the checked-in inventory and synthetic cases.

- Recorded rows require separate artifact identity, a direct checkpoint URL, licence/training evidence, UTC timestamp, positive byte size and non-placeholder SHA-256.
- Blocked rows require checkpoint-specific evidence of prohibition.
- Pruned rows require a matching catalogue `disposition` independent of benchmark `status`, the same HTTPS `pruning_evidence` in both files, a manifest `pruning_reason`, a pinned project and licence, checkpoint and training evidence. Keep the original diagnostic in `reason`.
- Only recorded rows may claim retrieval or byte evidence. Use public HTTPS URLs without userinfo or query strings (including signed URLs).

Independent Review must inspect the evidence because structural checks cannot prove legal clearance, source authenticity, immutable checkpoint identity or byte acquisition. Require green exact-head Editor model Python CI and independent Review before merge. Keep [#877](https://github.com/LPStruiksma/atlas-gallery/issues/877) and [#879](https://github.com/LPStruiksma/atlas-gallery/issues/879) gated until this change merges and strict validation passes. Model selection and licence-register changes remain with EDIT-11f.
