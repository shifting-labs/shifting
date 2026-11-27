#!/bin/bash
set -euo pipefail

for name in APPLE_CERTIFICATE_P12_BASE64 APPLE_CERTIFICATE_PASSWORD APPLE_SIGNING_IDENTITY APPLE_TEAM_ID APPLE_API_KEY_P8 APPLE_API_KEY_ID APPLE_API_ISSUER SHIFTING_HELPER_PROFILE_BASE64 SHIFTING_APP_PROFILE_BASE64 SHIFTING_SIGNING_KEYCHAIN SHIFTING_NOTARY_PROFILE RUNNER_TEMP; do
  if [ -z "${!name:-}" ]; then
    echo "Missing required release credential: $name" >&2
    exit 1
  fi
done

printf 'SHIFTING_SIGNING_KEYCHAIN=%s\n' "$SHIFTING_SIGNING_KEYCHAIN" >> "${GITHUB_ENV:?GitHub Actions environment file is required}"
umask 077
# The iPhone helper's Developer ID profile; scripts/companion-helper.mjs checks and embeds it.
helper_profile="$RUNNER_TEMP/shifting-helper.provisionprofile"
printf '%s' "$SHIFTING_HELPER_PROFILE_BASE64" | base64 --decode > "$helper_profile"
printf 'SHIFTING_HELPER_PROFILE=%s\n' "$helper_profile" >> "$GITHUB_ENV"
# The app's own Developer ID profile grants the keychain group that keeps the browser's passkeys.
app_profile="$RUNNER_TEMP/shifting-app.provisionprofile"
printf '%s' "$SHIFTING_APP_PROFILE_BASE64" | base64 --decode > "$app_profile"
printf 'SHIFTING_APP_PROFILE=%s\n' "$app_profile" >> "$GITHUB_ENV"
certificate="$RUNNER_TEMP/shifting-certificate.p12"
api_key="$RUNNER_TEMP/shifting-api-key.p8"
trap 'rm -f "$certificate" "$api_key"' EXIT
printf '%s' "$APPLE_CERTIFICATE_P12_BASE64" | base64 --decode > "$certificate"
printf '%s' "$APPLE_API_KEY_P8" > "$api_key"
keychain_password=$(openssl rand -base64 32)
echo "::add-mask::$keychain_password"
security create-keychain -p "$keychain_password" "$SHIFTING_SIGNING_KEYCHAIN"
security set-keychain-settings -lut 21600 "$SHIFTING_SIGNING_KEYCHAIN"
security unlock-keychain -p "$keychain_password" "$SHIFTING_SIGNING_KEYCHAIN"
security list-keychains -d user -s "$SHIFTING_SIGNING_KEYCHAIN" "$HOME/Library/Keychains/login.keychain-db"
security import "$certificate" -k "$SHIFTING_SIGNING_KEYCHAIN" -P "$APPLE_CERTIFICATE_PASSWORD" -T /usr/bin/codesign
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$keychain_password" "$SHIFTING_SIGNING_KEYCHAIN" > /dev/null
curl --fail --silent --show-error --location https://www.apple.com/certificateauthority/DeveloperIDG2CA.cer -o "$RUNNER_TEMP/DeveloperIDG2CA.cer"
security import "$RUNNER_TEMP/DeveloperIDG2CA.cer" -k "$SHIFTING_SIGNING_KEYCHAIN"
security find-identity -v -p codesigning "$SHIFTING_SIGNING_KEYCHAIN" | grep -F -- "$APPLE_SIGNING_IDENTITY"

# Validation happens before the expensive build; the temporary key file is then removed.
xcrun notarytool store-credentials "$SHIFTING_NOTARY_PROFILE" --keychain "$SHIFTING_SIGNING_KEYCHAIN" \
  --key "$api_key" --key-id "$APPLE_API_KEY_ID" --issuer "$APPLE_API_ISSUER"
