#!/bin/bash
set -euo pipefail

# Prepares manual App Store signing for the iPhone release workflow: a temporary keychain with the Apple
# Distribution certificate, the checked App Store profile, apple/Local.xcconfig, and the upload key file.
for name in VERSION APPLE_TEAM_ID APPLE_UPLOAD_KEY_ID APPLE_API_ISSUER APPLE_UPLOAD_KEY_P8 APPLE_DISTRIBUTION_P12_BASE64 \
  APPLE_DISTRIBUTION_P12_PASSWORD IPHONE_APP_STORE_PROFILE_BASE64 IPHONE_SIGNING_KEYCHAIN UPLOAD_KEY RUNNER_TEMP; do
  if [ -z "${!name:-}" ]; then
    echo "Missing required iPhone release value: $name" >&2
    exit 1
  fi
done
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo 'Use a version such as 1.0.0' >&2; exit 1; }

umask 077
certificate="$RUNNER_TEMP/bytequay-distribution.p12"
profile="$RUNNER_TEMP/bytequay-iphone.mobileprovision"
details="$RUNNER_TEMP/bytequay-iphone-profile.plist"
trap 'rm -f "$certificate" "$details"' EXIT
printf '%s' "$APPLE_DISTRIBUTION_P12_BASE64" | base64 --decode > "$certificate"
printf '%s' "$IPHONE_APP_STORE_PROFILE_BASE64" | base64 --decode > "$profile"
printf '%s' "$APPLE_UPLOAD_KEY_P8" > "$UPLOAD_KEY"

keychain_password=$(openssl rand -base64 32)
echo "::add-mask::$keychain_password"
security create-keychain -p "$keychain_password" "$IPHONE_SIGNING_KEYCHAIN"
security set-keychain-settings -lut 21600 "$IPHONE_SIGNING_KEYCHAIN"
security unlock-keychain -p "$keychain_password" "$IPHONE_SIGNING_KEYCHAIN"
security list-keychains -d user -s "$IPHONE_SIGNING_KEYCHAIN" "$HOME/Library/Keychains/login.keychain-db"
security import "$certificate" -k "$IPHONE_SIGNING_KEYCHAIN" -P "$APPLE_DISTRIBUTION_P12_PASSWORD" -T /usr/bin/codesign
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$keychain_password" "$IPHONE_SIGNING_KEYCHAIN" > /dev/null
curl --fail --silent --show-error --location https://www.apple.com/certificateauthority/AppleWWDRCAG3.cer -o "$RUNNER_TEMP/AppleWWDRCAG3.cer"
security import "$RUNNER_TEMP/AppleWWDRCAG3.cer" -k "$IPHONE_SIGNING_KEYCHAIN"
security find-identity -v -p codesigning "$IPHONE_SIGNING_KEYCHAIN" | grep -F "Apple Distribution"

# The profile must be this team's App Store profile for the iPhone app, with production push.
security cms -D -i "$profile" -o "$details"
[ "$(plutil -extract Entitlements.application-identifier raw -o - "$details")" = "$APPLE_TEAM_ID.io.github.shifting-labs.bytequay.iphone" ] \
  || { echo 'The App Store profile is not for io.github.shifting-labs.bytequay.iphone in this team' >&2; exit 1; }
[ "$(plutil -extract Entitlements.aps-environment raw -o - "$details")" = production ] \
  || { echo 'The App Store profile does not grant production push' >&2; exit 1; }
if plutil -extract ProvisionedDevices raw -o - "$details" > /dev/null 2>&1; then
  echo 'The profile lists devices; use an App Store profile' >&2
  exit 1
fi
uuid=$(plutil -extract UUID raw -o - "$details")
name=$(plutil -extract Name raw -o - "$details")
for folder in "$HOME/Library/MobileDevice/Provisioning Profiles" "$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles"; do
  mkdir -p "$folder"
  cp "$profile" "$folder/$uuid.mobileprovision"
done
rm -f "$profile"

# Project-level settings reach the app target but not the Swift packages, which take no profile.
cat > apple/Local.xcconfig <<EOF
DEVELOPMENT_TEAM = $APPLE_TEAM_ID
CODE_SIGN_STYLE = Manual
CODE_SIGN_IDENTITY = Apple Distribution
PROVISIONING_PROFILE_SPECIFIER = $name
OTHER_CODE_SIGN_FLAGS = --keychain $IPHONE_SIGNING_KEYCHAIN
EOF
printf 'IPHONE_PROFILE_NAME=%s\n' "$name" >> "${GITHUB_ENV:?GitHub Actions environment file is required}"
