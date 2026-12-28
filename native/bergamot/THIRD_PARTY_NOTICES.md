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
| af → en | [Helsinki-NLP/opus-mt-af-en](https://huggingface.co/Helsinki-NLP/opus-mt-af-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-af-en/tree/0eba4e40af86c6ad316a58fc9a7ed1134b05fd90) |
| ar → en | [Helsinki-NLP/opus-mt-ar-en](https://huggingface.co/Helsinki-NLP/opus-mt-ar-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-ar-en/tree/09c7556866400dcc53562ba8d7035119e7d9a2c1) |
| cs → en | [Helsinki-NLP/opus-mt-cs-en](https://huggingface.co/Helsinki-NLP/opus-mt-cs-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-cs-en/tree/c9f7336d1cf49ba5b7a412cba3b86999fa781716) |
| da → de | [Helsinki-NLP/opus-mt-da-de](https://huggingface.co/Helsinki-NLP/opus-mt-da-de) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-da-de/tree/3784087953108e4ee9957c8f9eff11c0bf0cabda) |
| da → en | [Helsinki-NLP/opus-mt-da-en](https://huggingface.co/Helsinki-NLP/opus-mt-da-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-da-en/tree/6496d5e47a016552357be8f06294096609256ac4) |
| de → en | [Helsinki-NLP/opus-mt-de-en](https://huggingface.co/Helsinki-NLP/opus-mt-de-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-de-en/tree/399dfd68706739fffd503f876093e455ae268a06) |
| de → es | [Helsinki-NLP/opus-mt-de-es](https://huggingface.co/Helsinki-NLP/opus-mt-de-es) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-de-es/tree/d339419ee3bda301bdcd00249d4436b74664ee7e) |
| de → fr | [Helsinki-NLP/opus-mt-de-fr](https://huggingface.co/Helsinki-NLP/opus-mt-de-fr) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-de-fr/tree/e783da03d247c4d16778e938530e9b5d7bd1523d) |
| en → af | [Helsinki-NLP/opus-mt-en-af](https://huggingface.co/Helsinki-NLP/opus-mt-en-af) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-af/tree/3d48312617d092d77cb5aef9f9e9636ad639dd8d) |
| en → ar | [Helsinki-NLP/opus-mt-en-ar](https://huggingface.co/Helsinki-NLP/opus-mt-en-ar) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-ar/tree/034a684356c19021a187cda4d7f823298b913921) |
| en → cs | [Helsinki-NLP/opus-mt-en-cs](https://huggingface.co/Helsinki-NLP/opus-mt-en-cs) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-cs/tree/ed163ca109a93297e2f055eb3397bd33230141ad) |
| en → da | [Helsinki-NLP/opus-mt-en-da](https://huggingface.co/Helsinki-NLP/opus-mt-en-da) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-da/tree/33862dc071a5cc43e821e60742553c501c587e77) |
| en → de | [Helsinki-NLP/opus-mt-en-de](https://huggingface.co/Helsinki-NLP/opus-mt-en-de) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-de/tree/1ca130c44c4c5441ef16d48aae521a424ab644f7) |
| en → es | [Helsinki-NLP/opus-mt-en-es](https://huggingface.co/Helsinki-NLP/opus-mt-en-es) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-es/tree/4b002a4c7edd54a7ced58877258b87f7efd3f892) |
| en → fi | [Helsinki-NLP/opus-mt-en-fi](https://huggingface.co/Helsinki-NLP/opus-mt-en-fi) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-fi/tree/4e5799273dbd7cce94c1e99cc9d3acb9f191b8eb) |
| en → fr | [Helsinki-NLP/opus-mt-en-fr](https://huggingface.co/Helsinki-NLP/opus-mt-en-fr) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-fr/tree/28726206f80896b90035bd99cccd5cc1e151f916) |
| en → hi | [Helsinki-NLP/opus-mt-en-hi](https://huggingface.co/Helsinki-NLP/opus-mt-en-hi) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-hi/tree/7aad72006a1588a9c3485ed6203aed99eebbc872) |
| en → hu | [Helsinki-NLP/opus-mt-en-hu](https://huggingface.co/Helsinki-NLP/opus-mt-en-hu) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-hu/tree/1b7df958c1bd8f094eff1ce76d536468923ed7e3) |
| en → id | [Helsinki-NLP/opus-mt-en-id](https://huggingface.co/Helsinki-NLP/opus-mt-en-id) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-id/tree/b3b41f654c2fb3286d007dee1da7b0f47fd27d82) |
| en → it | [Helsinki-NLP/opus-mt-en-it](https://huggingface.co/Helsinki-NLP/opus-mt-en-it) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-it/tree/075406e3c8c2c30634d4a1bd8f00c21d9e162011) |
| en → nl | [Helsinki-NLP/opus-mt-en-nl](https://huggingface.co/Helsinki-NLP/opus-mt-en-nl) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-nl/tree/c3a0541231a7329b4492809fc2bd7ab7d2ceb0bc) |
| en → ro | [Helsinki-NLP/opus-mt-en-ro](https://huggingface.co/Helsinki-NLP/opus-mt-en-ro) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-ro/tree/3d816891778276930df2a45cbfb70689b3fe8981) |
| en → ru | [Helsinki-NLP/opus-mt-en-ru](https://huggingface.co/Helsinki-NLP/opus-mt-en-ru) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-ru/tree/e050376e960175e8ddc5cff85025dc8436cddd68) |
| en → sv | [Helsinki-NLP/opus-mt-en-sv](https://huggingface.co/Helsinki-NLP/opus-mt-en-sv) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-sv/tree/33d522d806c041cdebecd549c558d22a2b9b4ea4) |
| en → uk | [Helsinki-NLP/opus-mt-en-uk](https://huggingface.co/Helsinki-NLP/opus-mt-en-uk) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-uk/tree/e6ca587292984b343fd829b6430ed55858496525) |
| en → vi | [Helsinki-NLP/opus-mt-en-vi](https://huggingface.co/Helsinki-NLP/opus-mt-en-vi) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-vi/tree/30bcd461c0d7338ad106b36314d3eedc2d4e998c) |
| en → xh | [Helsinki-NLP/opus-mt-en-xh](https://huggingface.co/Helsinki-NLP/opus-mt-en-xh) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-xh/tree/1ab9c4f4400ea4805f220ff5d551d3d0169b7a96) |
| en → zh | [Helsinki-NLP/opus-mt-en-zh](https://huggingface.co/Helsinki-NLP/opus-mt-en-zh) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-en-zh/tree/046f55aec303cdee3e0318604406d4df20f1e8ea) |
| es → de | [Helsinki-NLP/opus-mt-es-de](https://huggingface.co/Helsinki-NLP/opus-mt-es-de) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-es-de/tree/7f493e4b81b684478396f37de4c1ebc28ecd5855) |
| es → en | [Helsinki-NLP/opus-mt-es-en](https://huggingface.co/Helsinki-NLP/opus-mt-es-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-es-en/tree/eadfd7c658a9d8929ac3b8e996b68a68e2c7d480) |
| es → fr | [Helsinki-NLP/opus-mt-es-fr](https://huggingface.co/Helsinki-NLP/opus-mt-es-fr) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-es-fr/tree/3bef5f612825d503f6fb85e0527a1fe30f2578c2) |
| es → it | [Helsinki-NLP/opus-mt-es-it](https://huggingface.co/Helsinki-NLP/opus-mt-es-it) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-es-it/tree/596c67cda7cb919f0d67221f3a31bd7df79f19d0) |
| es → ru | [Helsinki-NLP/opus-mt-es-ru](https://huggingface.co/Helsinki-NLP/opus-mt-es-ru) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-es-ru/tree/268ccd60bde3cabde17068d482ca6930512f1a85) |
| et → en | [Helsinki-NLP/opus-mt-et-en](https://huggingface.co/Helsinki-NLP/opus-mt-et-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-et-en/tree/58104952b730220eb7a9cdbbe19533a064f40dc0) |
| fi → de | [Helsinki-NLP/opus-mt-fi-de](https://huggingface.co/Helsinki-NLP/opus-mt-fi-de) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-fi-de/tree/6d93339597e19574f543259315d2400939067c1e) |
| fi → en | [Helsinki-NLP/opus-mt-fi-en](https://huggingface.co/Helsinki-NLP/opus-mt-fi-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-fi-en/tree/a623e4812687be788e3ab720c8a950ab64704793) |
| fr → de | [Helsinki-NLP/opus-mt-fr-de](https://huggingface.co/Helsinki-NLP/opus-mt-fr-de) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-fr-de/tree/7eea1996b4480d073cf560fcba6d4480aaf9a2bb) |
| fr → en | [Helsinki-NLP/opus-mt-fr-en](https://huggingface.co/Helsinki-NLP/opus-mt-fr-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-fr-en/tree/6b166a182780e118c997879d0ad5be4b53671644) |
| fr → es | [Helsinki-NLP/opus-mt-fr-es](https://huggingface.co/Helsinki-NLP/opus-mt-fr-es) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-fr-es/tree/962338be51033b548c13dbb6f4da3ddb8c8aba0e) |
| fr → ro | [Helsinki-NLP/opus-mt-fr-ro](https://huggingface.co/Helsinki-NLP/opus-mt-fr-ro) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-fr-ro/tree/d2b0db550987291ebb35cdeb3a5394d176ecdcc6) |
| fr → ru | [Helsinki-NLP/opus-mt-fr-ru](https://huggingface.co/Helsinki-NLP/opus-mt-fr-ru) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-fr-ru/tree/c2ec732b045ae9f0e1ae1ea9267840145a8c03fe) |
| hi → en | [Helsinki-NLP/opus-mt-hi-en](https://huggingface.co/Helsinki-NLP/opus-mt-hi-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-hi-en/tree/99853100ed9d932987a6816e8cf7b1b6742a6116) |
| hu → en | [Helsinki-NLP/opus-mt-hu-en](https://huggingface.co/Helsinki-NLP/opus-mt-hu-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-hu-en/tree/c9e8a7617fb4cb4fca3785c5bb22cfe457cde00b) |
| id → en | [Helsinki-NLP/opus-mt-id-en](https://huggingface.co/Helsinki-NLP/opus-mt-id-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-id-en/tree/c38ef36c843b71177da903442835c3c870975fd6) |
| it → en | [Helsinki-NLP/opus-mt-it-en](https://huggingface.co/Helsinki-NLP/opus-mt-it-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-it-en/tree/fd0b89b9c052adc1f2f64152f555aa17353728be) |
| it → es | [Helsinki-NLP/opus-mt-it-es](https://huggingface.co/Helsinki-NLP/opus-mt-it-es) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-it-es/tree/0eba27fe6da2208231ea5e7047b0f62241ffc2bb) |
| it → fr | [Helsinki-NLP/opus-mt-it-fr](https://huggingface.co/Helsinki-NLP/opus-mt-it-fr) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-it-fr/tree/7843e3b7137d19face19cb32e27256888d26fe84) |
| ja → en | [Helsinki-NLP/opus-mt-ja-en](https://huggingface.co/Helsinki-NLP/opus-mt-ja-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-ja-en/tree/1a906cfaaf7c8f4193f67f5885c082aa6dbd9d16) |
| ko → en | [Helsinki-NLP/opus-mt-ko-en](https://huggingface.co/Helsinki-NLP/opus-mt-ko-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-ko-en/tree/d9fa1ac6008242100fecb4fff9b0a5917a1be81f) |
| nl → en | [Helsinki-NLP/opus-mt-nl-en](https://huggingface.co/Helsinki-NLP/opus-mt-nl-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-nl-en/tree/82c42d95d1508037cbe7172d85fd4e940a2f3584) |
| nl → fr | [Helsinki-NLP/opus-mt-nl-fr](https://huggingface.co/Helsinki-NLP/opus-mt-nl-fr) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-nl-fr/tree/6c8ebb68522ffd80cf3474b2dc44f4b5f741e9cd) |
| no → de | [Helsinki-NLP/opus-mt-no-de](https://huggingface.co/Helsinki-NLP/opus-mt-no-de) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-no-de/tree/5ed60d1d245fe19d3ee80a172de6b38724642eb3) |
| pl → en | [Helsinki-NLP/opus-mt-pl-en](https://huggingface.co/Helsinki-NLP/opus-mt-pl-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-pl-en/tree/aeaf0e003b045248c28a559a5ce6027b54ebdaba) |
| ro → fr | [Helsinki-NLP/opus-mt-ro-fr](https://huggingface.co/Helsinki-NLP/opus-mt-ro-fr) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-ro-fr/tree/48d206ed25c6f5b869a49a79207906c401334727) |
| ru → en | [Helsinki-NLP/opus-mt-ru-en](https://huggingface.co/Helsinki-NLP/opus-mt-ru-en) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) | [Xenova](https://huggingface.co/Xenova/opus-mt-ru-en/tree/afe8c6c738ec81b6d033fd8f44f9678a639a7c67) |
| ru → es | [Helsinki-NLP/opus-mt-ru-es](https://huggingface.co/Helsinki-NLP/opus-mt-ru-es) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-ru-es/tree/9cb5fb9fae4d5c0c731dcc3ba74c4e0a87f15eb0) |
| ru → fr | [Helsinki-NLP/opus-mt-ru-fr](https://huggingface.co/Helsinki-NLP/opus-mt-ru-fr) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-ru-fr/tree/c7275f468246036d24bfe14ce8465e94e1037af9) |
| ru → uk | [Helsinki-NLP/opus-mt-ru-uk](https://huggingface.co/Helsinki-NLP/opus-mt-ru-uk) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-ru-uk/tree/6d8a744ed6eafd9003bcc2b052c4575de0485e1e) |
| sv → en | [Helsinki-NLP/opus-mt-sv-en](https://huggingface.co/Helsinki-NLP/opus-mt-sv-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-sv-en/tree/63a40256869b6a2b29a84e47aa7f03524fa5f3a2) |
| th → en | [Helsinki-NLP/opus-mt-th-en](https://huggingface.co/Helsinki-NLP/opus-mt-th-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-th-en/tree/7f0406b972f742985cfbe3be8f61dead9f1bc0e3) |
| tr → en | [Helsinki-NLP/opus-mt-tr-en](https://huggingface.co/Helsinki-NLP/opus-mt-tr-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-tr-en/tree/78247f41f354af036d24e6f0f8a3d02c6806f96e) |
| uk → en | [Helsinki-NLP/opus-mt-uk-en](https://huggingface.co/Helsinki-NLP/opus-mt-uk-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-uk-en/tree/b2ad6afa424aaeff8913ff350860b7a7b7c0a607) |
| uk → ru | [Helsinki-NLP/opus-mt-uk-ru](https://huggingface.co/Helsinki-NLP/opus-mt-uk-ru) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-uk-ru/tree/cfb76ccd207734d7847679664fa4538cda5ed597) |
| vi → en | [Helsinki-NLP/opus-mt-vi-en](https://huggingface.co/Helsinki-NLP/opus-mt-vi-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-vi-en/tree/541dfd72ec07e8f1563795e0224408ad8d729e80) |
| xh → en | [Helsinki-NLP/opus-mt-xh-en](https://huggingface.co/Helsinki-NLP/opus-mt-xh-en) | [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0) | [Xenova](https://huggingface.co/Xenova/opus-mt-xh-en/tree/f2950c1503ae17ba532ea858914ea13838bc2ab1) |
| zh → en | [Helsinki-NLP/opus-mt-zh-en](https://huggingface.co/Helsinki-NLP/opus-mt-zh-en) | [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) | [Xenova](https://huggingface.co/Xenova/opus-mt-zh-en/tree/39d480d52a9ea3065a1f117adfe4dbc55de10e6f) |

The weights are downloaded directly from their source by user request. All files are checked against the sizes and SHA-256 hashes in `app/src/main/assets/onnx-opus-v1.json`. No typed text is sent to Hugging Face or any translation service.
