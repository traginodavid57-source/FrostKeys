# Third-party notices — native translation engine

The native dependencies are pinned at the listed commits. See local build modifications below.
The FrostKeys bridge and engine are distributed under the
GPL-3.0 license of this project (a "Larger Work" under MPL-2.0 §3.2; each
MPL-covered file remains under MPL-2.0).

## Reproducing the build

```
git clone --recursive https://github.com/browsermt/bergamot-translator.git
git -C bergamot-translator checkout 9271618
```

Commits must resolve to:

| Path | Commit | License |
|---|---|---|
| `bergamot-translator` | `9271618` | MPL-2.0 |
| `3rd_party/marian-dev` | `2781d73` | MIT |
| `3rd_party/ssplit-cpp` | `a311f98` | Apache-2.0 (code) |
| `3rd_party/marian-dev/src/3rd_party/sentencepiece` | `ae41b77` | Apache-2.0 |
| `3rd_party/marian-dev/src/3rd_party/ruy` | `2d950b3` | Apache-2.0 |
| `3rd_party/marian-dev/src/3rd_party/ruy/third_party/cpuinfo` | `5916273` | BSD-2-Clause |
| `3rd_party/marian-dev/src/3rd_party/intgemm` | `f740151` | MIT (not linked on arm64; Ruy is the backend) |
| `3rd_party/marian-dev/src/3rd_party/simd_utils` | `d0793d8` | BSD-2-Clause |
| `3rd_party/marian-dev/src/3rd_party/yaml-cpp` | vendored | MIT |
| `3rd_party/marian-dev/src/3rd_party/mio` | vendored | MIT |
| `3rd_party/marian-dev/src/3rd_party/phf` | vendored | MIT (William Ahern) |
| `3rd_party/marian-dev/src/3rd_party/zlib` | vendored | zlib |

## Components deliberately excluded

| Component | Reason |
|---|---|
| `ssplit-cpp/nonbreaking_prefixes/` | Licensed LGPL-2.1 (copied from mosesdecoder). These are runtime data files, not compiled in. The splitter only loads them when a non-empty prefix file path is passed (`ssplit.cpp:56-58`); this integration passes an empty path, so they are neither used nor redistributed. No LGPL obligation arises. |
| `intgemm` | The scalar/x86 kernels are not the ARM path; Ruy provides the ARM backend. |
| `pathie-cpp`'s iconv path | Not excluded — `pathie-cpp` **is** built (`marian-dev/src/CMakeLists.txt` pulls it in via `$<TARGET_OBJECTS:pathie-cpp>`, and `common/filesystem.h` uses `Pathie::Path`). Only its `iconv()` calls are disabled; see "Local build modifications" below. |
| PCRE2 shared library | PCRE2 10.39 is built separately as a **static** archive and linked in, so `libpcre2-8.so` is not a dynamic dependency. |

## Local build modifications

Applied by `build.sh`; no other upstream file is touched.

| Where | Change | Why |
|---|---|---|
| `sentencepiece/src/trainer_interface.cc:211` | `constexpr unicode_script::ScriptType kAnyType` → `const` | Clang ≥ 19 rejects the `-1` narrowing inside a `constexpr` initializer as a hard error with no diagnostic flag. `kAnyType` is only read at run time in that function, so `const` is behaviourally identical. |
| (compile definition) `PATHIE_ASSUME_UTF8_ON_UNIX` + `-ffunction-sections` + `-Wl,--gc-sections` | Android filenames are UTF-8 by contract, so `Pathie::utf8_to_filename`/`filename_to_utf8` become identity and their `iconv()` call sites disappear at link time. | `pathie.cpp` includes `<iconv.h>` and calls `iconv_open`/`iconv`/`iconv_close`. Bionic only exports those from **API 28**, above `minSdk 24`, and Termux resolves them from its own `libiconv.so` — neither may appear in an APK. Verified: `nm -D --undefined-only` reports **0** iconv symbols. |
| (CMake flags) `BUILD_ARCH=armv8-a`, `CMAKE_POLICY_VERSION_MINIMUM=3.5` | Force a clean armv8-a config and let CMake 4.5 accept the older subprojects. | marian's `FindSSE` false-positives on aarch64 and injects `-msse2`; PCRE2's external project does not inherit the policy flag. |
| (runtime YAML, `engine.cpp`) `mini-batch-words: 2048` | Required, not optional. | `BatchingPool` calls `ABORT_IF(bucket_.size() - 1 > miniBatchWords_)`; with `max-length-break: 128` and the default `max-length-factor: 3.0` the bucket is 385 entries while `mini-batch-words` defaults to 0, which aborts the process. |

