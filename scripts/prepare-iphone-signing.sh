#!/bin/bash
set -euo pipefail

# Prepares manual App Store signing for the iPhone release workflow: a temporary keychain with the Apple
# Distribution certificate, checked App Store profiles for the app, its two notification extensions and its Live Activity,
# apple/Local.xcconfig, and the upload key file.
for name in VERSION APPLE_TEAM_ID APPLE_API_KEY_ID APPLE_API_ISSUER APPLE_API_KEY_P8 APPLE_DISTRIBUTION_P12_BASE64 \
  APPLE_DISTRIBUTION_P12_PASSWORD IPHONE_APP_STORE_PROFILE_BASE64 IPHONE_NOTIFICATION_SERVICE_PROFILE_BASE64 \
  IPHONE_NOTIFICATION_CONTENT_PROFILE_BASE64 IPHONE_LIVE_ACTIVITY_PROFILE_BASE64 IPHONE_SIGNING_KEYCHAIN UPLOAD_KEY RUNNER_TEMP; do
  if [ -z "${!name:-}" ]; then
    echo "Missing required iPhone release value: $name" >&2
    exit 1
  fi
done
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo 'Use a version such as 1.0.0' >&2; exit 1; }

umask 077
certificate="$RUNNER_TEMP/shifting-distribution.p12"
profile="$RUNNER_TEMP/shifting-iphone.mobileprovision"
details="$RUNNER_TEMP/shifting-iphone-profile.plist"
trap 'rm -f "$certificate" "$profile" "$details"' EXIT
printf '%s' "$APPLE_DISTRIBUTION_P12_BASE64" | base64 --decode > "$certificate"
printf '%s' "$APPLE_API_KEY_P8" > "$UPLOAD_KEY"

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

# Installs one target's profile after checking it is this team's App Store profile for that bundle ID. It sets
# profile_name and leaves the decoded profile in $details for further checks.
install_profile() {
  printf '%s' "$1" | base64 --decode > "$profile"
  security cms -D -i "$profile" -o "$details"
  [ "$(plutil -extract Entitlements.application-identifier raw -o - "$details")" = "$APPLE_TEAM_ID.$2" ] \
    || { echo "An App Store profile is not for $2 in this team" >&2; exit 1; }
  if plutil -extract ProvisionedDevices raw -o - "$details" > /dev/null 2>&1; then
    echo "The profile for $2 lists devices; use an App Store profile" >&2
    exit 1
  fi
  local uuid folder
  uuid=$(plutil -extract UUID raw -o - "$details")
  profile_name=$(plutil -extract Name raw -o - "$details")
  for folder in "$HOME/Library/MobileDevice/Provisioning Profiles" "$HOME/Library/Developer/Xcode/UserData/Provisioning Profiles"; do
    mkdir -p "$folder"
    cp "$profile" "$folder/$uuid.mobileprovision"
  done
}

install_profile "$IPHONE_APP_STORE_PROFILE_BASE64" io.github.shifting-labs.shifting.iphone
[ "$(plutil -extract Entitlements.aps-environment raw -o - "$details")" = production ] \
  || { echo 'The App Store profile does not grant production push' >&2; exit 1; }
app_profile=$profile_name
install_profile "$IPHONE_NOTIFICATION_SERVICE_PROFILE_BASE64" io.github.shifting-labs.shifting.iphone.notification-service
service_profile=$profile_name
install_profile "$IPHONE_NOTIFICATION_CONTENT_PROFILE_BASE64" io.github.shifting-labs.shifting.iphone.notification-content
content_profile=$profile_name
install_profile "$IPHONE_LIVE_ACTIVITY_PROFILE_BASE64" io.github.shifting-labs.shifting.iphone.live-activity
activity_profile=$profile_name

# Project-level settings reach the app and its extensions but not the Swift packages, which take no profile. Each
# target picks its own profile by its target name.
cat > apple/Local.xcconfig <<EOF
DEVELOPMENT_TEAM = $APPLE_TEAM_ID
CODE_SIGN_STYLE = Manual
CODE_SIGN_IDENTITY = Apple Distribution
PROVISIONING_PROFILE_SPECIFIER = \$(SHIFTING_PROFILE_\$(TARGET_NAME))
SHIFTING_PROFILE_Shifting = $app_profile
SHIFTING_PROFILE_ShiftingNotificationService = $service_profile
SHIFTING_PROFILE_ShiftingNotificationContent = $content_profile
SHIFTING_PROFILE_ShiftingLiveActivity = $activity_profile
OTHER_CODE_SIGN_FLAGS = --keychain $IPHONE_SIGNING_KEYCHAIN
EOF
{
  printf 'IPHONE_PROFILE_NAME=%s\n' "$app_profile"
  printf 'IPHONE_SERVICE_PROFILE_NAME=%s\n' "$service_profile"
  printf 'IPHONE_CONTENT_PROFILE_NAME=%s\n' "$content_profile"
  printf 'IPHONE_ACTIVITY_PROFILE_NAME=%s\n' "$activity_profile"
} >> "${GITHUB_ENV:?GitHub Actions environment file is required}"
