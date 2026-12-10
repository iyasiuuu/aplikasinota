#!/usr/bin/env bash
set -euo pipefail

project="$(cd "$(dirname "$0")/.." && pwd)"
source "$project/android/version.env"
sdk="${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
tools="$sdk/build-tools/35.0.0"
platform="$sdk/platforms/android-35/android.jar"
build="$(mktemp -d)"
trap 'rm -rf "$build"' EXIT

mkdir -p "$build/res/drawable-nodpi" "$build/assets/site" "$build/generated" "$build/classes" "$build/dex"
cp -R "$project/android/res/." "$build/res/"
cp "$project/icon-512.png" "$build/res/drawable-nodpi/nota_logo.png"
for file in index.html style.css app.js qr.js app.webmanifest icon-192.png icon-512.png; do
    cp "$project/$file" "$build/assets/site/$file"
done

"$tools/aapt2" compile --dir "$build/res" -o "$build/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest "$project/android/AndroidManifest.xml" \
    --java "$build/generated" --min-sdk-version 26 --target-sdk-version 35 \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
    -A "$build/assets" -o "$build/unsigned.apk" "$build/resources.zip"
mapfile -t sources < <(find "$project/android/src" "$build/generated" -name '*.java' -type f | sort)
javac --release 8 -encoding UTF-8 -classpath "$platform" -d "$build/classes" "${sources[@]}"
jar cf "$build/classes.jar" -C "$build/classes" .
"$tools/d8" --release --min-api 26 --lib "$platform" --output "$build/dex" "$build/classes.jar"
zip -q -j "$build/unsigned.apk" "$build/dex/classes.dex"

output="${1:?Usage: bash android/build.sh output.apk}"
"$tools/zipalign" -f -p 4 "$build/unsigned.apk" "$output"

if [[ $# -ge 2 ]]; then
    mkdir -p "$build/test-classes" "$build/test-dex"
    "$tools/aapt2" link -I "$platform" --manifest "$project/android/test/AndroidManifest.xml" \
        --min-sdk-version 26 --target-sdk-version 35 -o "$build/test.apk"
    mapfile -t tests < <(find "$project/android/test" -name '*.java' -type f | sort)
    javac --release 8 -encoding UTF-8 -classpath "$platform:$build/classes" -d "$build/test-classes" "${tests[@]}"
    jar cf "$build/test.jar" -C "$build/test-classes" .
    "$tools/d8" --min-api 26 --lib "$platform" --classpath "$build/classes.jar" --output "$build/test-dex" "$build/test.jar"
    zip -q -j "$build/test.apk" "$build/test-dex/classes.dex"
    "$tools/zipalign" -f -p 4 "$build/test.apk" "$2"
fi
