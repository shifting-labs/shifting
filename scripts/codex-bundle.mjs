#!/usr/bin/env node
/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Prepares frontend/vendor/codex, the Codex the app carries: OpenAI's files exactly as OpenAI built and signed them, with
// their license notices.
//
//   node scripts/codex-bundle.mjs darwin-arm64 [--from <folder>]
//   node scripts/codex-bundle.mjs darwin-arm64 --check <bundled codex folder>
//
// It downloads OpenAI's npm package for Codex.VERSION. --from takes the files from a Codex install's vendor folder
// instead, such as node_modules/@openai/codex-darwin-arm64/vendor/aarch64-apple-darwin. Either way every file must
// match the SHA-256 the agent SDK records, so the app never carries a Codex the SDK was not tested with.

import { chmodSync, copyFileSync, cpSync, existsSync, mkdirSync, mkdtempSync, renameSync, rmSync } from "node:fs";
import { dirname, join } from "node:path";
import { parseArgs } from "node:util";
import { ARCHITECTURES, FILES, checkLayout, checksums, download, root, sha256, version } from "./codex-release.mjs";

const { values, positionals } = parseArgs({ allowPositionals: true, options: { from: { type: "string" }, check: { type: "string" } } });
const platform = positionals[0] ?? `${process.platform}-${process.arch}`;
const [system, arch] = platform.split("-");
const architecture = ARCHITECTURES[arch];
if (system !== "darwin" || !architecture) {
  throw new Error(`Codex is bundled for darwin-arm64 or darwin-x64, not ${platform}`);
}
const expected = checksums(architecture.classifier);
if (FILES.some(file => !expected.has(file))) {
  throw new Error(`The agent SDK records no checksums for Codex ${version()} on ${architecture.classifier}`);
}

const vendor = join(root, "frontend", "vendor");
const target = join(vendor, "codex");
const notices = join(root, "scripts", "codex-notices");
const executables = ["bin/codex", "bin/codex-code-mode-host", "codex-path/rg"];

// A release checks that the app carries exactly the files the SDK records.
if (values.check) {
  if (!matches(values.check)) {
    console.error(`${values.check} is not Codex ${version()} as the agent SDK records it for ${platform}`);
    process.exit(1);
  }
  console.log(`codex-bundle: ${values.check} is Codex ${version()} for ${platform}`);
  process.exit(0);
}

if (matches(target)) {
  console.log(`codex-bundle: Codex ${version()} for ${platform} already present`);
  process.exit(0);
}

mkdirSync(vendor, { recursive: true });
const stage = mkdtempSync(join(vendor, ".codex-"));
try {
  const source = values.from ?? (await download(arch, stage)).vendor;
  checkLayout(source);
  const image = join(stage, "codex");
  for (const file of FILES) {
    const copy = join(image, file);
    mkdirSync(dirname(copy), { recursive: true });
    copyFileSync(join(source, file), copy);
    if (sha256(copy) !== expected.get(file)) {
      throw new Error(`${file} in ${source} is not the file the agent SDK records for Codex ${version()}`);
    }
  }
  executables.forEach(file => chmodSync(join(image, file), 0o755));
  // Codex is Apache-2.0 licensed, with a NOTICE; the ripgrep it carries and the Ratatui code in it are MIT licensed.
  cpSync(notices, join(image, "notices"), { recursive: true });
  copyFileSync(join(root, "LICENSE"), join(image, "notices", "LICENSE.codex.txt"));
  rmSync(target, { recursive: true, force: true });
  renameSync(image, target);
  console.log(`codex-bundle: ready Codex ${version()} for ${platform}`);
}
finally {
  rmSync(stage, { recursive: true, force: true });
}

function matches(folder) {
  return FILES.every(file => existsSync(join(folder, file)) && sha256(join(folder, file)) === expected.get(file))
    && existsSync(join(folder, "notices", "LICENSE.codex.txt"));
}
