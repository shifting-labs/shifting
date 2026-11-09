#!/usr/bin/env node

// Builds the shifting-codej-binary jar for one macOS architecture from OpenAI's npm package for the
// pinned Codex release, and prints the SHA-256 of each file it carries for the agent SDK to record.
//
//   node scripts/codex-binary-jar.mjs --arch arm64|x64 [--out <directory>] [--install]
//
// --install puts the jar into the local Maven repository, so a local build of the agent SDK finds it.

import { spawnSync } from "node:child_process";
import { createHash } from "node:crypto";
import { copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { parseArgs } from "node:util";

const VERSION = "0.164.0";
const GROUP = "io.github.shifting-labs";
const ARTIFACT = "shifting-codej-binary";
const ARCHITECTURES = {
  arm64: { triple: "aarch64-apple-darwin", classifier: "osx-aarch_64" },
  x64: { triple: "x86_64-apple-darwin", classifier: "osx-x86_64" },
};
// The launcher, its code-mode host and the ripgrep it searches with. The voice resources stay out.
const FILES = ["codex-package.json", "bin/codex", "bin/codex-code-mode-host", "codex-path/rg"];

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

const work = mkdtempSync(join(tmpdir(), "codex-binary-"));
try {
  const metadata = await json(`https://registry.npmjs.org/@openai/codex/${VERSION}-darwin-${values.arch}`);
  const tarball = Buffer.from(await (await checked(fetch(metadata.dist.tarball))).arrayBuffer());
  const [algorithm, expected] = metadata.dist.integrity.split(/-(.*)/s);
  const actual = createHash(algorithm).update(tarball).digest("base64");
  if (actual !== expected) {
    throw new Error(`The npm package's ${algorithm} is ${actual}, not the registry's ${expected}`);
  }
  writeFileSync(join(work, "package.tgz"), tarball);
  run("tar", ["-xzf", join(work, "package.tgz"), "-C", work]);

  const vendor = join(work, "package", "vendor", architecture.triple);
  const layout = JSON.parse(readFileSync(join(vendor, "codex-package.json"), "utf8"));
  if (layout.version !== VERSION || layout.entrypoint !== "bin/codex" || layout.pathDir !== "codex-path") {
    throw new Error(`Unexpected package layout: ${JSON.stringify(layout)}`);
  }
  const stage = join(work, "stage");
  const lines = [];
  for (const file of FILES) {
    const target = join(stage, "codex", architecture.classifier, file);
    mkdirSync(dirname(target), { recursive: true });
    copyFileSync(join(vendor, file), target);
    lines.push(`${architecture.classifier}/${file}=${createHash("sha256").update(readFileSync(target)).digest("hex")}`);
  }

  mkdirSync(values.out, { recursive: true });
  const jar = join(values.out, `${ARTIFACT}-${VERSION}-${architecture.classifier}.jar`);
  rmSync(jar, { force: true });
  run("jar", ["--create", "--file", jar, "-C", stage, "codex"]);
  console.log(`Wrote ${jar}`);
  console.log("SHA-256 of each file, as agent-sdk records them:");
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

async function json(url) {
  return (await checked(fetch(url))).json();
}

async function checked(pending) {
  const response = await pending;
  if (!response.ok) {
    throw new Error(`${response.url} answered ${response.status}`);
  }
  return response;
}

function run(command, args) {
  const result = spawnSync(command, args, { stdio: "inherit" });
  if (result.status !== 0) {
    throw new Error(`${command} ${args.join(" ")} failed`);
  }
}
