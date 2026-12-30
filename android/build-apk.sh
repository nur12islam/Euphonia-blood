#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build"
ANDROID_DIR="$ROOT/android"

ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
BUILD_TOOLS="$ANDROID_HOME/build-tools/35.0.0"
PLATFORM_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
NDK_BIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
CC="$NDK_BIN/aarch64-linux-android28-clang"

if ! command -v blood >/dev/null 2>&1; then
    export PATH="$HOME/.blood/bin:$PATH"
fi

echo "==> [1/6] Cleaning build directory"
rm -rf "$BUILD"
mkdir -p "$BUILD/res-compiled" "$BUILD/apk-root/lib/arm64-v8a"

echo "==> [2/6] Building Blood android-arm64 cdylib (libeuphonia_core.so)"
(
    cd "$ROOT"
    ANDROID_HOME="$ANDROID_HOME" ANDROID_NDK_HOME="$ANDROID_NDK_HOME" \
        blood build euphonia.main \
        --target android-arm64 \
        --emit cdylib \
        --emit-header "$BUILD/euphonia.h" \
        -o "$BUILD/apk-root/lib/arm64-v8a/libeuphonia_core.so"
)

echo "==> [3/6] Compiling ANativeActivity host (libeuphonia.so, 16 KB page-aligned)"
"$CC" -std=c17 -O2 -Wall -Wextra -shared -fPIC \
    -I"$BUILD" \
    -L"$BUILD/apk-root/lib/arm64-v8a" \
    -Wl,-z,max-page-size=16384 \
    -Wl,-soname,libeuphonia.so \
    "$ANDROID_DIR/host/euphonia_activity.c" \
    -leuphonia_core -landroid -llog -lm \
    -o "$BUILD/apk-root/lib/arm64-v8a/libeuphonia.so"

echo "==> [4/6] Compiling Android resources & manifest with aapt2"
"$BUILD_TOOLS/aapt2" compile --dir "$ANDROID_DIR/res" -o "$BUILD/res-compiled.zip"
"$BUILD_TOOLS/aapt2" link \
    -o "$BUILD/unaligned.apk" \
    -I "$PLATFORM_JAR" \
    --manifest "$ANDROID_DIR/AndroidManifest.xml" \
    "$BUILD/res-compiled.zip" \
    --auto-add-overlay

echo "==> [5/6] Packaging native libraries (uncompressed, 16 KB page-aligned)"
cp "$BUILD/unaligned.apk" "$BUILD/with-libs.apk"
(
    cd "$BUILD/apk-root"
    zip -0 -r "$BUILD/with-libs.apk" lib/arm64-v8a/
)
"$BUILD_TOOLS/zipalign" -f -P 16 4 "$BUILD/with-libs.apk" "$BUILD/aligned.apk"

echo "==> [6/6] Signing & verifying APK"
KEYSTORE="$BUILD/debug.keystore"
if [[ ! -f "$KEYSTORE" ]]; then
    keytool -genkeypair -v \
        -keystore "$KEYSTORE" \
        -storepass android \
        -keypass android \
        -alias euphonia-blood \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Euphonia Blood,O=nur12islam,C=IN" >/dev/null 2>&1
fi

OUT_APK="$BUILD/Euphonia-blood-arm64.apk"
"$BUILD_TOOLS/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-pass pass:android \
    --key-pass pass:android \
    --ks-key-alias euphonia-blood \
    --out "$OUT_APK" \
    "$BUILD/aligned.apk"

"$BUILD_TOOLS/apksigner" verify --verbose "$OUT_APK"
echo ""
ls -lh "$OUT_APK"
sha256sum "$OUT_APK"
