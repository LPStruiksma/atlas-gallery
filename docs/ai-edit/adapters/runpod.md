# RunPod own-GPU AI Edit adapter (AIE-MULTI-4 / #1847)

Status: **implemented and fake-server verified (2026-12-13); live owner canary pending separate owner setup**. No RunPod account, endpoint, API key, network volume, or GPU credit spend is created by ATLAS or its CI.

## What this adapter does

- Adds **Your own GPU (RunPod)** under **Settings → AI Edit → Add service → Advanced**.
- Runs open-weight ComfyUI image-edit workflows on your own RunPod Serverless GPU endpoint (`worker-comfyui` v5+):
  - **Qwen Image Edit 2511** (default) — Apache 2.0 open weights, no hosted content filter.
  - **FLUX Kontext dev** — FLUX.1 [dev] Non-Commercial License v1.1.1.
  - **Custom workflow** — paste any ComfyUI **Export (API)** JSON containing `"{{image}}"` and `"{{prompt}}"` (plus optional `"{{mask}}"` and `"{{seed}}"`).
- Sends only the single photo you choose to edit, your prompt, and any optional mask. Location and other EXIF metadata are stripped by default. Nothing stays on the worker after the job finishes (RunPod retains `/run` job outputs for 30 minutes for status polling, then discards them).
- Pins all requests to `https://api.runpod.ai/v2/{endpoint_id}/` with `Authorization: Bearer <key>` stored in the Android Keystore credential vault (`ProviderCredentialVault`). No arbitrary hosts, no redirects, no secret logging, no silent retry of billable `POST /run`, and no fallback to another service.

## Verified wire contract (2026-12-13)

