#!/bin/bash
set -euo pipefail

: "${APPLE_TEAM_ID:?Release Team ID is required}"
: "${APPLE_SIGNING_IDENTITY:?Release signing identity is required}"
: "${SHIFTING_SIGNING_KEYCHAIN:?Signing keychain is required}"
: "${SHIFTING_NOTARY_PROFILE:?Notarization profile is required}"
: "${RUNNER_TEMP:?Temporary directory is required}"

# OpenAI's Developer ID team. The app carries Codex exactly as OpenAI signed it.
OPENAI_TEAM_ID=2DC432GLL2

verify_codex() {
  codex="$1/Contents/Resources/codex"
  node scripts/codex-bundle.mjs darwin-arm64 --check "$codex"
  for file in bin/codex bin/codex-code-mode-host codex-path/rg; do
    codesign --verify --strict --verbose=2 "$codex/$file"
    details=$(codesign --display --verbose=4 "$codex/$file" 2>&1)
    printf '%s\n' "$details" | grep -Fx "TeamIdentifier=$OPENAI_TEAM_ID"
    printf '%s\n' "$details" | grep -F '(runtime)'
    printf '%s\n' "$details" | grep -E '^Timestamp='
  done
}

# Each part is a bundle the app's team signed and sealed whole, so a changed file fails; Codex inside keeps OpenAI's signature.
verify_part() {
  codesign --verify --deep --strict --verbose=2 -R "=anchor apple generic and certificate leaf[subject.OU] = \"$APPLE_TEAM_ID\"" "$1"
  details=$(codesign --display --verbose=4 "$1" 2>&1)
  printf '%s\n' "$details" | grep -Fx "TeamIdentifier=$APPLE_TEAM_ID"
  printf '%s\n' "$details" | grep -E '^Timestamp='
  if [ "$(basename "$1")" = Codex.bundle ]; then
    verify_codex "$1"
  fi
}

notarize() {
  result="$RUNNER_TEMP/shifting-notary-result.json"
  xcrun notarytool submit "$1" --keychain-profile "$SHIFTING_NOTARY_PROFILE" --keychain "$SHIFTING_SIGNING_KEYCHAIN" \
    --wait --timeout 30m --output-format json > "$result"
  if ! jq -e '.status == "Accepted"' "$result" > /dev/null; then
    xcrun notarytool log "$(jq -r '.id' "$result")" --keychain-profile "$SHIFTING_NOTARY_PROFILE" --keychain "$SHIFTING_SIGNING_KEYCHAIN"
    exit 1
  fi
}

# PlistBuddy, unlike plutil, reads keys that contain dots, such as com.apple.application-identifier.
entry() {
  /usr/libexec/PlistBuddy -c "Print $2" "$1"
}

# The iPhone helper keeps its own signature: Developer ID, Production iCloud and push, and its embedded profile.
verify_companion() {
  helper="$1/Contents/Resources/companion/ShiftingMacHelper.app"
  codesign --verify --strict --verbose=2 "$helper"
  details=$(codesign --display --verbose=4 "$helper" 2>&1)
  printf '%s\n' "$details" | grep -Fx "TeamIdentifier=$APPLE_TEAM_ID"
  printf '%s\n' "$details" | grep -F "Authority=$APPLE_SIGNING_IDENTITY"
  printf '%s\n' "$details" | grep -F '(runtime)'
  printf '%s\n' "$details" | grep -E '^Timestamp='
  test -f "$helper/Contents/embedded.provisionprofile"
  entitlements="$RUNNER_TEMP/shifting-helper-entitlements.plist"
  codesign --display --entitlements - --xml "$helper" > "$entitlements"
  [ "$(entry "$entitlements" :com.apple.developer.icloud-container-environment)" = Production ]
  [ "$(entry "$entitlements" :com.apple.developer.aps-environment)" = production ]
  [ "$(entry "$entitlements" :com.apple.application-identifier)" = "$APPLE_TEAM_ID.io.github.shifting-labs.shifting.companion-helper" ]
  [ "$(/usr/libexec/PlistBuddy -c 'Print :ShiftingCloudKitEnabled' "$helper/Contents/Info.plist")" = YES ]
  [ "$(/usr/libexec/PlistBuddy -c 'Print :ShiftingCloudKitEnvironment' "$helper/Contents/Info.plist")" = Production ]
}

