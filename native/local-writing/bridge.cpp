// SPDX-License-Identifier: GPL-3.0-only
#include <jni.h>
#include <llama.h>
#include <algorithm>
#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace {
std::atomic<bool> cancelled{false};
std::mutex generation;
std::once_flag initialized;
bool abort_decode(void *) { return cancelled.load(); }

std::string generate(const std::string &path, const std::string &prompt, int limit, bool continuation) {
    std::call_once(initialized, [] {
        llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
        llama_backend_init();
    });
    auto params = llama_model_default_params();
    params.n_gpu_layers = 0;
    params.use_mmap = true;
    params.use_mlock = false;
    params.progress_callback = [](float, void *) { return !cancelled.load(); };
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
        llama_model_load_from_file(path.c_str(), params), llama_model_free);
    if (!model || cancelled.load()) return {};
    const auto *vocab = llama_model_get_vocab(model.get());
    std::vector<llama_token> tokens(1024);
    int count = llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), tokens.size(), false, true);
    if (count <= 0 || count + limit > 1024) return {};
    tokens.resize(count);
    auto ctx_params = llama_context_default_params();
    ctx_params.n_ctx = 1024;
    ctx_params.n_batch = 1024;
    ctx_params.n_ubatch = 128;
    ctx_params.n_threads = 3;
    ctx_params.n_threads_batch = 3;
    ctx_params.abort_callback = abort_decode;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(
        llama_init_from_model(model.get(), ctx_params), llama_free);
    if (!ctx || cancelled.load()) return {};
    if (llama_decode(ctx.get(), llama_batch_get_one(tokens.data(), count)) != 0) return {};
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(llama_sampler_init_greedy(), llama_sampler_free);
    if (!sampler) return {};
    std::string result;
    for (int i = 0; i < limit && !cancelled.load(); ++i) {
        auto token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) return result;
        char local[256];
        int n = llama_token_to_piece(vocab, token, local, sizeof(local), 0, false);
        if (n < 0 && n > -8192) {
            std::vector<char> piece(-n);
            n = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
            if (n > 0) result.append(piece.data(), n);
        } else if (n > 0) result.append(local, n);
        if (n < 0) return {};
        // Unlike a rewrite, a short continuation can safely stop at one sentence.
        // Ignore leading whitespace when searching for a boundary.
        if (continuation) {
            const auto first = result.find_first_not_of(" \t\r\n");
            if (first != std::string::npos) {
                const auto end = result.find_first_of(".!?\r\n", first);
                if (end != std::string::npos)
                    return result.substr(0, end + (result[end] == '\r' || result[end] == '\n' ? 0 : 1));
                for (const char *punct : {"。", "！", "？"}) {
                    const auto boundary = result.find(punct, first);
                    if (boundary != std::string::npos) return result.substr(0, boundary + std::char_traits<char>::length(punct));
                }
            }
        }
        if (i + 1 < limit && llama_decode(ctx.get(), llama_batch_get_one(&token, 1)) != 0) return {};
    }
    if (continuation && !cancelled.load()) {
        // At the token budget, keep only completed words. Never discard an otherwise
        // useful short suggestion because the model failed to emit an end token.
        const auto end = result.find_last_of(" \t\r\n");
        if (end != std::string::npos) return result.substr(0, end);
    }
    // Don't offer a truncated correction that could silently remove the user's text.
    return {};
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_helium314_keyboard_latin_localai_LocalWritingEngine_nativeGenerate(
    JNIEnv *env, jobject, jstring path, jbyteArray prompt, jint max_tokens, jboolean continuation) {
    std::lock_guard<std::mutex> lock(generation);
    try {
        if (!path || !prompt || max_tokens < 1 || max_tokens > 256) return nullptr;
        const char *raw_path = env->GetStringUTFChars(path, nullptr);
        if (!raw_path) return nullptr;
        std::string file(raw_path);
        env->ReleaseStringUTFChars(path, raw_path);
        jsize size = env->GetArrayLength(prompt);
        if (size <= 0 || size > 12000) return nullptr;
        std::string input(size, '\0');
        env->GetByteArrayRegion(prompt, 0, size, reinterpret_cast<jbyte *>(input.data()));
        if (env->ExceptionCheck()) return nullptr;
        auto result = generate(file, input, max_tokens, continuation == JNI_TRUE);
        if (cancelled.load() || result.empty()) return nullptr;
        auto out = env->NewByteArray(result.size());
        if (out) env->SetByteArrayRegion(out, 0, result.size(), reinterpret_cast<const jbyte *>(result.data()));
        return out;
    } catch (...) { return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_helium314_keyboard_latin_localai_LocalWritingEngine_nativeReset(JNIEnv *, jobject) { cancelled.store(false); }

extern "C" JNIEXPORT void JNICALL
Java_helium314_keyboard_latin_localai_LocalWritingEngine_nativeCancel(JNIEnv *, jobject) { cancelled.store(true); }
