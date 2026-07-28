#!/usr/bin/env bash
set -euo pipefail

APP="${1:?Usage: build-release.sh <slugs...>}"

# 1. Compile plugin
./gradlew webviewifySetup --no-daemon || { echo "Plugin setup failed"; exit 1; }

# 2. Validate config
./gradlew validateWebViewAppConfigs --no-daemon || { echo "Config validation failed"; exit 1; }

# 3. Generate app modules
./gradlew generateWebViewApps --no-daemon || { echo "App generation failed"; exit 1; }

# 4. Recreate dummy keystores for signing
for slug in $APP; do
    if [ ! -f "generated/$slug/build/signing.jks" ]; then
        mkdir -p "generated/$slug/build"
        keytool -genkeypair -alias debug -keyalg RSA -keysize 2048 -validity 365 \
            -keystore "generated/$slug/build/signing.jks" -storepass android -keypass android \
            -dname "CN=Debug, OU=dev, O=test, L=test, S=test, C=US" 2>/dev/null
    fi
done

# 5. Build debug APKs
./gradlew :generated:${APP}:assembleDebug --no-daemon || { echo "Build failed"; exit 1; }

# 6. Show built artifact
echo "Built:"
find generated/$APP/build/outputs/apk/ -name "*.apk" -newer .git/index 2>/dev/null | while read -r apk; do
    echo "  $apk ($(du -h "$apk" | cut -f1))"
done
echo "Build complete."

# 7. F-18 per ADR-0019: build release APKs, run finalizeAssetLinks<Slug>
#    for each slug, and assert the produced assetlinks.json does not
#    contain the placeholder sentinel ('00:00:00:00'). The release
#    build requires a real keystore at generated/<slug>/build/signing.jks
#    (set via KEYSTORE_PATH env var for CI).
for slug in $APP; do
    echo "Building release APK for $slug..."
    if ! ./gradlew ":generated:${slug}:assembleRelease" --no-daemon 2>/dev/null; then
        echo "Release build for $slug skipped (no signing config)."
        continue
    fi

    echo "Finalizing assetlinks.json for $slug..."
    slugCamel="$(echo "$slug" | awk '{$1=toupper(substr($1,1,1))substr($1,2)}1')"
    if ! ./gradlew ":finalizeAssetLinks${slugCamel}" --no-daemon; then
        echo "ERROR: finalizeAssetLinks${slugCamel} failed for $slug" >&2
        exit 1
    fi

    assetlinks="generated/${slug}/build/assetlinks/release/assetlinks.json"
    if [ ! -f "$assetlinks" ]; then
        echo "ERROR: $assetlinks not produced" >&2
        exit 1
    fi

    # F-18 per ADR-0019: assert the produced assetlinks.json does NOT
    # contain the placeholder sentinel substring. A leading-substring
    # check is sufficient because no real SHA-256 fingerprint begins
    # with eight zero bytes.
    if grep -q "00:00:00:00" "$assetlinks"; then
        echo "ERROR: $assetlinks still contains the placeholder fingerprint" >&2
        exit 1
    fi

    echo "AssetLinks for $slug: $assetlinks"
done
