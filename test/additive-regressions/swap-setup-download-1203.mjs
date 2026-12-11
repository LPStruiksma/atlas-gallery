import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

// #1203: the production Swap person host shipped with the pre-IDS-19 placeholder, so the setup
// sheet's Download reported "The download stopped" at once and never started the installer.
const root = fileURLToPath(new URL('../../', import.meta.url));
const ENTRY = join(root, 'app/src/main/java/nl/atlas/gallery/featureidentity/ui/SwapPersonEntry.kt');

test('setup sheet Download starts the IDS-19 installer and waits for it', () => {
  const src = readFileSync(ENTRY, 'utf8');
  const body = src.slice(src.indexOf('override fun download('));
  const fn = body.slice(0, body.indexOf('\n    }\n'));
  assert.match(fn, /IdentityModelInstaller\.get\(app\)\.startAndAwait/);
  assert.doesNotMatch(src, /override fun download\([^)]*\)[^{]*= setupStatus\(\) == SwapSetupStatus\.Ready/);
});