Sources verified on 2026-12-13:
- RunPod Serverless Operation Reference: https://docs.runpod.io/serverless/endpoints/operation-reference (page modified 2026-11-16)
- RunPod Serverless Pricing: https://docs.runpod.io/serverless/pricing (page modified 2026-12-09)
- RunPod `worker-comfyui` README & docs: https://github.com/runpod-workers/worker-comfyui (v5+ `output.images[]` contract)
- ComfyUI Qwen-Image-Edit-2511 guide: https://docs.comfy.org/tutorials/image/qwen/qwen-image-edit-2511
- ComfyUI FLUX.1 Kontext dev guide: https://docs.comfy.org/tutorials/flux/flux-1-kontext-dev
- Model licenses:
  - Qwen-Image-Edit-2511: Apache 2.0 (https://huggingface.co/Qwen/Qwen-Image-Edit-2511)
  - FLUX.1 Kontext dev: FLUX.1 [dev] Non-Commercial License v1.1.1 (https://huggingface.co/black-forest-labs/FLUX.1-Kontext-dev/blob/main/LICENSE.md) — non-commercial personal/research use only; review license terms before commercial use.

| Operation | Method & Path | Purpose & boundary |
|---|---|---|
| Key & endpoint check | `GET /v2/{endpoint_id}/health` | Free, authenticated, upload-free check. HTTP 200 → **Connected**; 401/403/400/404 → rejected. |
| Submit edit | `POST /v2/{endpoint_id}/run` | Async submit with `input.workflow` + base64 `input.images[]`. RunPod limit: 10 MB payload; never auto-retried. Non-2xx failures preserve HTTP status, code, phase, and raw error body. |
| Poll status & result | `GET /v2/{endpoint_id}/status/{job_id}` | `IN_QUEUE` shows **Starting your GPU…** + elapsed seconds; `IN_PROGRESS` shows editing; `COMPLETED` decodes v5 `output.images[0]` (`type: "base64"` only; `s3_url` and legacy `output.message` are rejected). `FAILED`, `TIMED_OUT`, and non-2xx HTTP errors preserve RunPod's raw error text verbatim. |
| Cancel | `POST /v2/{endpoint_id}/cancel/{job_id}` | Removes queued jobs before start or stops running jobs. |

## Bundled workflow assets and sidecar schemas

Bundled under `app/src/main/assets/ai_edit/workflows/`:
- `qwen-image-edit-2511.json` + `qwen-image-edit-2511.schema.json`
  - Uses ComfyUI core nodes (`LoadImage`, `UNETLoader`, `CLIPLoader`, `VAELoader`, `TextEncodeQwenImageEditPlus`, `VAEEncode`, `ModelSamplingAuraFlow`, `CFGNorm`, `KSampler`, `VAEDecode`, `SaveImage`).
  - Typed sidecar parameters: `steps` (1–50, default 20), `guidance` (0.5–20.0, default 2.5), `seed` (integer), `size` (`original`, `1024`, `1328` — caps the uploaded source longest edge before encoding).
- `flux-kontext-dev.json` + `flux-kontext-dev.schema.json`
  - Uses ComfyUI core nodes (`LoadImage`, `UNETLoader`, `DualCLIPLoader`, `VAELoader`, `FluxKontextImageScale`, `VAEEncode`, `CLIPTextEncode`, `ReferenceLatent`, `FluxGuidance`, `ConditioningZeroOut`, `KSampler`, `VAEDecode`, `SaveImage`).
  - Typed sidecar parameters: `steps` (1–50, default 20), `guidance` (0.5–20.0, default 2.5), `seed` (integer), `size` (`original`, `1024` — caps the uploaded source longest edge before encoding).

All placeholder substitutions (`{{image}}`, `{{prompt}}`, `{{mask}}`, `{{seed}}`, `{{steps}}`, `{{guidance}}`) replace complete JSON values only, never raw substrings. The `size` option is applied to the source `ResizePlan` before image load and base64 encoding (without upscaling smaller photos, and failing closed before send if paired with a mask).

---

## Owner setup guide (step-by-step)

Follow these steps once in a browser (phone or desktop) when you are ready to run your own GPU endpoint.

### Step 1: Create your RunPod account and add prepaid credit

1. Open [RunPod Sign Up](https://console.runpod.io/signup) and create an account (or sign in at [RunPod Console](https://console.runpod.io/)).
2. Open **Billing** in the left sidebar (`https://console.runpod.io/user/billing`).
3. Review current Serverless GPU per-second rates on [RunPod Serverless Pricing](https://docs.runpod.io/serverless/pricing), then add a bounded prepaid credit (for example, \$10–\$25). Keep auto-reload **off** until you have observed your real per-edit cost.

### Step 2: Create a Network Volume for the model weights

1. In the left sidebar, open **Storage** (`https://console.runpod.io/user/storage`) and tap **+ Network Volume**.
2. Pick a data center region that has your target 24 GB+ or 48 GB+ GPUs in stock (for example, RTX 4090, L40S, or A40).
3. Name the volume (for example, `atlas-comfy-models`) and choose **100 GB** (enough for both Qwen Image Edit 2511 and FLUX Kontext dev; ~\$7/month at \$0.07/GB/month).
4. Tap **Create Network Volume**.

### Step 3: Put the model files on your Network Volume

Attach the volume once to a cheap temporary CPU/GPU Pod (mounted at `/workspace`) and download the official weights into `/workspace/ComfyUI/models/` using the exact filenames expected by the bundled workflows:

For **Qwen Image Edit 2511** (Apache 2.0 — recommended default; ~48 GB full bf16, or use fp8mixed on 24 GB GPUs via Custom workflow):

```bash
mkdir -p /workspace/ComfyUI/models/diffusion_models \
         /workspace/ComfyUI/models/text_encoders \
         /workspace/ComfyUI/models/vae

# Diffusion model (40.9 GB, bf16 — needs 48 GB GPU such as A40/L40S; for 24 GB GPU use fp8mixed + Custom workflow)
curl -L -o /workspace/ComfyUI/models/diffusion_models/qwen_image_edit_2511_bf16.safetensors \
  "https://huggingface.co/Comfy-Org/Qwen-Image-Edit_ComfyUI/resolve/main/split_files/diffusion_models/qwen_image_edit_2511_bf16.safetensors"

# Text encoder (Qwen 2.5 VL 7B FP8)
curl -L -o /workspace/ComfyUI/models/text_encoders/qwen_2.5_vl_7b_fp8_scaled.safetensors \
  "https://huggingface.co/Comfy-Org/Qwen-Image_ComfyUI/resolve/main/split_files/text_encoders/qwen_2.5_vl_7b_fp8_scaled.safetensors"

# VAE
curl -L -o /workspace/ComfyUI/models/vae/qwen_image_vae.safetensors \
  "https://huggingface.co/Comfy-Org/Qwen-Image_ComfyUI/resolve/main/split_files/vae/qwen_image_vae.safetensors"
```

Optional — for **FLUX.1 Kontext dev** (non-commercial license; check https://huggingface.co/black-forest-labs/FLUX.1-Kontext-dev first):

```bash
mkdir -p /workspace/ComfyUI/models/diffusion_models \
         /workspace/ComfyUI/models/text_encoders \
         /workspace/ComfyUI/models/vae

# Download into:
# /workspace/ComfyUI/models/diffusion_models/flux1-dev-kontext_fp8_scaled.safetensors
# /workspace/ComfyUI/models/text_encoders/clip_l.safetensors
# /workspace/ComfyUI/models/text_encoders/t5xxl_fp8_e4m3fn_scaled.safetensors
# /workspace/ComfyUI/models/vae/ae.safetensors
```

Terminate the temporary Pod once the files finish downloading (the Network Volume keeps the files).

### Step 4: Deploy a `worker-comfyui` Serverless endpoint

1. In the left sidebar, open **Serverless** (`https://console.runpod.io/serverless`) and tap **+ New Endpoint**.
2. Choose **Import Docker Image** (or a **worker-comfyui** base template from [worker-comfyui deployment docs](https://github.com/runpod-workers/worker-comfyui/blob/main/docs/deployment.md)):
   - Container image (pin a v5+ `base` tag that includes a recent ComfyUI release supporting `TextEncodeQwenImageEditPlus` and `FluxKontextImageScale`, for example `runpod/worker-comfyui:5.8.5-base` or the latest 5.x `-base` release from Docker Hub).
   - Leave S3 environment variables **unset** so `worker-comfyui` returns images inline as base64 (ATLAS intentionally rejects `s3_url`).
3. Under **GPU Configuration**:
   - Select a GPU with enough VRAM (48 GB A40 / L40S for Qwen 2511 bf16, or 24 GB RTX 4090 / L4 for FP8 models).
   - Set **Min Workers (Active)** = `0` (so idle time costs \$0/sec).
   - Set **Max Workers (Flex)** = `1` (prevents surprise parallel spend).
   - Set **Idle Timeout** = `5` seconds (default; scales to zero right after your edit).
   - Enable **FlashBoot** if offered.
4. Under **Advanced → Select Network Volume**, attach `atlas-comfy-models` (mounted at `/runpod-volume`; symlink or point `MODEL_DIR` / `extra_model_paths.yaml` per [worker-comfyui customization docs](https://github.com/runpod-workers/worker-comfyui/blob/main/docs/customization.md)).
5. Tap **Deploy Endpoint**.
6. Open your new endpoint's page and copy its **Endpoint ID** (a short alphanumeric ID such as `abc123def456`, visible under the endpoint name and in the endpoint URL `https://api.runpod.ai/v2/<ENDPOINT_ID>/run`).

### Step 5: Create a RunPod API key

1. Open [RunPod User Settings](https://console.runpod.io/user/settings).
2. Expand **API Keys** and tap **+ API Key**.
3. Give it a name (for example, `atlas-gallery`), grant only Serverless endpoint access if restricted scopes are available, and tap **Create**.
4. Copy the key once (keep it private; never paste it in GitHub issues or screenshots).

### Step 6: Connect in ATLAS

1. Open ATLAS → **Settings** → **AI Edit** → **Add service**.
2. Scroll to **Advanced** and tap **Your own GPU (RunPod)**.
3. Paste your **Endpoint ID** and your **RunPod API Key**, then tap **Save**.
4. ATLAS runs one free `GET /v2/{endpoint_id}/health` check with no image upload.
5. Success line: **Connected**.
6. Pick your model (`Qwen Image Edit 2511`, `FLUX Kontext dev`, or `Custom workflow`) in Settings or directly from the service chip menu inside AI Edit.

### Custom workflow template example

In ComfyUI, choose **Workflow → Export (API)**, replace the image filename with `"{{image}}"`, the positive prompt string with `"{{prompt}}"`, and optionally the seed with `"{{seed}}"`, then paste the JSON under **Settings → AI Edit → Your own GPU (RunPod) → Custom workflow**:

```json
{
  "1": { "class_type": "LoadImage", "inputs": { "image": "{{image}}" } },
  "2": { "class_type": "CLIPTextEncode", "inputs": { "text": "{{prompt}}", "clip": ["3", 0] } },
  "9": { "class_type": "SaveImage", "inputs": { "filename_prefix": "atlas", "images": ["8", 0] } }
}
```

---

## Cost overview (RunPod Serverless pricing, verified 2026-12-13)

RunPod Serverless bills Flex workers per second only while a worker is active (cold start + execution + idle timeout, rounded up to the nearest second; \$0/sec when scaled to zero). Exact per-edit cost depends on GPU tier, cold-start time, and step count.

| Cost component | Official rate (checked 2026-12-13) | Notes |
|---|---|---|
| Flex GPU compute | Per-second GPU rate ([docs.runpod.io/serverless/pricing](https://docs.runpod.io/serverless/pricing)) | Billed for cold start + inference + idle timeout (default 5 s). \$0/sec when idle at 0 min workers. |
| Network Volume storage | \$0.07/GB/month (< 1 TB); \$0.05/GB/month (> 1 TB) | Example: 100 GB volume ≈ \$7.00/month. |
| Container disk | ~\$0.10/GB/month (billed in 5-min active intervals) | Only while workers run. |
| Live synthetic canary (observed) | *Pending owner setup* | To be recorded after the separate owner-gated live canary: GPU type, cold-start seconds, execution seconds, observed \$/edit. |

## Verification record

- **JVM unit & fake-server tests (`RunPodWireTest`, `RunPodProviderTest`, `RunPodWorkflowCatalogTest`, `ProviderRegistryTest`):**
  - Covers strict endpoint ID validation, `https://api.runpod.ai/v2/{endpoint_id}/` host pinning, `GET /health` key check (200/401/403/404/500), `POST /run` → `IN_QUEUE` (`startingGpu = true`) → `IN_PROGRESS` → `COMPLETED` (inline base64, data-URI prefix, and >64 KB streaming base64), `FAILED` and `TIMED_OUT` retaining RunPod's raw error with `Delivery.ANSWERED`, `POST /cancel/{id}` while queued, refusal of `s3_url`, legacy `output.message`, corrupt base64, invalid image bytes (with temp file cleanup), >10 MB `/run` payload rejection before send, non-replayed POST + journal resume recovery, and loading/validating the real bundled workflow JSON + sidecar schemas.
- **Android UI evidence (`AiEditRunPodEvidenceTest`):**
  - Light and dark synthetic renders for Add service (Advanced row), RunPod setup form, rejected key, Connected service page with models, AI Edit model picker, GPU cold-start (`Starting your GPU… 12s` + Cancel), running state, and failed state showing RunPod's raw error.
- **Live canary:** deliberately excluded from this unit (requires owner account, credit, and endpoint setup in a separate `next:lukas` unit).