## Translation model weights

The app includes a pinned subset of Mozilla's [0.3.3 registry](https://storage.googleapis.com/bergamot-models-sandbox/0.3.3/registry.json)
in `app/src/main/assets/bergamot-0.3.3.json`. Only production entries with a single SentencePiece vocabulary,
intgemm alphas weights and a shortlist are included. Each direction uses the three exact filenames, sizes
and SHA-256 hashes from the registry. Quality estimation is disabled. The app fetches these files on demand
from the corresponding pair's directory under the same HTTPS origin. The weights are distributed under
[MPL-2.0](https://github.com/mozilla/translations#readme). The APK contains the catalogs only.

An additional catalog, `app/src/main/assets/bergamot-mozilla-v1.json`, is a pinned subset of
Mozilla's public [Firefox Remote Settings model dump](https://github.com/mozilla-firefox/firefox/blob/main/services/settings/dumps/main/translations-models.json)
(Git blob `276ca3340b1a16511623a4881493b13757ace9d3`, retrieved 2026-12-27).
For new directions only, it includes stable 1.x records without channel filters, with a single
SentencePiece vocabulary, an intgemm-alphas model and a lexical shortlist, and uses the latest
complete eligible 1.x version per direction. Downloads use the official Mozilla attachments CDN
with the exact published sizes and SHA-256 hashes. These weights are also MPL-2.0.
The original 0.3.3 packages remain unchanged. A separate extended catalog,
`app/src/main/assets/bergamot-mozilla-v2.json`, uses the same pinned Remote Settings dump
and MPL-2.0 weights. It contains only additional directions with stable 2.x records, either
unfiltered or explicitly Android-only, with a complete single or split vocabulary layout,
an intgemm-alphas model and a lexical shortlist. Each direction uses the highest eligible
complete 2.x version, preserving all earlier catalogs. The extra models require bridge v3,
which accepts the separate source and target vocabulary paths supported by the pinned
Bergamot/Marian source. The ARM64 inference tests are not yet complete.

## Language identification

Optimaize [language-detector 0.6](https://github.com/optimaize/language-detector) (Apache-2.0)
provides local language identification. It loads its statistical language profiles only when automatic
detection is selected. The Android build uses Guava and an SLF4J no-operation logger.

## Optional ONNX translation backend

- [ONNX Runtime 1.23.2](https://github.com/microsoft/onnxruntime/tree/v1.23.2), Microsoft and contributors, MIT. The official Android AAR is resolved by Gradle. See its [license](https://github.com/microsoft/onnxruntime/blob/v1.23.2/LICENSE) and [third-party notices](https://github.com/microsoft/onnxruntime/blob/v1.23.2/ThirdPartyNotices.txt).
- SentencePiece (Apache-2.0), already bundled with the pinned Marian checkout, provides source/target tokenization through the v4 JNI bridge.
- OPUS-MT models by the Helsinki-NLP / OPUS-MT project, converted to quantized ONNX by Xenova. FrostKeys downloads the pinned conversions without modifying their weights. Source models and licenses:

| Direction | Original model | License | Pinned conversion |
|---|---|---|---|
| en → zh | [Helsinki-NLP/opus-mt-en-zh](https://huggingface.co/Helsinki-NLP/opus-mt-en-zh) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-zh/tree/046f55aec303cdee3e0318604406d4df20f1e8ea) |
| zh → en | [Helsinki-NLP/opus-mt-zh-en](https://huggingface.co/Helsinki-NLP/opus-mt-zh-en) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) | [Xenova](https://huggingface.co/Xenova/opus-mt-zh-en/tree/39d480d52a9ea3065a1f117adfe4dbc55de10e6f) |
| en → es | [Helsinki-NLP/opus-mt-en-es](https://huggingface.co/Helsinki-NLP/opus-mt-en-es) | Apache-2.0 | [Xenova](https://huggingface.co/Xenova/opus-mt-en-es/tree/4b002a4c7edd54a7ced58877258b87f7efd3f892) |
| es → en | [Helsinki-NLP/opus-mt-es-en](https://huggingface.co/Helsinki-NLP/opus-mt-es-en) | Apache-2.0 | [Xenova](https://huggingface.co/Xenova/opus-mt-es-en/tree/eadfd7c658a9d8929ac3b8e996b68a68e2c7d480) |

The weights are downloaded directly from their source by user request. All files are checked against the sizes and SHA-256 hashes in `app/src/main/assets/onnx-opus-v1.json`. No typed text is sent to Hugging Face or any translation service.
