# Local writing inference

CPU-only llama.cpp, MIT, pinned to b6500 (a7a98e0fffed794396b3fbad4dcdbbc184963645).
Model: Qwen/Qwen2.5-0.5B-Instruct-GGUF, Q4_K_M, Apache-2.0, 491400032 bytes.
https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF
Downloaded only on explicit request; SHA-256 verified, kept in Android's private no-backup directory.
The model is general-purpose instruction-tuned; it is not a keyboard-specific trained model.
On ARM64 the bridge can be built with `bash native/local-writing/build.sh` using Android NDK 28 and CMake/Ninja.
The regular keyboard and cloud AI remain available when this optional model is disabled.
