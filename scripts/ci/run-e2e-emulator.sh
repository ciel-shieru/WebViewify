#!/usr/bin/env bash
# Own one cold-booted emulator for the isolation and instrumentation checks.
set -euo pipefail
: "${ANDROID_HOME:?Android SDK is required}"
: "${RUNNER_TEMP:?Runner temporary directory is required}"
sdkmanager="$ANDROID_HOME/cmdline-tools/22.0/bin/sdkmanager"
avdmanager="$ANDROID_HOME/cmdline-tools/22.0/bin/avdmanager"
emulator="$ANDROID_HOME/emulator/emulator"
adb="$ANDROID_HOME/platform-tools/adb"
export EMULATOR_PORT=5554
export ANDROID_SERIAL="emulator-$EMULATOR_PORT"
workdir=$(mktemp -d "$RUNNER_TEMP/webviewify-avd.XXXXXXXX")
export ANDROID_AVD_HOME="$workdir/avd"
mkdir -p "$ANDROID_AVD_HOME"
pid=''
cleanup() {
    status=$?
    trap - EXIT
    if (( status != 0 )) && [[ -n $pid ]]; then
        echo 'Recent emulator crash buffer:' >&2
        timeout -k 2 10 "$adb" -s "$ANDROID_SERIAL" logcat -b crash -d -t 100 2>&1 | tail -c 16384 >&2 || true
    fi
    if [[ -n $pid ]]; then
        kill -TERM "$pid" 2>/dev/null || true
        for ((i = 0; i < 5; i++)); do
            kill -0 "$pid" 2>/dev/null || break
            sleep 1
        done
        if kill -0 "$pid" 2>/dev/null; then
            kill -KILL "$pid" 2>/dev/null || true
            for ((i = 0; i < 5; i++)); do
                kill -0 "$pid" 2>/dev/null || break
                sleep 1
            done
        fi
        if ! kill -0 "$pid" 2>/dev/null; then
            wait "$pid" 2>/dev/null || true
        else
            echo 'Emulator process did not exit after SIGKILL.' >&2
        fi
    fi
    if (( status != 0 )) && [[ -f $workdir/emulator.log ]]; then
        echo 'Emulator log:' >&2
        cat "$workdir/emulator.log" >&2
    fi
    rm -rf "$workdir"
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

"$sdkmanager" 'emulator' 'system-images;android-37.0;google_apis;x86_64'
# Gradle's connected tests discover devices independently of ANDROID_SERIAL.
timeout -k 2 10 "$adb" start-server
inventory=$(timeout -k 2 10 "$adb" devices)
if [[ -n $(awk 'NR > 1 && NF {print}' <<< "$inventory") ]]; then
    echo 'Expected no existing adb devices before starting the managed emulator.' >&2
    exit 1
fi
printf 'no\n' | "$avdmanager" create avd --name webviewify-ci --package 'system-images;android-37.0;google_apis;x86_64' --abi google_apis/x86_64
if ! grep -Fx 'target=android-37.0' "$ANDROID_AVD_HOME/webviewify-ci.ini"; then
    echo 'AVD target is not android-37.0.' >&2
    exit 1
fi
cat >> "$ANDROID_AVD_HOME/webviewify-ci.avd/config.ini" <<'CONFIG'
hw.ramSize=4096
vm.heapSize=512
CONFIG
"$emulator" -avd webviewify-ci -port "$EMULATOR_PORT" -accel on -gpu swiftshader_indirect -partition-size 4096 -no-window -no-audio -no-snapshot -no-boot-anim >"$workdir/emulator.log" 2>&1 &
pid=$!
deadline=$((SECONDS + 600))
ready=false
boot_reported=false
package_reported=false
last_stage='ADB/Android boot'
last_error=''
echo 'Waiting for ADB and Android boot.'
while (( SECONDS < deadline )); do
    if ! kill -0 "$pid" 2>/dev/null; then
        echo "Emulator exited before readiness; last stage: $last_stage. $last_error" >&2
        wait "$pid" || true
        exit 1
    fi
    last_stage='ADB/Android boot'
    if boot=$(timeout -k 2 10 "$adb" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>"$workdir/probe-error"); then
        boot=${boot//$'\r'/}
        if [[ $boot == 1 ]]; then
            if [[ $boot_reported == false ]]; then
                echo 'Android boot completed; waiting for package manager.'
                boot_reported=true
            fi
            last_stage='package manager'
            if timeout -k 2 10 "$adb" -s "$ANDROID_SERIAL" shell pm path --user current android >"$workdir/probe-error" 2>&1 &&
               grep -q '^package:' "$workdir/probe-error"; then
                if [[ $package_reported == false ]]; then
                    echo 'Package manager ready; waiting for input service.'
                    package_reported=true
                fi
                last_stage='input service'
                if timeout -k 2 10 "$adb" -s "$ANDROID_SERIAL" shell input keyevent 82 >"$workdir/probe-error" 2>&1; then
                    echo 'Input service ready.'
                    ready=true
                    break
                fi
            fi
        else
            printf 'sys.boot_completed=%s\n' "$boot" >"$workdir/probe-error"
        fi
    fi
    last_error=$(tail -c 500 "$workdir/probe-error" | tr '\n\r' '  ')
    sleep 5
done
if [[ $ready != true ]]; then
    echo "Emulator did not become ready within 600 seconds; last stage: $last_stage. $last_error" >&2
    exit 1
fi
inventory=$(timeout -k 2 10 "$adb" devices)
if [[ $(awk 'NR > 1 && NF {print $1}' <<< "$inventory") != "$ANDROID_SERIAL" ]]; then
    echo 'Expected only the managed emulator before running tests.' >&2
    exit 1
fi
if ! timeout -k 2 10 "$adb" -s "$ANDROID_SERIAL" shell df -h /data; then
    echo 'Could not inspect emulator data partition before installs.' >&2
    exit 1
fi
bash scripts/ci/verify-synthetic-isolation.sh --prebuilt
if ! package_path=$(timeout -k 2 10 "$adb" -s "$ANDROID_SERIAL" shell pm path --user current android) ||
   ! grep -q '^package:' <<< "$package_path"; then
    echo 'Package manager current-user check failed before connected tests.' >&2
    exit 1
fi
bash scripts/ci/test-e2e.sh
