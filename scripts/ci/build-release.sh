#!/usr/bin/env bash
set -euo pipefail
echo "Building release artifacts..."
./gradlew assembleAllWebViewAppsRelease --no-daemon || exit 1
echo "Release build complete."
