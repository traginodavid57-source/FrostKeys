# Validation status

## Proven on this device (arm64, Android, Termux)

```
$ native/bergamot/build.sh
$ $HOME/.cache/bergamot-work/build-arm64-v8a/bergamot_smoke $HOME/.cache/bergamot-work/enpt
deterministic -> ok
unsupported pair -> -1 (must be -1)
ALL OK
```

Real Marian inference, not a stub:

| Input | Output |
|---|---|
| Hello, how are you? | Olá, como você está? |
| The quick brown fox jumps over the lazy dog. | A raposa marrom rápida salta sobre o cão preguiçoso. |
| Thank you very much for your help. | Muito obrigado pela sua ajuda. |
| Where is the nearest train station? | Onde fica a estação de trem mais próxima? |
| I would like a cup of coffee, please. | Quero um café, por favor. |
| This sentence was never seen during development. | Esta frase nunca foi vista durante o desenvolvimento. |

Also verified on the built `libbergamot_bridge.so`:

- `readelf -lW` → every `LOAD` align `0x4000` (16 KiB, required by `useLegacyPackaging = false`)
- `readelf -dW | grep NEEDED` → only `liblog/libc/libandroid/libdl/libc++_shared/libm`; **no** `libpcre2-8.so`, **no** `libiconv.so`, no Termux path
- `nm -D --undefined-only` → **0** `iconv*` / `pcre2*`
- `nm -D --defined-only` → exactly the 6 `Java_…_BergamotBridge_*` symbols + `JNI_OnLoad`

## NOT proven

**No APK was built.** There is no Android SDK on this machine and installing one was explicitly forbidden, so `BergamotBridge.kt`, the R8 keep rule and the `jniLibs` packaging have never been compiled, dexed, or executed inside an app process. `libbergamot_bridge.so` was exercised as a standalone executable, not through `System.loadLibrary`.

Consequences to expect on first real run:

- `armeabi-v7a`, `x86`, `x86_64` have no `libbergamot_bridge.so`; `BergamotBridge.available` will be `false` there and must surface as an explicit "unavailable", never as simulated translation.
- Termux's `libc++_shared.so` is packaged alongside; if the device rejects it the load fails the same way and `available` stays `false`.

## Commands to run once an SDK exists

```sh
# build the APK (arm64 only needed for the first check)
./gradlew :app:assembleDebug

# install and confirm the library resolves
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -d | grep -i 'bergamot\|UnsatisfiedLink'

# push the model, then trigger translation from the keyboard UI
adb push "$HOME/.cache/bergamot-work/enpt" /data/local/tmp/enpt
```

Pass criteria: no `UnsatisfiedLinkError`, `BergamotBridge.available == true`, and the UI shows real Portuguese for the six inputs above. Anything else is a failure — there is no fallback.
