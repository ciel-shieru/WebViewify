#!/usr/bin/env bash
set -euo pipefail

SLUG="${1:?Usage: .ci/build.sh <app-slug> [slug2...]}"

# Setup plugin
./gradlew webviewifySetup --no-daemon || { echo "Plugin setup failed"; exit 1; }
echo "Plugin compiled."

# Validate config
./gradlew validateWebViewAppConfigs --no-daemon || { echo "Config validation failed"; exit 1; }
echo "Configs validated."

# Generate app modules
./gradlew generateWebViewApps --no-daemon || { echo "App generation failed"; exit 1; }
echo "App modules generated."

# Build debug APKs
for slug in $SLUG; do
    echo "Building debug APK for: $slug"
    ./gradlew ":generated:${slug}:assembleDebug" --no-daemon || {
        echo "Failed to build $slug"
        exit 1
    }
done

# Show artifacts
echo "Built artifacts:"
for slug in $SLUG; do
    find "generated/$slug/build/outputs/apk/" -name "*.apk" | while read -r apk; do
        echo "  $apk ($(du -h "$apk" | cut -f1))"
    done
done
echo "Build complete."