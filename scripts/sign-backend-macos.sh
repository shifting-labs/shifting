#!/bin/bash
set -euo pipefail

: "${APPLE_SIGNING_IDENTITY:?Release signing identity is required}"
: "${SHIFTING_SIGNING_KEYCHAIN:?Signing keychain is required}"
backend="${1:?Backend JAR is required}"
backend="$(cd "$(dirname "$backend")" && pwd)/$(basename "$backend")"
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT

# Apple inspects native code inside nested JARs as well as the app bundle, so every nested JAR with Mac libraries is signed.
unzip -q "$backend" 'BOOT-INF/lib/*.jar' -d "$stage"
cd "$stage"
signed=()
for jar in BOOT-INF/lib/*.jar; do
  # A 32-bit library can't load on any Mac that runs Shifting, and Apple refuses its old SDK.
  libraries=$(unzip -Z1 "$jar" | grep -E '\.(dylib|jnilib)$' | grep -v '/x86/' || true)
  [[ -n "$libraries" ]] || continue
  rm -rf native
  mkdir native
  while IFS= read -r library; do
    unzip -q "$jar" "$library" -d native
    codesign --force --timestamp --sign "$APPLE_SIGNING_IDENTITY" --keychain "$SHIFTING_SIGNING_KEYCHAIN" "native/$library"
    codesign --verify --strict "native/$library"
  done <<< "$libraries"
  # Only the Mac libraries can load here; the other platforms' copies are over 30 MB. The signed Mac ones go back in below.
  case "$jar" in
    */sqlite-jdbc-*) zip -q -d "$jar" 'org/sqlite/native/*' ;;
    */snappy-java-*) zip -q -d "$jar" 'org/xerial/snappy/native/*' ;;
    */zstd-jni-*) zip -q -d "$jar" 'aix/*' 'darwin/*' 'freebsd/*' 'linux/*' 'win/*' ;;
  esac
  (cd native && zip -q -r "$stage/$jar" .)
  signed+=("$jar")
done
[[ " ${signed[*]} " == *'/sqlite-jdbc-'* ]] || { echo 'Expected a SQLite JDBC JAR' >&2; exit 1; }
# Spring Boot requires its nested dependency JARs to remain uncompressed.
zip -q -0 "$backend" "${signed[@]}"
unzip -tq "$backend"
