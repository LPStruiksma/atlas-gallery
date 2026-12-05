# Viewer image recipient proof (SHARE-1BC-P, #1160)

**Status: implementation candidate; actual Android proof not yet observed.** This
document defines how to read the dedicated job's evidence. It does not assert that
wallpaper was applied, that clipboard paste succeeded in a third-party app, or
that any API slot has passed. The helper is dormant; the viewer is unchanged.
The parent #1127 stays held until the proof is independently accepted.

## Scope and isolation

- Dedicated fresh GitHub-hosted emulators: API 29, 33 and 35. No API 34 fallback
  is implemented; Strategy must approve one explicitly if the API 35 image is
  unavailable, not on assertion failure. No owner's phone, real media, stable
  signing, production manifest or dependencies.
- The standalone Java/AGP fixture project is not included in root settings and
  has no provider, receiver, service, network/media/storage permission, shared
  UID or signature permission. It has only one standard-mode exported Activity,
  an implicit image/png ATTACH_DATA filter, and publisher package visibility
  for synthetic row provenance.
- ATLAS instrumentation is opt-in via `atlasRecipientProof=true`; default-suite
  skips do not prove this unit. The foreground MainActivity is reached via the
  existing external-view ActivityScenario entry (host only, not viewer wiring).
  The public helper receives synthetic library inputs. Two tiny distinct
  app-owned PNGs per case are created and published through MediaStore.
- The explicit control uses startActivityForResult with OS calling-package
  authentication, no data, ClipData or grant flags. The fixture accepts only
  the bounded canonical selected/sibling URIs, expected length/hash and case
  nonce, one arm at a time. Its private state is cleared on terminal/failure;
  positive opens additionally require the selected row's synthetic display
  name/path and publisher identity. A failure to see that provenance is a
  non-PASS, not permission to widen visibility or access.
- The fixture signs with an independent job-local disposable certificate;
  the script checks built versus actual installed APK hashes, signer digests
  and fixture manifest, and instrumentation compares UID/PID to system package
  and process metadata. The recipient checks its own permission declarations
  and denied broad permissions. No URI grants are issued by the test.

## Required per-API phases

| Case | Phase | Required observed result |
| --- | --- | --- |
| B | prearm | selected and sibling fresh reads denied, no broad permission |
| B | attached | real helper STARTED_UNCONFIRMED; actual implicit OS route; exact data/type/one-item ClipData, read-only flag; recipient-owned bounded open matches PNG length/digest, sibling/write/persistable probes denied |
| B | revoked | prior B instance's own onDestroy marker, same exact opaque ActivityRecord absent from verbose system lifecycle metadata, ATLAS resumed; distinct control instance, single fresh selected read denied with publisher row present |
| C | prearm | selected and sibling fresh reads denied |
| C | clipboard | helper COPIED, actual focused recipient's selected fresh read denied before getPrimaryClip, actual single-item PNG clip read, digest/length match, sibling/write denied; sensitive extra true on API 33+ |
| C | returned | after recipient finishes and ATLAS resumes, a new recipient control opens selected URI afresh without re-reading clipboard |
| C | revoked | ATLAS foreground clears its synthetic clip, new recipient control's old-URI open denied; publisher row still present |

Each B core case must be OS-routed. If the resolver is shown, genuine input
selects the fixture and Just once (or the system auto-launches after selection).
The fixture is uninstalled/reinstalled outside measured phases before the
default setup case. If Always is offered, the setup selects it and a separate
fresh armed row must then reach the recipient without the resolver. Direct
sole-handler launch is core only. Absence of the corresponding resolver/default
choice is the only optional routing distinction; a shown but undrivable
resolver or default failure is not optional. C uses a separate fixture install
and rows. No actual no-handler scenario is claimed; injected coverage remains
in ViewerImageActionHandoffTest.

B teardown uses only bounded window/lifecycle events and verbose read-only
ActivityTaskManager metadata, plus the private destruction marker from the
exact B instance. There is no URI-access polling, forced revocation, reuse of
an Activity instance, force-stop, uninstall or row deletion between the
positive and revocation phases. If the system metadata cannot bind the exact
resumed record and its removal, the required phase fails. Continued access,
unexpected read/write/persistable access, absent provenance, missing or
malformed receipts, missing focus, unsupported required cells and timeouts
all fail rather than retrying to green. The platform may reject a read in
ways other than SecurityException; this candidate conservatively requires
that exception for denied-open evidence. No OEM generalization is warranted.

## Running and reviewing

Review's existing one-shot `emulator:run` label on a non-draft same-repo PR
starts the independent dedicated labelled workflow alongside the normal
API35 build/emulator-ui trigger. Each matrix job checks out and verifies the
event head, builds the two separate projects, installs their actual APKs,
runs the targeted opt-in test and validates all phase records. The workflow
uses standard Ubuntu runners, read-only contents permission, the existing
KVM/image helpers and Central mirror pattern. The aggregate
`viewer-recipient-proof` requires all three successful exact-head API jobs
and a slot marker plus three terminal PASS records for each.

Artifacts `viewer-recipient-api-29`, `-33`, `-35` contain only sanitized
`api-N.txt`: APK hashes/certificates, case nonce/action/phase, distinct
Activity instance, package-correlated UID/PID, API, observed result, MIME,
grant flags, bounded byte count/digest, destruction marker, sensitivity,
head, publisher/recipient signer and publisher UID/PID, route, opaque
ActivityRecord identity, exact package names, expected result/length/hash
and the publisher helper outcome. The test compares read digest/length to the generated
expected bytes; the shell validates phase order/count, nonce, identity,
outcomes, duplicate instance rejection, terminal test count and API/head.
No raw dumps, URI, bytes, prior clipboard or private fixture file are emitted.
A failed phase may emit a fixed sanitized terminal failure reason instead of
a PASS. The test deletes its own rows in finally and clears the synthetic clip
through the foreground host; the job removes its installed fixture/apps and
temporary signing files. If the app or emulator dies before cleanup, the
disposable emulator is destroyed and proof fails; no production state is touched.

Independent Review must inspect the code, exact-head dedicated job links and
receipts (including actual test execution, not a skipped job), and the normal
green build plus **full exact-head emulator-ui**. If the new label-triggered
workflow does not execute premerge, or a required cell fails, return to Strategy
with exact evidence. At most one infra-failed job rerun per head before tests;
no assertion retry. The workflow is protected: only Lukas merges after
independent acceptance. If any helper/contract/build support changes, obtain
fresh exact-head proof; an old run cannot authorize parent integration.

Rollback: revert these nine additive fixture/test/script/workflow/docs paths.
No production action is connected by this candidate.
