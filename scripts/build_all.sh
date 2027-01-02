#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* 2>/dev/null | sort -V | tail -n 1)}"
BUILD_TOOLS="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1)"
ANDROID_JAR="$(ls -d "$SDK"/platforms/android-* 2>/dev/null | sort -V | tail -n 1)/android.jar"
APKSIGNER_JAR="$BUILD_TOOLS/lib/apksigner.jar"

echo "==> NDK:         $NDK"
echo "==> Build-Tools: $BUILD_TOOLS"
echo "==> android.jar: $ANDROID_JAR"

mkdir -p "$REPO_ROOT/build"

# 1. Build native arm64-v8a library
echo "==> [1/3] Building libmardestrella.so..."
cmake -S "$REPO_ROOT/native" -B "$REPO_ROOT/build/native" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 \
  -DCMAKE_BUILD_TYPE=Release
cmake --build "$REPO_ROOT/build/native"
cp "$REPO_ROOT/build/native/libmardestrella.so" "$REPO_ROOT/build/libmardestrella.so"
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded "$REPO_ROOT/build/libmardestrella.so"

# 2. Build launcher classes5.dex
echo "==> [2/3] Building classes5.dex..."
rm -rf "$REPO_ROOT/build/classes"
mkdir -p "$REPO_ROOT/build/classes"
javac --release 11 -classpath "$ANDROID_JAR" -d "$REPO_ROOT/build/classes" \
  "$REPO_ROOT"/launcher/stubs/com/unity3d/player/*.java \
  "$REPO_ROOT"/launcher/java/es/kbretro/mardestrella/*.java
"$BUILD_TOOLS/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$REPO_ROOT/build" \
  "$REPO_ROOT"/build/classes/es/kbretro/mardestrella/*.class
mv "$REPO_ROOT/build/classes.dex" "$REPO_ROOT/build/classes5.dex"

# 3. Build standalone Mardestrella-Patcher-v1.0.39.apk
echo "==> [3/3] Building Mardestrella-Patcher-v1.0.39.apk..."
PWORK="$REPO_ROOT/build/patcher"
rm -rf "$PWORK"
mkdir -p "$PWORK/res_flat" "$PWORK/classes" "$PWORK/apksig_classes" "$PWORK/apk_root/assets/payload/mardestrella"

# Extract ONLY com/android/apksig/** from apksigner.jar (no desktop CLI)
(cd "$PWORK/apksig_classes" && jar xf "$APKSIGNER_JAR" com/android/apksig)
find "$PWORK/apksig_classes/com/android/apksig" -type f -name '*.class' > "$PWORK/apksig.list"

# Compile patcher Java sources
javac --release 11 -classpath "$ANDROID_JAR:$APKSIGNER_JAR" -d "$PWORK/classes" \
  "$REPO_ROOT"/patcher/java/es/kbretro/mardestrella/patcher/*.java

# Dex patcher + apksig classes together
mkdir -p "$PWORK/dex"
find "$PWORK/classes" -type f -name '*.class' > "$PWORK/patcher.list"
"$BUILD_TOOLS/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$PWORK/dex" \
  $(cat "$PWORK/patcher.list") $(cat "$PWORK/apksig.list")

# Compile & link resources + AndroidManifest.xml with aapt2
"$BUILD_TOOLS/aapt2" compile --dir "$REPO_ROOT/patcher/res" -o "$PWORK/res_compiled.zip"
"$BUILD_TOOLS/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$REPO_ROOT/patcher/AndroidManifest.xml" \
  -o "$PWORK/base.apk" \
  "$PWORK/res_compiled.zip"

# Stage payload into base APK via Python (deterministic, stored uncompressed for assets/payload)
cp "$PWORK/dex/classes.dex" "$PWORK/apk_root/classes.dex"
cp "$REPO_ROOT/build/libmardestrella.so" "$PWORK/apk_root/assets/payload/libmardestrella.so"
cp "$REPO_ROOT/build/classes5.dex" "$PWORK/apk_root/assets/payload/classes5.dex"
cp "$REPO_ROOT/patcher/keystore/mardestrella_sign.p12" "$PWORK/apk_root/assets/payload/mardestrella_sign.p12"
cp "$REPO_ROOT/patcher/assets/payload/packed_codebooks_aoTuV_603.bin" "$PWORK/apk_root/assets/payload/packed_codebooks_aoTuV_603.bin"
cp "$REPO_ROOT"/launcher/assets/mardestrella/* "$PWORK/apk_root/assets/payload/mardestrella/"

python3 - "$PWORK/base.apk" "$PWORK/apk_root" "$PWORK/unsigned.apk" << 'PY'
import os, sys, zipfile
base_apk, root, out_apk = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(base_apk, "r") as zin, zipfile.ZipFile(out_apk, "w") as zout:
    for info in zin.infolist():
        data = zin.read(info.filename)
        zout.writestr(info, data)
    for dirpath, _, filenames in os.walk(root):
        for fn in sorted(filenames):
            fp = os.path.join(dirpath, fn)
            arc = os.path.relpath(fp, root).replace(os.sep, "/")
            is_uncomp = arc.endswith((".mp4", ".jpg", ".jpeg", ".png"))
            ctype = zipfile.ZIP_STORED if is_uncomp else zipfile.ZIP_DEFLATED
            zi = zipfile.ZipInfo(arc, (2026, 12, 30, 0, 0, 0))
            zi.compress_type = ctype
            with open(fp, "rb") as f:
                zout.writestr(zi, f.read())
PY

"$BUILD_TOOLS/zipalign" -f 4 "$PWORK/unsigned.apk" "$PWORK/aligned.apk"
"$BUILD_TOOLS/apksigner" sign \
  --ks "$REPO_ROOT/patcher/keystore/mardestrella_sign.p12" \
  --ks-pass pass:mardestrella \
  --ks-key-alias mardestrella \
  --key-pass pass:mardestrella \
  --out "$REPO_ROOT/build/Mardestrella-Patcher-v1.0.39.apk" \
  "$PWORK/aligned.apk"

echo "==> Build complete:"
ls -lh "$REPO_ROOT/build/libmardestrella.so" "$REPO_ROOT/build/classes5.dex" "$REPO_ROOT/build/Mardestrella-Patcher-v1.0.39.apk"
