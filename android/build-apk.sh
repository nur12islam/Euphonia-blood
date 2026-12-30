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

echo "==> [1/7] Cleaning build directory & running Blood unit tests"
rm -rf "$BUILD"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/apk-root/lib/arm64-v8a"
(cd "$ROOT" && blood test)

echo "==> [2/7] Building Blood android-arm64 cdylib (libeuphonia_core.so)"
(
    cd "$ROOT"
    ANDROID_HOME="$ANDROID_HOME" ANDROID_NDK_HOME="$ANDROID_NDK_HOME" \
        blood build euphonia.main \
        --target android-arm64 \
        --emit cdylib \
        --emit-header "$BUILD/euphonia.h" \
        -o "$BUILD/apk-root/lib/arm64-v8a/libeuphonia_core.so"
)

echo "==> [3/7] Compiling JNI bridge (libeuphonia_jni.so, 16 KB page-aligned)"
"$CC" -std=c17 -O2 -Wall -Wextra -shared -fPIC \
    -I"$BUILD" \
    -L"$BUILD/apk-root/lib/arm64-v8a" \
    -Wl,-z,max-page-size=16384 \
    -Wl,-soname,libeuphonia_jni.so \
    "$ANDROID_DIR/host/euphonia_jni.c" \
    -leuphonia_core -llog -lm \
    -o "$BUILD/apk-root/lib/arm64-v8a/libeuphonia_jni.so"

echo "==> [4/7] Compiling Java sources with javac"
javac -source 11 -target 11 -Xlint:-options \
    -classpath "$PLATFORM_JAR" \
    -d "$BUILD/classes" \
    "$ANDROID_DIR/java/com/euphonia/blood/"*.java

echo "==> [5/7] Dexing bytecode with d8"
"$BUILD_TOOLS/d8" --lib "$PLATFORM_JAR" --min-api 28 --output "$BUILD/dex" \
    $(find "$BUILD/classes" -name '*.class')

echo "==> [6/7] Packaging resources, classes.dex, and 16 KB-aligned native libraries"
"$BUILD_TOOLS/aapt2" compile --dir "$ANDROID_DIR/res" -o "$BUILD/res-compiled.zip"
"$BUILD_TOOLS/aapt2" link \
    -o "$BUILD/unaligned.apk" \
    -I "$PLATFORM_JAR" \
    --manifest "$ANDROID_DIR/AndroidManifest.xml" \
    "$BUILD/res-compiled.zip" \
    --auto-add-overlay

cp "$BUILD/unaligned.apk" "$BUILD/with-payload.apk"
(cd "$BUILD/dex" && zip -u "$BUILD/with-payload.apk" classes.dex)
(cd "$BUILD/apk-root" && zip -0 -r "$BUILD/with-payload.apk" lib/arm64-v8a/)
"$BUILD_TOOLS/zipalign" -f -P 16 4 "$BUILD/with-payload.apk" "$BUILD/aligned.apk"

echo "==> [7/7] Signing & verifying APK"
KEYSTORE="$BUILD/debug.keystore"
keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass android \
    -keypass android \
    -alias euphonia-blood \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Euphonia Blood,O=nur12islam,C=IN" >/dev/null 2>&1

OUT_APK="$BUILD/Euphonia-blood-arm64.apk"
"$BUILD_TOOLS/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-pass pass:android \
    --key-pass pass:android \
    --ks-key-alias euphonia-blood \
    --out "$OUT_APK" \
    "$BUILD/aligned.apk"

"$BUILD_TOOLS/apksigner" verify --verbose "$OUT_APK"
"$BUILD_TOOLS/zipalign" -c -P 16 4 "$OUT_APK" && echo "zipalign 16KB OK"
echo ""
ls -lh "$OUT_APK"
sha256sum "$OUT_APK"
