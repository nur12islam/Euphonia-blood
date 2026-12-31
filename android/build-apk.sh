#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
tools="$ANDROID_HOME/build-tools/35.0.0"
ndk="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
export PATH="$HOME/.blood/bin:$ndk:$PATH"
: "${JAVA_HOME:?Set JAVA_HOME to your JDK 17 or 21 installation}"
lib="$PWD/build/apk-root/lib/arm64-v8a"
mkdir -p "$lib"
blood --version
blood test
bash tests/run-host.sh
blood build euphonia.main --release --target android-arm64 --emit cdylib \
    --emit-header build/euphonia.h -o "$lib/libeuphonia_core.so"
"$ndk/aarch64-linux-android28-clang" -std=c17 -O2 -Wall -Wextra -shared -fPIC \
    -Ibuild -L"$lib" -Wl,-z,max-page-size=16384 -Wl,-z,defs -Wl,-soname,libeuphonia_jni.so \
    android/host/euphonia_jni.c -leuphonia_core -llog -lm -o "$lib/libeuphonia_jni.so"

gradle -p android testDebugUnitTest assemblePreview "$@"
apk=build/Euphonia-Resonance-0.4.0-arm64.apk
cp android/build/outputs/apk/preview/Resonance-preview.apk "$apk"
"$tools/apksigner" verify --verbose "$apk"
"$tools/zipalign" -c -P 16 4 "$apk"
for so in "$lib"/*.so; do
    unzip -p "$apk" "lib/arm64-v8a/${so##*/}" | cmp - "$so"
    "$ndk/llvm-readelf" -lW "$so" | awk '$1=="LOAD" {seen=1; if ($NF!="0x4000") bad=1} END {exit (!seen || bad)}'
done
sha256sum "$apk"
