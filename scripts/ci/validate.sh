#!/usr/bin/env bash
set -euo pipefail
echo "Validating WebView app configs..."
./gradlew validateWebViewAppConfigs --no-daemon || exit 1
echo "All configs valid."
