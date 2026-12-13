// AIE-MULTI-4 (#1847): RunPod own-GPU adapter, bundled workflows + sidecars, UI evidence and setup guide.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(fileURLToPath(new URL('.', import.meta.url)), '..', '..');
const read = (rel) => readFileSync(join(root, rel), 'utf8');

test('RunPod is registered under Advanced with /health check and pinned host', () => {
  const registry = read('app/src/main/java/nl/atlas/gallery/featureaiedit/settings/ProviderRegistry.kt');
  const wire = read('app/src/main/java/nl/atlas/gallery/featureaiedit/provider/selfhost/RunPodWire.kt');
  const provider = read('app/src/main/java/nl/atlas/gallery/featureaiedit/provider/selfhost/RunPodProvider.kt');
  assert.match(registry, /enum class ProviderKind \{[^}]*RUNPOD/);
  assert.match(registry, /title = "Your own GPU \(RunPod\)"/);
  assert.match(registry, /KeyCheckRule\("health"/);
  assert.match(registry, /ProviderKind\.RUNPOD to RUNPOD_RUNTIME/);
  assert.match(wire, /const val HOST = "api\.runpod\.ai"/);
  assert.match(provider, /reportStartingGpu\(true\)/);
  assert.match(provider, /RUNPOD_FAILED:/);
  assert.match(provider, /failure\.errorBody/);
  assert.match(provider, /applyInputSize\(/);
  const catalog = read('app/src/main/java/nl/atlas/gallery/featureaiedit/provider/selfhost/RunPodWorkflowCatalog.kt');
  assert.match(catalog, /fun applyInputSize\(/);
});

test('bundled Qwen Image Edit 2511 and FLUX Kontext dev workflows and sidecars are valid JSON with required slots', () => {
  for (const name of ['qwen-image-edit-2511', 'flux-kontext-dev']) {
    const wf = JSON.parse(read(`app/src/main/assets/ai_edit/workflows/${name}.json`));
    const schema = JSON.parse(read(`app/src/main/assets/ai_edit/workflows/${name}.schema.json`));
    const raw = JSON.stringify(wf);
    assert.equal(schema.schema_version, 1);
    assert.equal(schema.id, name);
    assert.equal(schema.workflow_asset, `${name}.json`);
    assert.ok(raw.includes('"{{image}}"'), `${name} missing {{image}}`);
    assert.ok(raw.includes('"{{prompt}}"'), `${name} missing {{prompt}}`);
    assert.ok(raw.includes('"{{seed}}"'), `${name} missing {{seed}}`);
    assert.ok(schema.options.steps && schema.options.guidance && schema.options.size);
    assert.ok(Array.isArray(schema.required_models) && schema.required_models.length >= 3);
  }
});

test('RunPod UI evidence test matches declared scripts/ui-evidence.d/aie-multi-4-1847.txt manifest', () => {
  const manifest = read('scripts/ui-evidence.d/aie-multi-4-1847.txt')
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => line && !line.startsWith('#'));
  const evidence = read('app/src/androidTest/java/nl/atlas/gallery/AiEditRunPodEvidenceTest.kt');
  assert.equal(manifest.length, 16);
  for (const name of manifest) {
    const stem = name.replace(/-(light|dark)$/, '');
    assert.ok(
      evidence.includes(`saveUiEvidence("${stem}-$theme.png")`),
      `AiEditRunPodEvidenceTest.kt missing capture for ${name}`
    );
  }
});

test('RunPod adapter guide records official sources, setup steps and license notes', () => {
  const doc = read('docs/ai-edit/adapters/runpod.md');
  const readme = read('docs/ai-edit/adapters/README.md');
  assert.match(doc, /docs\.runpod\.io\/serverless\/endpoints\/operation-reference/);
  assert.match(doc, /github\.com\/runpod-workers\/worker-comfyui/);
  assert.match(doc, /docs\.comfy\.org\/tutorials\/image\/qwen\/qwen-image-edit-2511/);
  assert.match(doc, /Apache 2\.0/);
  assert.match(doc, /Non-Commercial License/);
  assert.match(doc, /Connected/);
  assert.match(readme, /\(runpod\.md\)/);
});
