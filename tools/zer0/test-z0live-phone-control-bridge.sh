#!/usr/bin/env bash
# Unified phone catalog (Lawnchair native tools + z0-phone-controls bridge).
# Runs the JVM test against the compiled production classes.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
work="$(mktemp -d)"
trap 'rm -r "$work"' EXIT
cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
sdk="${ANDROID_HOME:-${ANDROID_SDK:-$HOME/Library/Android/sdk}}"
android="$(ls "$sdk"/platforms/*/android.jar 2>/dev/null | sort | tail -1)"
json="${XDG_CACHE_HOME:-$HOME/.cache}/lawnchair-z0live-protocol/json-20240303.jar"
stdlib="$(find "$cache/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-[0-9]*.jar' ! -name '*-sources.jar' 2>/dev/null | sort -V | tail -1)"
[ -f "$android" ] && [ -f "$json" ] || { echo "need android.jar (ANDROID_HOME) and $json (run test-z0live-protocol.sh once)" >&2; exit 2; }
# Production classes from `./gradlew :z0live-app:assembleDebug`.
app="$root/z0live/app/build/intermediates"
kt="$app/built_in_kotlinc/debug/compileDebugKotlin/classes"
jv="$app/javac/debug/compileDebugJavaWithJavac/classes"
core="$(ls "$root"/z0live/core/build/intermediates/compile_library_classes_jar/debug/*/classes.jar 2>/dev/null | tail -1)"
[ -f "$kt/app/lawnchair/zer0/voice/z0live/Z0PhoneControlBridge.class" ] && [ -n "$core" ] \
    || { echo "run ./gradlew :z0live-app:assembleDebug first" >&2; exit 2; }
cp="$json:$work:$kt:$jv:$core:$android:$stdlib"
javac -cp "$cp" -d "$work" "$root/tools/zer0/Z0PhoneControlBridgeTest.java"
java -cp "$cp" Z0PhoneControlBridgeTest
