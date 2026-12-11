# Releasing Shifting

This file documents how a release moves from a `git tag` to an
installer on a user's Mac. It covers the release workflow, the
Gatekeeper / quarantine model that decides what users see on first
launch, and updates from the sidebar. The
[signed macOS releases runbook](scripts/macos-release.md) covers
certificates, notarization credentials, and signing checks.

---

## The release flow at a glance

| Stage         | How                                                                 |
|---------------|---------------------------------------------------------------------|
| Build the DMG | GitHub Actions on tag push (`release.yml`), signed with Developer ID and notarized |
| Hosting       | GitHub Releases assets: DMG, ZIP, `update-darwin-<arch>.json`, the parts' zips, and Linux's AppImage and .deb |
| User installs | Download → standard "downloaded from the Internet" prompt → Open    |
| User upgrades | Sidebar **Update to v…** button, from the first signed release on   |

---

## Cutting a release (manual + automated paths)

### Versioning

These places carry the version number — keep them in sync before tagging.
The app reads its own version from `frontend/package.json` through
`app.getVersion()`.

| File                                                      | Field                                   |
|-----------------------------------------------------------|-----------------------------------------|
| `frontend/package.json`                                   | `version` and the four `@shifting/*` dependencies |
| `frontend/packages/ui/package.json`                       | `version`                               |
| `frontend/plugins/{google,jira,remote}/package.json`      | `version` and the `@shifting/ui` dependency |
| `frontend/package-lock.json`                              | the same fields for the root and the four workspaces |
| `backend/pom.xml`                                         | top-level `<version>`                   |
| every module `pom.xml` under `backend/` and `remote/`     | parent `<version>`                      |

The `shifting-codej.version` property in `backend/pom.xml` names the agent SDK release from Maven
Central, which follows the Codex release it runs. A Shifting release leaves it alone.

The poms change together from `backend/`:

```bash
mvn versions:set -DnewVersion=0.5.2 -DgenerateBackupPoms=false
```

`npm version --workspaces` leaves the `@shifting/*` dependency versions
behind, so edit the frontend rows by hand. Then check that
`git grep -n '<old version>'` finds only unrelated dependency versions.
The release workflow refuses a tag that differs from the version in
`frontend/package.json`.

The iPhone app has its own version. A phone and a Mac talk only when their
`CompanionProtocol.version` (in `apple/Packages/ShiftingSync`) matches, so
raise it only for a change an older device can't read. When you raise it,
release the Mac first and the iPhone after it: Mac users update from the
sidebar, while the App Store updates phones on its own schedule. Until both
match, each side shows which device to update.

### Tag + push

```bash
# bump the versions above, commit, push to main first
git push origin main

# then tag and push the tag
git tag v0.1.0 -m "First public release"
git push origin v0.1.0
```

### What happens automatically

The `release.yml` workflow at `.github/workflows/release.yml` triggers on
any tag matching `v*`:

1. Spins up a `macos-latest` runner.
2. Installs JDK 25 LTS + the Node 24 LTS version pinned in `.nvmrc`.
3. Imports the signing certificate and notarization key into a
   temporary keychain.
4. Runs `npm ci` then `npm run make`. The Forge packaging hook
   builds the Spring Boot JAR without tests, Checkstyle or license
   checks; CI runs those gates. It builds the parts work on a Mac
   downloads beside the app, the engine, the editor and Codex, as
   signed bundles, and keeps the latest release's zip of each part
   whose contents didn't change. Forge signs the app and staples its
   notarization ticket.
5. Checks the signature, ticket, and Gatekeeper on the app and the
   app inside the ZIP, checks each part's signature and notarizes the
   parts, then signs, notarizes, and staples the DMG.
6. Writes `update-darwin-<arch>.json` beside the ZIP, naming each
   part's zip with its size and SHA-256.
7. Uploads the DMG, ZIP, update manifest, and the parts' zips to the
   matching GitHub Release.
8. Marks the release as a pre-release if the tag contains a `-`
   (e.g. `v0.2.0-rc1`).
9. Then, on an Ubuntu runner, packages Linux's app and uploads its
   AppImage and .deb to the same release.
10. Meanwhile, on an Ubuntu runner of each architecture, builds
    Remote's server and Cloud host images and pushes them to GitHub's
    registry as `ghcr.io/shifting-labs/shifting-server` and
    `shifting-host`, tagged with the version and, unless it's a
    pre-release, `latest`.

If a check fails, nothing is uploaded to the release; the images
publish on their own. You only have to fill in the release notes on
github.com. After the first release with images, open each of the two
packages under the organization's **Packages** and make it public, so
servers can pull them without signing in.

### Manual fallback

