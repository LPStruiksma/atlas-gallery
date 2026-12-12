# RunPod own-GPU AI Edit adapter — implementation notes (2026-12-12)

Status: **synthetic development only**. No account, endpoint, credential, deployment, or GPU spend has been authorized by this document. The actual service must not be offered as working until its adapter, workflow assets, tests and UI integration pass exact-head review.

## Verified worker contract

RunPod's maintained [worker-comfyui README](https://github.com/runpod-workers/worker-comfyui/blob/main/README.md) documents `POST https://api.runpod.ai/v2/{endpoint_id}/run` with `Authorization: Bearer <key>` and JSON `input.workflow` (ComfyUI *API-format* workflow) plus optional `input.images: [{name, image}]`. The image is a base64 string, optionally a data URI. The returned job ID is used with `GET .../status/{job_id}`; queued jobs can be cancelled via the [RunPod serverless job API](https://docs.runpod.io/serverless/endpoints/job-operations). A POST must **not** be silently retried because the GPU might already be running a billable edit.

**Version-critical:** worker-comfyui v5+ returns `output.images[]` entries containing `filename`, `type: "base64" | "s3_url"`, and `data`. Older workers returned `output.message`; do not assume that format. For a privacy-preserving first adapter, accept only bounded base64 output; reject `s3_url` rather than fetching an arbitrary URL. Reject malformed, missing or mismatched images, and keep the provider's raw error as diagnostic evidence without exposing the API key.

RunPod's hosted [deployment guide](https://github.com/runpod-workers/worker-comfyui/blob/main/docs/deployment.md) and [customization guide](https://github.com/runpod-workers/worker-comfyui/blob/main/docs/customization.md) are the setup source of truth. The official RunPod Hub worker may contain a **specific** FLUX.1-dev model only: it is *not* a promise that Qwen Image Edit 2511, FLUX Kontext dev or arbitrary custom workflows run without a matching image, installed weights, node versions and model license checks. A custom-image build may be necessary. Never fabricate a ready-to-run Qwen/Kontext workflow by relabelling a text-to-image asset.

## Setup path for a future, explicitly approved owner session

1. Open [RunPod Serverless](https://www.runpod.io/serverless), create or sign in to a RunPod account, and review billing and endpoint rates **before adding credit**. No signup or spend is part of this coding unit.
2. Follow the [worker deployment guide](https://github.com/runpod-workers/worker-comfyui/blob/main/docs/deployment.md) to select a versioned worker image and create a serverless endpoint. Use a network volume only when the chosen worker/model layout explicitly supports mounting it.
3. Export the *actual* target ComfyUI graph using **Workflow → Export (API)**; verify its node classes, checkpoint filenames, image input nodes and installed model weights with the chosen worker. Review each model's distribution and usage license.
4. In RunPod, read the endpoint's ID and create an API key in user settings. Enter them only into the app's existing secure credential workflow, never in an issue, PR, screenshot or fixture. The app must pin requests to `api.runpod.ai`.
5. On a synthetic image, verify queue → running → completed, result dimensions, cancellation, errors, billing and timing. Then record the **observed** cost, GPU type and cold-start duration. There is no verified universal per-edit price: price depends on GPU, execution duration, idle workers and storage.

Success after the separate live canary: the selected image returns as a valid app-private edit candidate from the user's configured RunPod endpoint, while the original stays untouched. This is **not yet demonstrated**.

## Adapter acceptance checklist

- [ ] Register RUNPOD kind and Advanced preset in the same service picker and vault as the existing providers; use endpoint ID as a URL component (strict allowlist), not an arbitrary base host.
- [ ] Pin bearer auth to `api.runpod.ai`; no redirects, no secret in logs; no unexpected network calls.
- [ ] Supply selected image as base64 `input.images`; bind `{{image}}`, `{{prompt}}`, `{{mask}}`, `{{seed}}` as complete JSON values rather than textual substitution.
- [ ] Fake-server evidence: run → IN_QUEUE → IN_PROGRESS → COMPLETED; cancel while queued; FAILED retains the original response; malformed output rejected; no duplicate billable POST.
- [ ] Add genuinely reviewed Qwen Image Edit 2511 / FLUX Kontext dev workflow assets and sidecar settings, with verified worker compatibility and licensing.
- [ ] Produce exact-head synthetic Android light/dark screenshots for starting, running, cancellation and failure.
- [ ] Only after a distinct owner-approved setup: live synthetic canary and observed costs.
