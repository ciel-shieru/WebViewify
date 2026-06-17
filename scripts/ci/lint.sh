#!/usr/bin/env bash
set -euo pipefail
echo "Running Android Lint..."
./gradlew lint --no-daemon || exit 1
echo "Lint passed."
