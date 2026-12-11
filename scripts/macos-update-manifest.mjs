import { createHash } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { glob, readFile, stat, writeFile } from 'node:fs/promises';
import { basename, dirname, join } from 'node:path';
import { pathToFileURL } from 'node:url';

/** Run after notarization and ZIP verification; the ZIP must contain the stapled, signed app. */
export async function makeUpdateManifest(zip, version, tag) {
  if (!/^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-[0-9A-Za-z.-]+)?$/.test(version)
    || tag !== `v${version}`) throw new Error('The release tag must match frontend/package.json');
  const match = /^Shifting-darwin-(arm64|x64)-(.+)\.zip$/.exec(basename(zip));
  if (!match || match[2] !== version) throw new Error('The update ZIP must match the release version and architecture');
  return {
    version, name: version,
    url: `https://github.com/shifting-labs/shifting/releases/download/${tag}/${basename(zip)}`,
    pub_date: new Date().toISOString(),
    ...await digest(zip),
  };
}

async function digest(file) {
  const hash = createHash('sha256');
  for await (const chunk of createReadStream(file)) hash.update(chunk);
  return { sha256: hash.digest('hex'), size: (await stat(file)).size };
}

/**
 * The parts the release publishes beside the app, as scripts/part-bundles.mjs listed them in parts.json, each zip in folder checked
 * against that list. The app downloads a part only when its SHA-256 changed, and a later release reuses a zip whose source matches.
 */
export async function releasedParts(listed, folder, version, arch) {
  const parts = {};
  for (const name of ['engine', 'editor', 'codex']) {
    const entry = listed?.[name];
    if (!/^[a-f0-9]{64}$/.test(entry?.sha256 ?? '') || !/^[a-f0-9]{64}$/.test(entry?.source ?? '') || !Number.isSafeInteger(entry?.size)) {
      throw new Error(`parts.json doesn't name the ${name}`);
    }
    const zip = await digest(join(folder, `Shifting-${name}-darwin-${arch}-${version}.zip`));
    if (zip.sha256 !== entry.sha256 || zip.size !== entry.size) throw new Error(`The ${name}'s zip doesn't match parts.json`);
    parts[name] = { ...zip, source: entry.source };
  }
  return parts;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  if (process.env.SHIFTING_SIGN_RELEASE !== '1') throw new Error('Update manifests require a signed release build');
  const { version } = JSON.parse(await readFile('frontend/package.json', 'utf8'));
  const tag = process.env.GITHUB_REF_TYPE === 'tag' ? process.env.GITHUB_REF_NAME : `v${version}`;
  const listed = JSON.parse(await readFile('frontend/vendor/parts/parts.json', 'utf8'));
  let count = 0;
  for await (const zip of glob('frontend/out/make/**/*.zip')) {
    const manifest = await makeUpdateManifest(zip, version, tag);
    const arch = basename(zip).split('-')[2];
    manifest.parts = await releasedParts(listed, 'frontend/out/parts', version, arch);
    await writeFile(join(dirname(zip), `update-darwin-${arch}.json`), JSON.stringify(manifest, null, 2) + '\n');
    count++;
  }
  if (count === 0) throw new Error('No verified update ZIP was produced');
}
