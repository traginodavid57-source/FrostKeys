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

