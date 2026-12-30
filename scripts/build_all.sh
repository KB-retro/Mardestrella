#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -n 1)}"
BUILD_TOOLS="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1)"
ANDROID_JAR="$(ls -d "$SDK"/platforms/android-* 2>/dev/null | sort -V | tail -n 1)/android.jar"

echo "==> NDK:         $NDK"
echo "==> Build-Tools: $BUILD_TOOLS"
echo "==> android.jar: $ANDROID_JAR"

mkdir -p "$REPO_ROOT/build"

# 1. Build native arm64-v8a library
echo "==> [1/2] Building libmardestrella.so..."
cmake -S "$REPO_ROOT/native" -B "$REPO_ROOT/build/native" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DCMAKE_BUILD_TYPE=Release
cmake --build "$REPO_ROOT/build/native"
cp "$REPO_ROOT/build/native/libmardestrella.so" "$REPO_ROOT/build/libmardestrella.so"
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$REPO_ROOT/build/libmardestrella.so"

# 2. Build launcher classes5.dex
echo "==> [2/2] Building classes5.dex..."
rm -rf "$REPO_ROOT/build/classes"
mkdir -p "$REPO_ROOT/build/classes"
javac --release 11 -classpath "$ANDROID_JAR" -d "$REPO_ROOT/build/classes" \
  "$REPO_ROOT"/launcher/stubs/com/unity3d/player/*.java \
  "$REPO_ROOT"/launcher/java/es/kbretro/mardestrella/*.java
"$BUILD_TOOLS/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$REPO_ROOT/build" \
  "$REPO_ROOT"/build/classes/es/kbretro/mardestrella/*.class
mv "$REPO_ROOT/build/classes.dex" "$REPO_ROOT/build/classes5.dex"

echo "==> Build complete:"
ls -lh "$REPO_ROOT/build/libmardestrella.so" "$REPO_ROOT/build/classes5.dex"
