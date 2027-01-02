# AI Edit architecture — local-first gallery, explicitly user-started inference

**Status:** proposed product/architecture boundary, not a shipped network feature or permission to spend. Parent [#183](https://github.com/LPStruiksma/atlas-gallery/issues/183); documentation unit [#186](https://github.com/LPStruiksma/atlas-gallery/issues/186). See the [provider research](PROVIDERS.md) for candidates and their *unverified* constraints. The [ATLAS vision](../product/ATLAS_VISION.md) and Samsung parity requirements still govern the product.

## Boundary: local intelligence versus a scoped editing request

**Automatic and background behavior is always local-first and offline.** Media scanning, indexing, thumbnail analysis, face detection/matching, People, body/attire/context inference, embeddings, visual and natural-language search, Photo DNA, Stories, and future Life Graph inference operate on-device. They must not automatically upload photos or derived intelligence, contact an inference provider, or turn an AI Edit configuration into a scanner/cloud-search integration. Models used for those background features ship or execute locally.

**AI Edit is different because the person explicitly starts it.** A user chooses **AI Edit** from a selected photo in grid/viewer (separate from the existing ordinary system/Samsung Edit action), supplies an instruction, chooses/configures a provider and presses Generate. For that request alone, ATLAS may use a hosted or user-configured self-hosted provider. A future local editing adapter can avoid remote transfer. The selected provider must not become a backdoor for bulk ingestion, background indexing or People enrichment.

| May leave device for a remote edit | Must stay on device / must not be attached implicitly |
|---|---|
| Explicitly selected source photo **content** (prefer an image payload stripped of unrelated metadata), instruction/prompt, user-chosen region/mask and *individually selected* reference photos, if the provider supports them | Every other library photo/video, full-library enumeration, People names/groups/face crops, identity evidence, embeddings, scanner/index database, search history, albums, Life Graph and usage export |
| Request options needed for the chosen edit (e.g. size/quality, model ID); transport/account metadata necessarily visible to the endpoint (e.g. client IP on direct connections) | GPS coordinates and source EXIF/location metadata **by default**; file paths, MediaStore URIs, unnecessary identifiers and private local lineage/metadata |

Remove embedded GPS/EXIF and unnecessary identifying metadata from outbound copies by default; do not rely on a provider to ignore it. A user who explicitly elects to send relevant metadata needs a distinct intentional action, not an incidental upload side effect. References and masks require user selection. Outputs and temporary files are app-private until the user accepts a **new copy**; keep original unchanged and local edit lineage local (save-copy flow: [#189](https://github.com/LPStruiksma/atlas-gallery/issues/189)). Provider-side retention/deletion depends on that provider's terms; cancelling locally cannot guarantee deletion of a request already received remotely.

## Provider-neutral interface and capability negotiation

Keep provider research in [PROVIDERS.md](PROVIDERS.md); document implemented adapter behavior only in the stable [adapter directory](adapters/), one file per adapter.

Conceptual request (not a committed Kotlin API):

```text
ImageEditRequest {
  source, instruction, optionalMask, optionalReferences,
  outputSpec, options
}
ImageEditProvider {
  capabilities() -> EditCapabilities
  submit(request) -> EditJob | EditResult
  poll(job) -> EditState           // for queued endpoints
  cancel(job) -> CancelResult      // best effort after submission
}
EditState = queued | running | completed | refused | failed | cancelled
```

Negotiate **before** offering controls or dispatching a request: input MIME/size, region masks, number of references, output resolution/aspect, seed determinism, multiple candidates, iterative/multi-turn editing, synchronous versus async jobs, cancellation, provenance, rate/region limits and cost estimate (if available). A mask accepted by an endpoint is not a promise of pixel-exact unchanged areas. Unsupported fields should be disabled or explained; the adapter must not silently discard a requested mask/reference. Validate size/limits *locally* before upload and show available price information without implying an unknown quote is guaranteed. Use versioned provider-specific adapters rather than assuming all hosted/self-hosted models support the same schema. Generic self-hosted endpoints need an explicit, authenticated ATLAS protocol (see [#193](https://github.com/LPStruiksma/atlas-gallery/issues/193)).

**Provider choice is sticky per request.** If the chosen provider is offline, refuses, times out, lacks a capability or errors, explain that outcome and offer Retry, Change prompt, or **Choose another provider**. Never silently fail over or resend a photo to a different provider; each new target requires the user to choose it. No automatic background retries or surprise billable requests. Local-only editing, when available, must also be selected rather than assumed as an invisible fallback.

## User journey and disclosure

On **first use of remote AI Edit**, show a short, understandable explanation: the selected photo, text instruction and any explicitly added masks/references will be sent to the chosen provider, which processes data under its own privacy/retention terms; include the configured provider's identity and a path to its terms/settings. Keep the explanation in Settings/help afterward. This is a **one-time, brief disclosure**, not a consent dialog for every edit. Each later Generate remains an affirmative user action, and there is no upload merely from opening the editor, selecting a photo, scanning or previewing. Surface estimated costs where known and avoid claiming guaranteed confidentiality, deletion or content acceptance.

The editor previews a temporary candidate and offers **Accept / Retry / Change prompt / Back**, plus before/after inspection. Accept saves a new MediaStore copy only; leaving without accepting discards local working candidates according to a documented retention policy. Do not replace the system Edit affordance or add persistent grid/viewer chrome merely to expose AI Edit.

## Service kinds, registry and key check (AIE-19, [#430](https://github.com/LPStruiksma/atlas-gallery/issues/430))

A stored service (`ProviderProfile`) has a `kind`: `ATLAS_PROTOCOL` (custom server, [PROTOCOL.md](PROTOCOL.md)), `GEMINI` or `FAL`, plus an optional model id and the last key-check status. Profiles stored before #430 have no kind and read as `ATLAS_PROTOCOL`. A stored profile whose kind this build does not know is kept, listed disabled as "Not available in this version" with Remove only, and never used; saving other profiles preserves it.

`ProviderRegistry` maps a kind to its runtime: `ATLAS_PROTOCOL` runs through `EditJobRunner`; hosted kinds register an `ImageEditProvider` factory when their adapter merges (Gemini [#192](https://github.com/LPStruiksma/atlas-gallery/issues/192), fal [#429](https://github.com/LPStruiksma/atlas-gallery/issues/429)). "Add service" offers only kinds with a runtime, in fixed order: Google Gemini, fal.ai, then Custom server under Advanced. Hosted presets carry their base URL and auth, so nobody types one (fal: `KEY_SCHEME`, `Authorization: Key <key>` on `https://queue.fal.run/`, the same word and host as its adapter; a fal profile with any other scheme sends nothing, #462; Custom server offers only No key, Bearer and Key in header), and validate host and scheme exactly as custom profiles do (HTTPS, no user info, query or fragment, path ending in `/`).

**Key check.** User-initiated only (Save, or "Check key" on a service), one authenticated GET through `EditHttpTransport` (host-pinned HTTPS, no redirects), never an image, prompt or body. Results: "Key works"; "This key was not accepted" (nothing is saved for a new service); "Couldn't check. No connection." or "Couldn't check. {Service} didn't respond." (the key is kept, status "Not checked yet"). There is no "out of credit" result: credit problems are reported when an edit is attempted (#431).

| Kind | Call | Not accepted | Source |
|---|---|---|---|
| Gemini | `GET https://generativelanguage.googleapis.com/v1beta/models`, header `x-goog-api-key` | 400 (`INVALID_ARGUMENT`, reason `API_KEY_INVALID`), 401, 403 | models.list (official API reference); base URL and header as used by the official `googleapis/python-genai` client. A made-up key observed 2026-11-18 returns 400 `API_KEY_INVALID`; no key returns 403 `PERMISSION_DENIED`. |
| Custom server | `GET {base}capabilities`, the profile's own auth | 401, 403 | [PROTOCOL.md](PROTOCOL.md): every request, including capabilities, is authenticated. 404 and others report "didn't respond", since a wrong path is not proof of a wrong key. |
| fal | none yet: "Saved. Checked on your first edit." | n/a | fal's platform API documents `GET https://api.fal.ai/v1/models` with authentication optional (it cannot prove a key) and `GET /v1/models/pricing` as key-required, but its header text says an *admin* key, so an ordinary key could be refused. #429/#432 can add a check once verified with a real key. |

429, 5xx, timeouts and redirects map to "didn't respond". Pasted keys are trimmed; a key with inner whitespace or control characters is refused locally and never sent. Keys live only in the Keystore vault; Remove deletes the key at once, and removing the default makes the next usable service in list order the default.

**Change key (#1472).** A saved service whose auth needs a key has a "Change key" row under "Key saved ••••" (not while "Check key" runs; never on a no-key or unavailable service). It opens the Add form's secure field for that one service, starting blank: the old key is never read back or shown. Save normalizes the candidate and checks it with the preset's own rule (fal has none, so "Saved. Checked on your first edit."). A refused or rejected candidate, or Back before Save, writes nothing: the old key and its status stay. Back during the check cancels it before any write (the page checks on the main thread that it is still open before committing). Otherwise `ProviderSettingsStore.replaceKey` runs three steps, each metadata write a durable `commit()` rather than `apply()`: the status drops to "Not checked yet" (if that write fails nothing else happens: old key and status stay, "Couldn't save. Your old key is still saved."); the vault atomically replaces the key (if it fails the old status is restored); the new status lands on the latest stored copy ("Key works", "Not checked yet" with the couldn't-check message, or no check). If only that last write fails the new key stays as "Not checked yet" and the page says the check result couldn't be saved. Because SharedPreferences updates its in-memory map even when `commit()` returns false, a failed write puts the previous list back before reporting the failure, so what the app shows always matches the last durable state (a failed recovery is kept with the original failure). A restart therefore never shows the old key's result for a new key, and a failed save never changes the old key's status or shows an unsaved result. While the commit runs, Back waits for it (milliseconds), so no other page can change or remove the service mid-replacement; a service removed meanwhile is never recreated. The service's id, name, address, auth, model, list position and default never change. Failure reasons go to logcat (tag `AtlasAiEditSettings`) with the exception, never the key.

## Errors, refusals and provider constraints

### Bounded HTTP errors and documented hosted refusal shapes (AIE-24, #456)

`EditHttpTransport` retains at most **64 KiB** from a 4xx/5xx response solely for an adapter to
inspect a documented structured error. An advertised or streamed body over that limit is
discarded; it is never placed in a failure's `toString()`, logs, telemetry, or user-visible text.
The HTTP status keeps its existing auth/quota/client/server mapping and retryability. Reading an
error does not change deadlines, cancellation, the rule that POST is never replayed, or the
existing bounded retry of idempotent calls.

Adapters match only allowlisted machine fields, never a provider's free-text `message`/`msg`:

| Provider shape | ATLAS outcome | Reviewed source and date |
|---|---|---|
| Gemini `google.rpc.Status.error.details[].reason`, when the reason is one of Gemini's documented prompt/finish policy reasons (for example `IMAGE_SAFETY`) | `Refused("error:<reason>")`; other HTTP errors retain their technical mapping | [Google RPC error model](https://cloud.google.com/apis/design/errors#error_model) and [Gemini `FinishReason` / `BlockedReason` reference](https://ai.google.dev/api/generate-content#FinishReason), reviewed **2026-11-18** |
| fal validation `detail[].type == "content_policy_violation"` | `Refused("fal:content_policy_violation")`; any other 422 remains an invalid-request failure | [fal queue/API error handling](https://docs.fal.ai/model-apis/model-endpoints/queue), reviewed **2026-11-18** |

Successful Gemini `promptFeedback.blockReason`/policy `finishReason` and fal
`has_nsfw_concepts=true` keep their existing refusal mappings. Unknown codes and prose are not
guessed into policy refusals.

| Outcome | Meaning | UI/telemetry treatment |
|---|---|---|
| `refused_policy` | Provider explicitly declines a prompt/image under its policy or moderation | State a **provider refusal**, with a sanitized category/code when available; don't imply a network defect or promise a different provider will comply |
| `refused_capability` | A requested operation is unsupported or rejected by provider constraints | Explain the unsupported option; offer user-directed change |
| `transport_error`, `auth_error`, `rate_limited`, `server_error`, `timeout` | Technical or account failure, not known content-policy refusal | Offer actionable fix or manual retry; report unknown decisions as unknown, not invented policy refusals |
| `cancelled` | User cancels; remote cancellation may be best-effort | Remove local temporary state; be transparent if remote processing might continue |
| `completed` | A candidate was returned, not yet accepted | Keep source intact and show preview/save-copy controls |

Providers differ in moderation and legal/licence constraints. ATLAS does not impose an additional content-category filter on the local gallery or promise that any external provider accepts all lawful requests. Benchmark refusal rate independently of output quality using synthetic/licensed inputs; do not put free-text prompts or media in logs, crash reports or analytics.

### Delivery, recovery and cost scope (AIE-20 contract, [#431](https://github.com/LPStruiksma/atlas-gallery/issues/431))

These typed fields let the editor say exactly what happened to a request that may cost money. It never parses free text, a display name or `supportsAsync`.

- **Failure phase (transport).** `EditHttpResult.Failed.phase` is `BEFORE_BODY` only when no attempt of the request got past opening the connection: refused locally, DNS, connect or TLS failed, or the deadline passed first. Everything else, including an unknown phase, is `AFTER_BODY_OR_UNKNOWN`.
- **Delivery (provider).** `EditOutcome.Failed.delivery` can be one of three values:
  - `NOT_SENT`: proven never sent. This is the only case where the editor may say "Nothing was sent".
  - `ANSWERED`: the service answered with a definite 4xx (not 408), so it did not process the edit.
  - `UNCERTAIN`: the default, so an adapter that doesn't say fails closed. Every failure after a queue provider accepted the request is uncertain, even a 4xx on a status call.
- **Rate limit is not credit.** `BILLING` (HTTP 402) leads to "out of credit". `QUOTA` (HTTP 429, Gemini `RESOURCE_EXHAUSTED`) is its own rate-limit state, with a manual retry only (`engine/AiEditIssue.kt`).
- **Remote recovery.** `ProviderCapabilities.remoteRecovery` is separate from `supportsAsync`:
  - Gemini is `NONE`. It makes one synchronous `generateContent` POST, so there is nothing to look up later.
  - fal is `QUERY_BY_PERSISTED_ID`.
  - `submit(request, journal)` calls `SubmitJournal.beforeSend()` immediately before the paid request. For fal it then calls `remoteAccepted(RemoteHandle)` with the validated `request_id`, bound to the provider id and endpoint, before the first status call.
  - `resume(handle)` follows that id with status and result calls only, never a POST. It refuses a handle for another provider or endpoint.
  - If the key is gone, or the lookup answers 401, 403 or 404, the result is `FailureKind.CANNOT_CHECK`, never a wrong-key state.
- **Key binding.** The editor stores `KeyFingerprint.of(salt, key)` with the handle: the first 8 bytes of SHA-256 over a per-install random salt plus the key. It never stores the key itself, and only a matching fingerprint may "Check again".
- **Cost scope.** `CostEstimate` carries `scope` (`TOTAL`, `OUTPUT_ONLY` or `PARTIAL`), `source` and `observedOn`, and the amount stays in the provider's currency. `CostDisclosure.of` falls back to the unknown-price path if any of these is missing. Gemini list prices are `OUTPUT_ONLY` (input is charged on top). fal has no verified price.

### Editor wiring (AIE-20, [#431](https://github.com/LPStruiksma/atlas-gallery/issues/431))

The editor now runs the real hosted adapters. Only what this section names happens; nothing else is sent.

- **Which services.** `ProviderRegistry.DEFAULT` registers Google Gemini, fal.ai and the custom ATLAS server. The editor offers only kinds with a hosted adapter (`AiEditServices.usable`), so a custom ATLAS server stays in Settings and keeps its own `EditJobRunner` path; offering it in the editor is a follow-up. The model is the profile's `modelId`, else the kind's default. Settings has no model picker yet.
- **Where it runs.** A hosted edit runs in the editor's `ViewModel` coroutine, not in WorkManager. Recovery after process death comes from the request journal below plus the adapter's `resume()`, so a request that may cost money is never started again by the system.
- **Before anything is sent.** Generate opens, in order, the one-time "Before your first AI Edit" sheet, then a per-service price consent when the price is unknown or only partly known (`AiEditGates`), then "{Service} may charge again" after any outcome-unknown card. "Not now", Cancel and "Open {Service}" send nothing. A connectivity pre-check shows "No connection. Nothing was sent." without journalling.
- **What is sent.** Only the selected photo (`AndroidSourceImageLoader` refuses any other Uri) and the instruction. The photo is decoded, turned upright, scaled to the planned size (`OutputPlanner`: the source aspect, never above the larger of the source's pixels and 1 MP, capped by the service) and re-encoded in memory, which drops EXIF and location. The original bytes go only when "Keep location" is on, no resize is needed, the photo is already upright and it is JPEG or PNG. A notice under the photo says "This photo will be sent at W×H." when it is made smaller.
- **Request journal.** `AndroidRequestJournal` writes `request.json` in the session folder: stage `SENT` right before the paid request, `ACCEPTED` with the fal request id, provider, endpoint and key fingerprint once fal accepts it, and it is removed when results are stored or the outcome is final and free. On reopen, `RestoreDecision` gives Normal, Resume (status and result calls only, never a POST) or Unknown (the non-recoverable card).
- **Cards.** `AiEditIssue.classify` maps the typed outcome to one card (`AiEditStateCopy`): declined, declined after fal accepted the request (which may have charged, so a retry asks first), wrong key, out of credit (402), limiting requests (429, no "Open {Service}"), no connection, couldn't reach, couldn't make, and the three outcome-unknown cards. Only proven not-sent cases say "Nothing was sent". Cancel after sending shows "Cancelled. {Service} may still charge for work already started."
- **Look.** Quiet Frame v3: black viewer ground, the photo takes the flexible space, one lapis slab (`AtlasTokens.Colors.AiEdit`, 24 dp corners) holds the prompt and actions, the held sphere shows work without a bar or shimmer, every target is at least 48 dp. The Lapis Atlas tokens and Funnel fonts arrive with BRAND-L2; until then the editor keeps its colours in `AtlasTokens.Colors.AiEdit` and uses the system font.
- **Evidence.** `AiEditUiEvidenceTest` renders every state in both themes, at font scale 1.3, with the keyboard open and in landscape (`scripts/ui-evidence.d/aie-20-431.txt`). `AiEditServiceJourneyTest` drives the real editor, view model, journal and fal adapter against an in-memory fake exchange: first-use sheet, one submit, result, Save copy with lineage, cancel during submit, resume by saved id, the unknown cards and the no-service state.

## Credentials and network options

- **Direct BYOK on phone:** user configures a provider credential, used only for their chosen edit endpoint. Protect the credential with an Android Keystore-backed per-install key and encrypted app-private storage. **Exclude both stored ciphertext and key material from all Android backups/restore transfers**; reconfiguration after restore is preferable to leaked credentials. Never embed keys in the APK, repository, URL/query strings, usage export ([#173](https://github.com/LPStruiksma/atlas-gallery/issues/173)), logs, crash reports or telemetry; redact Authorization headers and endpoint secrets from diagnostics. A compromised phone/app process can still misuse a locally stored key; Keystore does not turn BYOK into a server-held secret.
- **Optional relay:** a user-controlled or trusted backend can hold provider keys and enforce quotas, but adds a server trust boundary, operational cost, uptime dependency, and potentially another processor that can observe images/prompts. Its privacy, retention, region, authentication and key custody require separate review. Do not silently switch between direct and relay paths.
- **Transport:** only connect to the explicitly configured HTTPS host (or a deliberately configured trusted self-hosted endpoint with an evaluated secure transport). Restrict redirects to prevent credential and image forwarding to unexpected hosts; reject cleartext HTTP by default. No generic unrestricted proxy or SDK-driven analytics/uploads.
- **Transport limits and auth variants (`EditHttpTransport`, #441, 2026-11-18):**
  - *Reply size.* Default caps are unchanged: 1 MB for a JSON reply held in memory, 32 MB for a `downloadTo` file. A caller may set `maxReplyBytes` for one request up to `MAX_REPLY_CEILING` = 40 MB (the largest documented hosted output is a 4096 x 4096 Gemini 4K image, about 33 MB once base64-encoded in JSON). Above 8 MB (`MAX_IN_MEMORY_REPLY`) the reply must be spooled to an app-private `downloadTo` file, which now works for GET, POST and PUT and costs an 8 KB copy buffer of heap; an in-memory reply peaks near three times its size. A reply above any cap, default or caller-chosen, fails as `RESPONSE_TOO_LARGE` and is never retried (hosted adapters report it as `SERVER`, message `HTTP_RESPONSE_TOO_LARGE`).
  - *Auth.* `None`, `Bearer` (`Authorization: Bearer <secret>`), `CustomHeader` (any safe name except reserved ones such as `Authorization`) and `Scheme` (`Authorization: <scheme> <secret>`, for example fal.ai's `Key`). The scheme word is fixed in adapter code, letters only, at most 16, never `Basic`; secrets reject CR, LF, NUL and spaces. Every variant's `toString()` is redacted.
  - *Methods.* GET, POST, DELETE, PUT. POST is never replayed; PUT is replayed only when the caller passes `idempotent = true`; GET and DELETE keep the bounded retry. POST needs a body, PUT may have one, GET and DELETE may not.

**Network permission gate:** ATLAS currently has no `INTERNET` permission. Adding it requires a **separate protected manifest change** in `app/src/main/AndroidManifest.xml`, [AIE-6/#191](https://github.com/LPStruiksma/atlas-gallery/issues/191), after reviewed AI Edit transport code. Lukas must merge that protected-path PR himself. This documentation does **not** enable network access. When permission is added, enforce a narrow AI Edit-only transport and static tests showing scanner, People and search cannot open network connections. Offline gallery behavior must remain fully functional.

## Threat model and controls

| Threat / failure mode | Required control |
|---|---|
| Accidental bulk upload through scanner, search, provider SDK or auto-fallback | No transport from background pipelines; user-action-only call site; deny implicit provider fallback; contract/static tests |
| GPS, hidden EXIF, paths, people embeddings or unintended reference images leave device | Build an explicit allowlisted payload from selected input; strip metadata by default; synthetic negative tests of outbound fields |
| Credential theft, diagnostic leakage or backup restoration onto another device | Keystore-backed encryption, backup exclusions, strict redaction, no keys in exports; re-enter credentials after restore |
| Host spoofing, redirect exfiltration, rogue self-hosted URL | HTTPS, explicit endpoint configuration, no cross-origin auth redirect, host validation and clear ownership disclosure |
| Unexpected provider retention, policy refusal, spend or overbilling | One-time processor disclosure, terms link, provider/refusal taxonomy, visible cost if known, user-initiated retry, no silent cross-provider transmission |
| Misleading progress, cancellation or destruction of original | Distinguish queued/running/refused/failed, best-effort remote cancel disclaimer, temp-file cleanup, save new copy only |
| Public-repo or usage-telemetry exposure | Synthetic/licensed fixtures only; avoid storing real media, keys, prompts, file identifiers or People data in CI, GitHub or usage export |

Implementation, paid API calls, external image uploads during development, credentials, manifest edits and backend deployment each require their own scoped unit and any applicable owner gate. The existing on-device intelligence architecture is **not** changed by this AI Edit proposal.

### Shared copy-save uncertainty (EDIT-3C1, #1159)

AI Edit and Identity Studio use the same local recovery classifier and
versioned acceptance correlation. Unresolved matching attempts or
unacknowledged legacy records in the source folder produce a typed result
before insertion; the existing result/failure surface warns that the
previous save may have completed. Cancel returns to the selected result;
Save another copy explicitly accepts possible duplication, with a single-use
challenge rechecked under the save mutex. Distinct known keys continue
normally. Recovery never deletes or updates a provider row and does not
infer deletion from absence. Durable legacy acknowledgements retain the
historical journal and lineage. Session Undo retains its existing provider
authority and only finalizes an exactly bound leftover local journal.
See [SAVE_POLICY.md](SAVE_POLICY.md) for the recovery contract and proof
boundaries. This does not establish source/candidate provenance or in-place
Save/Revert parity.
