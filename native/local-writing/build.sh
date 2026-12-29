#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
WORK="${LOCAL_WRITING_WORK:-$HOME/.cache/frost-local-writing}"
PIN=a7a98e0fffed794396b3fbad4dcdbbc184963645
SRC="$WORK/llama.cpp"
mkdir -p "$WORK"
if [ ! -d "$SRC/.git" ]; then
    git clone --depth 1 --branch b6500 https://github.com/ggml-org/llama.cpp.git "$SRC"
fi
test "$(git -C "$SRC" rev-parse HEAD)" = "$PIN"
NDK="${ANDROID_NDK_HOME:-${ANDROID_HOME:-}/ndk/28.0.13004108}"
test -f "$NDK/build/cmake/android.toolchain.cmake"
cmake -S "$HERE" -B "$WORK/build-arm64" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release -DLLAMA_SRC="$SRC" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static
cmake --build "$WORK/build-arm64" --target frost_local_writing --parallel "${LOCAL_AI_JOBS:-4}"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT"
cp "$WORK/build-arm64/libfrost_local_writing.so" "$OUT/"