If a tag run fails for a flaky reason, use **Actions → Release → Run
workflow** with the tag, which overwrites assets of the same name. A
run on a branch keeps verified installers as an Actions artifact
without publishing.

Don't publish a DMG built locally with `npm run make`. It is unsigned,
so users would hit Gatekeeper's block, and it has no update manifest.

---

## Linux

Linux's app is a client of your account: it opens onto your Cloud host
and runs no work itself. `scripts/linux-packages.mjs` makes its .deb,
which installs the libraries it needs and Chromium's sandbox helper
setuid, and its AppImage, which needs a distribution that lets Chromium
sandbox itself without that helper. Ubuntu 24.04 and later restrict
that, so Ubuntu users take the .deb. Neither package updates itself.

---

## Why first launch is silent on your machine but not for users

macOS Gatekeeper inspects only files that carry the
`com.apple.quarantine` extended attribute. That attribute is set by
**the thing that downloaded the file** — Safari, Chrome, AirDrop,
Mail. Locally built files don't have it, so a `npm run make` install
opens silently no matter what.

Verify the difference:

```bash
xattr frontend/out/make/.../Shifting-0.1.0-arm64.dmg
# → (no output — locally built, no quarantine)

xattr ~/Downloads/Shifting-0.1.0-arm64.dmg
# → com.apple.quarantine  (downloaded via browser)
```

To preview what an end user actually sees without round-tripping
through a real release, simulate the quarantine attribute on a local
build:

```bash
xattr -w com.apple.quarantine "0181;0;Safari;" \
  frontend/out/make/.../Shifting-0.1.0-arm64.dmg
open frontend/out/make/.../Shifting-0.1.0-arm64.dmg
```

---

## What users see at each signing level

| State                                  | First-launch dialog                                                                | Has an "Open" button? |
|----------------------------------------|-----------------------------------------------------------------------------------|----------------------|
| Locally built, no quarantine attribute | _nothing_ — opens silently                                                        | n/a                  |
| Unsigned (0.5.5 and older releases)    | "Shifting can't be opened because the developer cannot be verified."              | ❌ no — must right-click → Open |
| Signed but not notarized               | "macOS cannot verify Shifting is free of malware."                                | ✅ yes               |
| Signed + notarized (0.5.6 and later)   | "Shifting is an app downloaded from the Internet. Are you sure you want to open it?" | ✅ yes               |
| App Store                              | _nothing_                                                                          | n/a                  |

Signing a new release does not change files users downloaded before.
Users of an unsigned release download a signed one once.

---

## Updates from the sidebar

An installed signed build checks the latest stable release's
`update-darwin-<arch>.json` every hour. When a newer version is
published, the sidebar shows **Update to v…**. One click checks for
running work, downloads and verifies the ZIP and each part this Mac has
whose SHA-256 the release changed, then restarts into the new version.

The first signed build with the updater is 0.5.6, so 0.5.5 and older
cannot update themselves. Pre-releases are never offered, because
GitHub does not count them as the latest release. Keep the bundle
identifier and signing team the same across releases. Don't delete a
published ZIP, part zip, or manifest while that release is the latest.

While `SHIFTING_CARRY_PARTS` is set in `release.yml`, a release also
carries its parts in the app, so an update from it copies the parts
the next release didn't change rather than downloading them. Set it for
the release before the first one that leaves the parts out, then remove
it.

The release after 0.5.6 changes the bundle identifier from
`com.electron.shifting` to `io.github.shifting-labs.shifting`, so 0.5.6
can't update to it from the sidebar, and it starts with none of 0.5.6's
data. Its release notes must ask people to download it once, sign in and
add their repositories again, and allow the microphone and notifications
again.

---

## Universal binaries (Intel + Apple Silicon)

The DMG produced today is `arm64`-only. Intel Macs (and Rosetta
fallbacks) get an "app not supported on this Mac" dialog. Two
options when there's actual demand:

- **Two DMGs** — keep the current `arm64` build, add a second
  `forge.config.ts` matrix entry for `x64`. Workflow uploads both.
  Users pick the right one.
- **Universal binary** — add `arch: 'universal'` to `packagerConfig`.
  One DMG that runs everywhere, but ~70MB heavier on download.

Defer until someone asks. The app is targeted at developers, who
overwhelmingly run Apple Silicon by now.

---

## Tag-protection rules (when there's > 1 maintainer)

Tag pushes today only require repo Write access — for a solo project
that's just the owner. Once collaborators land, harden:

- **Settings → Tags → Add tag protection rule → pattern `v*`**, restrict
  who can create matching tags.
- **Settings → Actions → require approval** for first-time contributors
  so a tag push from a new collaborator pauses for review before
  spending macOS-runner minutes.

Not needed for Shifting today. Bookmark for later.
