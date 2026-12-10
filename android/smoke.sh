#!/usr/bin/env bash
set -euo pipefail

sdk="${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
adb="$sdk/platform-tools/adb"
app="${1:?Pass the signed app APK}"
test_apk="${2:?Pass the signed instrumentation APK}"
target='system-images;android-34;google_apis;x86_64'
sdkmanager="$(find "$sdk/cmdline-tools" -name sdkmanager -type f | sort -V | tail -n 1)"
if [[ ! -x "$sdkmanager" ]]; then
    echo 'Android SDK command-line tools are unavailable.'
    exit 1
fi

"$sdkmanager" --sdk_root="$sdk" "$target"
export ANDROID_USER_HOME="$RUNNER_TEMP/nota-android-user"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$(dirname "$sdkmanager")/avdmanager" create avd --name nota-smoke --package "$target" \
    --path "$ANDROID_AVD_HOME/nota-smoke.avd" --force
ls "$ANDROID_AVD_HOME"
"$sdk/emulator/emulator" -list-avds
"$sdk/emulator/emulator" -avd nota-smoke -no-window -no-audio -no-snapshot -no-boot-anim \
    -gpu swiftshader_indirect > "$RUNNER_TEMP/nota-emulator.log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
for ((attempt=0; attempt<90; attempt++)); do
    if [[ "$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; then
        break
    fi
    if ! kill -0 "$pid" 2>/dev/null; then
        cat "$RUNNER_TEMP/nota-emulator.log"
        exit 1
    fi
    sleep 2
done
"$adb" shell input keyevent 82
"$adb" install "$app"
"$adb" install "$test_apk"
"$adb" shell am instrument -w -r id.iyasiuuu.notalunas.test/id.iyasiuuu.notalunas.ReceiptSmoke | tee "$RUNNER_TEMP/nota-smoke.log"
if ! grep -q NOTA_SMOKE_OK "$RUNNER_TEMP/nota-smoke.log"; then
    "$adb" logcat -d -s NotaSmoke:E AndroidRuntime:E chromium:E | tail -n 80
    exit 1
fi
