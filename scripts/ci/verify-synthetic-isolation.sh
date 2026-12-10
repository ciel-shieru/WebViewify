#!/usr/bin/env bash
# This CI check installs only the two APKs from create-synthetic-config.sh.
set -euo pipefail
: "${ANDROID_HOME:?Android SDK is required}"
: "${EMULATOR_PORT:?A managed emulator is required}"
adb="$ANDROID_HOME/platform-tools/adb"
aapt="$ANDROID_HOME/build-tools/37.0.0/aapt"
serial="emulator-$EMULATOR_PORT"

case "${1:-}" in
    '') ./gradlew :generated:fixture:assembleDebug :generated:fixture-passkey:assembleDebug --no-daemon ;;
    --prebuilt) ;;
    *) echo 'Usage: verify-synthetic-isolation.sh [--prebuilt]' >&2; exit 2 ;;
esac

uids=()
data_dirs=()
packages=()
for fixture in fixture fixture-passkey; do
    apks=("generated/$fixture/build/outputs/apk/debug/"*.apk)
    [[ ${#apks[@]} -eq 1 && -f ${apks[0]} ]]
    package=$("$aapt" dump badging "${apks[0]}" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
    case "$fixture" in
        fixture) expected_package=app.webview.fixture.debug ;;
        fixture-passkey) expected_package=app.webview.fixturepasskey.debug ;;
    esac
    [[ $package == "$expected_package" ]]
    packages+=("$package")
    if ! package_path=$(timeout -k 2 10 "$adb" -s "$serial" shell pm path --user current android) ||
       ! grep -q '^package:' <<< "$package_path"; then
        echo 'Package manager current-user check failed before install.' >&2
        exit 1
    fi
    "$adb" -s "$serial" install -r "${apks[0]}"
    uid=$("$adb" -s "$serial" shell run-as "$package" id -u | tr -d '\r')
    data_dir=$("$adb" -s "$serial" shell run-as "$package" pwd -P | tr -d '\r')
    [[ $uid =~ ^[0-9]+$ && $data_dir == /* ]]
    uids+=("$uid")
    data_dirs+=("$data_dir")
done
[[ ${packages[0]} != "${packages[1]}" ]]
[[ ${uids[0]} != "${uids[1]}" ]]
[[ ${data_dirs[0]} != "${data_dirs[1]}" ]]
printf '%s\n' 'Synthetic apps have distinct package IDs, UIDs, and data directories.'
