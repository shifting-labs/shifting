#!/usr/bin/env node

// Builds the shifting-codej-binary jar for one macOS architecture from OpenAI's npm package for the
// pinned Codex release, and prints the SHA-256 of each file it carries for the agent SDK to record.
//
//   node scripts/codex-binary-jar.mjs --arch arm64|x64 [--out <directory>] [--install]
//
// --install puts the jar into the local Maven repository, so a local build of the agent SDK finds it.

import { copyFileSync, mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { parseArgs } from "node:util";
import { ARCHITECTURES, FILES, checkLayout, download, run, sha256, version } from "./codex-release.mjs";

const GROUP = "io.github.shifting-labs";
const ARTIFACT = "shifting-codej-binary";

const { values } = parseArgs({
  options: {
    arch: { type: "string" },
    out: { type: "string", default: join("target", "codex-binary") },
    install: { type: "boolean", default: false },
  },
});
const architecture = ARCHITECTURES[values.arch];
if (!architecture) {
  console.error("Usage: node scripts/codex-binary-jar.mjs --arch arm64|x64 [--out <directory>] [--install]");
  process.exit(2);
}
const VERSION = version();

const work = mkdtempSync(join(tmpdir(), "codex-binary-"));
try {
  const vendor = await download(values.arch, work);
  checkLayout(vendor);
  const stage = join(work, "stage");
  const lines = [];
  for (const file of FILES) {
    const target = join(stage, "codex", architecture.classifier, file);
    mkdirSync(dirname(target), { recursive: true });
    copyFileSync(join(vendor, file), target);
    lines.push(`${architecture.classifier}/${file}=${sha256(target)}`);
  }

  mkdirSync(values.out, { recursive: true });
  const jar = join(values.out, `${ARTIFACT}-${VERSION}-${architecture.classifier}.jar`);
  rmSync(jar, { force: true });
  run("jar", ["--create", "--file", jar, "-C", stage, "codex"]);
  console.log(`Wrote ${jar}`);
  console.log("SHA-256 of each file, as shifting-codej records them:");
  console.log(lines.join("\n"));

  if (values.install) {
    run("mvn", ["-q", "install:install-file", `-Dfile=${jar}`, `-DgroupId=${GROUP}`, `-DartifactId=${ARTIFACT}`,
      `-Dversion=${VERSION}`, `-Dclassifier=${architecture.classifier}`, "-Dpackaging=jar"]);
    console.log(`Installed ${GROUP}:${ARTIFACT}:${VERSION}:${architecture.classifier}`);
  }
}
finally {
  rmSync(work, { recursive: true, force: true });
}
