import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { makeUpdateManifest, releasedParts } from './macos-update-manifest.mjs';

test('pins a release ZIP by tag and architecture, with its exact size and digest', async () => {
  const folder = await mkdtemp(join(tmpdir(), 'shifting-update-'));
  try {
    for (const arch of ['arm64', 'x64']) {
      const zip = join(folder, `Shifting-darwin-${arch}-0.6.0.zip`);
      const bytes = Buffer.from('fixture ZIP bytes'); await writeFile(zip, bytes);
      const manifest = await makeUpdateManifest(zip, '0.6.0', 'v0.6.0');
      assert.equal(manifest.url, `https://github.com/shifting-labs/shifting/releases/download/v0.6.0/Shifting-darwin-${arch}-0.6.0.zip`);
      assert.equal(manifest.name, manifest.version);
      assert.equal(manifest.size, bytes.length);
      assert.equal(manifest.sha256, createHash('sha256').update(bytes).digest('hex'));
      await assert.rejects(makeUpdateManifest(zip, '0.6.0', 'v0.7.0'), /tag must match/);
      await assert.rejects(makeUpdateManifest(zip, '0.7.0', 'v0.7.0'), /ZIP must match/);
    }
    await assert.rejects(makeUpdateManifest(join(folder, 'unknown.zip'), '0.6.0', 'v0.6.0'), /ZIP must match/);
  } finally { await rm(folder, { recursive: true, force: true }); }
});

test('names each part the release publishes beside the app, checked against the list its build wrote', async () => {
  const folder = await mkdtemp(join(tmpdir(), 'shifting-update-parts-'));
  try {
    const listed = {};
    for (const name of ['engine', 'editor', 'codex']) {
      const bytes = Buffer.from(`${name} zip`);
      await writeFile(join(folder, `Shifting-${name}-darwin-arm64-0.6.0.zip`), bytes);
      listed[name] = { sha256: createHash('sha256').update(bytes).digest('hex'), size: bytes.length, source: name[0].repeat(64) };
    }
    assert.deepEqual(await releasedParts(listed, folder, '0.6.0', 'arm64'), listed);
    await assert.rejects(releasedParts(listed, folder, '0.6.0', 'x64'), /ENOENT/);
    await assert.rejects(releasedParts({ ...listed, codex: undefined }, folder, '0.6.0', 'arm64'), /doesn't name the codex/);
    await writeFile(join(folder, 'Shifting-editor-darwin-arm64-0.6.0.zip'), 'another editor');
    await assert.rejects(releasedParts(listed, folder, '0.6.0', 'arm64'), /editor's zip doesn't match parts\.json/);
  } finally { await rm(folder, { recursive: true, force: true }); }
});
