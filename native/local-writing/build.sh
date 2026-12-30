#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
WORK="${LOCAL_WRITING_WORK:-$HOME/.cache/frost-local-writing}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
NDK_VERSION=28.0.13004108
CMAKE_VERSION=3.22.1
NDK="${ANDROID_NDK_HOME:-$SDK/ndk/$NDK_VERSION}"
CMAKE=cmake
NINJA=ninja

# Hosted runners may expose the SDK to Gradle but not put sdkmanager on PATH.
# Resolve the absolute command-line-tools path and use a consistent SDK root.
if [ "${1:-}" = "--install-sdk" ]; then
    NDK="$SDK/ndk/$NDK_VERSION"
    SDK_CMAKE="$SDK/cmake/$CMAKE_VERSION/bin"
    packages=()
    [ -f "$NDK/build/cmake/android.toolchain.cmake" ] || packages+=("ndk;$NDK_VERSION")
    [ -x "$SDK_CMAKE/cmake" ] && [ -x "$SDK_CMAKE/ninja" ] || packages+=("cmake;$CMAKE_VERSION")
    if [ "${#packages[@]}" -ne 0 ]; then
        SDKMANAGER="$SDK/cmdline-tools/latest/bin/sdkmanager"
        if [ ! -x "$SDKMANAGER" ]; then
            for candidate in "$SDK"/cmdline-tools/*/bin/sdkmanager "$SDK"/tools/bin/sdkmanager; do
                if [ -x "$candidate" ]; then
                    SDKMANAGER="$candidate"
                    break
                fi
            done
        fi
        if [ ! -x "$SDKMANAGER" ]; then
            SDKMANAGER="$(command -v sdkmanager || true)"
        fi
        if [ -z "$SDKMANAGER" ] || [ ! -x "$SDKMANAGER" ]; then
            echo "Android SDK command-line tools not found under $SDK" >&2
            exit 1
        fi
        "$SDKMANAGER" --sdk_root="$SDK" "${packages[@]}"
    fi
    CMAKE="$SDK_CMAKE/cmake"
    NINJA="$SDK_CMAKE/ninja"
fi

if [ ! -f "$NDK/build/cmake/android.toolchain.cmake" ]; then
    echo "Android NDK $NDK_VERSION not found at $NDK" >&2
    exit 1
fi
command -v "$CMAKE" >/dev/null
command -v "$NINJA" >/dev/null
echo "Using NDK: $NDK"
"$CMAKE" --version
"$NINJA" --version
PIN=a7a98e0fffed794396b3fbad4dcdbbc184963645
SRC="$WORK/llama.cpp"
mkdir -p "$WORK"
if [ ! -d "$SRC/.git" ]; then
    git clone --depth 1 --branch b6500 https://github.com/ggml-org/llama.cpp.git "$SRC"
fi
test "$(git -C "$SRC" rev-parse HEAD)" = "$PIN"
"$CMAKE" -S "$HERE" -B "$WORK/build-arm64" -G Ninja -DCMAKE_MAKE_PROGRAM="$(command -v "$NINJA")" \
    -DCMAKE_BUILD_TYPE=Release -DLLAMA_SRC="$SRC" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static
"$CMAKE" --build "$WORK/build-arm64" --target frost_local_writing --parallel "${LOCAL_AI_JOBS:-4}"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUT"
cp "$WORK/build-arm64/libfrost_local_writing.so" "$OUT/"

# Independent static ggml copy: never export its symbols into the IME process.
VOICE_SRC="$WORK/whisper-4979e04"
if [ ! -d "$VOICE_SRC/.git" ]; then
    git clone --depth 1 --branch v1.8.2 https://github.com/ggml-org/whisper.cpp.git "$VOICE_SRC"
fi
test "$(git -C "$VOICE_SRC" rev-parse HEAD)" = 4979e04f5dcaccb36057e059bbaed8a2f5288315
"$CMAKE" -S "$ROOT/native/voice" -B "$WORK/voice-arm64" -G Ninja -DCMAKE_MAKE_PROGRAM="$(command -v "$NINJA")" \
    -DCMAKE_BUILD_TYPE=Release -DWHISPER_SRC="$VOICE_SRC" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 -DANDROID_STL=c++_static
"$CMAKE" --build "$WORK/voice-arm64" --target frost_voice --parallel "${LOCAL_AI_JOBS:-4}"
cp "$WORK/voice-arm64/libfrost_voice.so" "$OUT/"
