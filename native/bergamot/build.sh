#!/data/data/com.termux/files/usr/bin/bash
# Produces app/src/main/jniLibs/arm64-v8a/libbergamot_bridge.so (+ libc++_shared.so)
#
# The upstream ndkBuild in app/src/main/jni/ is intentionally untouched: this
# script builds a separate shared object out of tree and drops it into jniLibs.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
WORK="${BERGAMOT_WORK:-$HOME/.cache/bergamot-work}"
BERGAMOT="${BERGAMOT_SRC:-$WORK/bergamot-translator}"
BUILD="$WORK/build-arm64-v8a"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"

[ -f "$BERGAMOT/CMakeLists.txt" ] || { echo "BERGAMOT_SRC missing: $BERGAMOT" >&2; exit 1; }

# Clang >= 19 hard-errors on the -1 narrowing inside sentencepiece's
# `constexpr ScriptType kAnyType`. Applied once; see THIRD_PARTY_NOTICES.md.
SPM="$BERGAMOT/3rd_party/marian-dev/src/3rd_party/sentencepiece/src/trainer_interface.cc"
if grep -q '^  constexpr unicode_script::ScriptType kAnyType' "$SPM"; then
  python3 - "$SPM" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read()
old = "  constexpr unicode_script::ScriptType kAnyType =\n      static_cast<unicode_script::ScriptType>(-1);"
new = ("  // FROSTKEYS PATCH: was constexpr. Clang >= 19 rejects the -1 narrowing\n"
       "  // inside a constexpr initializer; kAnyType is only read at runtime here.\n"
       "  const unicode_script::ScriptType kAnyType =\n"
       "      static_cast<unicode_script::ScriptType>(-1);")
assert old in s, "unexpected trainer_interface.cc"
open(p, "w").write(s.replace(old, new, 1))
print("patched sentencepiece/src/trainer_interface.cc")
PY
fi

cmake -S "$HERE" -B "$BUILD" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release \
  -DBERGAMOT_SRC="$BERGAMOT" \
  -DPCRE2_INSTALL_PREFIX="$WORK/pcre2-install" \
  -DCMAKE_CXX_FLAGS_RELEASE="-O2 -DNDEBUG" \
  -DCMAKE_C_COMPILER=clang \
  -DCMAKE_CXX_COMPILER=clang++ \
  -DCMAKE_POLICY_VERSION_MINIMUM=3.5

cmake --build "$BUILD" --target bergamot_config_test
"$BUILD/bergamot_config_test"
cmake --build "$BUILD" --target bergamot_bridge bergamot_smoke

mkdir -p "$OUT"
cp "$BUILD/libbergamot_bridge.so" "$OUT/libbergamot_bridge.so"
# Our libc++ comes from Termux and must travel with the library; upstream's
# libjni_latinime.so uses c++_static, so the two never collide.
cp "$(clang++ -print-file-name=libc++_shared.so)" "$OUT/libc++_shared.so"
chmod 644 "$OUT/libbergamot_bridge.so" "$OUT/libc++_shared.so"

SO="$OUT/libbergamot_bridge.so"
echo "wrote $SO ($(stat -c%s "$SO") bytes)"
echo "LOAD alignment (must be 0x4000 for useLegacyPackaging=false):"
readelf -lW "$SO" | grep -E '^\s+LOAD'
echo "dynamic dependencies (no libpcre2-8.so, no libiconv.so, no Termux paths):"
readelf -dW "$SO" | grep NEEDED
echo "undefined iconv/pcre2 (must be 0):"
nm -D --undefined-only "$SO" | grep -ci 'iconv\|pcre2' || true
echo "exported symbols (must be JNI only):"
nm -D --defined-only "$SO" | awk '{print $3}'

# On-device proof of real translation, when the models are present:
#   bergamot_smoke "$WORK/enpt" "en->pt" "Good morning" "$WORK/pten" "pt->en" "Bom dia"
