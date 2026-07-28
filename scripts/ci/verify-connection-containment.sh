#!/bin/sh
# scripts/ci/verify-connection-containment.sh
# Verifies that generated apps do not contain any external-launch or deep-link surfaces.
# This is part of ADR-0006 Connection Containment Audit (Phase 2).

set -e

FAILED=0
ERRORS=""

PROJECT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"

# --- Check that no source code references removed symbols ---
echo "=== Checking runtime source for forbidden symbols ==="
FORBIDDEN_PATTERNS="CustomTabsIntent|CustomTabsService|CustomTabsClient|CustomTabsSession|WebAuthnLoginHandler|openInBrowser|androidx.browser.customtabs\."

for dir in "$PROJECT_ROOT/code/app/src/main/java" "$PROJECT_ROOT/generated"/**/src/main/java; do
    [ -d "$dir" ] || continue
    MATCH=$(rg --no-heading "$FORBIDDEN_PATTERNS" "$dir" 2>/dev/null || true)
    if [ -n "$MATCH" ]; then
        ERRORS="${ERRORS}\nForbidden symbol found in $dir:\n${MATCH}"
        FAILED=1
    fi
done

# --- Check generated manifests for ACTION_VIEW / BROWSABLE / autoVerify on MainActivity ---
echo "=== Checking generated AndroidManifest.xml files ==="
for manifest in "$PROJECT_ROOT"/generated/*/src/main/AndroidManifest.xml; do
    [ -f "$manifest" ] || continue
    APP_NAME=$(basename "$(dirname "$(dirname "$manifest")")")

    if rg -P '(?s)<intent-filter[\s\S]*?android\.intent\.action\.VIEW' "$manifest" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n[$APP_NAME] AndroidManifest contains android.intent.action.VIEW"
        FAILED=1
    fi
    if rg 'android\.intent\.category\.BROWSABLE' "$manifest" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n[$APP_NAME] AndroidManifest contains BROWSABLE category"
        FAILED=1
    fi
    if rg 'autoVerify="true"' "$manifest" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n[$APP_NAME] AndroidManifest contains autoVerify=true"
        FAILED=1
    fi
done

# --- Check that androidx.browser is not in any build file or version catalog ---
echo "=== Checking dependency files for androidx.browser ==="
if rg 'androidx\.browser' "$PROJECT_ROOT/gradle/libs.versions.toml" >/dev/null 2>&1; then
    ERRORS="${ERRORS}\nlibs.versions.toml still references androidx.browser"
    FAILED=1
fi

for buildfile in \
    "$PROJECT_ROOT/code/app/build.gradle.kts" \
    "$PROJECT_ROOT/settings.gradle.kts"; do
    [ -f "$buildfile" ] || continue
    if rg 'androidx\.browser' "$buildfile" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n$buildfile still references androidx.browser"
        FAILED=1
    fi
done

for buildfile in "$PROJECT_ROOT"/generated/*/build.gradle.kts; do
    [ -f "$buildfile" ] || continue
    APP_NAME=$(basename "$(dirname "$buildfile")")
    if rg 'androidx\.browser' "$buildfile" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n[$APP_NAME] build.gradle.kts still references androidx.browser"
        FAILED=1
    fi
done

# --- F-33: verify MainActivity attaches both hardened clients to the WebView ---
echo "=== Checking MainActivity WebView client wiring (F-33) ==="
MAIN_ACTIVITY="$PROJECT_ROOT/code/app/src/main/java/app/webview/runtime/MainActivity.kt"
if [ -f "$MAIN_ACTIVITY" ]; then
    if ! rg 'webView(\.webViewClient)?\s*=\s*webViewClient' "$MAIN_ACTIVITY" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\nMainActivity missing 'webView.webViewClient = webViewClient' — navigation policy bypassed (F-33)"
        FAILED=1
    fi
    if ! rg 'webView(\.webChromeClient)?\s*=\s*webChromeClient' "$MAIN_ACTIVITY" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\nMainActivity missing 'webView.webChromeClient = webChromeClient' — permission/window policy bypassed (F-33)"
        FAILED=1
    fi
fi

# --- F-27: Check production manifests for test-only permissions ---
echo "=== Checking production manifests for test-only permissions (F-27) ==="
for manifest in \
    "$PROJECT_ROOT/code/app/src/main/AndroidManifest.xml" \
    "$PROJECT_ROOT"/generated/*/src/main/AndroidManifest.xml; do
    [ -f "$manifest" ] || continue
    APP_NAME=$(basename "$(dirname "$(dirname "$manifest")")")
    if rg 'QUERY_ALL_PACKAGES' "$manifest" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n[$APP_NAME] Production manifest contains QUERY_ALL_PACKAGES (test-only permission leaked)"
        FAILED=1
    fi
    if rg 'permission\.DUMP' "$manifest" >/dev/null 2>&1; then
        ERRORS="${ERRORS}\n[$APP_NAME] Production manifest contains DUMP permission (test-only permission leaked)"
        FAILED=1
    fi
done

# --- Summary ---
echo ""
if [ "$FAILED" -eq 0 ]; then
    echo "Connection containment verification PASSED."
    exit 0
else
    printf "\n=== VERIFICATION FAILED ===\n${ERRORS}\n" >&2
    echo "" >&2
    echo "See ADR-0006 for remediation guidance." >&2
    exit 1
fi
