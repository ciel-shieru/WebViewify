#!/usr/bin/env bash
set -euo pipefail
echo "Running unit tests..."
./gradlew test --no-daemon || exit 1
echo "Unit tests passed."
