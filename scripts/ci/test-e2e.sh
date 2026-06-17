#!/usr/bin/env bash
set -euo pipefail
echo "Running E2E instrumentation tests..."
./gradlew connectedAndroidTest --no-daemon || exit 1
echo "E2E tests passed."
