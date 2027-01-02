# Signed macOS releases

The release workflow signs Shifting and its bundled native code with a Developer
ID Application certificate. Forge submits the app to Apple and staples its
notarization ticket before making the ZIP and DMG. The workflow also signs,
notarizes, and staples the DMG. Signature, ticket, Gatekeeper, and bundled-runtime
checks must all pass before an installer is uploaded.

The release publishes Java, the backend JAR, the editor and Codex beside
the app. `scripts/part-bundles.mjs` signs each bundle with the same
certificate, preserving OpenAI's signatures on the Codex files. The
workflow checks that each is signed by the app's team and notarizes them in
one submission. The app checks the same team before it first runs a part.

Each bundle's signature covers its source digest in the `ShiftingSource`
field. Before reusing a published ZIP, packaging checks the Developer ID
team, bundle identifier and digest against the local build. Parts made
before this field was added get rebuilt once. The signed app and its ZIP
must carry the same `parts.json` used to generate the update manifest.
The workflow removes the signing keychain before starting the packaged
programs for testing.

Normal development and pull-request builds remain unsigned. Release builds set
`SHIFTING_SIGN_RELEASE=1` and fail if signing or notarization credentials are missing.
Existing unsigned downloads must be replaced by a newly built release; enabling
signing does not change files users have already downloaded.

## Repository configuration

Set these GitHub Actions **secrets** on the release repository:

| Secret | Value |
| --- | --- |
| `APPLE_CERTIFICATE_P12_BASE64` | Base64 of a password-protected PKCS#12 export containing the Developer ID Application certificate and its private key |
| `APPLE_CERTIFICATE_PASSWORD` | Password for that export |
| `APPLE_API_KEY_P8` | Contents of the notarization App Store Connect team API key file |
| `SHIFTING_HELPER_PROFILE_BASE64` | Base64 of the iPhone helper's Developer ID provisioning profile (below) |
| `SHIFTING_APP_PROFILE_BASE64` | Base64 of the app's own Developer ID provisioning profile (below) |

Set these Actions **variables**:

| Variable | Value |
| --- | --- |
| `APPLE_SIGNING_IDENTITY` | Full `Developer ID Application: Name (TEAMID)` identity from `security find-identity -v -p codesigning` |
| `APPLE_TEAM_ID` | Apple Developer team identifier; not the enrollment ID |
| `APPLE_API_KEY_ID` | App Store Connect team API key identifier |
| `APPLE_API_ISSUER` | Issuer UUID for that team API key |

Use an App Store Connect team key with the Developer role for notarization.
Keep the private key and certificate export out of Git and build artifacts.
Store a backup securely; Apple's API private key can only be downloaded once.
The runner creates a temporary keychain, validates notarization credentials
before building, and removes the keychain even if the build fails.

### iPhone helper profile

Every release carries the iPhone companion helper, signed for Production
iCloud. In the Apple Developer account, give the App ID
`io.github.shifting-labs.shifting.companion-helper` the iCloud capability with the container
`iCloud.io.github.shifting-labs.shifting`, and Push Notifications. Then create a
**Developer ID** provisioning profile for that App ID with the Developer ID
Application certificate, download it, and store it with
`base64 -i Shifting_Helper.provisionprofile | gh secret set SHIFTING_HELPER_PROFILE_BASE64`.
Packaging checks the profile's team, App ID, container, push, and expiry,
embeds it, and signs the helper itself; release signing keeps that signature.
Renew the secret before the profile expires.

### App profile

The browser keeps its Touch ID passkeys in the keychain group
`<TEAMID>.io.github.shifting-labs.shifting.webauthn`. macOS starts an app that
claims a keychain group only when its embedded profile grants it. In the Apple
Developer account, register the App ID `io.github.shifting-labs.shifting`; it
needs no extra capability. Create a **Developer ID** provisioning profile for it
with the Developer ID Application certificate and store it with
`base64 -i Shifting.provisionprofile | gh secret set SHIFTING_APP_PROFILE_BASE64`.
Signing embeds it and adds the group to the app's entitlements; verification
checks that the profile grants the app's identifier and team keychain groups.
Development builds lack the profile, so their browser offers no passkeys.

## Verification and publishing

Run **Release → Run workflow** on `main` to test new signing configuration.
It retains verified DMG and ZIP files as an Actions artifact for seven days,
without publishing a GitHub release. Repository readers can download them
during that time. A `v*` tag builds and publishes the same
verified formats. The workflow builds for the macOS runner's architecture.

After verification, `scripts/macos-update-manifest.mjs` writes an
`update-darwin-<architecture>.json` asset beside each ZIP, including its SHA-256
and size. It refuses a tag or ZIP version that differs from `frontend/package.json`.
The app reads the latest stable release's manifest, then pins the native update
feed to the version clicked. Do not remove a published ZIP or its manifest while
that release is offered to users. Keep the bundle identifier
(`io.github.shifting-labs.shifting` from the release after 0.5.6) and signing
team consistent between releases. A signed build containing the updater must be
installed once before future releases can be installed from the sidebar.

Check manifest generation with `node --test scripts/macos-update-manifest.test.mjs`.
Alongside the full ZIP, `scripts/macos-delta.mjs` produces a `.zip.delta`
for the matching Electron version. It stores the verified app in an
uncompressed ZIP so unchanged file ranges are directly reusable. Only the
compressed remaining bytes are published as the delta. The manifest names
the ranges and pins both the delta and its reconstructed ZIP by size and
SHA-256. Before publication, the release job reconstructs that ZIP, extracts
it, compares files, permissions and links with the packaged app and checks
the signature and notarization ticket. Keep the delta and full ZIP together.

Use two signed builds with distinct versions in an isolated macOS user profile
to verify native replacement and relaunch before the first public updater release.
Unit tests exercise the lifecycle without installing or quitting the working app.

Local checks before pushing:

```bash
cd frontend
npx vitest run forge.signing.mac.test.ts
npx eslint forge.config.ts forge.signing.ts forge.signing.mac.test.ts
npx tsc --noEmit
npm run package
```

`scripts/prepare-macos-signing.sh` imports release credentials and creates a
notarization profile; it expects the workflow's environment variables.
`scripts/verify-macos-release.sh` checks the packaged app and ZIP, then signs and
notarizes the DMG. Its Gatekeeper checks preserve the normal macOS protections.

Java needs JIT/executable-memory entitlements and library-validation exceptions
for JNI libraries extracted by SQLite and JNA. Python needs executable memory
for libffi callbacks. Electron retains osx-sign's standard hardened-runtime
entitlements. Binary data such as JARs is sealed as app resources, not signed
individually through extended attributes. Before packaging, every macOS
library inside the backend's nested JARs (SQLite, Snappy, and Zstandard) is
signed and timestamped; each such JAR stays uncompressed as required by Spring
Boot.

Before a certificate expires, issue a replacement, update the two certificate
secrets and signing identity, then verify a manual build on `main`. Revoke a
compromised API key in App Store Connect and replace its secret and identifiers.
