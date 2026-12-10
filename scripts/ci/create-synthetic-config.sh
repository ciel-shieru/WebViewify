#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ ! -e apps && ! -e generated ]] || { echo 'Synthetic CI requires an empty app inventory' >&2; exit 1; }
mkdir -p apps/fixture
cat > apps/fixture/config.yaml <<'YAML'
app:
  name: Fixture
  applicationId: app.webview.fixture
  versionName: '1.0'
  versionCode: 1
site:
  startUrl: https://example.com/
  allowedOrigins:
    - https://example.com
YAML
mkdir -p apps/fixture-passkey
cat > apps/fixture-passkey/config.yaml <<'YAML'
app:
  name: Fixture Passkey
  applicationId: app.webview.fixturepasskey
  versionName: '1.0'
  versionCode: 1
site:
  startUrl: https://example.com/
  allowedOrigins:
    - https://example.com
passkeys:
  enabled: true
  relyingPartyId: example.com
YAML
