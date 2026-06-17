#!/bin/bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"

GRADLE_HOME="${GRADLE_USER_HOME:-/tmp/exampleapp-c/.gradle-home}"
JAVA_HOME="${JAVA_HOME:-$HOME/.local/share/mise/installs/java/temurin-21}"

if [ ! -f "gradlew" ]; then
    echo "ERROR: gradlew not found. Run this from the project root."
    exit 1
fi

GRADLE="./gradlew"

compile_plugin() {
    echo "==> Compiling plugin module..."
    export GRADLE_USER_HOME="$GRADLE_HOME"
    export JAVA_HOME="$JAVA_HOME"
    $GRADLE :plugin:publishToMavenLocal --no-daemon 2>&1
    echo "==> Plugin published to mavenLocal"
}

generate_apps() {
    echo "==> Generating WebView app modules..."
    export GRADLE_USER_HOME="$GRADLE_HOME"
    export JAVA_HOME="$JAVA_HOME"

    APPS_DIR="$SCRIPT_DIR/apps"
    if [ ! -d "$APPS_DIR" ]; then
        echo "WARNING: No apps/ directory found"
        return
    fi

    PLUGIN_CLASSES="$SCRIPT_DIR/plugin/build/classes/kotlin/main"
    if [ ! -d "$PLUGIN_CLASSES" ]; then
        echo "ERROR: Plugin not compiled. Run ./gradlew :plugin:compileKotlin first."
        exit 1
    fi

    for app_dir in "$APPS_DIR"/*/; do
        [ -d "$app_dir" ] || continue
        config_file="${app_dir}config.yaml"
        [ -f "$config_file" ] || continue
        slug="$(basename "$app_dir")"
        echo "  Generating module: $slug"
    done

    $GRADLE :plugin:jar --no-daemon 2>&1
    echo "==> App modules generation ready"
    echo ""
    echo "Run './gradlew generateWebViewApps' to generate the modules, then:"
    echo "  ./gradlew assembleAllWebViewAppsRelease"
    echo "  ./gradlew bundleAllWebViewAppsRelease"
}

compile_plugin
echo ""
echo "Setup complete."
