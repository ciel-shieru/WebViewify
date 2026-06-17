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