# Touch ID passkeys need the app's keychain group; macOS refuses to start the app unless its embedded
# Developer ID profile grants that group and the app's identifier.
verify_passkeys() {
  app_id="$APPLE_TEAM_ID.io.github.shifting-labs.shifting"
  entitlements="$RUNNER_TEMP/shifting-app-entitlements.plist"
  profile="$RUNNER_TEMP/shifting-app-profile.plist"
  codesign --display --entitlements - --xml "$1" > "$entitlements"
  security cms -D -i "$1/Contents/embedded.provisionprofile" > "$profile"
  [ "$(entry "$entitlements" :com.apple.application-identifier)" = "$app_id" ]
  [ "$(entry "$entitlements" :keychain-access-groups:0)" = "$app_id.webauthn" ]
  [ "$(entry "$profile" :Entitlements:com.apple.application-identifier)" = "$app_id" ]
  entry "$profile" :Entitlements:keychain-access-groups | grep -F "$APPLE_TEAM_ID.*"
  [ "$(entry "$profile" :ProvisionsAllDevices)" = true ]
}

verify_app() {
  # An in-app update can't clear the quarantine flag from a read-only file, so it would never install this release.
  readonly_files=$(find "$1" ! -type l ! -perm -u+w)
  if [ -n "$readonly_files" ]; then
    printf 'Read-only files block in-app updates:\n%s\n' "$readonly_files" >&2
    return 1
  fi
  codesign --verify --deep --strict --verbose=2 "$1"
  details=$(codesign --display --verbose=4 "$1" 2>&1)
  printf '%s\n' "$details" | grep -Fx "TeamIdentifier=$APPLE_TEAM_ID"
  printf '%s\n' "$details" | grep -F "Authority=$APPLE_SIGNING_IDENTITY"
  printf '%s\n' "$details" | grep -F '(runtime)'
  printf '%s\n' "$details" | grep -E '^Timestamp='
  xcrun stapler validate "$1"
  spctl --assess --type execute --verbose=2 "$1"
  # The last full release carries its parts as well as publishing them.
  for part in "$1"/Contents/Resources/*.bundle; do
    verify_part "$part"
  done
  verify_companion "$1"
  verify_passkeys "$1"
}

shopt -s nullglob
apps=(frontend/out/Shifting-darwin-*/Shifting.app)
if [ "${#apps[@]}" -ne 1 ]; then
  echo 'Expected exactly one packaged Shifting app' >&2
  exit 1
fi
verify_app "${apps[0]}"

count=0
while IFS= read -r -d '' zip; do
  extracted=$(mktemp -d "$RUNNER_TEMP/shifting-zip.XXXXXX")
  ditto -x -k "$zip" "$extracted"
  verify_app "$extracted/Shifting.app"
  rm -rf "$extracted"
  count=$((count + 1))
done < <(find frontend/out/make -type f -name '*.zip' -print0)
[ "$count" -gt 0 ] || { echo 'No release ZIP found' >&2; exit 1; }

# The parts the release publishes beside the app: the engine, the editor and Codex.
count=0
while IFS= read -r -d '' zip; do
  extracted=$(mktemp -d "$RUNNER_TEMP/shifting-part.XXXXXX")
  ditto -x -k "$zip" "$extracted"
  verify_part "$extracted"/*.bundle
  rm -rf "$extracted"
  count=$((count + 1))
done < <(find frontend/out/parts -type f -name '*.zip' -print0)
[ "$count" -eq 3 ] || { echo 'Expected the engine, editor and Codex zips' >&2; exit 1; }
# One submission notarizes the code of all three.
ditto -c -k --keepParent frontend/vendor/parts "$RUNNER_TEMP/shifting-parts.zip"
notarize "$RUNNER_TEMP/shifting-parts.zip"

count=0
while IFS= read -r -d '' dmg; do
  codesign --force --timestamp --sign "$APPLE_SIGNING_IDENTITY" --keychain "$SHIFTING_SIGNING_KEYCHAIN" "$dmg"
  notarize "$dmg"
  xcrun stapler staple "$dmg"
  xcrun stapler validate "$dmg"
  codesign --verify --strict --verbose=2 "$dmg"
  spctl --assess --type open --context context:primary-signature --verbose=2 "$dmg"
  count=$((count + 1))
done < <(find frontend/out/make -type f -name '*.dmg' -print0)
[ "$count" -gt 0 ] || { echo 'No release DMG found' >&2; exit 1; }
