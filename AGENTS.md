# FrostKeys

Android IME (keyboard) app: a heavily modified fork of HeliBoard (OpenBoard/AOSP LatinIME). Kotlin + Java + C++ (NDK).

## Identity
- App id is `com.orion.frostkeys` (debug builds use `.debug`), but the code namespace stays upstream: `helium314.keyboard` (`helium314.keyboard.latin.R` for resources). Keep the existing package names.
- GPLv3 project: keep SPDX/license headers when editing files.

## Build & verify
- Requirements: JDK 17, Gradle wrapper 8.14.4 (`./gradlew`), compile/target SDK 36, minSdk 24, NDK 28.0.13004108.
- `./gradlew assembleDebug` - debug APK (what CI builds and uploads).
- `./gradlew assembleDebugNoMinify` - faster build for local iteration.
- `./gradlew test` - all unit tests (some are known to fail).
- `./gradlew testRunTestsUnitTest` - what CI runs; the `runTests` build variant skips tests known to fail.
- Single test: `./gradlew testDebugUnitTest --tests "helium314.keyboard.latin.utils.ResourceUtilsTest"`.
- Unit tests live in `app/src/test` (JUnit4 + Robolectric + Mockito). There are no instrumentation tests.
- If no Android SDK is available in the environment, don't try to build locally: push and let GitHub Actions compile (`.github/workflows/build.yml` runs `assembleDebug` on every push). Follow it with `gh run list` / `gh run watch`, and diagnose failures with `gh run view <run-id> --log-failed`.

## Codebase map
- `app/src/main/java/helium314/keyboard/latin/` - IME core; `LatinIME` is the `InputMethodService`.
- `app/src/main/java/helium314/keyboard/keyboard/` - keyboard views, layout parsing and rendering.
- `app/src/main/assets/layouts/` - keyboard layouts (format documented in `layouts.md`).
- `app/src/main/jni/` - C++ dictionary engine; `native/bergamot/` + `jniLibs/` - offline translation bridge (the `.so` exists only for arm64-v8a).
- `tools/release.py` - imports translations from Weblate (translate.codeberg.org, project heliboard) and updates the dictionary list.
- `contexto.md` - existing AI context guide (Portuguese). Useful for orientation, but partly stale; trust `app/build.gradle.kts` and the code over it.

## Gotchas
- Kotlin/Java interop: members of a Kotlin `object` or companion are called from Java as `X.Companion.method()`. A missing `Companion.` only shows up when CI compiles.
- The git history contains merges of long independent branches. A feature can exist in the code but lose its wiring (settings, entry points, listeners) in a merge - if something silently does nothing, compare with older commits: `git log --all -S "<symbol>"`, `git show <commit>:<file>`.
- Style: `.editorconfig` (4 spaces, LF, max 140 columns). `CONTRIBUTING.md` adds HeliBoard guidance: keep diffs small, make optional features configurable, avoid extra work on the typing hot path.
